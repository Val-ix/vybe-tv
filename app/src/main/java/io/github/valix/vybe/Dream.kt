package io.github.valix.vybe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.service.dreams.DreamService
import android.text.TextPaint
import android.view.View
import java.util.Calendar

/** Settings → Pictures → Screensaver for the whole TV: which pictures, and how to switch it on. */
object Dream {
    fun name(): String {
        val s = Opt.dreamSrc
        return when {
            s == "otd" -> "On this day"
            s.startsWith("lib:") -> App.prefs.getString("dreamName", "")!!.ifEmpty { "A library" }
            else -> "Favourites"
        }
    }

    /** The pictures to show, mixed up. Locked libraries are left out of Favourites and On this day. Blocking. */
    fun pictures(): List<Item> {
        val shut = Locks.ids()
        val secs = Plex.page("/library/sections").items.filter { it.type == "photo" }
        val s = Opt.dreamSrc
        val l = when {
            s.startsWith("lib:") -> Plex.page("/library/sections/${s.substring(4)}/search?type=13&sort=random&${Plex.MEDIA}&X-Plex-Container-Start=0&X-Plex-Container-Size=600").items
            s == "otd" -> secs.filter { it.key !in shut }.flatMap { x -> PhotoLib.onThisDay(x.key).flatMap { it.second } }
                .ifEmpty { secs.filter { it.key !in shut }.flatMap { PhotoLib.favourites(it.key) } }
            else -> secs.filter { it.key !in shut }.flatMap { PhotoLib.favourites(it.key) }
        }
        return l.filter { it.isPhoto }.shuffled()
    }

    fun menu(s: CanvasScreen, at: Int = 0) {
        val l = listOf("Pictures\t${name()}  ›", "Try it now", "How to switch it on")
        s.openMenu("Screensaver for the whole TV", l, at) { k ->
            when (k) {
                0 -> pick(s) { menu(s, 0) }
                1 -> try { s.act.startActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).setClassName("com.android.systemui", "com.android.systemui.Somnambulator")) }
                     catch (_: Exception) { s.say("This TV can't start it from here; it starts after the TV's own wait") }
                else -> how(s)
            }
        }
    }

    private fun pick(s: CanvasScreen, back: () -> Unit) {
        Plex.load("/library/sections", { s.say("Can't reach Plex") }) { p ->
            val libs = p.items.filter { it.type == "photo" }
            val labels = listOf("Favourites", "On this day (favourites on other days)") + libs.map { "All of ${it.title}, mixed up" }
            val now = when (val v = Opt.dreamSrc) { "otd" -> 1; else -> if (v.startsWith("lib:")) 2 + libs.indexOfFirst { "lib:" + it.key == v } else 0 }
            s.openMenu("Screensaver pictures", labels, now.coerceAtLeast(0), back, now) { k ->
                val e = App.prefs.edit()
                when (k) { 0 -> e.putString("dreamSrc", "fav"); 1 -> e.putString("dreamSrc", "otd"); else -> e.putString("dreamSrc", "lib:" + libs[k - 2].key).putString("dreamName", libs[k - 2].title) }
                e.apply(); back()
            }
        }
    }

    private fun how(s: CanvasScreen) {
        val pkg = s.act.packageName
        val cmd = "adb shell settings put secure screensaver_components $pkg/io.github.valix.vybe.PhotoDream"
        val msg = if (App.touch || !s.act.packageManager.hasSystemFeature("amazon.hardware.fire_tv"))
            "Open the device's Settings → Display → Screen saver (or Daydream) and choose \"Vybe pictures\"."
        else "Fire TV only offers Amazon's own screensaver in its Settings, so it is switched with one command from a computer on the same network (with ADB debugging on, in Settings → My Fire TV → Developer options):\n\n$cmd\n\nTo go back to Amazon's:\nadb shell settings put secure screensaver_components com.amazon.ftv.screensaver/.app.services.ScreensaverService\n\nThe wait before it starts is the Fire TV's own (Settings → Display & Sounds → Screensaver)."
        android.app.AlertDialog.Builder(s.act).setTitle("Switching the screensaver on").setMessage(msg).setPositiveButton("OK", null).show()
    }
}

/** Vybe as the TV's screensaver: your pictures, drifting slowly, with the time. */
class PhotoDream : DreamService() {
    private var v: DreamView? = null
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false; isFullscreen = true; isScreenBright = true
        v = DreamView(this).also { setContentView(it) }
    }
    override fun onDreamingStarted() { super.onDreamingStarted(); v?.start() }
    override fun onDreamingStopped() { v?.stop(); super.onDreamingStopped() }
}

private class DreamView(ctx: Context) : View(ctx) {
    private var list: List<Item> = emptyList(); private var at = -1
    private var cur: Bitmap? = null; private var old: Bitmap? = null; private var curItem: Item? = null
    private var shownAt = 0L; private var mix = 1f; private var live = false; private var loading = false
    private val pic = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val clock = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 64f; setShadowLayer(12f, 0f, 2f, 0xC0000000.toInt()) }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xDDFFFFFF.toInt(); textSize = 26f; setShadowLayer(10f, 0f, 2f, 0xC0000000.toInt()) }
    private val rf = RectF()
    private val secs get() = maxOf(Opt.slideSecs, 8) * 1000L
    private val tick = Runnable { advance() }

    fun start() {
        live = true
        App.io.execute {
            val l = try { Dream.pictures() } catch (_: Exception) { emptyList() }
            App.ui.post { if (live) { list = l; advance() } }
        }
        invalidate()
    }
    fun stop() { live = false; App.ui.removeCallbacks(tick) }

    private fun advance() {
        if (!live) return
        App.ui.removeCallbacks(tick)
        if (list.isEmpty()) { App.ui.postDelayed(tick, 60000); invalidate(); return }
        if (loading) return
        loading = true
        val n = (at + 1) % list.size; val i = list[n]
        val part = i.media.firstOrNull()?.parts?.firstOrNull()?.key ?: ""
        App.io.execute {
            val b = try {
                val d = Plex.bytes("/photo/:/transcode?width=1920&height=1080&minSize=0&upscale=0&url=" + Plex.enc(part.ifEmpty { i.thumb }))
                BitmapFactory.decodeByteArray(d, 0, d.size)
            } catch (_: Exception) { null }
            App.ui.post {
                loading = false
                if (!live) return@post
                at = n
                if (b != null) { old?.recycle(); old = cur; cur = b; curItem = i; mix = 0f; shownAt = SystemClock.uptimeMillis() }
                App.ui.postDelayed(tick, if (b != null) secs else 500)
                invalidate()
            }
        }
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        val sc = width / 1920f
        c.save(); c.scale(sc, sc)
        val W = 1920f; val H = height / sc
        val now = SystemClock.uptimeMillis()
        if (mix < 1f) mix = (mix + .02f).coerceAtMost(1f)
        old?.let { if (mix < 1f) draw(c, it, 1 - mix, W, H, now - shownAt + secs, curItem) }
        cur?.let { draw(c, it, mix, W, H, now - shownAt, curItem) }
        // the time moves a little each minute so nothing is burnt into the screen
        val cal = Calendar.getInstance(); val m = cal.get(Calendar.MINUTE)
        val t = Kit.hm(cal)
        val x = W - 80 - clock.measureText(t) - (m % 5) * 14f; val y = H - 80 - (m % 3) * 12f
        c.drawText(t, x, y, clock)
        curItem?.let { i -> val d = PhotoLib.when_(i.aired); if (d.isNotEmpty()) c.drawText(d, x + clock.measureText(t) - small.measureText(d), y - 76, small) }
        c.restore()
        if (live) postInvalidateOnAnimation()
    }

    private fun draw(c: Canvas, b: Bitmap, a: Float, W: Float, H: Float, age: Long, i: Item?) {
        val t = (age / (secs + 2000f)).coerceIn(0f, 1f)
        val h = i?.id?.hashCode() ?: 0
        val z = if (h and 1 == 0) 1f + .1f * t else 1.1f - .1f * t
        val s = minOf(W / b.width, H / b.height) * z
        val w = b.width * s; val hh = b.height * s
        val dx = (if (h and 2 == 0) 1 else -1) * .03f * t * W; val dy = (if (h and 4 == 0) 1 else -1) * .03f * t * H
        rf.set((W - w) / 2 + dx, (H - hh) / 2 + dy, (W + w) / 2 + dx, (H + hh) / 2 + dy)
        pic.alpha = (a * 255).toInt()
        c.drawBitmap(b, null, rf, pic)
    }
}
