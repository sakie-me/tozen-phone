package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Palette
import app.sakixi.Zone
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

/** One row of recent calls: consecutive calls with the same number and kind are grouped. */
data class Recent(val number: String, val name: String?, val contactId: Long?, val type: Int, val date: Long, val count: Int, val start: Long = date, val blocked: Boolean = false, val filtered: Boolean = false)

object CallHistory {
    /** The last 300 calls of Android's call log, grouped. Empty if access is denied. */
    fun read(ctx: Context): List<Recent> {
        val raw = ArrayList<Recent>()
        runCatching {
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI.buildUpon().appendQueryParameter(CallLog.Calls.LIMIT_PARAM_KEY, "300").build(),
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.BLOCK_REASON),
                null, null, "${CallLog.Calls.DATE} DESC",
            )?.use { c ->
                while (c.moveToNext()) raw += Recent(c.getString(0).orEmpty(), c.getString(1)?.takeIf { it.isNotBlank() }, null, c.getInt(2), c.getLong(3), 1,
                    // Filtered by SAKIΞ (unknown-caller filter): Android records it as "blocked by the screening app".
                    filtered = c.getInt(4) == CallLog.Calls.BLOCK_REASON_CALL_SCREENING_SERVICE)
            }
        }
        // Group consecutive calls (same number, same kind): "MAMAN (3)"
        val groups = ArrayList<Recent>()
        for (r in raw) {
            val d = groups.lastOrNull()
            if (d != null && d.number == r.number && kind(d.type) == kind(r.type)) groups[groups.size - 1] = d.copy(count = d.count + 1, start = r.date)
            else groups += r
        }
        // Fast: the name comes from the log itself (Android stores it on every call); blocked
        // numbers and voicemail are read ONCE, not per row. The contact card is only looked up
        // on tap (lookup()).
        val country = CountryCodes.country(ctx)
        val voicemail = runCatching {
            ctx.getSystemService(android.telephony.TelephonyManager::class.java)?.voiceMailNumber
        }.getOrNull()?.takeIf { it.isNotEmpty() }
        val blocked = HashSet<String>()
        runCatching {
            ctx.contentResolver.query(android.provider.BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                arrayOf(android.provider.BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER,
                    android.provider.BlockedNumberContract.BlockedNumbers.COLUMN_E164_NUMBER), null, null, null)
                ?.use { c -> while (c.moveToNext()) for (k in 0..1) c.getString(k)?.let { blocked += it.filter { ch -> ch.isDigit() } } }
        }
        fun isBlocked(n: String): Boolean {
            if (n.isBlank() || blocked.isEmpty()) return false
            val variants = CountryCodes.variants(n, country)
            return blocked.any { b -> variants.any { it == b } || android.telephony.PhoneNumberUtils.areSamePhoneNumber(b, n, country) }
        }
        val seen = HashMap<String, Pair<Boolean, Boolean>>()   // number -> (voicemail, blocked)
        return groups.map { r ->
            val (vm, bl) = seen.getOrPut(r.number) {
                (voicemail != null && android.telephony.PhoneNumberUtils.areSamePhoneNumber(voicemail, r.number, country)) to isBlocked(r.number)
            }
            r.copy(name = if (vm) ctx.getString(R.string.messagerie) else r.name, blocked = bl)
        }
    }

    /** The last log read, kept in memory: the tab shows at once, the refresh follows quietly. */
    @Volatile var lastRead: List<Recent>? = null

    /** Removes a row (its whole group) from the history. */
    fun delete(ctx: Context, r: Recent) = runCatching {
        ctx.contentResolver.delete(CallLog.Calls.CONTENT_URI,
            "${CallLog.Calls.NUMBER} = ? AND ${CallLog.Calls.DATE} BETWEEN ? AND ?", arrayOf(r.number, r.start.toString(), r.date.toString()))
    }.isSuccess

    /** Missed, incoming, outgoing (rejected and blocked count as missed). */
    fun kind(type: Int) = when (type) {
        CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE -> 0
        CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> 1
        else -> 2
    }

    /** Android's block list (shared with other apps), with the name when the number is a contact. */
    fun blockedCalls(ctx: Context): List<Recent> = runCatching {
        val l = ArrayList<Recent>()
        ctx.contentResolver.query(android.provider.BlockedNumberContract.BlockedNumbers.CONTENT_URI,
            arrayOf(android.provider.BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER), null, null, null)
            ?.use { c -> while (c.moveToNext()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { n ->
                val (name, id) = lookup(ctx, n)
                l += Recent(n, name, id, CallLog.Calls.INCOMING_TYPE, 0L, 1, blocked = true)
            } }
        l.sortedBy { (it.name ?: it.number).lowercase() }
    }.getOrDefault(emptyList())

    fun timeLabel(ctx: Context, t: Long): String {
        val c = Calendar.getInstance(); val a = Calendar.getInstance().apply { timeInMillis = t }
        val hour = "%02d:%02d".format(a.get(Calendar.HOUR_OF_DAY), a.get(Calendar.MINUTE))
        val days = ((c.apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
            - a.clone().let { it as Calendar }.apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis) / 86_400_000L)
        return when {
            days <= 0L -> hour
            days == 1L -> ctx.getString(R.string.re_hier, hour)
            days < 7L -> ctx.resources.configuration.locales[0].let { l -> a.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.LONG, l).orEmpty().uppercase(l) } + " $hour"
            else -> "%02d/%02d".format(a.get(Calendar.DAY_OF_MONTH), a.get(Calendar.MONTH) + 1) +
                (if (a.get(Calendar.YEAR) != Calendar.getInstance().get(Calendar.YEAR)) "/" + a.get(Calendar.YEAR) % 100 else "")
        }
    }

    /** The latest calls with this contact (all its numbers), newest first: (text, missed). */
    fun history(ctx: Context, numbers: List<String>, count: Int = 5): List<Pair<String, Boolean>> = runCatching {
        if (numbers.isEmpty()) return emptyList()
        val country = CountryCodes.country(ctx)
        val variants = numbers.flatMap { CountryCodes.variants(it, country) }.toHashSet()
        val l = ArrayList<Pair<String, Boolean>>()
        ctx.contentResolver.query(
            CallLog.Calls.CONTENT_URI.buildUpon().appendQueryParameter(CallLog.Calls.LIMIT_PARAM_KEY, "1000").build(),
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION),
            null, null, "${CallLog.Calls.DATE} DESC",
        )?.use { c ->
            while (c.moveToNext() && l.size < count) {
                val n = c.getString(0).orEmpty(); if (n.isBlank()) continue
                val isTheirs = CountryCodes.variants(n, country).any { it in variants } ||
                    numbers.any { android.telephony.PhoneNumberUtils.areSamePhoneNumber(it, n, country) }
                if (!isTheirs) continue
                val g = kind(c.getInt(1)); val d = c.getLong(3)
                val duration = if (g == 0 || d <= 0) "" else "  ·  " + (if (d < 60) ctx.getString(R.string.re_sec, d) else ctx.getString(R.string.re_min, (d + 30) / 60))
                l += ((when (g) { 0 -> ctx.getString(R.string.re_manque); 1 -> ctx.getString(R.string.re_entrant); else -> ctx.getString(R.string.re_sortant) }) + "  ·  " + timeLabel(ctx, c.getLong(2)) + duration) to (g == 0)
            }
        }
        l
    }.getOrDefault(emptyList())

    fun lookup(ctx: Context, n: String): Pair<String?, Long?> {
        if (n.isBlank()) return null to null
        return runCatching {
            ctx.contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(n)),
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup._ID), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) to it.getLong(1) else null }
        }.getOrNull() ?: (null to null)
    }
}

/**
 * RECENTS tab: name in large type (red if missed), kind and time below in grey.
 * A tap opens the contact card (or the dialpad with the number for an unknown caller): never a direct call.
 */
@SuppressLint("ViewConstructor")
class RecentsList(ctx: Context, mono: Typeface, monoLight: Typeface, private val onTap: (Recent) -> Unit) : View(ctx) {
    /** Long press on a row: the action menu (block, copy...). */
    var onLongPress: (Recent) -> Unit = {}
    private var longDone = false
    // The row only lights up after 100 ms without moving: a drag never flashes the touched row.
    private var pressVisible = false
    private val showPress = Runnable { if (!dragging && pressed >= 0) { pressVisible = true; invalidate() } }
    private val longPress = Runnable {
        recents.getOrNull(pressed)?.let { longDone = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onLongPress(it) }
        pressed = -1; invalidate()
    }
    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Text size that follows the Android setting, capped at +30 % (see FontScale). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private val margin = dp(28f)
    private val top = dp(170f)                // below the tabs, like the contact list
    private val rowHeight = dp(72f)

    var recents: List<Recent> = emptyList()
        set(v) { field = v; loaded = true; scroll = scroll.coerceIn(0f, maxScroll()); invalidate() }
    /** False until the log has been read once: avoids showing "NO CALLS" wrongly. */
    private var loaded = false
    var empty: String? = null
        set(v) { field = v; invalidate() }
    var onEmptyTap: () -> Unit = {}
    var emptyText = context.getString(R.string.re_aucun)
    /** Info line under the name (default: kind and time of the call). */
    var info: ((Recent) -> String)? = null
    /** Discreet link at the right, above the list ("BLOCKED (3) >"). */
    var link: String? = null
        set(v) { field = v; invalidate() }
    var onLink: () -> Unit = {}
    /** Link at the left, same height (the unknown-caller filter switch), and whether it is "lit" (red). */
    var leftLink: String? = null
        set(v) { field = v; invalidate() }
    var leftLinkLit = false
        set(v) { field = v; invalidate() }
    var onLeftLink: () -> Unit = {}
    /** Panel laid over the tabs: "< RECENTS" at the top left, a title at the right. */
    var backLabel: String? = null
    var title = ""
    var onBack: () -> Unit = {}
    private val backPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.12f; color = Palette.ACCENT }
    private val linkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(11f); letterSpacing = 0.12f; color = Palette.TEXT_SECONDARY; textAlign = Paint.Align.RIGHT }
    private val leftLinkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(11f); letterSpacing = 0.12f }
    private var downHeader = 0   // 1 = link, 2 = back, 3 = left link

    private val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLight; textSize = dp(22f) }
    private val infoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(11f); letterSpacing = 0.12f; color = Palette.TEXT_SECONDARY }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.12f; color = Palette.TEXT_SECONDARY }
    private val pressPaint = Paint().apply { color = Palette.PRESSED }

    private var scroll = 0f
    private fun maxScroll() = (recents.size * rowHeight - (height - top - dp(40f))).coerceAtLeast(0f)
    private val scroller = OverScroller(ctx)
    private var tracker: VelocityTracker? = null
    private var lastY = 0f; private var startY = 0f; private var dragging = false; private var pressed = -1
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop


    // --- Screen reader (TalkBack): description behind the scenes, nothing changes on screen.
    private fun lower(t: String) = t.lowercase(Locale.FRENCH)
    /** Unknown caller from a French telemarketing range (see CallerChecks). */
    private fun telemarketing(r: Recent) = r.name == null && CallerChecks.isLikelyTelemarketing(context, r.number)
    private fun accessibleZones(): List<Zone> = buildList {
        backLabel?.let { add(Zone(RectF(0f, dp(70f), width / 2f, dp(140f)), context.getString(R.string.retour_a, lower(it)), onTap = { onBack() })); if (title.isNotEmpty()) add(Zone(RectF(width / 2f, dp(70f), width.toFloat(), dp(140f)), lower(title), isHeading = true)) }
        leftLink?.let { add(Zone(RectF(0f, top - dp(56f), width / 2f, top), context.getString(R.string.re_filtre_parle), onTap = { onLeftLink() }, checked = leftLinkLit)) }
        link?.let { add(Zone(RectF(width / 2f, top - dp(56f), width.toFloat(), top), lower(it.replace("›", "").trim()), onTap = { onLink() })) }
        empty?.let { add(Zone(RectF(0f, top, width.toFloat(), top + rowHeight), lower(it), onTap = { onEmptyTap() })); return@buildList }
        if (recents.isEmpty() && loaded) { add(Zone(RectF(0f, top, width.toFloat(), top + rowHeight), lower(emptyText))); return@buildList }
        for ((i, r) in recents.withIndex()) {
            val y = top + i * rowHeight - scroll
            if (y + rowHeight <= top || y >= height) continue
            val name = r.name ?: ContactBook.formatNumber(context, r.number).ifEmpty { context.getString(R.string.numero_masque) }
            val kind = lower(if (r.filtered) context.getString(R.string.re_filtre) else when (CallHistory.kind(r.type)) { 0 -> context.getString(R.string.re_manque); 1 -> context.getString(R.string.re_entrant); else -> context.getString(R.string.re_sortant) })
            val detail = info?.invoke(r)?.let { lower(it) } ?: (context.getString(R.string.re_appel_parle, kind, lower(CallHistory.timeLabel(context, r.date))) + (if (r.blocked) ", " + lower(context.getString(R.string.re_bloque)) else "") + (if (telemarketing(r)) ", " + lower(context.getString(R.string.ap_telemarketing)) else ""))
            add(Zone(RectF(0f, maxOf(y, top), width.toFloat(), minOf(y + rowHeight, height.toFloat())),
                name + (if (r.count > 1) context.getString(R.string.re_fois, r.count) else "") + ". " + detail,
                onTap = { onTap(r) }, onLongPress = { onLongPress(r) }, longPressLabel = context.getString(R.string.re_plus_actions)))
        }
    }
    private val access = Accessible(this, ::accessibleZones) { direction ->
        val before = scroll
        scroll = (scroll + direction * (height - top - rowHeight)).coerceIn(0f, maxScroll())
        invalidate(); scroll != before
    }
    override fun getAccessibilityNodeProvider() = access
    override fun dispatchHoverEvent(e: MotionEvent) = access.hover(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        access.checkForChanges()
        c.drawColor(Palette.BACKGROUND)
        backLabel?.let { c.drawText("‹  $it", margin, dp(110f), backPaint); c.drawText(title, width - margin, dp(110f), linkPaint) }
        link?.let { c.drawText(it, width - margin, top - dp(22f), linkPaint) }
        leftLink?.let { leftLinkPaint.color = if (leftLinkLit) Palette.ACCENT else Palette.TEXT_SECONDARY; c.drawText(it, margin, top - dp(22f), leftLinkPaint) }
        empty?.let { c.drawText(it, margin, top + dp(30f), emptyPaint); return }
        if (recents.isEmpty()) { if (loaded) c.drawText(emptyText, margin, top + dp(30f), emptyPaint); return }
        c.save(); c.clipRect(0f, top - dp(10f), width.toFloat(), height.toFloat())
        val first = (scroll / rowHeight).toInt().coerceAtLeast(0)
        var i = first
        while (i < recents.size) {
            val y = top + i * rowHeight - scroll
            if (y > height) break
            val r = recents[i]
            if (i == pressed && pressVisible) c.drawRect(0f, y, width.toFloat(), y + rowHeight, pressPaint)
            val missed = CallHistory.kind(r.type) == 0
            namePaint.color = if (missed) Palette.ACCENT else Palette.TEXT
            // Capitals follow the DISPLAY option, like CONTACTS and the card.
            val name = r.name?.let { PhonePrefs.displayName(context, it) } ?: ContactBook.formatNumber(context, r.number).ifEmpty { context.getString(R.string.numero_masque).uppercase() }
            val suffix = if (r.count > 1) "  (${r.count})" else ""
            Marquee.draw(c, this, name + suffix, namePaint, margin, y + dp(32f), width - 2 * margin)
            val kind = if (r.filtered) context.getString(R.string.re_filtre) else when (CallHistory.kind(r.type)) { 0 -> context.getString(R.string.re_manque); 1 -> context.getString(R.string.re_entrant); else -> context.getString(R.string.re_sortant) }
            c.drawText(info?.invoke(r) ?: ("$kind  ·  ${CallHistory.timeLabel(context, r.date)}" + (if (r.blocked) "  ·  " + context.getString(R.string.re_bloque) else "") + (if (telemarketing(r)) "  ·  " + context.getString(R.string.ap_telemarketing) else "")), margin, y + dp(54f), infoPaint)
            i++
        }
        c.restore()
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) { scroll = scroller.currY.toFloat(); invalidate() }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        // Header: "< RECENTS" (panel on top) or the link at the right.
        if (e.actionMasked == MotionEvent.ACTION_DOWN) downHeader = when {
            backLabel != null && e.y < dp(140f) && e.y > dp(70f) && e.x < width / 2f -> 2
            link != null && e.y < top && e.y > top - dp(56f) && e.x > width / 2f -> 1
            leftLink != null && e.y < top && e.y > top - dp(56f) && e.x < width / 2f -> 3
            else -> 0
        }
        if (downHeader != 0) {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                when (downHeader) { 2 -> onBack(); 3 -> onLeftLink(); else -> onLink() }
            }
            return true
        }
        if (backLabel != null && e.y < top - dp(10f) && e.actionMasked == MotionEvent.ACTION_DOWN) return true   // panel: nothing passes through underneath
        if (e.y < top - dp(40f) && e.actionMasked == MotionEvent.ACTION_DOWN) return false   // the tab row above
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                tracker?.recycle(); tracker = VelocityTracker.obtain().also { it.addMovement(e) }
                lastY = e.y; startY = e.y; dragging = false
                pressed = if (empty == null) ((e.y - top + scroll) / rowHeight).toInt().takeIf { e.y >= top && it in recents.indices } ?: -1 else -1
                longDone = false; pressVisible = false
                if (pressed >= 0) {
                    postDelayed(showPress, ViewConfiguration.getTapTimeout().toLong())
                    postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(e)
                if (!dragging && abs(e.y - startY) > slop) { dragging = true; pressed = -1; pressVisible = false; removeCallbacks(longPress); removeCallbacks(showPress) }
                if (dragging) { scroll = (scroll - (e.y - lastY)).coerceIn(0f, maxScroll()); invalidate() }
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress); removeCallbacks(showPress)
                if (longDone) { longDone = false }
                else if (dragging) {
                    tracker?.apply { addMovement(e); computeCurrentVelocity(1000) }
                    scroller.fling(0, scroll.toInt(), 0, -(tracker?.yVelocity ?: 0f).toInt(), 0, 0, 0, maxScroll().toInt())
                    postInvalidateOnAnimation()
                } else if (empty != null) onEmptyTap()
                else recents.getOrNull(pressed)?.let { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); onTap(it) }
                pressed = -1; tracker?.recycle(); tracker = null; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); removeCallbacks(showPress); pressVisible = false; pressed = -1; tracker?.recycle(); tracker = null; invalidate() }
        }
        return true
    }
}
