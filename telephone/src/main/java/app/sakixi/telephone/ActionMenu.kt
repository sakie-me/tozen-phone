package app.sakixi.telephone

import android.annotation.SuppressLint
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
 * Long-press action menu: a dark scrim, and at the bottom (under the thumb) a title and a list of words
 * in the call screen's grammar. Tapping outside the list or the back gesture closes it.
 */
@SuppressLint("ViewConstructor")
class ActionMenu(ctx: Context, mono: Typeface, monoLight: Typeface) : View(ctx) {
    class Action(val label: String, val isDanger: Boolean = false, val run: () -> Unit)

    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Text size that follows Android's font setting, capped at +30% (see FontScale). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
    private val margin = dp(28f)
    private val rowHeight = dp(56f)
    private var title = ""; private var subtitle = ""
    private var actions = listOf<Action>()
    private var pressed = -1

    private val scrimPaint = Paint().apply { color = (Palette.BACKGROUND and 0x00FFFFFF) or 0xE6000000.toInt() }
    private val panelPaint = Paint().apply { color = Palette.BACKGROUND }
    private val linePaint = Paint().apply { color = Palette.ACCENT_LINE }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = monoLight; textSize = dp(24f); color = Palette.TEXT }
    private val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.06f; color = Palette.TEXT_SECONDARY }
    private val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(15f); letterSpacing = 0.1f }
    private val pressedPaint = Paint().apply { color = Palette.PRESSED }

    private val listBottom get() = height - dp(48f)
    private val listTop get() = listBottom - actions.size * rowHeight
    private val panelTop get() = listTop - dp(96f)

    val isOpen get() = visibility == VISIBLE

    fun open(title: String, subtitle: String, actions: List<Action>) {
        this.title = title; this.subtitle = subtitle; this.actions = actions; pressed = -1
        visibility = VISIBLE
        alpha = 0f; translationY = dp(24f)
        animate().alpha(1f).translationY(0f).setDuration(180).setInterpolator(EASE_OUT).start()
        access.announce(context.getString(R.string.menu_parle, title))
    }

    fun close() {
        animate().cancel()
        animate().alpha(0f).translationY(dp(16f)).setDuration(130).setInterpolator(EASE_OUT).withEndAction { visibility = GONE }.start()
    }

    // --- Screen reader (TalkBack): described off-screen, nothing changes visually.
    private fun accessibleZones(): List<Zone> = buildList {
        add(Zone(RectF(0f, 0f, width.toFloat(), panelTop), context.getString(R.string.menu_fermer), onTap = { close() }))
        add(Zone(RectF(0f, panelTop, width.toFloat(), listTop), title + if (subtitle.isNotEmpty()) ", $subtitle" else "", isHeading = true))
        for ((i, a) in actions.withIndex()) {
            val y = listTop + i * rowHeight
            add(Zone(RectF(0f, y, width.toFloat(), y + rowHeight), a.label.lowercase(java.util.Locale.FRENCH), onTap = { close(); a.run() }))
        }
    }
    private val access = Accessible(this, ::accessibleZones)
    override fun getAccessibilityNodeProvider() = access
    override fun dispatchHoverEvent(e: MotionEvent) = access.hover(e) || super.dispatchHoverEvent(e)

    override fun onDraw(c: Canvas) {
        access.checkForChanges()
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        c.drawRect(0f, panelTop, width.toFloat(), height.toFloat(), panelPaint)
        c.drawRect(0f, panelTop, width.toFloat(), panelTop + dp(1f), linePaint)
        Marquee.draw(c, this, title, titlePaint, margin, panelTop + dp(44f), width - 2 * margin)
        if (subtitle.isNotEmpty()) c.drawText(subtitle, margin, panelTop + dp(68f), subtitlePaint)
        for ((i, a) in actions.withIndex()) {
            val y = listTop + i * rowHeight
            if (i == pressed) c.drawRect(0f, y, width.toFloat(), y + rowHeight, pressedPaint)
            rowPaint.color = if (a.isDanger) Palette.ACCENT else Palette.TEXT
            c.drawText(a.label, margin, y + rowHeight / 2f + dp(5f), rowPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = if (e.y >= listTop && e.y < listBottom) ((e.y - listTop) / rowHeight).toInt() else -1
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressed = i; invalidate() }
            MotionEvent.ACTION_MOVE -> if (i != pressed) { pressed = -1; invalidate() }
            MotionEvent.ACTION_UP -> {
                if (e.y < panelTop) close()
                else if (i >= 0 && i == pressed) {
                    performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                    val a = actions[i]; close(); a.run()
                }
                pressed = -1; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { pressed = -1; invalidate() }
        }
        return true
    }
}
