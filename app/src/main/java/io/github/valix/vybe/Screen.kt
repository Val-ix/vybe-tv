package io.github.valix.vybe

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View

/** A whole screen is a single view that draws itself: no layout passes, nothing to inflate. */
abstract class CanvasScreen(val act: MainActivity) : View(act as Context) {
    open val root: View get() = this
    private var last = 0L
    private var menu: Menu? = null
    private var toast = ""; private var toastUntil = 0L

    open fun onShow() { last = 0 }
    open fun onHide() {}
    open fun destroy() {}
    /** The title in focus, if holding OK should mark it seen. */
    open fun held(): Item? = null
    /** True if Back was dealt with here. */
    open fun back() = false
    abstract fun paint(c: Canvas, dt: Float, now: Long): Boolean
    /** Touch: the finger moved by dx,dy (drawing units) after starting at x,y. True if the page scrolled itself;
     *  false falls back to stepping the highlight like the arrow keys. */
    open fun drag(dx: Float, dy: Float, x: Float, y: Float): Boolean = false
    /** Touch: the finger let go moving at vx,vy (drawing units a second). */
    open fun fling(vx: Float, vy: Float, x: Float, y: Float) {}
    /** Touch: two fingers pinching by [scale] around fx,fy (drawing units). True if the page zoomed. */
    open fun pinch(scale: Float, fx: Float, fy: Float): Boolean = false
    /** True while a drag should move in any direction at once (a zoomed photo), not just along one axis. */
    open val freeDrag: Boolean get() = false
    /** Touch: two quick taps at x,y (drawing units). True if handled (the single tap's job is then not done). */
    open fun doubleTap(x: Float, y: Float): Boolean = false
    /** Screen pixels to drawing units. */
    fun units(px: Float) = if (sc > 0f) px / sc else px
    abstract fun key(code: Int, ev: KeyEvent): Boolean

    /** Places a mouse click can land on, noted while drawing (screen pixels), last drawn on top. */
    class Hit(val r: RectF, val ok: Boolean, var focus: () -> Unit)
    val clickAreas = ArrayList<Hit>()
    private var sc = 1f; private var ox = 0f; private var oy = 0f

    /** Long press on a phone: highlight what's under the finger without pressing it. */
    fun focusAt(x: Float, y: Float): Boolean {
        val h = clickAreas.lastOrNull { it.r.contains(x, y) } ?: return false
        h.focus(); invalidate(); return true
    }

    /** A click: highlight what's under the pointer and, for most things, press OK on it. */
    fun click(x: Float, y: Float) {
        val h = clickAreas.lastOrNull { it.r.contains(x, y) } ?: return
        clickX = if (width > 0) (x - ox) / sc else x
        h.focus(); invalidate()
        if (h.ok) act.press(KeyEvent.KEYCODE_DPAD_CENTER)
    }

    val menuOpen get() = menu != null
    /** [back] runs when Back closes it, so a sub-menu can go back to its parent. */
    fun openMenu(title: String, labels: List<String>, sel: Int, back: (() -> Unit)? = null, mark: Int = -1, swatch: List<Int>? = null, pick: (Int) -> Unit) { menu = Menu(title, labels, sel.coerceAtLeast(0), pick, back, mark, swatch); invalidate() }
    protected open val toastY get() = Kit.H - 120f
    fun closeMenu() { menu = null; invalidate() }
    fun say(s: String) { toast = s; toastUntil = SystemClock.uptimeMillis() + 3500; invalidate(); App.ui.postDelayed({ invalidate() }, 3600) }

    fun handle(ev: KeyEvent): Boolean {
        val m = menu
        if (m != null) {
            if (ev.keyCode == KeyEvent.KEYCODE_BACK) { menu = null; m.back?.invoke() }
            else if (isOk(ev.keyCode)) { if (ev.repeatCount == 0) { menu = null; m.pick(m.sel) } }
            else m.key(ev.keyCode)
            invalidate()
            return true
        }
        val r = key(ev.keyCode, ev)
        if (r) invalidate()
        return r
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L || now - last > 100) .016f else (now - last) / 1000f
        last = now
        clickAreas.clear(); drawing = this
        c.save()
        // Scaled evenly so circles stay round; the drawing area takes the screen's shape (see Kit.W, Kit.H).
        // Upright phones draw on a narrower area so everything comes out bigger (three posters across); tablets keep 1080.
        if (height > width) { Kit.W = if (App.phone) 880f else 1080f; Kit.H = Kit.W * height / width }
        else if (width * 9 >= height * 16) { Kit.H = 1080f; Kit.W = 1080f * width / height } else { Kit.W = 1920f; Kit.H = 1920f * height / width }
        sc = width / Kit.W; ox = 0f; oy = 0f
        c.translate(ox, oy); c.scale(sc, sc)
        var busy = paint(c, dt, now)
        menu?.let { busy = it.draw(c, dt) || busy }
        Door.draw(c)
        if (now < toastUntil) {
            val w = Kit.body.measureText(toast) + 80
            Kit.round(c, (Kit.W - w) / 2, toastY, w, 76f, 38f, Kit.SURF2); c.drawText(toast, (Kit.W - w) / 2 + 40, toastY + 48, Kit.body)
        }
        c.restore()
        drawing = null
        if (busy) postInvalidateOnAnimation() else last = 0
    }

    companion object {
        /** The screen being drawn, so shared pieces (rows of posters, menus) can note where they are. */
        var drawing: CanvasScreen? = null
        /** Across the screen (0-1920) where the last click landed. */
        var clickX = 0f
        private val tmp = RectF(); private val clip = android.graphics.Rect()
        /** Notes a clickable area x,y,w,h in the canvas's current units; [focus] highlights it, then OK is pressed if [ok]. */
        fun hit(c: Canvas, x: Float, y: Float, w: Float, h: Float, ok: Boolean = true, focus: () -> Unit) {
            val s = drawing ?: return
            tmp.set(x, y, x + w, y + h)
            if (c.getClipBounds(clip) && !tmp.intersect(clip.left.toFloat(), clip.top.toFloat(), clip.right.toFloat(), clip.bottom.toFloat())) return
            @Suppress("DEPRECATION") c.matrix.mapRect(tmp)
            s.clickAreas.add(Hit(RectF(tmp), ok, focus))
        }
        fun isOk(k: Int) = k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER || k == KeyEvent.KEYCODE_BUTTON_A
        fun isPlay(k: Int) = k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY
    }
}

/** Side list used for sort, genre, audio, subtitles and settings choices.
 *  A label may carry a value after a tab ("Quality\tOriginal"), shown on the right; a trailing "  ›" means it opens another list.
 *  [mark] is the choice now in use, shown with a dot. */
class Menu(title: String, labels: List<String>, var sel: Int, val pick: (Int) -> Unit, val back: (() -> Unit)? = null, private val mark: Int = -1, private val swatch: List<Int>? = null) {
    private val sy = Glide(); private val inn = Glide(60f).apply { to = 0f }
    private var first = true
    private val head = title.substringBefore('\t'); private val sub = title.substringAfter('\t', "")
    private val more = labels.map { it.endsWith("›") }
    private val names = labels.map { it.removeSuffix("›").trimEnd().substringBefore('\t') }
    private val values = labels.map { it.removeSuffix("›").trimEnd().substringAfter('\t', "") }
    /** Wider when the choices are long. */
    private val wide = (labels.indices.maxOfOrNull { Kit.btn.measureText(names[it]) + (if (values[it].isEmpty()) 0f else Kit.bodyDim.measureText(values[it]) + 40) } ?: 0f)
        .coerceAtLeast(Kit.head.measureText(head)) + 190
    private val left = Kit.W - wide.coerceIn(560f, 900f)
    fun key(k: Int) {
        when (k) {
            KeyEvent.KEYCODE_DPAD_UP -> if (sel > 0) sel--
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel < names.size - 1) sel++
        }
        aim()
    }
    private fun aim() { sy.to = (sel * ROW - 360f).coerceIn(0f, (names.size * ROW - (1040f - TOP)).coerceAtLeast(0f)) }
    fun draw(c: Canvas, dt: Float): Boolean {
        if (first) { aim(); sy.jump(sy.to); first = false }
        val busy = sy.step(dt) or inn.step(dt, 22f)
        val x = left + inn.v; val r = Kit.W - 40
        Kit.fill.color = 0x66000000; c.drawRect(0f, 0f, x, Kit.H, Kit.fill)
        Kit.fill.color = if (Kit.STYLE == 1) 0xF5101010.toInt() else 0xF2121A1D.toInt(); c.drawRect(x, 0f, 2000f, Kit.H, Kit.fill)
        c.drawText(Kit.cut(head, Kit.head, r - x - 70), x + 56, 104f, Kit.head)
        if (sub.isNotEmpty()) c.drawText(Kit.cut(sub, Kit.small, r - x - 70), x + 56, 142f, Kit.small)
        val scr = CanvasScreen.drawing
        CanvasScreen.hit(c, 0f, 0f, x, Kit.H, false) { scr?.act?.press(KeyEvent.KEYCODE_BACK) }
        CanvasScreen.hit(c, x, 0f, Kit.W - x, Kit.H, false) { }
        c.save(); c.clipRect(x, TOP - 10, Kit.W, Kit.H)
        for (i in names.indices) {
            val y = TOP + i * ROW - sy.v
            if (y < TOP - ROW || y > Kit.H) continue
            CanvasScreen.hit(c, x + 28, y, r - x - 28, 64f) { sel = i }
            val on = i == sel
            if (on) Kit.round(c, x + 28, y, r - x - 28, 64f, 32f, if (Kit.STYLE == 1) Kit.TEXT else Kit.LIME)
            val tp = if (on) Kit.btnOn else Kit.btn
            var end = r - 28
            if (more[i]) { Icons.draw(c, "More", end - 6, y + 32, if (on) Kit.INK else Kit.DIM, .7f); end -= 40 }
            if (values[i].isNotEmpty()) {
                val v = Kit.cut(values[i], Kit.bodyDim, 300f); Kit.bodyDim.color = if (on) Kit.INK else Kit.DIM
                c.drawText(v, end - Kit.bodyDim.measureText(v), y + 42, Kit.bodyDim); Kit.bodyDim.color = Kit.DIM
                end -= Kit.bodyDim.measureText(v) + 30
            }
            var tx = x + 84
            val sw = swatch?.getOrNull(i)
            if (sw != null) {
                if (i == mark) { Kit.ring.color = if (on) Kit.INK else Kit.TEXT; c.drawCircle(x + 80, y + 32, 21f, Kit.ring); Kit.ring.color = Kit.FOCUS }
                if (on) { Kit.fill.color = Kit.INK; c.drawCircle(x + 80, y + 32, 16.5f, Kit.fill) }
                Kit.fill.color = sw; c.drawCircle(x + 80, y + 32, 14f, Kit.fill); tx = x + 120
            } else if (i == mark) { Kit.fill.color = if (on) Kit.INK else Kit.LIME; c.drawCircle(x + 60, y + 32, 7f, Kit.fill) }
            c.drawText(Kit.cut(names[i], tp, end - tx), tx, y + 42, tp)
        }
        c.restore()
        return busy
    }
    companion object { const val ROW = 76f; const val TOP = 178f }
}
