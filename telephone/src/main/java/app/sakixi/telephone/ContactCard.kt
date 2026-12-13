package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Palette
import app.sakixi.Zone
import kotlin.math.abs

/**
 * A contact's card: name and numbers. Tapping a number calls it.
 * Safety rule: in the list, tapping a contact opens its card, never a direct call
 * (an accidental tap must not call someone).
 */
@SuppressLint("ViewConstructor")
class ContactCard(
    ctx: Context,
    private val mono: Typeface,
    private val monoLight: Typeface,
    private val onBack: () -> Unit,
    private val onCall: (String) -> Unit,
    private val onMessage: (String) -> Unit,
    private val onOpenAppLine: (Pair<Long, String>, String) -> Unit,
) : View(ctx) {
    /** Where we came from: the back label says where the gesture returns to ("‹ CONTACTS", "‹ RÉCENTS"). */
    var origin = context.getString(R.string.tab_contacts)
        set(v) { field = v; invalidate() }
    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Text size that follows Android's setting, capped at +30 % (see FontScale). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    var contact: Contact? = null
    /** Star: top right, on the back row. */
    var isStarred = false
        set(v) { field = v; invalidate() }
    var onToggleStar: () -> Unit = {}
    /** "MODIFIER": opens the card in the phone's contacts app. */
    var onEdit: () -> Unit = {}
    private val xEdit get() = width - margin - starPaint.measureText("★  " + context.getString(R.string.fc_favori)) - dp(28f)
    private val starPaint by lazy { Paint(backPaint).apply { textAlign = Paint.Align.RIGHT } }
    var numbers: List<PhoneNumber> = emptyList()
        set(v) { field = v; invalidate() }
    var messagingApps: List<MessagingApp> = emptyList()
        set(v) { field = v; invalidate() }
    /** Its social links (Discord, VRChat, Bluesky…, e-mail). A tap opens the profile, or copies the handle. */
    var links: List<SocialLink> = emptyList()
        set(v) { field = v; invalidate() }
    var onOpenLink: (SocialLink) -> Unit = {}
    private val linkHeight get() = dp(60f)
    private val valuePaint by lazy { Paint(numberPaint).apply { textSize = sp(17f) } }
    private val messagingEnd get() = if (messagingApps.isNotEmpty()) messagingTop + messagingApps.size * messagingHeight else numbersTop + numbers.size * numberHeight
    private val linksTop get() = messagingEnd + dp(44f)
    private val linksEnd get() = if (links.isNotEmpty()) linksTop + links.size * linkHeight else messagingEnd
    /** Its addresses: a tap = SHOW ON THE MAP, in the default maps app. */
    var addresses: List<PostalAddress> = emptyList()
        set(v) { field = v; invalidate() }
    var onOpenAddress: (PostalAddress) -> Unit = {}
    private val addressHeight get() = dp(100f)
    private val addressesTop get() = linksEnd + dp(44f)
    private val addressesEnd get() = if (addresses.isNotEmpty()) addressesTop + addresses.size * addressHeight else linksEnd
    /** Its birthday, already formatted ("14 MARS 1990"); null = unknown. */
    var birthday: String? = null
        set(v) { field = v; invalidate() }
    private val birthdayTop get() = addressesEnd + dp(44f)
    private val birthdayEnd get() = if (birthday != null) birthdayTop + dp(40f) else addressesEnd
    private val linkPaint by lazy { Paint(actionPaint).apply { textAlign = Paint.Align.LEFT } }
    /** Latest calls with this contact: (text, missed). */
    var history: List<Pair<String, Boolean>> = emptyList()
        set(v) { field = v; invalidate() }
    private val historyPaint by lazy { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.1f } }

    private val margin = dp(28f)
    private val backPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(12f); letterSpacing = 0.12f; color = Palette.ACCENT }
    private val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLight; textSize = dp(30f); letterSpacing = 0.02f; color = Palette.TEXT }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.12f; color = Palette.TEXT_SECONDARY }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(20f); letterSpacing = 0.04f; color = Palette.TEXT }
    private val actionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(13f); letterSpacing = 0.12f; color = Palette.ACCENT; textAlign = Paint.Align.RIGHT }
    private val pressPaint = Paint().apply { color = Palette.PRESSED }
    private val linePaint = Paint().apply { color = Palette.ACCENT_LINE }

    private val yBack get() = dp(110f)
    private val yName get() = dp(176f)
    private var nameOffset = 0f
    private val numbersTop get() = dp(230f) + nameOffset

    /** Splits the name over at most two lines (at spaces); the rest is shortened. */
    private fun nameLines(name: String, room: Float): List<String> {
        if (namePaint.measureText(name) <= room) return listOf(name)
        val words = name.split(" ")
        var first = ""
        var k = 0
        while (k < words.size && namePaint.measureText((first + " " + words[k]).trim()) <= room) { first = (first + " " + words[k]).trim(); k++ }
        if (first.isEmpty()) { first = name.take(namePaint.breakText(name, true, room, null)); return listOf(first, shorten(name.drop(first.length), room)) }
        return listOf(first, shorten(words.drop(k).joinToString(" "), room))
    }
    private fun shorten(t: String, room: Float): String =
        if (namePaint.measureText(t) <= room) t else t.take(namePaint.breakText(t, true, room - namePaint.measureText("…"), null)).trimEnd() + "…"
    private val numberHeight = dp(76f)

    private var pressed = -1
    private var onSms = false
    private var onLeft = false   // messaging app: MESSAGE side (otherwise CALL)
    private val messagingHeight = dp(64f)
    private val messagingTop get() = numbersTop + numbers.size * numberHeight + dp(44f)
    private val xMessage get() = width - margin - actionPaint.measureText(context.getString(R.string.fc_appel)) - dp(28f)
    // "MESSAGE" (SMS) left of "APPEL", aligned with the messaging apps' ones; its touch zone ends halfway between the two words.
    private val xSms get() = width - margin - actionPaint.measureText(context.getString(R.string.fc_appel)) - dp(28f)
    private val smsLimit get() = xSms + dp(14f)
    private var startX = 0f; private var startY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    // --- Screen reader (TalkBack): description behind the scenes, nothing changes on screen.
    private fun lower(t: String) = t.lowercase(java.util.Locale.FRENCH)
    private fun accessibleZones(): List<Zone> = buildList {
        val ct = contact ?: return@buildList
        val h1 = yBack - dp(40f); val h2 = yBack + dp(24f)
        add(Zone(RectF(0f, h1, width / 2f, h2), context.getString(R.string.retour_a, lower(origin)), onTap = { onBack() }))
        add(Zone(RectF(width / 2f, h1, xEdit + dp(14f), h2), context.getString(R.string.fc_modifier_parle), onTap = { onEdit() }))
        add(Zone(RectF(xEdit + dp(14f), h1, width.toFloat(), h2), context.getString(R.string.fc_favori_parle), onTap = { onToggleStar() }, checked = isStarred))
        add(Zone(RectF(margin, yName - dp(36f), width - margin, yName + nameOffset + dp(10f)), ct.name, isHeading = true))
        for ((i, nu) in numbers.withIndex()) {
            val top = numbersTop + i * numberHeight
            add(Zone(RectF(0f, top, width.toFloat(), top + numberHeight), context.getString(R.string.fc_numero_parle, lower(nu.label), nu.number),
                onTap = { onCall(nu.number) }, onLongPress = { onMessage(nu.number) }, longPressLabel = context.getString(R.string.fc_sms_parle)))
        }
        for ((j, m) in messagingApps.withIndex()) {
            val top = messagingTop + j * messagingHeight
            val primary = m.message ?: m.call ?: continue
            add(Zone(RectF(0f, top, width.toFloat(), top + messagingHeight), m.name + context.getString(if (m.message != null) R.string.fc_msg_parle else R.string.fc_appel_parle),
                onTap = { onOpenAppLine(primary, m.pkg) },
                onLongPress = if (m.message != null && m.call != null) ({ onOpenAppLine(m.call, m.pkg) }) else null,
                longPressLabel = context.getString(R.string.fc_appel_de, m.name)))
        }
        for ((k, r) in links.withIndex()) {
            val top = linksTop + k * linkHeight
            val action = context.getString(if (SocialLinks.canOpen(context, r.service, r.value)) R.string.fc_ouvrir else R.string.fc_copier).lowercase()
            add(Zone(RectF(0f, top, width.toFloat(), top + linkHeight), "${r.service}, ${r.value}. ${action.replaceFirstChar { it.uppercase() }}", onTap = { onOpenLink(r) }))
        }
        for ((k, a) in addresses.withIndex()) {
            val top = addressesTop + k * addressHeight
            add(Zone(RectF(0f, top, width.toFloat(), top + addressHeight), "${lower(a.label)}, ${a.text}. ${context.getString(R.string.fc_carte).lowercase().replaceFirstChar { it.uppercase() }}", onTap = { onOpenAddress(a) }))
        }
        birthday?.let { add(Zone(RectF(margin, birthdayTop - dp(30f), width - margin, birthdayEnd), "${lower(context.getString(R.string.fc_anniversaire))}, ${lower(it)}")) }
        if (history.isNotEmpty()) {
            var y = birthdayEnd + dp(44f) + dp(18f)
            for ((t, _) in history) {
                if (y > height - dp(24f)) break
                add(Zone(RectF(margin, y - dp(20f), width - margin, y + dp(10f)), lower(t)))
                y += dp(30f)
            }
        }
    }
    private val access = Accessible(this, ::accessibleZones)
    override fun getAccessibilityNodeProvider() = access
    override fun dispatchHoverEvent(e: MotionEvent) = access.hover(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        access.checkForChanges()
        c.drawColor(Palette.BACKGROUND)
        val ct = contact ?: return
        c.drawText("‹  $origin", margin, yBack, backPaint)
        starPaint.color = if (isStarred) Palette.ACCENT else Palette.TEXT_SECONDARY
        c.drawText((if (isStarred) "★  " else "☆  ") + context.getString(R.string.fc_favori), width - margin, yBack, starPaint)
        starPaint.color = Palette.ACCENT
        c.drawText(context.getString(R.string.g_modifier), xEdit, yBack, starPaint)
        // Full name, on two lines if needed (split at spaces); beyond that, shortened.
        val lines = nameLines(PhonePrefs.displayName(context, ct.name), width - 2 * margin)
        for ((k, l) in lines.withIndex()) c.drawText(l, margin - dp(2f), yName + k * dp(38f), namePaint)
        nameOffset = (lines.size - 1) * dp(38f)
        val yt = yName + nameOffset
        c.drawRect(margin, yt + dp(18f), margin + dp(28f), yt + dp(20f), linePaint)
        for ((i, nu) in numbers.withIndex()) {
            val top = numbersTop + i * numberHeight
            if (i == pressed) c.drawRect(0f, top, width.toFloat(), top + numberHeight, pressPaint)
            c.drawText(nu.label, margin, top + dp(28f), labelPaint)
            c.drawText(nu.number, margin, top + dp(56f), numberPaint)
            c.drawText(context.getString(R.string.fc_appel), width - margin, top + dp(56f), actionPaint)
            c.drawText(context.getString(R.string.fc_message), xSms, top + dp(56f), actionPaint)
        }
        // Messaging apps where the contact is found: MESSAGE opens the conversation, APPEL the in-app call.
        if (messagingApps.isNotEmpty()) {
            c.drawText(context.getString(R.string.fc_messageries), margin, messagingTop - dp(10f), labelPaint)
            for ((j, m) in messagingApps.withIndex()) {
                val top = messagingTop + j * messagingHeight
                if (numbers.size + j == pressed) c.drawRect(0f, top, width.toFloat(), top + messagingHeight, pressPaint)
                val base = top + messagingHeight / 2f + dp(7f)
                c.drawText(m.name, margin, base, numberPaint)
                actionPaint.alpha = if (m.call != null) 255 else 60
                c.drawText(context.getString(R.string.fc_appel), width - margin, base, actionPaint)
                actionPaint.alpha = if (m.message != null) 255 else 60
                c.drawText(context.getString(R.string.fc_message), xMessage, base, actionPaint)
                actionPaint.alpha = 255
            }
        }
        // Links: service in small, handle below; on the right OUVRIR (profile) or COPIER (handle).
        if (links.isNotEmpty()) {
            c.drawText(context.getString(R.string.ed_reseaux), margin, linksTop - dp(10f), labelPaint)
            for ((k, r) in links.withIndex()) {
                val top = linksTop + k * linkHeight
                if (numbers.size + messagingApps.size + k == pressed) c.drawRect(0f, top, width.toFloat(), top + linkHeight, pressPaint)
                c.drawText(r.service, margin, top + dp(22f), labelPaint)
                // E-mail: no button, tapping the address opens the mail app (the room goes to the text).
                val action = if (r.service == SocialLinks.EMAIL) "" else context.getString(if (SocialLinks.canOpen(context, r.service, r.value)) R.string.fc_ouvrir else R.string.fc_copier)
                val room = if (action.isEmpty()) width - 2 * margin else width - 2 * margin - actionPaint.measureText(action) - dp(20f)
                // A link is shown without "https://www." (it still opens in full).
                val v = r.value.replace(Regex("^https?://(www\\.)?"), "").trimEnd('/')
                Marquee.draw(c, this, v, valuePaint, margin, top + dp(46f), room)   // too long: scrolls slowly
                c.drawText(action, width - margin, top + dp(46f), actionPaint)
            }
        }
        // Addresses: type in small, address on one line, then SHOW ON THE MAP.
        if (addresses.isNotEmpty()) {
            c.drawText(context.getString(R.string.fc_adresse), margin, addressesTop - dp(10f), labelPaint)
            for ((k, a) in addresses.withIndex()) {
                val top = addressesTop + k * addressHeight
                if (numbers.size + messagingApps.size + links.size + k == pressed) c.drawRect(0f, top, width.toFloat(), top + addressHeight, pressPaint)
                c.drawText(a.label, margin, top + dp(22f), labelPaint)
                Marquee.draw(c, this, a.text, valuePaint, margin, top + dp(48f), width - 2 * margin)
                c.drawText(context.getString(R.string.fc_carte) + "  ›", margin, top + dp(80f), linkPaint)
            }
        }
        birthday?.let {
            c.drawText(context.getString(R.string.fc_anniversaire), margin, birthdayTop - dp(10f), labelPaint)
            c.drawText(it, margin, birthdayTop + dp(22f), valuePaint)
        }
        // History: latest calls with this contact (read-only; the actions are above).
        if (history.isNotEmpty()) {
            var y = birthdayEnd + dp(44f)
            c.drawText(context.getString(R.string.fc_historique), margin, y - dp(10f), labelPaint)
            y += dp(18f)
            for ((t, missed) in history) {
                if (y > height - dp(24f)) break
                historyPaint.color = if (missed) Palette.ACCENT else Palette.TEXT
                c.drawText(t, margin, y, historyPaint)
                y += dp(30f)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.x; startY = e.y
                val i = ((e.y - numbersTop) / numberHeight).toInt()
                val j = ((e.y - messagingTop) / messagingHeight).toInt()
                val k = ((e.y - linksTop) / linkHeight).toInt()
                val a = ((e.y - addressesTop) / addressHeight).toInt()
                pressed = when {
                    addresses.isNotEmpty() && e.y >= addressesTop && a in addresses.indices -> numbers.size + messagingApps.size + links.size + a
                    links.isNotEmpty() && e.y >= linksTop && k in links.indices -> numbers.size + messagingApps.size + k
                    e.y >= numbersTop && i in numbers.indices -> i
                    e.y >= messagingTop && j in messagingApps.indices -> numbers.size + j
                    else -> -1
                }
                onLeft = e.x < xMessage + dp(14f)
                onSms = e.x > xSms - actionPaint.measureText(context.getString(R.string.fc_message)) - dp(20f) && e.x < smsLimit
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> if (pressed >= 0 && (abs(e.x - startX) > slop || abs(e.y - startY) > slop)) { pressed = -1; invalidate() }
            MotionEvent.ACTION_UP -> {
                when {
                    pressed >= numbers.size + messagingApps.size + links.size -> addresses.getOrNull(pressed - numbers.size - messagingApps.size - links.size)?.let {
                        performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); onOpenAddress(it)
                    }
                    pressed >= numbers.size + messagingApps.size -> links.getOrNull(pressed - numbers.size - messagingApps.size)?.let {
                        performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); onOpenLink(it)
                    }
                    pressed >= numbers.size -> messagingApps[pressed - numbers.size].let { m ->
                        // Left side (name, MESSAGE) = the conversation; right side = the call. Otherwise, whichever exists.
                        (if (onLeft) m.message ?: m.call else m.call ?: m.message)?.let { onOpenAppLine(it, m.pkg) }
                    }
                    pressed >= 0 && onSms -> onMessage(numbers[pressed].number)
                    pressed >= 0 -> onCall(numbers[pressed].number)
                    e.y < yBack + dp(24f) && e.y > yBack - dp(40f) && e.x > width / 2f && e.x < xEdit + dp(14f) -> {
                        performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); onEdit()
                    }
                    e.y < yBack + dp(24f) && e.y > yBack - dp(40f) && e.x > width / 2f -> {
                        performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); onToggleStar()
                    }
                    e.y < yBack + dp(24f) && e.y > yBack - dp(40f) -> onBack()
                }
                postDelayed({ pressed = -1; invalidate() }, 200)
            }
            MotionEvent.ACTION_CANCEL -> { pressed = -1; invalidate() }
        }
        return true
    }
}
