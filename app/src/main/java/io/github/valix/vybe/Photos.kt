package io.github.valix.vybe

import android.graphics.Canvas
import android.os.SystemClock
import android.view.KeyEvent

/** Full-screen pictures, one by one or as a slideshow. Music carries on underneath. */
class PhotoScreen(a: MainActivity, private val path: String, private val from: String, private var show: Boolean, private val shuffle: Boolean = false) : CanvasScreen(a) {
    private var items: List<Item> = emptyList(); private var at = 0
    private var cur: Pic? = null; private var old: Pic? = null; private var mix = 1f; private var curKey = ""
    private var info = true; private var infoUntil = SystemClock.uptimeMillis() + 4000
    private var note = "Opening…"; private var since = 0L; private var dir = 1
    val running get() = show
    private val step = Runnable { auto() }

    override fun onShow() {
        super.onShow()
        act.awake()
        if (items.isEmpty()) Plex.load("$path&X-Plex-Container-Start=0&X-Plex-Container-Size=3000", { note = "Can't reach Plex"; invalidate() }) { p ->
            var l = p.items.filter { it.isPhoto || it.isPhotoClip && !show }
            if (shuffle) l = l.shuffled()
            items = l; at = l.indexOfFirst { it.id == from }.coerceAtLeast(0)
            note = if (l.isEmpty()) "No pictures here" else ""
            since = SystemClock.uptimeMillis(); later(); invalidate()
        } else later()
    }

    override fun onHide() { App.ui.removeCallbacks(step) }
    override fun destroy() { App.ui.removeCallbacks(step); App.ui.post { act.awake() } }

    private fun key(i: Item?) = i?.fullKey ?: ""
    private fun later(ms: Long = Opt.slideSecs * 1000L) { App.ui.removeCallbacks(step); if (show && items.size > 1) App.ui.postDelayed(step, ms) }

    private fun auto() {
        if (!show || act.top !== this) return
        var n = at; var tries = 0
        do { n = (n + 1) % items.size; tries++ } while (tries < items.size && !items[n].isPhoto)
        val k = key(items[n])
        // Hold this picture until the next one has arrived, unless it never does.
        if (Img.get(k) == null && !Img.failed(k) && SystemClock.uptimeMillis() - since < Opt.slideSecs * 1000L + 15000) { later(300); return }
        go(n, 1); later()
    }

    private fun go(n: Int, d: Int) {
        if (items.isEmpty()) return
        at = (n + items.size) % items.size; dir = d; since = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        Kit.fill.color = 0xFF000000.toInt(); c.drawRect(0f, 0f, 1920f, 1080f, Kit.fill)
        val i = items.getOrNull(at)
        if (i == null) { c.drawText(note, Kit.M, 560f, Kit.body); return false }
        val k = key(i)
        val p = Img.get(k)
        if (p != null && curKey != k) { old = cur; cur = p; curKey = k; mix = 0f }
        if (p == null && curKey != k && Img.failed(k)) { old = null; cur = null; curKey = k; mix = 1f }
        if (mix < 1f) mix = (mix + dt * (if (show) 1.6f else 6f)).coerceAtMost(1f) else old = null
        old?.let { fit(c, it, 1 - mix) }
        cur?.let { fit(c, it, mix) }
        if (cur == null && curKey == k) c.drawText(if (i.isPhotoClip) i.title else "Plex can't show this picture", Kit.M, 560f, Kit.body)
        for (d in 1..2) Img.prefetch(key(items.getOrNull(at + dir * d)))
        if (i.isPhotoClip) { Kit.round(c, 880f, 480f, 160f, 120f, 60f, 0xB0000000.toInt()); c.drawText("▶", 936f, 560f, Kit.title) }
        if (info && now < infoUntil || i.isPhotoClip) {
            val t = Kit.cut(listOf(i.title, i.aired.let { if (it.length >= 10) it.substring(8, 10) + "/" + it.substring(5, 7) + "/" + it.substring(0, 4) else it }, "${at + 1} of ${items.size}").filter { it.isNotEmpty() }.joinToString("    "), Kit.body, 1500f)
            val x = t + if (i.isPhotoClip) "    OK to play" else if (show) "    Slideshow" else "    OK for a slideshow"
            Kit.round(c, 60f, 984f, Kit.body.measureText(x) + 60, 64f, 32f, 0xB0000000.toInt()); c.drawText(x, 90f, 1026f, Kit.body)
        }
        return mix < 1f
    }

    private fun fit(c: Canvas, p: Pic, a: Float) {
        val s = minOf(1920f / p.bmp.width, 1080f / p.bmp.height)
        val w = p.bmp.width * s; val h = p.bmp.height * s
        Kit.pic.shader = null; Kit.pic.alpha = (a.coerceIn(0f, 1f) * 255).toInt()
        Kit.rf.set((1920 - w) / 2, (1080 - h) / 2, (1920 + w) / 2, (1080 + h) / 2)
        c.drawBitmap(p.bmp, null, Kit.rf, Kit.pic)
    }

    private fun peek(ms: Long = 4000) { infoUntil = SystemClock.uptimeMillis() + ms; App.ui.postDelayed({ invalidate() }, ms + 50) }

    private fun run(on: Boolean) { show = on; say(if (on) "Slideshow" else "Slideshow stopped"); act.awake(); since = SystemClock.uptimeMillis(); later() }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        val i = items.getOrNull(at)
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (ev.repeatCount % 4 == 0) { go(at - 1, -1); peek(); later() }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (ev.repeatCount % 4 == 0) { go(at + 1, 1); peek(); later() }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> peek(8000)
            KeyEvent.KEYCODE_MENU -> if (ev.repeatCount == 0) menu()
            else -> {
                if (!isOk(code) && !isPlay(code)) return false
                if (ev.repeatCount == 0) { if (i?.isPhotoClip == true) act.play(i, false) else run(!show) }
            }
        }
        return true
    }

    private fun menu() {
        val l = ArrayList<Pair<String, () -> Unit>>()
        l.add((if (show) "Stop the slideshow" else "Start a slideshow") to { run(!show) })
        l.add("Mix up the order" to { val c = items.getOrNull(at); items = items.shuffled(); at = items.indexOf(c).coerceAtLeast(0); say("Mixed up") })
        l.add("Seconds for each picture: ${Opt.slideSecs}" to {
            val o = listOf(4, 6, 10, 15, 30)
            openMenu("Seconds for each picture", o.map { "$it" }, o.indexOf(Opt.slideSecs)) { App.prefs.edit().putInt("slideSecs", o[it]).apply(); later() }
        })
        if (Music.on) l.add("Now playing" to { act.push(NowPlayingScreen(act)) })
        openMenu("Pictures", l.map { it.first }, 0) { l[it].second() }
    }
}
