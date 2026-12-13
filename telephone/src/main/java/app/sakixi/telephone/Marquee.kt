package app.sakixi.telephone

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View

/**
 * Text too long for its space: instead of being cut with "...", it scrolls slowly to the left.
 * Cycle: still at the start, slides to the end, pauses, then slides back (never a jump or flash).
 * Animations disabled in Android settings: text cut with "...".
 */
object Marquee {
    private const val START_PAUSE = 1800L
    private const val END_PAUSE = 1400L
    private const val SPEED_DP_S = 26f
    /** When each text started its cycle (the same text stays in phase from one frame to the next). */
    private val startTimes = HashMap<String, Long>()
    private val eraser = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT) }

    /** Draws t from x, on the baseline, within width space (left-aligned). */
    fun draw(c: Canvas, v: View, t: String, p: Paint, x: Float, base: Float, space: Float) {
        val w = p.measureText(t)
        if (w <= space) { c.drawText(t, x, base, p); return }
        if (!ValueAnimator.areAnimatorsEnabled()) { c.drawText(ellipsize(t, p, space), x, base, p); return }
        val now = SystemClock.uptimeMillis()
        if (startTimes.size > 64) startTimes.clear()
        val start = startTimes.getOrPut(t) { now }
        val travel = w - space
        val travelMs = (travel / (SPEED_DP_S * v.resources.displayMetrics.density) * 1000f).toLong().coerceAtLeast(400L)
        val cycle = START_PAUSE + travelMs + END_PAUSE + travelMs
        val k = (now - start) % cycle
        fun smooth(f: Float) = f * f * (3 - 2 * f)   // ease in and out
        var offset = 0f
        var next = 16L   // while sliding: next frame
        when {
            k < START_PAUSE -> next = START_PAUSE - k                                                  // still at the start
            k < START_PAUSE + travelMs -> offset = travel * smooth((k - START_PAUSE) / travelMs.toFloat())   // forward
            k < START_PAUSE + travelMs + END_PAUSE -> { offset = travel; next = START_PAUSE + travelMs + END_PAUSE - k }  // still at the end
            else -> offset = travel * (1f - smooth((k - START_PAUSE - travelMs - END_PAUSE) / travelMs.toFloat()))   // back, no jump
        }
        val top = base - p.textSize * 1.3f; val bottom = base + p.textSize * 0.5f
        // Separate layer: the text fades at the edges instead of being cut sharply.
        val n = c.saveLayer(x, top, x + space, bottom, null)
        c.drawText(t, x - offset, base, p)
        val edge = 14f * v.resources.displayMetrics.density
        if (offset < travel) eraser.shader = android.graphics.LinearGradient(x + space - edge, 0f, x + space, 0f, 0, 0xFF000000.toInt(), android.graphics.Shader.TileMode.CLAMP)
            .also { c.drawRect(x + space - edge, top, x + space, bottom, eraser) }
        if (offset > 0f) eraser.shader = android.graphics.LinearGradient(x, 0f, x + edge, 0f, 0xFF000000.toInt(), 0, android.graphics.Shader.TileMode.CLAMP)
            .also { c.drawRect(x, top, x + edge, bottom, eraser) }
        c.restoreToCount(n)
        v.postInvalidateDelayed(next.coerceAtLeast(16L))
    }

    /** The version cut with "..." (animations disabled). */
    fun ellipsize(t: String, p: Paint, space: Float): String {
        if (p.measureText(t) <= space) return t
        return t.take(p.breakText(t, true, space - p.measureText("…"), null)).trimEnd() + "…"
    }
}
