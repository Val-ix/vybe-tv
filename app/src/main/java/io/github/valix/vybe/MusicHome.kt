package io.github.valix.vybe

import android.graphics.Canvas
import android.view.KeyEvent

/** The music library's own home: buttons for the whole library, then Plex's rows (Recently played, More by…, mixes once Plex has learnt the music). */
class MusicBody(s: CanvasScreen, private val x: Item, private val topY: Float = 110f) : Body(s) {
    private val btns = listOf("Artists", "Albums", "Playlists", "Shuffle everything")
    private var rows: List<Pair<Hub, Strip>> = emptyList()
    private var row = 0; private var b = 0
    private val sy = Glide(); private val coast = Coast(); private var free = false
    private var note = "Loading…"; private var at = 0L

    override fun show() {
        val now = android.os.SystemClock.uptimeMillis()
        if (at != 0L && now - at < 60000) return
        at = now
        PhotoLib.run({ Plex.hubs("/hubs/sections/${x.key}?count=20&excludeElements=Image,UltraBlurColors,Guid,Rating,Genre,Field,Label,Mood,Style,Director,Writer,Role,Producer,Country,Collection&excludeFields=summary,tagline,file") },
            { if (rows.isEmpty()) { note = "Can't reach Plex"; s.invalidate() } }) { hs ->
            val old = rows
            rows = hs.filter { h -> h.items.any { it.isMusic || it.type == "clip" || it.key.isNotEmpty() } }.map { h ->
                val st = old.firstOrNull { it.first.title == h.title }?.second ?: Strip(h.title, false)
                st.update(h.items); h to st
            }
            rows.forEachIndexed { k, (_, st) -> st.onPick = { i -> row = k + 1; st.select(i); s.invalidate() } }
            note = if (rows.isEmpty()) "Plex has no rows for this library yet" else ""
            row = row.coerceIn(0, rows.size); s.invalidate()
        }
    }

    /** Below the buttons, which take two lines on a narrow screen. */
    private var top = topY + 110f
    private fun aim() {
        if (free) return
        var y = 0f; for (k in 0 until (row - 1).coerceAtLeast(0)) y += rows[k].second.height
        sy.to = y
    }
    private val maxY get() = (rows.sumOf { it.second.height.toDouble() }.toFloat() - (Kit.H - top) + 40).coerceAtLeast(0f)

    override fun draw(c: Canvas, dt: Float, now: Long, focused: Boolean): Boolean {
        var busy = sy.step(dt) or coast.step(sy, dt, maxY)
        var bx = Kit.M; var by = topY + 12
        btns.forEachIndexed { k, t ->
            val w0 = Kit.btn.measureText(t) + 56
            if (bx + w0 > Kit.W - Kit.M && bx > Kit.M) { bx = Kit.M; by += 72 }
            val w = Kit.pill(c, t, bx, by, focused && row == 0 && k == b && !App.touch, false, 58f)
            val hx = bx; val hy = by
            CanvasScreen.hit(c, hx, hy, w, 58f) { row = 0; b = k }
            bx += w + 16
        }
        top = by + 98f
        if (note.isNotEmpty()) c.drawText(note, Kit.M, top + 60, Kit.bodyDim)
        c.save(); c.clipRect(0f, top - 10, Kit.W, Kit.H)
        var y = top - sy.v
        rows.forEachIndexed { k, (_, st) ->
            val h = st.height
            if (y + h > top - 20 && y < Kit.H) busy = st.draw(c, y, focused && row == k + 1, dt, now, true) || busy
            y += h
        }
        c.restore()
        return busy
    }

    private val cur get() = rows.getOrNull(row - 1)

    override fun key(code: Int, ev: KeyEvent): Boolean {
        free = false
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (row > 0) { row--; cur?.second?.refocus() } else return false
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row < rows.size) { row++; cur?.second?.refocus() }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (row == 0) { if (b > 0) b-- else return false } else if (!cur!!.second.move(-1)) return ev.repeatCount > 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (row == 0) { if (b < btns.size - 1) b++ } else cur!!.second.move(1)
            KeyEvent.KEYCODE_MENU -> if (ev.repeatCount == 0) cur?.second?.current?.let { i -> act.quick(s, i, null) {} }
            else -> {
                if (!CanvasScreen.isOk(code) && !CanvasScreen.isPlay(code)) return false
                if (ev.repeatCount > 0) return true
                if (row == 0) press(b) else cur?.let { (h, st) -> st.current?.let { open(h, it, CanvasScreen.isPlay(code)) } }
            }
        }
        aim()
        return true
    }

    private fun press(k: Int) {
        when (k) {
            0 -> act.push(SectionGridScreen(act, x, 0))
            1 -> act.push(SectionGridScreen(act, x, 1))
            2 -> act.push(GridScreen(act, "Music playlists", "/playlists?playlistType=audio&sort=titleSort", "", 1))
            else -> Music.load(s, "/library/sections/${x.key}/all?type=10&sort=random&${Plex.MEDIA}&X-Plex-Container-Start=0&X-Plex-Container-Size=300")
        }
    }

    private fun open(h: Hub, i: Item, play: Boolean) {
        when {
            i.type == "track" -> { val l = h.items.filter { it.type == "track" }; Music.start(l, l.indexOf(i).coerceAtLeast(0)); if (Music.on) act.push(NowPlayingScreen(act)) }
            i.type == "clip" -> act.play(i, false)
            i.isMusic -> if (play) act.playAny(i) else act.open(i)
            // a mix or station Plex made: play what it holds
            i.key.isNotEmpty() -> Music.load(s, i.key + (if ('?' in i.key) "&" else "?") + Plex.MEDIA, shuffle = false)
            else -> act.open(i)
        }
    }

    override fun drag(dx: Float, dy: Float, x: Float, y: Float): Boolean {
        if (dy != 0f) { free = true; coast.v = 0f; sy.jump((sy.v - dy).coerceIn(0f, maxY)); return true }
        return false
    }
    override fun fling(vx: Float, vy: Float, x: Float, y: Float) { if (vy != 0f) { free = true; coast.v = -vy } }
}

/** A music library as a grid of artists (sort 0) or albums (sort 1). */
class SectionGridScreen(a: MainActivity, x: Item, sort: Int) : CanvasScreen(a) {
    init { P.edit().putInt("sort" + x.key, sort).apply() }
    private val g = GridBody(this, x.title, x, "", 40f)
    override fun onShow() { super.onShow(); g.show() }
    override fun paint(c: Canvas, dt: Float, now: Long) = g.draw(c, dt, now, true)
    override fun key(code: Int, ev: KeyEvent) = g.key(code, ev) || code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
    override fun back() = g.back()
    override fun held() = g.held()
}
