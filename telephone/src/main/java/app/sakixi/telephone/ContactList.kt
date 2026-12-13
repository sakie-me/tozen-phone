package app.sakixi.telephone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.graphics.RectF
import app.sakixi.Accessible
import app.sakixi.Palette
import app.sakixi.Zone
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/**
 * The contact list, driven by the launcher's single wheel, but with LETTERS on the drum.
 * One state only: the list position (scroll). The reading line sits at the top of the list.
 * The drum shows the letter of the contact being read; turning the drum moves one letter per
 * notch, scrolling the list moves one contact.
 *
 * Note: the physics is copied from the launcher (Accueil.kt). Share it once both are stable,
 * to avoid touching the validated launcher mid-work.
 */
@SuppressLint("ViewConstructor")
class ContactList(
    ctx: Context,
    private val mono: Typeface,
    private val onOpen: (Contact) -> Unit,
) : View(ctx) {

    private fun dp(v: Float) = v * resources.displayMetrics.density
    /** Text size that follows the Android setting, capped at +30 % (see FontScale). */
    private fun sp(v: Float) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    var contacts: List<Contact> = emptyList()
        set(v) {
            field = v
            groups = v.indices.groupBy { v[it].letter }.map { (l, ix) -> Group(l, ix.first(), ix.size) }
            stop()
            scroll = scroll.coerceIn(0f, scrollMax)
            lastSelection = selection
            invalidate()
        }
    /** Text shown instead of the list (no permission, no contact). Tapping runs the action. */
    var empty: String? = null
        set(v) { field = v; invalidate() }
    var onEmptyTap: () -> Unit = {}
    /** Pulling the list down while already at the top opens search (same gesture as the home screen). */
    var onOpenSearch: () -> Unit = {}
    /** Discreet link at the top right, above the list ("+ NEW"). */
    var link: String? = null
        set(v) { field = v; invalidate() }
    var onLink: () -> Unit = {}
    private var onLinkTouch = false
    private val linkPaint by lazy { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = mono; textSize = sp(11f); letterSpacing = 0.12f; color = Palette.TEXT_SECONDARY; textAlign = android.graphics.Paint.Align.RIGHT } }
    private var searchLaunched = false

    private class Group(val letter: String, val start: Int, val size: Int)
    private var groups = listOf<Group>()

    // --- Paints
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(12f); letterSpacing = 0.12f }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(14f) }
    private val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textSize = sp(18f); letterSpacing = 0.06f }
    private val pressPaint = Paint().apply { color = Palette.PRESSED }
    private val drumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = mono; textAlign = Paint.Align.CENTER }
    private val barPaint = Paint().apply { color = Palette.ACCENT_LINE; strokeWidth = dp(1.5f) }
    private val linePaint = Paint().apply { color = Palette.ACCENT_LINE }

    // --- Geometry
    private val margin = dp(28f)
    private var listTop = 0f
    private var listBottom = 0f
    private val rowHeight = dp(54f)
    private var drumZoneX = 0f
    private var drumCenterX = 0f
    private val notch = dp(46f)
    private val radius = notch * 2.3f

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        listTop = dp(170f)
        listBottom = h - dp(40f)
        drumZoneX = w - dp(120f)
        drumCenterX = w - dp(58f)
        scroll = scroll.coerceIn(0f, scrollMax)
    }

    // --- The single state
    private var scroll = 0f
    private val n get() = contacts.size
    private val scrollMax get() = rowHeight * maxOf(0, n - 1)
    private val listScrollMax get() = maxOf(0f, rowHeight * n - (listBottom - listTop))
    private val realScroll get() = when {
        scroll < 0f -> scroll
        scroll > scrollMax -> minOf(scrollMax, listScrollMax) + (scroll - scrollMax)
        else -> minOf(scroll, listScrollMax)
    }
    private val readingY get() = listTop + (scroll - realScroll) + rowHeight / 2f
    val selection get() = Math.round(scroll / rowHeight).coerceIn(0, maxOf(0, n - 1))
    private fun groupOf(i: Int) = groups.indexOfLast { it.start <= i }.coerceAtLeast(0)

    /**
     * Drum position (in letter notches) derived from the list: the letter stays centered for its
     * whole group, and rolls to the next while the group's last row passes the reading line.
     */
    private fun notches(): Float {
        if (groups.isEmpty()) return 0f
        val x = scroll / rowHeight
        val xc = x.coerceIn(0f, (n - 1).toFloat())
        val g = groupOf(floor(xc).toInt())
        val gr = groups[g]
        return g + maxOf(0f, xc - (gr.start + gr.size - 1)) + (x - xc)
    }
    private var drumHeld = false
    private var heldNotches = 0f        // drum position while it is turned by finger
    private var shownNotches = 0f
    private var smooth = false    // what is drawn follows the target gently (no jump on release)

    private var lastSelection = 0
    private var lastTick = 0L

    // --- Physics (copied from the launcher)
    private var velocity = 0f
    private var flinging = false
    private var lastStep = 0L
    private var target = Float.NaN
    private val FRICTION = 2.2f
    private val OMEGA = 22f
    private val SNAP_OMEGA = 14f
    private val SNAP_SPEED get() = dp(380f)

    private fun fling(v: Float) { velocity = v; target = Float.NaN; flinging = true; lastStep = System.nanoTime(); postInvalidateOnAnimation() }
    private fun stop() { flinging = false; velocity = 0f; target = Float.NaN }
    private fun goTo(i: Int) {
        velocity = 0f; target = (i * rowHeight).coerceIn(0f, scrollMax); flinging = true; lastStep = System.nanoTime()
        postInvalidateOnAnimation()
    }
    private fun spring(toward: Float, omega: Float, dt: Float) {
        val x = scroll - toward
        velocity += (-omega * omega * x - 2f * omega * velocity) * dt
        scroll += velocity * dt
        if (abs(scroll - toward) < 0.5f && abs(velocity) < 15f) { scroll = toward; stop() }
    }
    private fun advance() {
        val now = System.nanoTime()
        val dt = ((now - lastStep) / 1e9f).coerceIn(0f, 0.033f)
        lastStep = now
        val edge = when { scroll < 0f -> 0f; scroll > scrollMax -> scrollMax; else -> Float.NaN }
        if (!edge.isNaN()) { target = Float.NaN; spring(edge, OMEGA, dt); return }
        if (target.isNaN()) {
            if (abs(velocity) > SNAP_SPEED) { velocity *= exp(-FRICTION * dt); scroll += velocity * dt; return }
            target = (Math.round((scroll + velocity / FRICTION) / rowHeight) * rowHeight).coerceIn(0f, scrollMax)
        }
        spring(target, SNAP_OMEGA, dt)
    }
    private fun checkTick() {
        val s = selection
        if (s != lastSelection) {
            lastSelection = s
            val now = System.currentTimeMillis()
            if (now - lastTick > 28) { lastTick = now; performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK) }
        }
    }

    override fun computeScroll() {
        if (flinging) { advance(); checkTick(); postInvalidateOnAnimation() }
        val aim = if (drumHeld) heldNotches else notches()
        if (abs(aim - shownNotches) > 0.002f) {
            // Glued to the finger and the list; gentle only right after letting go of the drum.
            shownNotches += (aim - shownNotches) * if (smooth && !drumHeld) 0.3f else 1f
            postInvalidateOnAnimation()
        } else { shownNotches = aim; smooth = false }
    }

    // --- Finger (single pointer tracking, like the launcher)
    private val slop = maxOf(ViewConfiguration.get(context).scaledTouchSlop.toFloat(), dp(10f))
    private val minFlingSpeed = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private var tracker: VelocityTracker? = null
    private var pointerId = -1
    private var startX = 0f; private var startY = 0f; private var lastY = 0f
    private var moved = false
    private var onDrum = false
    private var scrollAtStart = 0f
    private var pressedRow = -1
    private var pressVisible = false
    private val showPress = Runnable { if (!moved && pressedRow >= 0) { pressVisible = true; invalidate() } }

    private fun rowAt(y: Float): Int {
        if (y < listTop || y > listBottom) return -1
        val i = floor((y - listTop + realScroll) / rowHeight).toInt()
        return if (i in 0 until n) i else -1
    }

    /** Drum turned by finger: one notch = one letter; the list runs through the group continuously. */
    private fun scrollFromNotches(c: Float): Float {
        if (groups.isEmpty()) return 0f
        val cc = c.coerceIn(0f, (groups.size - 1).toFloat())
        val g = floor(cc).toInt().coerceAtMost(groups.size - 1)
        val f = cc - g
        val gr = groups[g]
        return (gr.start + f * gr.size) * rowHeight
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) onLinkTouch = link != null && e.x > width / 2f && e.y > listTop - dp(52f) && e.y < listTop - dp(12f)
        if (onLinkTouch) {
            if (e.actionMasked == MotionEvent.ACTION_UP) { performHapticFeedback(android.view.HapticFeedbackConstants.SEGMENT_TICK); onLink() }
            return true
        }
        if (empty != null) { if (e.actionMasked == MotionEvent.ACTION_UP) onEmptyTap(); return true }
        if (e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) return true
        if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) {
            if (e.getPointerId(e.actionIndex) == pointerId) { pointerId = -1; finish(); fling(0f) }
            return true
        }
        if (e.actionMasked != MotionEvent.ACTION_DOWN && pointerId == -1) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stop()
                pointerId = e.getPointerId(0)
                tracker = VelocityTracker.obtain().also { it.addMovement(e) }
                startX = e.x; startY = e.y; lastY = e.y; moved = false
                scrollAtStart = scroll
                searchLaunched = false
                onDrum = e.x >= drumZoneX && e.y >= listTop - dp(40f) && e.y <= listBottom && groups.isNotEmpty()
                if (onDrum) { drumHeld = true; heldNotches = notches() }
                pressedRow = if (!onDrum) rowAt(e.y) else -1
                pressVisible = false
                removeCallbacks(showPress)
                if (pressedRow >= 0) postDelayed(showPress, ViewConfiguration.getTapTimeout().toLong())   // 100 ms: time to tell whether the finger slides
            }
            MotionEvent.ACTION_MOVE -> {
                val k = e.findPointerIndex(pointerId)
                if (k < 0) return true
                val ex = e.getX(k); val ey = e.getY(k)
                tracker?.addMovement(e)
                if (!moved && (abs(ex - startX) > slop || abs(ey - startY) > slop)) {
                    moved = true; pressedRow = -1; invalidate()
                }
                if (moved) {
                    if (onDrum) {
                        heldNotches = (heldNotches + (lastY - ey) / notch).coerceIn(-0.4f, groups.size - 0.6f)
                        scroll = scrollFromNotches(heldNotches)
                    } else {
                        val wanted = scrollAtStart + (startY - ey)
                        scroll = when {
                            wanted > scrollMax -> scrollMax + (wanted - scrollMax) * 0.3f
                            wanted < 0f -> wanted * 0.45f
                            else -> wanted
                        }
                        if (!searchLaunched && scrollAtStart <= 1f && scroll < -dp(45f) && ey - startY > abs(ex - startX) * 1.5f) {
                            searchLaunched = true
                            performHapticFeedback(HapticFeedbackConstants.SEGMENT_TICK)
                            stop(); scroll = 0f
                            onOpenSearch()
                        }
                    }
                    checkTick(); invalidate()
                }
                lastY = ey
            }
            MotionEvent.ACTION_UP -> {
                val t = tracker
                t?.computeCurrentVelocity(1000)
                val vy = t?.yVelocity ?: 0f
                if (onDrum) {
                    if (!moved) openIfPresent(selection)
                    else {
                        // Snap to a letter: the one the momentum would lead to.
                        val momentum = if (abs(vy) > minFlingSpeed * 2) -vy / notch * 0.18f else 0f
                        val g = Math.round(heldNotches + momentum).coerceIn(0, groups.size - 1)
                        smooth = true
                        goTo(groups[g].start)
                    }
                } else if (searchLaunched) {
                    scroll = 0f
                } else if (moved) {
                    fling(if (abs(vy) > minFlingSpeed * 2) -vy else 0f)
                } else if (pressedRow >= 0) {
                    pressVisible = true
                    openIfPresent(pressedRow)
                }
                finish()
            }
            MotionEvent.ACTION_CANCEL -> { finish(); fling(0f) }
        }
        return true
    }

    private fun finish() {
        removeCallbacks(showPress)
        drumHeld = false; pointerId = -1; pressedRow = -1
        tracker?.recycle(); tracker = null
        postInvalidateOnAnimation()
    }

    private fun openIfPresent(i: Int) {
        if (i in contacts.indices) onOpen(contacts[i])
        postDelayed({ pressVisible = false; invalidate() }, 250)
    }

    // --- Screen reader (TalkBack): description behind the scenes, nothing changes on screen.
    private fun accessibleZones(): List<Zone> = buildList {
        link?.let { add(Zone(RectF(width / 2f, listTop - dp(52f), width.toFloat(), listTop - dp(12f)), if (it.trimStart().startsWith("+")) context.getString(R.string.lc_nouveau_parle) else it, onTap = { onLink() })) }
        empty?.let { add(Zone(RectF(0f, listTop, width.toFloat(), listTop + rowHeight), it.lowercase(java.util.Locale.FRENCH), onTap = { onEmptyTap() })); return@buildList }
        for (i in 0 until n) {
            val top = listTop + i * rowHeight - realScroll
            if (top + rowHeight <= listTop || top >= listBottom) continue
            val ct = contacts[i]
            add(Zone(RectF(0f, maxOf(top, listTop), drumZoneX, minOf(top + rowHeight, listBottom)),
                ct.name + if (ct.letter == "★") context.getString(R.string.lc_favori) else "", onTap = { onOpen(ct) }))
        }
    }
    private val access = Accessible(this, ::accessibleZones) { direction ->
        val perPage = maxOf(1, ((listBottom - listTop) / rowHeight).toInt() - 1)
        val before = selection
        val targetIndex = (before + direction * perPage).coerceIn(0, maxOf(0, n - 1))
        if (targetIndex == before) false else { goTo(targetIndex); true }
    }
    override fun getAccessibilityNodeProvider() = access
    override fun dispatchHoverEvent(e: MotionEvent) = access.hover(e) || super.dispatchHoverEvent(e)

    // --- Drawing
    override fun onDraw(c: Canvas) {
        access.checkForChanges()
        c.drawColor(Palette.BACKGROUND)
        // (The header, the tabs, is drawn by the TabBar view laid on top.)
        link?.let { c.drawText(it, width - margin, listTop - dp(22f), linkPaint) }

        empty?.let {
            namePaint.color = Palette.TEXT_SECONDARY
            c.drawText(it, margin, listTop + rowHeight / 2f + dp(6f), namePaint)
            return
        }

        val sel = selection
        val selGroup = groupOf(sel)
        val pressed = if (pressVisible) pressedRow else -1
        val fm = namePaint.fontMetrics
        c.save()
        c.clipRect(0f, listTop, drumZoneX, listBottom)
        for (i in 0 until n) {
            val top = listTop + i * rowHeight - realScroll
            if (top + rowHeight < listTop || top > listBottom) continue
            if (i == pressed) c.drawRect(0f, top, drumZoneX, top + rowHeight, pressPaint)
            val base = top + rowHeight / 2f - (fm.ascent + fm.descent) / 2f
            val ct = contacts[i]
            val g = groupOf(i)
            // Letter: red on the lit row (always visible), charcoal at the head of the other groups.
            if (i == sel) {
                letterPaint.color = Palette.ACCENT
                c.drawText(ct.letter, margin, base, letterPaint)
            } else if (groups[g].start == i && g != selGroup) {
                letterPaint.color = Palette.TEXT_MUTED
                c.drawText(ct.letter, margin, base, letterPaint)
            }
            namePaint.color = if (i == sel || i == pressed) Palette.TEXT else Palette.TEXT_SECONDARY
            // Name too long: shortened before the drum.
            val name = PhonePrefs.displayName(context, ct.name)
            val room = drumZoneX - margin - dp(40f) - dp(8f)
            // Only the lit row scrolls (a whole moving column would be a distraction); the others are cut.
            if (i == sel) Marquee.draw(c, this, name, namePaint, margin + dp(40f), base, room)
            else c.drawText(Marquee.ellipsize(name, namePaint, room), margin + dp(40f), base, namePaint)
        }
        c.restore()

        // Letter drum
        val cy = readingY
        for ((gi, gr) in groups.withIndex()) {
            val gap = (gi - shownNotches) * notch
            val angle = gap / radius
            if (abs(angle) > 1.45f) continue
            val y = cy + radius * sin(angle)
            val k = cos(angle)
            val centered = abs(gap) < notch / 2f
            drumPaint.textSize = dp(22f) * (0.55f + 0.45f * k)
            drumPaint.color = if (centered) Palette.ACCENT else Palette.TEXT_SECONDARY
            drumPaint.alpha = if (centered) 255 else (255 * k * k * 0.8f).toInt()
            val tfm = drumPaint.fontMetrics
            c.save()
            c.scale(1f, k.coerceAtLeast(0.2f), drumCenterX, y)
            c.drawText(gr.letter, drumCenterX, y - (tfm.ascent + tfm.descent) / 2f, drumPaint)
            c.restore()
        }
        if (groups.isNotEmpty()) {
            val l = dp(13f); val eb = notch * 0.48f
            c.drawLine(drumCenterX - l, cy - eb, drumCenterX + l, cy - eb, barPaint)
            c.drawLine(drumCenterX - l, cy + eb, drumCenterX + l, cy + eb, barPaint)
        }
    }
}
