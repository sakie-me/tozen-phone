package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Palette
import app.sakixi.Zone
import kotlin.math.abs

/** Muted call green and red, shared with the call screen. */
const val CALL_GREEN = app.sakixi.Palette.CALL_GREEN
const val CALL_RED = app.sakixi.Palette.CALL_RED

/**
 * Dialpad: big number, keys 1-9 * 0 #, green call button and backspace.
 * Long press on 0 = "+", long press on backspace = clear all.
 */
@SuppressLint("ViewConstructor")
class Dialpad(
    ctx: Context,
    mono: Typeface,
    monoLight: Typeface,
    private val onCall: (String) -> Unit,
    private val onVoicemail: () -> Unit,
) : View(ctx) {
    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Text size that follows Android's font setting, capped at +30 % (see FontScale). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    var number = ""
        set(v) { field = v; updateSuggestions(); invalidate() }

    // ---- Suggestions: contacts with a number containing what is typed (from 2 digits).
    // They fill the empty space above the number. A tap FILLS the number, it never calls.
    private data class Entry(val name: String, val number: String, val digits: List<String>)
    private var directory: List<Entry>? = null
    private var suggestions = listOf<Entry>()

    private val country by lazy { CountryCodes.country(context) }
    private fun variants(n: String) = CountryCodes.variants(n, country)

    private fun loadDirectory() {
        if (directory != null || context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        directory = emptyList()
        Thread {
            val l = mutableListOf<Entry>()
            runCatching {
                context.contentResolver.query(
                    android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER),
                    null, null, null,
                )?.use { c -> while (c.moveToNext()) {
                    val name = c.getString(0) ?: continue; val n = c.getString(1) ?: continue
                    l += Entry(name, n, variants(n))
                } }
            }
            val seen = HashSet<String>()
            val unique = l.filter { seen.add(it.name + "|" + it.digits.last().takeLast(9)) }
            post { directory = unique; updateSuggestions(); invalidate() }
        }.start()
    }

    private fun updateSuggestions() {
        if (number.count { it.isDigit() } < 2) { suggestions = emptyList(); return }
        loadDirectory()
        val a = directory ?: return
        // What is typed, in all its forms ("0485" = "485" = "32485"), compared with all the contact's forms.
        val typed = variants(number)
        fun startsWith(f: Entry) = f.digits.any { c -> typed.any { c.startsWith(it) } }
        // From 4 digits, also those containing it elsewhere (people often remember the end of a number).
        val middle = typed.filter { it.length >= 4 }
        suggestions = (a.filter(::startsWith) +
            a.filter { f -> !startsWith(f) && f.digits.any { c -> middle.any { c.contains(it) } } }).take(3)
    }

    private val pSugName = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(20f); color = Palette.TEXT }
    private val pSugNumber = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sp(13f); letterSpacing = 0.04f; color = Palette.TEXT_SECONDARY }
    private val suggestionHeight = dp(60f)
    private val suggestionsBottom get() = numberY - dp(44f)          // last suggestion sits right above the number
    private fun suggestionTop(i: Int) = suggestionsBottom - (suggestions.size - i) * suggestionHeight

    private val margin = dp(28f)
    private val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#")
    private val letters = listOf(context.getString(R.string.cl_messagerie), "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", "")
    init { initSuggestionPaints(mono, monoLight) }
    private fun initSuggestionPaints(mono: Typeface, monoLight: Typeface) { pSugName.typeface = monoLight; pSugNumber.typeface = mono }
    private val pNumber = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLight; textSize = dp(34f); letterSpacing = 0.04f; color = Palette.TEXT }
    private val pHint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(18f); letterSpacing = 0.06f; color = Palette.TEXT_MUTED }
    private val pKey = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLight; textSize = dp(30f); textAlign = Paint.Align.CENTER; color = Palette.TEXT }
    private val pLetters = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(10f); letterSpacing = 0.14f; textAlign = Paint.Align.CENTER; color = Palette.TEXT_MUTED }
    private val pBackspace = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1.5f); color = Palette.TEXT_SECONDARY; strokeJoin = Paint.Join.MITER }
    private val pPressed = Paint().apply { color = Palette.PRESSED }

    // Geometry: everything is anchored to the BOTTOM of the screen, within thumb reach.
    // Bottom to top: call row (empty, CALL, backspace), 4 key rows, then the number.
    // Small screens: the number used to creep under the tabs. The keys flatten just
    // enough to keep the number below the 170 dp line (where contacts and recents begin).
    private val keyHeight get() = minOf(dp(78f), (callY - callRadius - dp(14f) - dp(36f) - dp(170f)) / 4f)
    private val keyWidth get() = (width - 2 * margin) / 3f
    private val callRadius = dp(42f)
    private val callY get() = height - dp(40f) - dp(52f)            // call button center (above the gesture bar)
    private val gridTop get() = callY - callRadius - dp(14f) - 4 * keyHeight
    private val numberY get() = gridTop - dp(36f)
    private val callX get() = width / 2f
    private val backspaceX get() = margin + 2.5f * keyWidth             // under the #
    // Muted call green, square: the green/red code is universal,
    // but a bright Spotify-like green clashed with the palette. Same square shape as the tiles.
    private val pGreen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CALL_GREEN }
    private val pWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.ON_FILL }   // drawn on the green

    private var pressed = -1          // 0..11 keys, 12 = CALL, 13 = backspace, 20+ = suggestion
    private var longPressDone = false
    private val longPressAction = Runnable {
        when (pressed) {
            // Holding 1 = voicemail (the "1" typed on touch-down is removed)
            0 -> { number = number.dropLast(1); longPressDone = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onVoicemail() }
            10 -> { number = number.dropLast(1) + "+"; longPressDone = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
            13 -> { number = ""; longPressDone = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
        }
    }

    private fun hitZone(x: Float, y: Float): Int {
        for (i in suggestions.indices) if (y >= suggestionTop(i) && y < suggestionTop(i) + suggestionHeight && x >= margin - dp(8f) && x < width - margin) return 20 + i
        if (y >= gridTop && y < gridTop + 4 * keyHeight && x >= margin && x < width - margin) {
            val col = ((x - margin) / keyWidth).toInt().coerceIn(0, 2)
            val row = ((y - gridTop) / keyHeight).toInt().coerceIn(0, 3)
            return row * 3 + col
        }
        if (abs(y - callY) < callRadius + dp(10f)) {
            if (abs(x - callX) < callRadius + dp(14f)) return 12
            if (number.isNotEmpty() && abs(x - backspaceX) < keyWidth / 2f) return 13
        }
        return -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = hitZone(e.x, e.y); longPressDone = false
                if (pressed in 0..11) {
                    // The digit is entered on touch-down (responsiveness), like every dialpad.
                    number += keys[pressed]     // (held 0 becomes "+")
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                if (pressed == 0 || pressed == 10 || pressed == 13) postDelayed(longPressAction, ViewConfiguration.getLongPressTimeout().toLong())
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressAction)
                when {
                    pressed == 12 && hitZone(e.x, e.y) == 12 && number.isNotEmpty() -> onCall(number)
                    pressed >= 20 && hitZone(e.x, e.y) == pressed -> {
                        suggestions.getOrNull(pressed - 20)?.let { number = it.number.filter { ch -> ch.isDigit() || ch == '+' } }
                        performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    }
                    pressed == 13 && !longPressDone && hitZone(e.x, e.y) == 13 -> { number = number.dropLast(1); performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                }
                pressed = -1; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPressAction); pressed = -1; invalidate() }
        }
        return true
    }

    // --- Screen reader (TalkBack): described behind the scenes, nothing changes on screen.
    private fun spokenDigits(n: String) = n.map { if (it == '+') context.getString(R.string.cl_plus) else it.toString() }.joinToString(" ")
    private fun accessibleZones(): List<Zone> = buildList {
        add(Zone(RectF(margin, numberY - dp(40f), width - margin, numberY + dp(12f)), if (number.isEmpty()) context.getString(R.string.cl_vide) else context.getString(R.string.cl_numero_parle, spokenDigits(number))))
        for ((i, f) in suggestions.withIndex()) {
            add(Zone(RectF(margin - dp(8f), suggestionTop(i), width - margin, suggestionTop(i) + suggestionHeight), context.getString(R.string.cl_suggestion, f.name, spokenDigits(f.number.filter { it.isDigit() || it == '+' })),
                onTap = { number = f.number.filter { ch -> ch.isDigit() || ch == '+' }; a11y.announce(context.getString(R.string.cl_numero_de, f.name)) }))
        }
        for (i in 0 until 12) {
            val x = margin + (i % 3) * keyWidth; val y = gridTop + (i / 3) * keyHeight
            val label = when (keys[i]) { "*" -> context.getString(R.string.cl_etoile); "#" -> context.getString(R.string.cl_diese); else -> keys[i] }
            add(Zone(RectF(x, y, x + keyWidth, y + keyHeight), label,
                onTap = { number += keys[i] },
                onLongPress = when (i) { 0 -> ({ onVoicemail() }); 10 -> ({ number += "+" }); else -> null },
                longPressLabel = when (i) { 0 -> context.getString(R.string.cl_messagerie_parle); 10 -> context.getString(R.string.cl_plus_parle); else -> null }))
        }
        add(Zone(RectF(callX - callRadius, callY - callRadius, callX + callRadius, callY + callRadius), context.getString(R.string.cl_appeler_parle),
            onTap = if (number.isNotEmpty()) ({ onCall(number) }) else null))
        if (number.isNotEmpty()) add(Zone(RectF(backspaceX - keyWidth / 2f, callY - callRadius, backspaceX + keyWidth / 2f, callY + callRadius), context.getString(R.string.cl_effacer_parle),
            onTap = { number = number.dropLast(1) }, onLongPress = { number = "" }, longPressLabel = context.getString(R.string.cl_tout_effacer_parle)))
    }
    private val a11y = Accessible(this, ::accessibleZones)
    override fun getAccessibilityNodeProvider() = a11y
    override fun dispatchHoverEvent(e: MotionEvent) = a11y.hover(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        a11y.checkForChanges()
        c.drawColor(Palette.BACKGROUND)
        // Number (trimmed from the left if too long: the end of what was typed is always visible)
        if (number.isEmpty()) c.drawText(context.getString(R.string.cl_numero), margin, numberY, pHint)
        else {
            val room = width - 2 * margin
            var t = number
            while (pNumber.measureText(t) > room && t.length > 1) t = t.drop(1)
            if (t.length < number.length) t = "…" + t.drop(1)
            c.drawText(t, margin, numberY, pNumber)
        }
        // Suggestions: big name, grey number
        for ((i, f) in suggestions.withIndex()) {
            val y = suggestionTop(i)
            if (pressed == 20 + i) c.drawRect(margin - dp(8f), y + dp(4f), width - margin + dp(8f), y + suggestionHeight - dp(4f), pPressed)
            Marquee.draw(c, this, f.name, pSugName, margin, y + dp(27f), width - 2 * margin)
            val readable = ContactBook.formatNumber(context, f.number)
            c.drawText(readable, margin, y + dp(47f), pSugNumber)
        }
        // Keys
        for (i in 0 until 12) {
            val col = i % 3; val row = i / 3
            val x = margin + col * keyWidth; val y = gridTop + row * keyHeight
            if (i == pressed) c.drawRect(x + dp(4f), y + dp(4f), x + keyWidth - dp(4f), y + keyHeight - dp(4f), pPressed)
            val cx = x + keyWidth / 2f
            c.drawText(keys[i], cx, y + keyHeight / 2f + dp(6f), pKey)
            if (letters[i].isNotEmpty()) c.drawText(letters[i], cx, y + keyHeight / 2f + dp(24f), pLetters)
        }
        // Call button: muted green square, white handset. Dimmed while there is no number.
        val enabled = number.isNotEmpty()
        val k = if (pressed == 12 && enabled) 0.94f else 1f            // sinks under the finger
        pGreen.alpha = if (enabled) 255 else 90
        val r = callRadius * k
        c.drawRect(callX - r, callY - r, callX + r, callY + r, pGreen)
        pWhite.alpha = if (enabled) 255 else 140
        drawHandset(c, callX, callY, dp(30f) * k)
        // Backspace, under the #: thin-stroke tag arrow
        if (enabled) {
            val cx = backspaceX; val cy = callY
            pBackspace.color = if (pressed == 13) Palette.TEXT else Palette.TEXT_SECONDARY
            val path = android.graphics.Path().apply {
                moveTo(cx - dp(14f), cy); lineTo(cx - dp(7f), cy - dp(9f)); lineTo(cx + dp(12f), cy - dp(9f))
                lineTo(cx + dp(12f), cy + dp(9f)); lineTo(cx - dp(7f), cy + dp(9f)); close()
                moveTo(cx - dp(1f), cy - dp(4f)); lineTo(cx + dp(7f), cy + dp(4f))
                moveTo(cx + dp(7f), cy - dp(4f)); lineTo(cx - dp(1f), cy + dp(4f))
            }
            c.drawPath(path, pBackspace)
        }
    }

    /** The classic phone handset (shape of the Material "call" icon, Apache 2.0), size t, centered. */
    private fun drawHandset(c: Canvas, cx: Float, cy: Float, t: Float) {
        val k = t / 24f
        val ox = cx - 12f * k; val oy = cy - 12f * k
        fun X(v: Float) = ox + v * k
        fun Y(v: Float) = oy + v * k
        val p = android.graphics.Path().apply {
            moveTo(X(6.62f), Y(10.79f))
            cubicTo(X(8.06f), Y(13.62f), X(10.38f), Y(15.93f), X(13.21f), Y(17.38f))
            lineTo(X(15.41f), Y(15.18f))
            cubicTo(X(15.68f), Y(14.91f), X(16.08f), Y(14.82f), X(16.43f), Y(14.94f))
            cubicTo(X(17.55f), Y(15.31f), X(18.76f), Y(15.51f), X(20f), Y(15.51f))
            cubicTo(X(20.55f), Y(15.51f), X(21f), Y(15.96f), X(21f), Y(16.51f))
            lineTo(X(21f), Y(20f))
            cubicTo(X(21f), Y(20.55f), X(20.55f), Y(21f), X(20f), Y(21f))
            cubicTo(X(10.61f), Y(21f), X(3f), Y(13.39f), X(3f), Y(4f))
            cubicTo(X(3f), Y(3.45f), X(3.45f), Y(3f), X(4f), Y(3f))
            lineTo(X(7.5f), Y(3f))
            cubicTo(X(8.05f), Y(3f), X(8.5f), Y(3.45f), X(8.5f), Y(4f))
            cubicTo(X(8.5f), Y(5.25f), X(8.7f), Y(6.45f), X(9.07f), Y(7.57f))
            cubicTo(X(9.18f), Y(7.92f), X(9.1f), Y(8.31f), X(8.82f), Y(8.59f))
            close()
        }
        c.drawPath(p, pWhite)
    }
}
