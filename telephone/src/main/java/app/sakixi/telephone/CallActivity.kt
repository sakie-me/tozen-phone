package app.sakixi.telephone

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Bundle
import android.os.PowerManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Palette
import app.sakixi.Zone
import kotlin.math.abs

/**
 * SAKIΞ Phone call screen: who, state, timer, controls, and hang up.
 * Incoming call: DECLINE (red, left) and ANSWER (green, right), the universal positions.
 * Shown over the lock screen and turns the screen on (incoming call).
 */
class CallActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(app.sakixi.FontScale.wrap(base))

    private lateinit var view: CallView
    private var proximity: PowerManager.WakeLock? = null
    private val refresh = { view.invalidate(); updateProximity(); if (Calls.calls.isEmpty()) view.postDelayed({ if (Calls.calls.isEmpty()) finish() }, 1200) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        app.sakixi.Palette.applyToWindow(this)   // window background and Android bars follow the theme
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val mono = Typeface.createFromAsset(assets, "mono.ttf")
        val monoLight = Typeface.createFromAsset(assets, "mono-light.ttf")
        view = CallView(this, mono, monoLight)
        setContentView(view)
        window.insetsController?.hide(WindowInsets.Type.statusBars())
        // Back: leave the screen, the call continues (come back through the notification).
        onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
            if (view.areMessagesOpen) { view.areMessagesOpen = false; view.invalidate() }
            else if (view.isDialpadOpen) { view.isDialpadOpen = false; view.invalidate() } else finish()
        }
    }

    override fun onStart() { super.onStart(); Calls.listen(refresh); refresh(); view.startTimer() }
    override fun onStop() { Calls.unlisten(refresh); view.stopTimer(); proximity?.let { if (it.isHeld) it.release() }; super.onStop() }

    /** Phone at the ear during the call (not on speaker): the screen turns off, no cheek touches. */
    @Suppress("DEPRECATION")
    private fun updateProximity() {
        val c = Calls.mainCall
        val atEar = c != null && c.state in setOf(Call.STATE_ACTIVE, Call.STATE_DIALING, Call.STATE_CONNECTING) &&
            Calls.audio?.route == CallAudioState.ROUTE_EARPIECE
        if (proximity == null) proximity = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "sakixi:appel")
        val p = proximity!!
        if (atEar && !p.isHeld) p.acquire(3 * 60 * 60 * 1000L) else if (!atEar && p.isHeld) p.release()
    }
}

@SuppressLint("ViewConstructor")
class CallView(ctx: Context, mono: Typeface, monoLight: Typeface) : View(ctx) {
    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Text size that follows Android's font setting, capped at +30 % (see FontScale). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private val margin = dp(28f)

    private val pState = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.12f }
    private val pName = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLight; textSize = dp(34f); letterSpacing = 0.02f; color = Palette.TEXT }
    private val pNumber = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(16f); letterSpacing = 0.04f; color = Palette.TEXT_SECONDARY }
    private val pPressed = Paint().apply { color = Palette.PRESSED }
    private val pLine = Paint().apply { color = Palette.ACCENT_LINE }
    private val pKey = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLight; textSize = dp(30f); textAlign = Paint.Align.CENTER; color = Palette.TEXT }
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
    // Muted call green and red, square buttons.
    private val GREEN = CALL_GREEN
    private val RED = CALL_RED

    var isDialpadOpen = false
    /** Incoming call: the list of decline messages is open (the back gesture closes it). */
    var areMessagesOpen = false
    /** The decline messages, editable in OPTIONS. */
    private val messages get() = PhonePrefs.messages(context)
    private var tones = ""        // keys sent during the call (voice menus), shown under the name

    // Geometry: the controls are a list of words like the home rows
    // (active = white with the red line), and hang up is a wide bar under the thumb.
    private val barHeight = dp(58f)
    private val barBottom get() = height - dp(40f)                    // above the gesture bar
    private val barTop get() = barBottom - barHeight
    private val rowHeight = dp(54f)
    private val pRow = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(16f); letterSpacing = 0.1f }
    private val pBar = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(13f); letterSpacing = 0.16f; textAlign = Paint.Align.CENTER; color = Palette.ON_FILL }   // on solid bars
    private val pSelected = Paint().apply { color = Palette.ACCENT }
    private var rowCount = 4
    private val rowsTop get() = barTop - dp(28f) - rowCount * rowHeight
    private val otherCallY get() = rowsTop - dp(60f)        // second call's row, above the controls
    private val keyHeight = dp(70f)
    private val keyWidth get() = (width - 2 * margin) / 3f
    private val keysTop get() = barTop - dp(20f) - 4 * keyHeight
    private val closeDialpadY get() = keysTop - dp(30f)

    // ---- Timer: redraws every second during the conversation
    private val tick = object : Runnable { override fun run() { invalidate(); postDelayed(this, 1000) } }
    fun startTimer() { removeCallbacks(tick); post(tick) }
    fun stopTimer() = removeCallbacks(tick)

    private fun stateLabel(c: Call?): String = when (c?.state) {
        Call.STATE_RINGING -> context.getString(R.string.ap_entrant)
        Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_NEW, Call.STATE_SELECT_PHONE_ACCOUNT -> context.getString(R.string.ap_appel_pp)
        Call.STATE_ACTIVE -> context.getString(R.string.ap_en_cours)
        Call.STATE_HOLDING -> context.getString(R.string.ap_en_attente)
        Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED, null -> context.getString(R.string.ap_termine)
        else -> ""
    }

    private val isRinging get() = Calls.mainCall?.state == Call.STATE_RINGING

    // Control rows: MIC, AUDIO OUTPUT, DIALPAD / HOLD
    private data class Row(val label: String, val isOn: Boolean, val run: () -> Unit)

    /** Action rows by situation: line choice (dual SIM), second call ringing, or controls. */
    private fun actions(c: Call): List<Row> = when {
        c.state == Call.STATE_SELECT_PHONE_ACCOUNT -> simRows(c)
        c.state == Call.STATE_RINGING && areMessagesOpen -> messages.map { m ->
            Row(m, false) { areMessagesOpen = false; c.reject(true, m) }         // reject + SMS sent by Android
        } + Row(context.getString(R.string.ap_ecrire), false) {
            areMessagesOpen = false
            val n = Calls.number(c); Calls.reject(c)
            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO,
                android.net.Uri.fromParts("smsto", n, null)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        c.state == Call.STATE_RINGING -> listOfNotNull(
            Calls.otherCall?.let { other -> Row(context.getString(R.string.ap_racc_rep), false) { Calls.hangUp(other); Calls.answer(c) } },
            Row(context.getString(R.string.ap_refuser_msg), false) { areMessagesOpen = true }.takeIf { Calls.number(c).isNotBlank() },
        )
        else -> controlRows(c)
    }.also { rowCount = it.size }

    /** Dual SIM: Android asks which line to call on; each line carries the name given by the phone. */
    @SuppressLint("MissingPermission")
    private fun simRows(c: Call): List<Row> {
        val tm = context.getSystemService(android.telecom.TelecomManager::class.java)
        val accounts = c.details.intentExtras?.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS, android.telecom.PhoneAccountHandle::class.java)
            ?: runCatching { tm.callCapablePhoneAccounts }.getOrDefault(emptyList())
        return accounts.mapIndexed { i, h ->
            val label = runCatching { tm.getPhoneAccount(h)?.label?.toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: context.getString(R.string.ap_ligne, i + 1)
            Row(label.uppercase(java.util.Locale.FRENCH), false) { c.phoneAccountSelected(h, false) }
        }
    }

    @Suppress("DEPRECATION")
    private fun controlRows(c: Call): List<Row> {
        val a = Calls.audio
        val muted = a?.isMuted == true
        val route = a?.route ?: CallAudioState.ROUTE_EARPIECE
        val routes = a?.supportedRouteMask ?: (CallAudioState.ROUTE_EARPIECE or CallAudioState.ROUTE_SPEAKER)
        val routeLabel = when (route) {
            CallAudioState.ROUTE_SPEAKER -> context.getString(R.string.ap_hp)
            CallAudioState.ROUTE_BLUETOOTH -> context.getString(R.string.tuile_bluetooth)
            CallAudioState.ROUTE_WIRED_HEADSET -> context.getString(R.string.ap_casque)
            else -> context.getString(R.string.ap_hp)          // at the ear: show what can be turned on, off
        }
        // Output: toggles earpiece <-> speaker; with Bluetooth, cycles through the available outputs.
        val order = listOf(CallAudioState.ROUTE_EARPIECE, CallAudioState.ROUTE_WIRED_HEADSET, CallAudioState.ROUTE_BLUETOOTH, CallAudioState.ROUTE_SPEAKER)
            .filter { routes and it != 0 }
            .let { l -> if (l.contains(CallAudioState.ROUTE_WIRED_HEADSET)) l - CallAudioState.ROUTE_EARPIECE else l }
        val next = order.getOrNull((order.indexOf(route) + 1) % maxOf(1, order.size)) ?: CallAudioState.ROUTE_SPEAKER
        val onHold = c.state == Call.STATE_HOLDING
        val two = Calls.otherCall != null
        val l = mutableListOf(
            Row(if (muted) context.getString(R.string.ap_micro_coupe) else context.getString(R.string.ap_micro), muted) { Calls.setMuted(!muted) },
            Row(routeLabel, route != CallAudioState.ROUTE_EARPIECE) { Calls.setRoute(next) },
            Row(context.getString(R.string.ap_clavier), isDialpadOpen) { isDialpadOpen = !isDialpadOpen },
        )
        // One call: hold, and add a call. Two calls: merge (swap is on the top row).
        if (!two) l += Row(if (onHold) context.getString(R.string.ap_reprendre) else context.getString(R.string.ap_attente), onHold) { if (onHold) c.unhold() else c.hold() }
        if (!two && c.state == Call.STATE_ACTIVE && Calls.service?.canAddCall() == true)
            l += Row(context.getString(R.string.ap_ajouter), false) {
                context.startActivity(android.content.Intent(context, TelephoneActivity::class.java)
                    .putExtra("clavier", true).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        if (two && Calls.canMerge()) l += Row(context.getString(R.string.ap_fusionner), false) { Calls.merge() }
        return l
    }

    // --- Screen reader (TalkBack): described behind the scenes, nothing changes on screen.
    private fun lower(t: String) = t.lowercase(java.util.Locale.FRENCH)

    /** Warning under the caller: spoofed number (carrier check failed) or likely telemarketing (French range, unknown caller). */
    private fun callerWarning(c: Call): String? = when {
        c.details.callDirection != Call.Details.DIRECTION_INCOMING -> null
        CallerChecks.isSpoofed(c.details) -> context.getString(R.string.ap_spoofed)
        Calls.name(context, c) == null && CallerChecks.isLikelyTelemarketing(context, Calls.number(c)) -> context.getString(R.string.ap_telemarketing)
        else -> null
    }
    private fun accessibleZones(): List<Zone> = buildList {
        val c = Calls.mainCall
        val timer = c?.let { Calls.startTimes[it] }?.let { val s = (System.currentTimeMillis() - it) / 1000; context.getString(R.string.ap_chrono_parle, s / 60, s % 60) }
        val name = c?.let { Calls.name(context, it) }
        val num = c?.let { ContactBook.formatNumber(context, Calls.number(it)) }.orEmpty()
        val who = name ?: num.ifEmpty { context.getString(R.string.numero_masque) }
        add(Zone(RectF(margin, dp(70f), width - margin, dp(210f)), lower(stateLabel(c)) + (if (c != null) ", $who" else "") +
            (if (name != null && num.isNotEmpty() && name != context.getString(R.string.messagerie)) ", $num" else "") +
            (c?.let { callerWarning(it) }?.let { ", " + lower(it) } ?: "") + (timer?.let { ", $it" } ?: ""), isHeading = true))
        if (c == null) return@buildList
        val other = Calls.otherCall
        if (isRinging) {
            other?.let { a -> add(Zone(RectF(margin, rowsTop - dp(40f), width - margin, rowsTop), context.getString(R.string.ap_en_ligne_avec_parle) + " " + (Calls.name(context, a) ?: ContactBook.formatNumber(context, Calls.number(a))))) }
            for ((i, k) in actions(c).withIndex()) { val yy = rowsTop + i * rowHeight; add(Zone(RectF(0f, yy, width.toFloat(), yy + rowHeight), lower(k.label), onTap = { k.run(); invalidate() })) }
            val mid = width / 2f
            add(Zone(RectF(margin, barTop, mid, barBottom), context.getString(R.string.ap_refuser_parle), onTap = { Calls.reject(c) }))
            add(Zone(RectF(mid, barTop, width - margin, barBottom), context.getString(R.string.ap_repondre_parle), onTap = { Calls.answer(c) }))
            return@buildList
        }
        if (c.state == Call.STATE_DISCONNECTED) return@buildList
        if (isDialpadOpen) {
            add(Zone(RectF(0f, closeDialpadY - dp(24f), width / 2f, closeDialpadY + dp(24f)), context.getString(R.string.ap_retour_cmd), onTap = { isDialpadOpen = false; invalidate() }))
            val t = "123456789*0#"
            for (i in 0 until 12) {
                val x = margin + (i % 3) * keyWidth; val yy = keysTop + (i / 3) * keyHeight
                val keyLabel = when (t[i]) { '*' -> context.getString(R.string.cl_etoile); '#' -> context.getString(R.string.cl_diese); else -> t[i].toString() }
                add(Zone(RectF(x, yy, x + keyWidth, yy + keyHeight), keyLabel, onTap = {
                    c.playDtmfTone(t[i]); tones += t[i]; postDelayed({ c.stopDtmfTone() }, 150); invalidate()
                }))
            }
        } else {
            for ((i, k) in actions(c).withIndex()) {
                val yy = rowsTop + i * rowHeight
                add(Zone(RectF(0f, yy, width.toFloat(), yy + rowHeight), lower(k.label) + if (k.isOn) context.getString(R.string.ap_active) else "", onTap = { k.run(); invalidate() }))
            }
            if (other != null) add(Zone(RectF(0f, otherCallY - dp(8f), width.toFloat(), otherCallY + dp(44f)),
                context.getString(if (other.state == Call.STATE_HOLDING) R.string.ap_attente_parle else R.string.ap_en_ligne_parle) + (Calls.name(context, other) ?: ContactBook.formatNumber(context, Calls.number(other))) + ". Basculer",
                onTap = { Calls.swap() }))
        }
        add(Zone(RectF(margin, barTop, width - margin, barBottom), if (c.state == Call.STATE_SELECT_PHONE_ACCOUNT) context.getString(R.string.ap_annuler_parle) else context.getString(R.string.ap_raccrocher_parle), onTap = { Calls.hangUp(c) }))
    }
    private val a11y = Accessible(this, ::accessibleZones)
    override fun getAccessibilityNodeProvider() = a11y
    override fun dispatchHoverEvent(e: android.view.MotionEvent) = a11y.hover(e) || super.dispatchHoverEvent(e)

    override fun onDraw(cv: Canvas) {
        a11y.checkForChanges()
        cv.drawColor(Palette.BACKGROUND)
        val c = Calls.mainCall
        // State (and timer) + small red line, like the home screen
        pState.color = if (c?.state == Call.STATE_RINGING) Palette.ACCENT else Palette.TEXT_SECONDARY
        val timer = c?.let { Calls.startTimes[it] }?.let {
            val s = (System.currentTimeMillis() - it) / 1000
            if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
        }
        cv.drawText(stateLabel(c) + (timer?.let { "  ·  $it" } ?: ""), margin, dp(110f), pState)
        cv.drawRect(margin, dp(124f), margin + dp(28f), dp(126f), pLine)
        if (c == null) return
        // Who
        val name = Calls.name(context, c)
        val num = ContactBook.formatNumber(context, Calls.number(c))
        val title = (name ?: num.ifEmpty { context.getString(R.string.numero_masque) }).uppercase(java.util.Locale.FRENCH)
        var y = dp(190f)
        for (l in wrapLines(title, width - 2 * margin)) { cv.drawText(l, margin - dp(2f), y, pName); y += dp(42f) }
        if (name != null && num.isNotEmpty() && name != context.getString(R.string.messagerie)) { cv.drawText(num, margin, y - dp(10f), pNumber); y += dp(22f) }
        callerWarning(c)?.let { w -> pState.color = Palette.ACCENT; cv.drawText(w, margin, y + dp(4f), pState); y += dp(26f) }
        if (tones.isNotEmpty()) cv.drawText(tones.takeLast(18), margin, y + dp(14f), pNumber)

        val other = Calls.otherCall
        if (isRinging) {
            // During another call: who we are on the line with
            other?.let { a ->
                pState.color = Palette.TEXT_SECONDARY
                cv.drawText(context.getString(R.string.ap_en_ligne_avec_parle).uppercase() + " " + (Calls.name(context, a) ?: ContactBook.formatNumber(context, Calls.number(a))).uppercase(java.util.Locale.FRENCH), margin, y + dp(14f), pState)
            }
            // "Hang up and answer", "decline with a message", or the list of messages
            drawRows(cv, c)
            // DECLINE on the left, ANSWER on the right: two half bars
            val mid = width / 2f; val gap = dp(5f)
            pFill.color = RED; pFill.alpha = if (pressed == 101) 170 else 255
            cv.drawRect(margin, barTop, mid - gap, barBottom, pFill); pFill.alpha = 255
            pFill.color = GREEN; pFill.alpha = if (pressed == 102) 170 else 255
            cv.drawRect(mid + gap, barTop, width - margin, barBottom, pFill); pFill.alpha = 255
            val textY = barTop + barHeight / 2f + dp(5f)
            cv.drawText(context.getString(R.string.ap_refuser), (margin + mid - gap) / 2f, textY, pBar)
            cv.drawText(context.getString(R.string.ap_repondre), (mid + gap + width - margin) / 2f, textY, pBar)
            return
        }
        if (c.state == Call.STATE_DISCONNECTED) return
        if (isDialpadOpen) {
            pRow.color = if (pressed == 300) Palette.TEXT else Palette.TEXT_SECONDARY
            pRow.textSize = sp(12f)
            cv.drawText(context.getString(R.string.ap_commandes), margin, closeDialpadY, pRow)
            pRow.textSize = sp(16f)
            val t = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#")
            for (i in 0 until 12) {
                val x = margin + (i % 3) * keyWidth; val yy = keysTop + (i / 3) * keyHeight
                if (i == pressed) cv.drawRect(x + dp(4f), yy + dp(4f), x + keyWidth - dp(4f), yy + keyHeight - dp(4f), pPressed)
                cv.drawText(t[i], x + keyWidth / 2f, yy + keyHeight / 2f + dp(10f), pKey)
            }
        } else {
            if (c.state == Call.STATE_SELECT_PHONE_ACCOUNT) { pState.color = Palette.TEXT_SECONDARY; cv.drawText(context.getString(R.string.ap_quelle_ligne), margin, y + dp(14f), pState) }
            drawRows(cv, c)
            // Second call: its row above the controls; a tap swaps between the two.
            if (other != null) {
                if (pressed == 400) cv.drawRect(0f, otherCallY - dp(8f), width.toFloat(), otherCallY + dp(44f), pPressed)
                pState.color = Palette.TEXT_SECONDARY
                cv.drawText(if (other.state == Call.STATE_HOLDING) context.getString(R.string.ap_en_attente) else context.getString(R.string.ap_en_ligne), margin, otherCallY + dp(10f), pState)
                pRow.color = Palette.TEXT
                val n = (Calls.name(context, other) ?: ContactBook.formatNumber(context, Calls.number(other)).ifEmpty { context.getString(R.string.numero_masque) }).uppercase(java.util.Locale.FRENCH)
                Marquee.draw(cv, this, n, pRow, margin, otherCallY + dp(34f), width * 0.55f)
                pSwap.color = if (pressed == 400) Palette.TEXT else Palette.ACCENT
                cv.drawText(context.getString(R.string.ap_basculer), width - margin, otherCallY + dp(34f), pSwap)
            }
        }
        // HANG UP (or CANCEL during line choice): full-width red bar
        pFill.color = RED; pFill.alpha = if (pressed == 100) 170 else 255
        cv.drawRect(margin, barTop, width - margin, barBottom, pFill); pFill.alpha = 255
        cv.drawText(if (c.state == Call.STATE_SELECT_PHONE_ACCOUNT) context.getString(R.string.ap_annuler) else context.getString(R.string.ap_raccrocher), width / 2f, barTop + barHeight / 2f + dp(5f), pBar)
    }

    private val pSwap = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = pRow.typeface; textSize = sp(13f); letterSpacing = 0.12f; textAlign = Paint.Align.RIGHT }

    private fun drawRows(cv: Canvas, c: Call) {
        for ((i, k) in actions(c).withIndex()) {
            val yy = rowsTop + i * rowHeight
            if (pressed == 200 + i) cv.drawRect(0f, yy, width.toFloat(), yy + rowHeight, pPressed)
            val base = yy + rowHeight / 2f + dp(6f)
            var x = margin
            if (k.isOn) { cv.drawRect(margin, base - dp(6f), margin + dp(16f), base - dp(4f), pSelected); x += dp(26f) }
            pRow.color = if (k.isOn) Palette.TEXT else Palette.TEXT_SECONDARY
            // A decline message that is too long shrinks to fit the row (never cut: it is what gets sent)
            val room = width - margin - x
            val size = pRow.textSize
            if (pRow.measureText(k.label) > room) pRow.textSize = size * room / pRow.measureText(k.label)
            cv.drawText(k.label, x, base, pRow)
            pRow.textSize = size
        }
    }

    private fun wrapLines(t: String, room: Float): List<String> {
        if (pName.measureText(t) <= room) return listOf(t)
        val words = t.split(" "); var a = ""; var k = 0
        while (k < words.size && pName.measureText((a + " " + words[k]).trim()) <= room) { a = (a + " " + words[k]).trim(); k++ }
        if (a.isEmpty()) return listOf(t.take(pName.breakText(t, true, room, null)))
        val b = words.drop(k).joinToString(" ")
        return listOf(a, if (pName.measureText(b) <= room) b else b.take(pName.breakText(b, true, room - pName.measureText("…"), null)) + "…")
    }

    // ---- Finger
    private var pressed = -1    // 100 hang up, 101 decline, 102 answer, 200+ row, 0..11 key
    private fun hitZone(x: Float, y: Float): Int {
        val c = Calls.mainCall ?: return -1
        val onBar = y >= barTop - dp(8f) && y < barBottom + dp(16f) && x >= margin - dp(8f) && x < width - margin + dp(8f)
        if (isRinging) {
            if (onBar) return if (x < width / 2f) 101 else 102
            if (y >= rowsTop && y < rowsTop + rowCount * rowHeight) return 200 + ((y - rowsTop) / rowHeight).toInt()
            return -1
        }
        if (c.state == Call.STATE_DISCONNECTED) return -1
        if (onBar) return 100
        if (isDialpadOpen) {
            if (y >= keysTop && y < keysTop + 4 * keyHeight && x >= margin && x < width - margin)
                return ((y - keysTop) / keyHeight).toInt().coerceIn(0, 3) * 3 + ((x - margin) / keyWidth).toInt().coerceIn(0, 2)
            if (abs(y - closeDialpadY) < dp(24f) && x < width / 2f) return 300
            return -1
        }
        if (Calls.otherCall != null && y >= otherCallY - dp(8f) && y < otherCallY + dp(44f)) return 400
        if (y >= rowsTop && y < rowsTop + rowCount * rowHeight) {
            val i = ((y - rowsTop) / rowHeight).toInt()
            if (i in actions(c).indices) return 200 + i
        }
        return -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val c = Calls.mainCall ?: return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = hitZone(e.x, e.y)
                if (pressed in 0..11) {
                    // Tone sent while the finger is down (voice menus "press 1")
                    val t = "123456789*0#"[pressed]
                    c.playDtmfTone(t); tones += t
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val z = hitZone(e.x, e.y)
                if (pressed in 0..11) c.stopDtmfTone()
                else if (z == pressed) when (z) {
                    100 -> Calls.hangUp(c)
                    101 -> Calls.reject(c)
                    102 -> Calls.answer(c)
                    300 -> { isDialpadOpen = false; performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK) }
                    400 -> { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); Calls.swap() }
                    in 200..299 -> { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); actions(c).getOrNull(z - 200)?.run?.invoke() }
                }
                pressed = -1; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { if (pressed in 0..11) c.stopDtmfTone(); pressed = -1; invalidate() }
        }
        return true
    }
}
