package app.sakixi.telephone

import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import app.sakixi.EASE_OUT
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Palette
import app.sakixi.Zone

/**
 * Header of the phone app: the tabs (CONTACTS, KEYPAD...). The active one is white, with the small red
 * home-screen underline below it, which slides from tab to tab. Content switches instantly
 * (frequent gesture: no animation that makes the user wait).
 * Transparent view laid over the content: it only captures touches on the tab row.
 */
@SuppressLint("ViewConstructor")
class TabBar(ctx: Context, mono: Typeface, private val names: List<String>, private val onSelect: (Int) -> Unit) : View(ctx) {
    /** During a call: one extra red tab on the right ("CALL 01:23") that returns to the call screen.
     *  Added after a real trap: once left via the back gesture, the app could no longer find the call. */
    var callLabel: String? = null
        set(v) { if (v != field) { field = v; fit(); invalidate() } }
    var onOpenCall: () -> Unit = {}
    /** "OPTIONS >" on the right of the row (yielded to the CALL tab during a call). Lighter grey than the tabs
     *  and an arrow: it opens a panel, it is not a tab. */
    private val optionsText = context.getString(R.string.ong_options)
    var onOpenOptions: () -> Unit = {}
    private val optionsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(12f); letterSpacing = 0.12f; color = Palette.TEXT_SECONDARY; textAlign = Paint.Align.RIGHT }
    private val callPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(12f); letterSpacing = 0.12f; color = Palette.ACCENT; textAlign = Paint.Align.RIGHT }
    private fun dp(v: Float) = v * resources.displayMetrics.density
    private val margin = dp(28f)
    private val textY get() = dp(110f)
    private var gap = dp(26f)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = dp(12f); letterSpacing = 0.12f }
    private val linePaint = Paint().apply { color = Palette.ACCENT_LINE }

    /*
     * Narrow screens: the row did not fit and "RECENTSOPTIONS >" touched.
     * When space runs out, the gap between tabs shrinks first (26 -> 16 dp), then all the text shrinks
     * together, just enough to keep 24 dp before OPTIONS / CALL. Pixel 8: nothing changes.
     */
    private fun fit() {
        if (width == 0) return
        for (q in listOf(p, optionsPaint, callPaint)) q.textSize = dp(12f)
        gap = dp(26f)
        val right = maxOf(optionsPaint.measureText(optionsText), callLabel?.let { callPaint.measureText(it) } ?: 0f)
        val room = width - 2 * margin - dp(24f)
        fun textWidth() = names.sumOf { p.measureText(it).toDouble() }.toFloat() + right
        val gaps = (names.size - 1).coerceAtLeast(1)
        if (textWidth() + gap * gaps > room) gap = maxOf(dp(16f), (room - textWidth()) / gaps)
        val t = textWidth()
        if (t + gap * gaps > room) {
            val k = (room - gap * gaps) / t
            for (q in listOf(p, optionsPaint, callPaint)) q.textSize = dp(12f) * k
        }
        anim?.cancel(); lineX = xOf(active)
    }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { fit() }

    var active = 0
        private set
    private var lineX = Float.NaN
    private var anim: ValueAnimator? = null

    private fun xOf(i: Int): Float { var x = margin; for (k in 0 until i) x += p.measureText(names[k]) + gap; return x }

    fun select(i: Int, animate: Boolean = true) {
        if (i == active && !lineX.isNaN()) return
        active = i
        val target = xOf(i)
        anim?.cancel()
        if (!animate || lineX.isNaN()) { lineX = target; invalidate(); return }
        anim = ValueAnimator.ofFloat(lineX, target).apply {
            duration = 180; interpolator = EASE_OUT
            addUpdateListener { lineX = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    // --- Screen reader (TalkBack): described off-screen, nothing changes visually.
    private fun accessibleZones(): List<Zone> = buildList {
        val top = textY - dp(40f); val bottom = textY + dp(26f)
        for ((i, n) in names.withIndex()) {
            val x = xOf(i); val l = p.measureText(n)
            add(Zone(RectF(x - gap / 2, top, x + l + gap / 2, bottom),
                context.getString(R.string.ong_parle, n.lowercase(), i + 1, names.size) + if (i == active) context.getString(R.string.ong_selection) else "",
                onTap = { if (i != active) { select(i); onSelect(i) } }))
        }
        callLabel?.let { a -> add(Zone(RectF(width - margin - callPaint.measureText(a) - gap / 2, top, width.toFloat(), bottom), context.getString(R.string.ong_retour_appel, a.substringAfter(' ')), onTap = { onOpenCall() })) }
            ?: add(Zone(RectF(width - margin - optionsPaint.measureText(optionsText) - gap / 2, top, width.toFloat(), bottom), context.getString(R.string.ong_options_parle), onTap = { onOpenOptions() }))
    }
    private val access = Accessible(this, ::accessibleZones)
    override fun getAccessibilityNodeProvider() = access
    override fun dispatchHoverEvent(e: MotionEvent) = access.hover(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        access.checkForChanges()
        if (lineX.isNaN()) lineX = xOf(active)
        var x = margin
        for ((i, n) in names.withIndex()) {
            p.color = if (i == active) Palette.TEXT else Palette.TEXT_MUTED
            c.drawText(n, x, textY, p)
            x += p.measureText(n) + gap
        }
        c.drawRect(lineX, textY + dp(14f), lineX + dp(28f), textY + dp(16f), linePaint)
        callLabel?.let { c.drawText(it, width - margin, textY, callPaint) } ?: c.drawText(optionsText, width - margin, textY, optionsPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.y < textY - dp(40f) || e.y > textY + dp(26f)) return false     // outside the row: the content below receives it
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            callLabel?.let { a ->
                if (e.x >= width - margin - callPaint.measureText(a) - gap / 2) {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); onOpenCall(); return true
                }
            } ?: run {
                if (e.x >= width - margin - optionsPaint.measureText(optionsText) - gap / 2) {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); onOpenOptions(); return true
                }
            }
            var x = margin
            for ((i, n) in names.withIndex()) {
                val l = p.measureText(n)
                if (e.x >= x - gap / 2 && e.x <= x + l + gap / 2) {
                    if (i != active) { performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK); select(i); onSelect(i) }
                    break
                }
                x += l + gap
            }
        }
        return true
    }
}
