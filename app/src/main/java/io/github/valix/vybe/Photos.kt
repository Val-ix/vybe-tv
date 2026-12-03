package io.github.valix.vybe

import android.graphics.Canvas
import android.os.SystemClock
import android.view.KeyEvent
import kotlin.math.abs

/** Full-screen pictures, one by one or as a slideshow. Music carries on underneath.
 *  OK zooms in (and again, closer), the arrows move about a zoomed picture; Up shows the details, Down a strip of the pictures either side;
 *  Play/Pause starts or stops a slideshow. Either a Plex [path] to load, or a [given] list (with [more] to ask for the next lot). */
class PhotoScreen(a: MainActivity, private val path: String, private val from: String, private var show: Boolean, private val shuffle: Boolean = false,
                  given: List<Item>? = null, start: Int = 0, private var more: (((List<Item>) -> Unit) -> Unit)? = null) : CanvasScreen(a) {
    private var items: List<Item> = given ?: emptyList(); private var at = start.coerceAtLeast(0)
    private var have = given != null
    private var cur: Pic? = null; private var old: Pic? = null; private var mix = 1f; private var curKey = ""
    private var curSince = 0L; private var oldSince = 0L; private var curAt = 0; private var oldAt = 0
    private var infoUntil = SystemClock.uptimeMillis() + 4000
    private var note = "Opening…"; private var since = 0L; private var dir = 1
    /** Details panel (Up) and the strip of pictures either side (Down). */
    private var details = false; private var film = false
    private val facts = HashMap<String, Item>()
    // zoom: 1 = whole picture; px/py = how far off centre, as a share of the picture
    private var zoom = 1f; private val zg = Glide(1f); private var px = 0f; private var py = 0f; private val pxg = Glide(); private val pyg = Glide()
    /** Music this slideshow started, so leaving stops it. */
    private var ourMusic = false
    /** Away playing a video from the slideshow: carry on when back. */
    private var outToClip = false
    private var asking = false
    val running get() = show
    private val step = Runnable { auto() }

    override fun onShow() {
        super.onShow()
        act.awake()
        if (outToClip) { outToClip = false; if (show) { since = SystemClock.uptimeMillis(); later(1500) }; return }
        if (!have) {
            have = true
            Plex.load("$path&X-Plex-Container-Start=0&X-Plex-Container-Size=3000", { note = "Can't reach Plex"; invalidate() }) { p ->
                var l = p.items.filter { it.isPhoto || it.isPhotoClip }
                if (shuffle) l = l.shuffled()
                items = l; at = l.indexOfFirst { it.id == from }.coerceAtLeast(0)
                note = if (l.isEmpty()) "No pictures here" else ""
                begin(); invalidate()
            }
        } else if (since == 0L) {
            if (shuffle) { val c = items.getOrNull(at); items = items.shuffled(); at = items.indexOf(c).coerceAtLeast(0) }
            at = at.coerceIn(0, (items.size - 1).coerceAtLeast(0))
            note = if (items.isEmpty()) "No pictures here" else ""
            begin()
        } else later()
    }
    private fun begin() { since = SystemClock.uptimeMillis(); curSince = since; if (show) music(); later() }

    override fun onHide() { App.ui.removeCallbacks(step) }
    override fun destroy() {
        App.ui.removeCallbacks(step)
        if (ourMusic && Music.on) Music.stop()
        App.ui.post { act.awake() }
    }

    private fun key(i: Item?) = i?.fullKey ?: ""
    private fun later(ms: Long = Opt.slideSecs * 1000L) { App.ui.removeCallbacks(step); if (show && items.size > 1) App.ui.postDelayed(step, ms) }

    /** Videos play in a slideshow unless switched off, or music is playing (a video would stop it). */
    private fun clipOk() = Opt.slideVideos && !Music.on

    private fun auto() {
        if (!show || act.top !== this) return
        if (menuOpen) { later(1000); return }
        if (at >= items.size - 1 && more != null) { if (!asking) ask { auto() }; return }
        var n = at; var tries = 0
        do { n = (n + 1) % items.size; tries++ } while (tries < items.size && !(items[n].isPhoto || items[n].isPhotoClip && clipOk()))
        val i = items[n]
        if (i.isPhotoClip) { if (!clipOk()) { later(); return }; go(n, 1); outToClip = true; act.play(i, false); return }
        val k = key(i)
        // Hold this picture until the next one has arrived, unless it never does.
        if (Img.get(k) == null && !Img.failed(k) && SystemClock.uptimeMillis() - since < Opt.slideSecs * 1000L + 15000) { later(300); return }
        go(n, 1); later()
    }

    /** At the end of what we have: ask for the next lot (the next year of a timeline). */
    private fun ask(then: () -> Unit) {
        val m = more ?: return
        asking = true
        m { l ->
            asking = false
            val have = items.mapTo(HashSet()) { it.id }
            val add = l.filter { (it.isPhoto || it.isPhotoClip) && it.id !in have }
            if (add.isEmpty()) more = null else items = items + add
            invalidate(); then()
        }
    }

    private fun go(n: Int, d: Int) {
        if (items.isEmpty()) return
        at = (n + items.size) % items.size; dir = d; since = SystemClock.uptimeMillis()
        unzoom(true)
        invalidate()
    }

    private fun next(d: Int) {
        if (d > 0 && at >= items.size - 1 && more != null) { if (!asking) ask { if (at < items.size - 1) go(at + 1, 1) }; return }
        go(at + d, d)
    }

    // ---- drawing

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        Kit.fill.color = 0xFF000000.toInt(); c.drawRect(0f, 0f, Kit.W, Kit.H, Kit.fill)
        val i = items.getOrNull(at)
        if (i == null) { c.drawText(note, Kit.M, 560f, Kit.body); return false }
        // touch: a tap shows or hides the details (a clip plays)
        // a tap shows the details a moment later, so a second tap (double tap = zoom) can cancel it
        if (App.touch) CanvasScreen.hit(c, 0f, 0f, Kit.W, Kit.H, false) { if (i.isPhotoClip) act.play(i, false) else { App.ui.removeCallbacks(tapDetails); App.ui.postDelayed(tapDetails, 330) } }
        var busy = zg.step(dt, 10f) or pxg.step(dt, 10f) or pyg.step(dt, 10f)
        val k = key(i)
        val p = Img.get(k)
        if (p != null && curKey != k) { old = cur; oldSince = curSince; oldAt = curAt; cur = p; curKey = k; curAt = at; curSince = now; mix = if (Opt.slideFx == 3) 1f else 0f }
        if (p == null && curKey != k && Img.failed(k)) { old = null; cur = null; curKey = k; mix = 1f }
        if (mix < 1f) mix = (mix + dt * (if (show) 1.3f else 5f)).coerceAtMost(1f) else old = null
        val drift = show && Opt.slideMove && zg.v <= 1.001f
        // the full picture isn't here yet: show the small copy from the grid straight away instead of the last picture
        val small = if (p == null && i.isPhoto) Img.peek(i.tileKey(300)) else null
        if (small != null) { fit(c, small, 1f, i, now, now, 1, false); if (!Img.failed(k)) { Kit.round(c, Kit.W - Kit.M - 56, 40f, 40f, 40f, 20f, 0x90000000.toInt()); Kit.ring.alpha = 200; c.drawArc(Kit.W - Kit.M - 48, 48f, Kit.W - Kit.M - 24, 72f, (now / 3 % 360).toFloat(), 270f, false, Kit.ring); Kit.ring.alpha = 255; busy = true } }
        else {
            old?.let { fit(c, it, 1 - mix, items.getOrNull(oldAt), oldSince, now, -1, drift) }
            cur?.let { fit(c, it, mix, items.getOrNull(curAt), curSince, now, 1, drift) }
        }
        if (drift || mix < 1f) busy = true
        // closer in: the big copy, once it's here
        if (zg.v > 1.01f && i.isPhoto && cur != null && mix >= 1f) Img.get(i.bigKey)?.let { fit(c, it, 1f, i, curSince, now, 1, false) }
        if (cur == null && curKey == k) c.drawText(if (i.isPhotoClip) i.title else "Plex can't show this picture", Kit.M, 560f, Kit.body)
        for (d in 1..2) Img.prefetch(key(items.getOrNull(at + dir * d)))
        if (i.isPhotoClip) { Kit.round(c, Kit.W / 2 - 80, Kit.H / 2 - 60, 160f, 120f, 60f, 0xB0000000.toInt()); c.drawText("▶", Kit.W / 2 - 24, Kit.H / 2 + 20, Kit.title) }
        if (zg.v > 1.01f) zoomBadge(c)
        var bottom = Kit.H
        if (film) bottom = filmstrip(c)
        if (details) panel(c, i, bottom)
        else if (now < infoUntil || i.isPhotoClip) caption(c, i, bottom)
        if (show && Music.on) Music.now?.let { t ->
            val s = Kit.cut("♪  " + t.title + (if (t.artist.isNotEmpty()) "  ·  " + t.artist else ""), Kit.small, 700f)
            c.drawText(s, Kit.W - Kit.M - Kit.small.measureText(s), 60f, Kit.small)
        }
        return busy
    }

    /** Draws a picture filling the screen without cropping, turned, zoomed and (in a slideshow) slowly drifting. */
    private fun fit(c: Canvas, p: Pic, a: Float, i: Item?, start: Long, now: Long, side: Int, drift: Boolean) {
        val turn = i?.let { PhotoLib.turn(it.id) } ?: 0
        val sideways = turn == 90 || turn == 270
        val bw = (if (sideways) p.bmp.height else p.bmp.width).toFloat(); val bh = (if (sideways) p.bmp.width else p.bmp.height).toFloat()
        var s = minOf(Kit.W / bw, Kit.H / bh)
        var dx = 0f; var dy = 0f
        val z = if (i != null && i === items.getOrNull(at)) zg.v else 1f
        if (z > 1.001f) {
            s *= z
            dx = -pxg.v * bw * s; dy = -pyg.v * bh * s
        } else if (drift) {
            // the slow pan and zoom of a documentary, a different way for each picture
            val t = ((now - start) / (Opt.slideSecs * 1000f + 1800f)).coerceIn(0f, 1f)
            val h = i?.id?.hashCode() ?: 0
            val sc = if (h and 1 == 0) 1f + .12f * t else 1.12f - .12f * t
            s *= sc
            val ax = if (h and 2 == 0) 1 else -1; val ay = if (h and 4 == 0) 1 else -1
            dx = ax * .04f * t * Kit.W; dy = ay * .04f * t * Kit.H
        }
        // sliding in and out
        if (Opt.slideFx == 1 && mix < 1f) dx += (if (side > 0) (1 - mix) else -mix) * Kit.W * dir
        if (Opt.slideFx == 2 && mix < 1f && side > 0) s *= 1f + .06f * (1 - mix)
        val w = p.bmp.width * s; val h = p.bmp.height * s
        Kit.pic.shader = null; Kit.pic.alpha = ((if (Opt.slideFx == 1) 1f else a).coerceIn(0f, 1f) * 255).toInt()
        c.save()
        c.translate(Kit.W / 2 + dx, Kit.H / 2 + dy)
        if (turn != 0) c.rotate(turn.toFloat())
        Kit.rf.set(-w / 2, -h / 2, w / 2, h / 2)
        c.drawBitmap(p.bmp, null, Kit.rf, Kit.pic)
        c.restore()
    }

    private fun zoomBadge(c: Canvas) {
        val z = if (zoom % 1f < .05f) "${zoom.toInt()}" else String.format("%.1f", zoom)
        val t = "$z×" + if (App.touch) "" else "   Back: whole picture"
        val w = Kit.small.measureText(t) + 40
        Kit.round(c, Kit.W - Kit.M - w, 40f, w, 44f, 22f, 0xB0000000.toInt()); Kit.small.color = Kit.TEXT; c.drawText(t, Kit.W - Kit.M - w + 20, 70f, Kit.small); Kit.small.color = Kit.DIM
    }

    private fun caption(c: Canvas, i: Item, bottom: Float) {
        val t = Kit.cut(listOf(i.title, short(i.aired), "${at + 1} of ${items.size}").filter { it.isNotEmpty() }.joinToString("    "), Kit.body, 1150f)
        val hint = if (App.touch) "" else if (i.isPhotoClip) "    OK to play" else if (show) "    Play/Pause stops the slideshow" else "    OK zoom  ·  ↑ details  ·  ▶ slideshow"
        val x = t + hint
        Kit.round(c, 60f, bottom - 96, Kit.body.measureText(x) + 60, 64f, 32f, 0xB0000000.toInt()); c.drawText(x, 90f, bottom - 54, Kit.body)
    }
    private fun short(a: String) = if (a.length >= 10) a.substring(8, 10) + "/" + a.substring(5, 7) + "/" + a.substring(0, 4) else a

    /** Up: when the picture was taken, its size, and the camera's details. */
    private fun panel(c: Canvas, i: Item, bottom: Float) {
        val d = facts[i.id]
        if (d == null && i.id.isNotEmpty() && !facts.containsKey("?" + i.id)) {
            facts["?" + i.id] = i
            Plex.load("/library/metadata/${i.id}?${Plex.MEDIA}") { p -> p.items.firstOrNull()?.let { facts[i.id] = it; invalidate() } }
        }
        val x = d ?: i
        val m = x.media.firstOrNull()
        val lines = ArrayList<Pair<String, android.text.TextPaint>>()
        lines.add(PhotoLib.when_(x.aired).ifEmpty { "No date" } to Kit.head)
        lines.add(x.title to Kit.body)
        val size = ArrayList<String>()
        if (m != null && m.width > 0) size.add(if (i.aspect < 1f == m.width > m.height) "${m.height} × ${m.width}" else "${m.width} × ${m.height}")
        val part = m?.parts?.firstOrNull()
        if (part != null && part.size > 0) size.add(String.format("%.1f MB", part.size / 1048576f))
        if (x.isPhotoClip && x.duration > 0) size.add(Kit.clock(x.duration))
        if (size.isNotEmpty()) lines.add(size.joinToString("   ·   ") to Kit.bodyDim)
        if (m != null) {
            val body = if (m.model.startsWith(m.make, true)) m.model else listOf(m.make, m.model).filter { it.isNotEmpty() }.joinToString(" ")
            val cam = listOf(body, m.lens).filter { it.isNotBlank() }.joinToString("   ·   ")
            if (cam.isNotEmpty()) lines.add(cam to Kit.bodyDim)
            val set = listOf(m.aperture, if (m.exposure.isNotEmpty()) m.exposure + " s" else "", if (m.iso.isNotEmpty()) "ISO " + m.iso else "").filter { it.isNotEmpty() }.joinToString("   ·   ")
            if (set.isNotEmpty()) lines.add(set to Kit.bodyDim)
        }
        val tags = ArrayList<String>()
        if (PhotoLib.isFav(i)) tags.add("Favourite")
        tags.add("${at + 1} of ${items.size}")
        lines.add(tags.joinToString("   ·   ") to Kit.small)
        val fav = PhotoLib.isFav(i)
        var h = 44f; for ((_, p) in lines) h += p.textSize + 18
        val w = (lines.maxOf { (t, p) -> p.measureText(t) } + 90).coerceIn(480f, Kit.W - 120)
        val y = bottom - h - 30
        Kit.round(c, 60f, y, w, h, 24f, 0xD0101416.toInt())
        var ty = y + 22
        for ((n, l) in lines.withIndex()) {
            val (t, p) = l; ty += p.textSize + 4
            var tx = 100f
            if (fav && n == lines.size - 1) { PhotoLib.heart(c, tx + 10, ty - 8, 9f, Kit.LIME); tx += 30 }
            c.drawText(Kit.cut(t, p, w - 90), tx, ty, p); ty += 14
        }
    }

    /** Down: the pictures either side, small, the one showing in the middle. */
    private fun filmstrip(c: Canvas): Float {
        val th = 120f; val y = Kit.H - th - 30
        Kit.fill.color = 0xB0000000.toInt(); c.drawRect(0f, y - 20, Kit.W, Kit.H, Kit.fill)
        val me = items.getOrNull(at) ?: return y - 20
        fun wOf(n: Int) = th * items[n].aspect.coerceIn(.5f, 2.6f)
        val xs = HashMap<Int, Float>(); xs[at] = Kit.W / 2 - wOf(at) / 2
        var r = Kit.W / 2 + wOf(at) / 2 + 12; var k = at + 1
        while (r < Kit.W && k < items.size) { xs[k] = r; r += wOf(k) + 12; k++ }
        var l = Kit.W / 2 - wOf(at) / 2 - 12; k = at - 1
        while (l > 0 && k >= 0) { l -= wOf(k); xs[k] = l; l -= 12; k-- }
        for ((n, x0) in xs) {
            val it = items[n]; val w = wOf(n)
            val p = Img.get(it.tileKey(150))
            if (p == null) Kit.round(c, x0, y, w, th, 6f, Kit.SURF)
            else {
                val kw = (150 * it.aspect.coerceIn(.5f, 2.6f)).toInt().toFloat()
                c.save(); c.translate(x0, y); c.scale(w / kw, th / 150f); Kit.pic.alpha = if (n == at) 255 else 150; Kit.pic.shader = p.shader
                c.drawRoundRect(0f, 0f, kw, 150f, 8f, 8f, Kit.pic); c.restore()
            }
            CanvasScreen.hit(c, x0, y, w, th) { go(n, if (n > at) 1 else -1) }
            if (it === me) { Kit.ring.alpha = 255; c.drawRoundRect(x0 - 4, y - 4, x0 + w + 4, y + th + 4, 10f, 10f, Kit.ring) }
        }
        return y - 20
    }

    // ---- zoom

    private fun zoomTo(z: Float) {
        zoom = z; zg.to = z
        if (z <= 1f) { px = 0f; py = 0f; pxg.to = 0f; pyg.to = 0f } else { items.getOrNull(at)?.let { if (it.isPhoto) Img.get(it.bigKey) }; clamp() }
        invalidate()
    }
    private fun unzoom(jump: Boolean) { zoom = 1f; px = 0f; py = 0f; zg.to = 1f; pxg.to = 0f; pyg.to = 0f; if (jump) { zg.jump(1f); pxg.jump(0f); pyg.jump(0f) } }
    /** Keeps a zoomed picture's edges from coming inside the screen. */
    private fun clamp() {
        val i = items.getOrNull(at) ?: return
        var a = i.aspect; if (PhotoLib.turn(i.id) % 180 == 90) a = 1 / a
        val fw = if (a > Kit.W / Kit.H) Kit.W else Kit.H * a; val fh = fw / a
        val mx = ((fw * zoom - Kit.W) / 2 / (fw * zoom)).coerceAtLeast(0f); val my = ((fh * zoom - Kit.H) / 2 / (fh * zoom)).coerceAtLeast(0f)
        px = px.coerceIn(-mx, mx); py = py.coerceIn(-my, my); pxg.to = px; pyg.to = py
    }
    private fun pan(dx: Int, dy: Int) { px += dx * .12f / zoom; py += dy * .12f / zoom; clamp(); invalidate() }

    // ---- touch: pinch, move about with a finger, double tap
    private val tapDetails = Runnable { if (zoom <= 1f) { details = !details; film = false; invalidate() } }
    /** The picture's whole size on screen at zoom 1 (turned pictures swap sides). */
    private fun fitted(): Pair<Float, Float> {
        val i = items.getOrNull(at) ?: return Kit.W to Kit.H
        var a = i.aspect; if (PhotoLib.turn(i.id) % 180 == 90) a = 1 / a
        val fw = if (a > Kit.W / Kit.H) Kit.W else Kit.H * a
        return fw to fw / a
    }
    /** Zooms to [z] keeping the point under fx,fy where it is. */
    private fun zoomAround(z: Float, fx: Float, fy: Float) {
        val (fw, fh) = fitted()
        val ix = (fx - Kit.W / 2) / (fw * zoom) + px; val iy = (fy - Kit.H / 2) / (fh * zoom) + py
        zoom = z.coerceIn(1f, 6f)
        px = ix - (fx - Kit.W / 2) / (fw * zoom); py = iy - (fy - Kit.H / 2) / (fh * zoom)
        if (zoom <= 1.02f) { zoom = 1f; px = 0f; py = 0f }
        clamp(); zg.jump(zoom); pxg.jump(px); pyg.jump(py)
        items.getOrNull(at)?.let { if (it.isPhoto && zoom > 1.3f) Img.get(it.bigKey) }
    }
    override fun pinch(scale: Float, fx: Float, fy: Float): Boolean {
        val i = items.getOrNull(at) ?: return false
        if (!i.isPhoto) return false
        if (show) run(false)
        details = false; film = false
        zoomAround(zoom * scale, fx, fy); return true
    }
    override fun doubleTap(x: Float, y: Float): Boolean {
        val i = items.getOrNull(at) ?: return false
        if (!i.isPhoto) return false
        App.ui.removeCallbacks(tapDetails)
        if (show) run(false)
        val from = zoom; val to = if (zoom > 1.05f) 1f else 2.5f
        // a quick glide rather than a jump
        val t0 = SystemClock.uptimeMillis()
        val step = object : Runnable { override fun run() {
            val f = ((SystemClock.uptimeMillis() - t0) / 180f).coerceAtMost(1f)
            zoomAround(from + (to - from) * f, x, y); invalidate()
            if (f < 1f) App.ui.postDelayed(this, 16)
        } }
        App.ui.post(step); return true
    }
    override val freeDrag get() = zoom > 1f
    override fun drag(dx: Float, dy: Float, x: Float, y: Float): Boolean {
        if (zoom <= 1f) return false          // not zoomed: a sideways swipe changes picture as before
        val (fw, fh) = fitted()
        px -= dx / (fw * zoom); py -= dy / (fh * zoom); clamp(); pxg.jump(px); pyg.jump(py); invalidate(); return true
    }

    // ---- slideshow

    private fun run(on: Boolean) {
        show = on; say(if (on) "Slideshow" else "Slideshow stopped"); act.awake(); since = SystemClock.uptimeMillis(); curSince = since
        if (on) { unzoom(false); details = false; film = false; music() }
        later()
    }

    /** Settings → Pictures → Slideshows → Music. */
    private fun music() {
        if (Music.on || Plex.music.isEmpty()) return
        val src = Opt.slideMusic
        if (src.isEmpty()) return
        val p = if (src == "all") "/library/sections/${Plex.music}/all?type=10&sort=random&${Plex.MEDIA}&X-Plex-Container-Start=0&X-Plex-Container-Size=300"
            else "/playlists/$src/items?${Plex.MEDIA}&X-Plex-Container-Start=0&X-Plex-Container-Size=1000"
        ourMusic = true
        Music.load(this, p, shuffle = true, show = false)
    }

    private fun peek(ms: Long = 4000) { infoUntil = SystemClock.uptimeMillis() + ms; App.ui.postDelayed({ invalidate() }, ms + 50) }

    override fun back(): Boolean {
        if (zoom > 1f) { unzoom(false); invalidate(); return true }
        if (details || film) { details = false; film = false; invalidate(); return true }
        return false
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        val i = items.getOrNull(at)
        val zoomed = zoom > 1f
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (zoomed) pan(-1, 0) else if (ev.repeatCount % 4 == 0) { next(-1); peek(); later() }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (zoomed) pan(1, 0) else if (ev.repeatCount % 4 == 0) { next(1); peek(); later() }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (ev.repeatCount % 4 == 0) { next(1); peek(); later() }
            KeyEvent.KEYCODE_MEDIA_REWIND -> if (ev.repeatCount % 4 == 0) { next(-1); peek(); later() }
            KeyEvent.KEYCODE_DPAD_UP -> if (zoomed) pan(0, -1) else if (ev.repeatCount == 0) { if (film) film = false else details = !details }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (zoomed) pan(0, 1) else if (ev.repeatCount == 0) { if (details) details = false else film = !film }
            KeyEvent.KEYCODE_MENU -> if (ev.repeatCount == 0) menu()
            else -> {
                if (ev.repeatCount > 0) return CanvasScreen.isOk(code) || CanvasScreen.isPlay(code)
                when {
                    i?.isPhotoClip == true && (CanvasScreen.isOk(code) || CanvasScreen.isPlay(code) && !show) -> act.play(i, false)
                    CanvasScreen.isPlay(code) -> run(!show)
                    CanvasScreen.isOk(code) -> if (show) run(false) else zoomTo(when { zoom < 2f -> 2f; zoom < 3f -> 3f; else -> 1f })
                    else -> return false
                }
            }
        }
        return true
    }

    private fun menu() {
        val i = items.getOrNull(at)
        val l = ArrayList<Pair<String, () -> Unit>>()
        l.add((if (show) "Stop the slideshow" else "Start a slideshow") to { run(!show) })
        if (i != null && i.isPhoto) {
            l.add((if (PhotoLib.isFav(i)) "Take off favourites" else "Add to favourites") to { val on = !PhotoLib.isFav(i); PhotoLib.setFav(i, on); say(if (on) "Added to favourites" else "Taken off favourites") })
            l.add("Turn right" to { PhotoLib.setTurn(i.id, PhotoLib.turn(i.id) + 90); unzoom(true) })
            l.add("Turn left" to { PhotoLib.setTurn(i.id, PhotoLib.turn(i.id) + 270); unzoom(true) })
            l.add((if (zoom > 1f) "Whole picture" else "Zoom in") to { zoomTo(if (zoom > 1f) 1f else 2f) })
        }
        l.add((if (details) "Hide the details" else "Details") to { details = !details; film = false })
        if (i != null && i.parentId.isNotEmpty()) l.add("Go to its folder" to { PicsBody.openFolder(act, i.parentId) })
        l.add("Mix up the order" to { val c = items.getOrNull(at); items = items.shuffled(); at = items.indexOf(c).coerceAtLeast(0); say("Mixed up") })
        l.add("Slideshow settings  ›" to { slideMenu(this) })
        if (Music.on) l.add("Now playing" to { act.push(NowPlayingScreen(act)) })
        openMenu("Pictures", l.map { it.first }, 0) { l[it].second() }
    }

    companion object {
        val FX = listOf("Fade", "Slide", "Zoom", "Straight cut")
        /** The slideshow choices, from the viewer's ☰ and from Settings → Pictures. */
        fun slideMenu(s: CanvasScreen, back: (() -> Unit)? = null, at: Int = 0) {
            val l = listOf(
                "Seconds for each picture\t${Opt.slideSecs}  ›",
                "Change between pictures\t${FX[Opt.slideFx]}  ›",
                "Slow pan and zoom\t${if (Opt.slideMove) "On" else "Off"}",
                "Music\t${musicName()}  ›",
                "Videos\t${if (Opt.slideVideos) "Play them" else "Skip them"}")
            s.openMenu("Slideshows", l, at, back) { k ->
                val again = { slideMenu(s, back, k) }
                when (k) {
                    0 -> { val o = listOf(4, 6, 10, 15, 30, 60); val n = o.indexOf(Opt.slideSecs); s.openMenu("Seconds for each picture", o.map { "$it" }, n, again, n) { P.edit().putInt("slideSecs", o[it]).apply(); again() } }
                    1 -> s.openMenu("Change between pictures", FX, Opt.slideFx, again, Opt.slideFx) { P.edit().putInt("slideFx", it).apply(); again() }
                    2 -> { P.edit().putBoolean("slideMove", !Opt.slideMove).apply(); again() }
                    3 -> musicMenu(s, again)
                    4 -> { P.edit().putBoolean("slideVideos", !Opt.slideVideos).apply(); again() }
                }
            }
        }
        fun musicName(): String = when (val m = Opt.slideMusic) { "" -> "Off"; "all" -> "All my music, shuffled"; else -> P.getString("slideMusicName", "").ifEmpty { m } }
        private fun musicMenu(s: CanvasScreen, back: () -> Unit) {
            if (Plex.music.isEmpty()) { s.say("There's no music library on this server"); back(); return }
            Plex.load("/playlists?playlistType=audio&sort=titleSort", { s.say("Can't reach Plex"); back() }) { p ->
                val pl = p.items
                val labels = listOf("Off", "All my music, shuffled") + pl.map { it.title }
                val now = when (Opt.slideMusic) { "" -> 0; "all" -> 1; else -> 2 + pl.indexOfFirst { it.id == Opt.slideMusic } }
                s.openMenu("Slideshow music", labels, now.coerceAtLeast(0), back, now) { k ->
                    val e = P.edit()
                    when (k) { 0 -> e.putString("slideMusic", ""); 1 -> e.putString("slideMusic", "all"); else -> e.putString("slideMusic", pl[k - 2].id).putString("slideMusicName", pl[k - 2].title) }
                    e.apply(); back()
                }
            }
        }
    }
}
