package io.github.valix.vybe

import android.graphics.Canvas
import android.os.SystemClock
import android.view.KeyEvent
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

/** Pictures from Plex alone: dates, favourites, pictures turned on this device, and On this day. */
object PhotoLib {
    private const val M = Plex.MEDIA

    fun byDate(l: List<Item>) = l.sortedWith(compareByDescending<Item> { it.aired }.thenByDescending { it.title })

    /** Pictures and videos in a library matching [q] (a Plex filter), newest first. Blocking. */
    fun both(sec: String, q: String): List<Item> {
        val a = Plex.page("/library/sections/$sec/search?type=13&$q&sort=originallyAvailableAt:desc&$M").items.filter { it.isPhoto }
        val b = try { Plex.page("/library/sections/$sec/search?type=12&$q&sort=originallyAvailableAt:desc&$M").items.filter { it.isPhotoClip } } catch (_: Exception) { emptyList() }
        return byDate(a + b)
    }

    /** What is in a folder (or the top of a library), as Plex lists it. Blocking. */
    fun folder(path: String): List<Item> = Plex.page("$path&X-Plex-Container-Start=0&X-Plex-Container-Size=5000").items.filter { it.type == "photo" || it.isPhotoClip }

    /** The years a library has pictures from, newest first. Blocking. */
    fun years(sec: String): List<Int> = Plex.page("/library/sections/$sec/year").items.mapNotNull { it.key.toIntOrNull() ?: it.title.toIntOrNull() }.distinct().sortedDescending()

    fun favourites(sec: String) = both(sec, "userRating%3E%3E=0")

    private val days = HashMap<String, Pair<Long, List<Pair<Int, List<Item>>>>>()
    /** Pictures taken on today's date in earlier years, newest year first. Kept for a few hours, as it takes two questions a year. Blocking. */
    fun onThisDay(sec: String): List<Pair<Int, List<Item>>> {
        val c = Calendar.getInstance(); val y0 = c.get(Calendar.YEAR); val mo = c.get(Calendar.MONTH); val d0 = c.get(Calendar.DAY_OF_MONTH)
        val md = String.format(Locale.US, "%02d-%02d", mo + 1, d0)
        val id = "$sec|$y0-$md"
        synchronized(days) { days[id]?.let { if (SystemClock.uptimeMillis() - it.first < 6 * 3600000L) return it.second } }
        val out = ArrayList<Pair<Int, List<Item>>>()
        for (y in years(sec)) {
            if (y >= y0) continue
            val d = Calendar.getInstance(); d.clear(); d.set(y, mo, d0)
            if (d.get(Calendar.MONTH) != mo) continue          // 29 February in a year without one
            d.add(Calendar.DAY_OF_MONTH, -1); val from = day(d); d.add(Calendar.DAY_OF_MONTH, 2); val to = day(d)
            val l = both(sec, "originallyAvailableAt%3E%3E=$from&originallyAvailableAt%3C%3C=$to").filter { it.aired.startsWith("$y-$md") }
            if (l.isNotEmpty()) out.add(y to l)
        }
        synchronized(days) { days[id] = SystemClock.uptimeMillis() to out }
        return out
    }
    private fun day(c: Calendar) = String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))

    /** Runs [work] off the screen's thread; [ok] gets the answer on it. */
    fun <T> run(work: () -> T, fail: (() -> Unit)? = null, ok: (T) -> Unit) {
        App.io.execute { try { val r = work(); App.ui.post { ok(r) } } catch (_: Exception) { App.ui.post { fail?.invoke() } } }
    }

    // ---- favourites are Plex's own star rating, so they follow the person to every Plex app
    fun isFav(i: Item) = i.userRating > 0f
    private val heartPath = android.graphics.Path()
    /** A small heart, drawn (the text ♥ comes out as a coloured emoji on some TVs). */
    fun heart(c: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        val p = heartPath; p.reset()
        p.moveTo(cx, cy + r)
        p.cubicTo(cx - r * 1.6f, cy - r * .1f, cx - r * .9f, cy - r * 1.35f, cx, cy - r * .45f)
        p.cubicTo(cx + r * .9f, cy - r * 1.35f, cx + r * 1.6f, cy - r * .1f, cx, cy + r)
        p.close()
        Kit.fill.color = color; c.drawPath(p, Kit.fill)
    }
    fun setFav(i: Item, on: Boolean) { Plex.rate(i.id, if (on) 5 else 0); i.userRating = if (on) 10f else 0f }

    // ---- pictures turned the right way up, kept on this device (Plex can't turn pictures)
    private val turns: HashMap<String, Int> by lazy {
        val m = HashMap<String, Int>()
        try { val j = org.json.JSONObject(App.prefs.getString("turns", "{}")!!); for (k in j.keys()) m[k] = j.getInt(k) } catch (_: Exception) {}
        m
    }
    fun turn(id: String) = turns[id] ?: 0
    fun setTurn(id: String, deg: Int) {
        val d = ((deg % 360) + 360) % 360
        if (d == 0) turns.remove(id) else turns[id] = d
        val j = org.json.JSONObject(); for ((k, v) in turns) j.put(k, v)
        App.prefs.edit().putString("turns", j.toString()).apply()
    }

    fun when_(aired: String): String {
        if (aired.length < 10) return aired
        return try {
            val c = Calendar.getInstance(); c.clear(); c.set(aired.substring(0, 4).toInt(), aired.substring(5, 7).toInt() - 1, aired.substring(8, 10).toInt())
            java.text.SimpleDateFormat("EEEE d MMMM yyyy", Locale.getDefault()).format(c.time)
        } catch (_: Exception) { aired }
    }
    fun month(ym: String): String {
        if (ym.length < 7) return "No date"
        return try {
            val c = Calendar.getInstance(); c.clear(); c.set(ym.substring(0, 4).toInt(), ym.substring(5, 7).toInt() - 1, 1)
            java.text.SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(c.time)
        } catch (_: Exception) { ym }
    }
}

/** Settings → People → Picture libraries that need the PIN: the Settings PIN opens them, once each time Vybe is opened. */
object Locks {
    fun ids(): Set<String> = (App.prefs.getString("lockLibs", "") ?: "").split(',').filter { it.isNotEmpty() }.toSet()
    fun set(ids: Set<String>) = App.prefs.edit().putString("lockLibs", ids.joinToString(",")).apply()
    /** Still shut: the library and its Home rows stay out of sight. */
    fun shut(key: String) = key.isNotEmpty() && key in ids() && Lock.on && !Lock.isOpen
}

/** Stands in for a locked library's page until the PIN is given. */
class LockedBody(s: CanvasScreen, private val lib: String, private val title: String, private val make: () -> Body) : Body(s) {
    private var inner: Body? = null
    private fun open() = Lock.check(act) { inner = make().also { it.show() }; (s as? MainScreen)?.locksChanged(); s.invalidate() }
    override fun draw(c: Canvas, dt: Float, now: Long, focused: Boolean): Boolean {
        // shut again once Vybe has been left
        if (inner != null && Locks.shut(lib)) inner = null
        inner?.let { return it.draw(c, dt, now, focused) }
        c.drawText(title, Kit.M, 160f, Kit.head)
        val y = Kit.H / 2 - 40
        Kit.round(c, Kit.W / 2 - 34, y - 20, 68f, 56f, 10f, Kit.SURF2)
        Kit.ring.color = Kit.DIM; Kit.ring.alpha = 255; c.drawArc(Kit.W / 2 - 22, y - 52, Kit.W / 2 + 22, y - 8, 180f, 180f, false, Kit.ring); Kit.ring.color = Kit.FOCUS
        val t = "This library is locked"; c.drawText(t, (Kit.W - Kit.head.measureText(t)) / 2, y + 100, Kit.head)
        val u = if (App.touch) "Tap to enter the PIN" else "Press OK to enter the PIN"
        c.drawText(u, (Kit.W - Kit.bodyDim.measureText(u)) / 2, y + 146, Kit.bodyDim)
        CanvasScreen.hit(c, 0f, 0f, Kit.W, Kit.H) { }
        return false
    }
    override fun key(code: Int, ev: KeyEvent): Boolean {
        inner?.let { return it.key(code, ev) }
        if (CanvasScreen.isOk(code)) { if (ev.repeatCount == 0) open(); return true }
        return false
    }
    override fun back() = inner?.back() ?: false
    override fun show() { inner?.show() }
    override fun enter() { inner?.enter() }
    override fun held(): Item? = inner?.held()
    override fun drag(dx: Float, dy: Float, x: Float, y: Float) = inner?.drag(dx, dy, x, y) ?: false
    override fun fling(vx: Float, vy: Float, x: Float, y: Float) { inner?.fling(vx, vy, x, y) }
}

/** A picture library, or one folder of it: pictures in their own shape, row by row.
 *  Library views: Timeline (by month, with the years down the right), Folders, Favourites and On this day. */
class PicsBody(s: CanvasScreen, private val title: String, private val section: Item?, private val path: String = "", private val all: String = "", private val topY: Float = 110f) : Body(s) {
    private val sec = section?.key ?: ""
    private val views = listOf("Timeline", "Folders", "Favourites", "On this day")
    private var view = if (section == null) 1 else P.getInt("picView$sec", 0).coerceIn(0, 3)

    private class Block(val year: Int, val head: String) {
        var items: List<Item>? = null; var groups: List<Pair<String, List<Item>>> = emptyList()
        var asked = false; var failedAt = 0L; var top = 0f; var h = 0f; var first = 0; var count = 0
    }
    private class Cell(val item: Item, val x: Float, val y: Float, val w: Float, val h: Float, val row: Int, val block: Int)
    private var blocks: List<Block> = emptyList()
    private val cells = ArrayList<Cell>()
    private val rowFirst = ArrayList<Int>()
    private val heads = ArrayList<Pair<Float, String>>()
    private var contentH = 0f
    private var sel = 0; private var prev = -1; private var f = 1f
    private val sy = Glide(); private val coast = Coast(); private var free = false
    private var zone = 1                  // 0 chips, 1 pictures, 2 years
    private var chip = 0; private var yearAt = 0
    private var gen = 0; private var started = false
    /** A year picked on the right that is still loading: the focus goes there when it arrives. */
    private var want = -1
    /** ...and lands on its last (oldest) picture rather than its first. */
    private var wantEnd = false
    private var note = ""
    private var lastMove = 0L; private var holding = false
    private val nudge = Runnable { s.invalidate() }

    private val RH get() = if (App.phone) 190f else 262f
    private val GAP = 10f
    private val HEAD = 66f
    private val TH = 300
    private val strip get() = view == 0 && blocks.isNotEmpty() && !Kit.portrait
    /** The list down the right: Newest and a page up above the years, a page down and Oldest below. 2 + year number = a year. */
    private var stripAt = 0
    private val stripN get() = blocks.size + 4
    private val width get() = Kit.W - 2 * Kit.M - (if (strip) 100f else 0f)
    /** Where the pictures start: under the buttons, which wrap onto a second line on a narrow screen. */
    private var chipRows = 1
    private val top get() = topY + 96 + (chipRows - 1) * 74
    private val viewH get() = Kit.H - top

    private val chips: List<String> get() =
        if (section == null) listOf("Slideshow", "Mixed up")
        else views + "Slideshow"

    // ---- loading

    override fun show() { if (!started) { started = true; start() } }

    private fun start() {
        gen++; val g = gen
        blocks = emptyList(); cells.clear(); rowFirst.clear(); heads.clear(); contentH = 0f
        sel = 0; prev = -1; sy.jump(0f); want = -1; yearAt = 0; note = "Loading…"
        val fail = { if (g == gen) { note = "Can't reach Plex just now"; s.invalidate() }; Unit }
        when (view) {
            0 -> PhotoLib.run({ PhotoLib.years(sec) }, fail) { ys ->
                if (g != gen) return@run
                blocks = ys.map { Block(it, "$it") }
                note = if (ys.isEmpty()) "No dated pictures here. Folders shows everything." else ""
                layout(); s.invalidate()
            }
            1 -> one(g, fail, "Nothing here") { PhotoLib.folder(if (section == null) path else "/library/sections/$sec/all?sort=titleSort:desc&${Plex.MEDIA}") }
            2 -> one(g, fail, "No favourites yet. Press ☰ on a picture to add it.") { PhotoLib.favourites(sec) }
            3 -> PhotoLib.run({ PhotoLib.onThisDay(sec) }, fail) { l ->
                if (g != gen) return@run
                val y0 = Calendar.getInstance().get(Calendar.YEAR)
                blocks = l.map { (y, items) -> Block(y, "").also { b -> b.items = items; b.asked = true; b.groups = listOf("${ago(y0 - y)}  ·  ${PhotoLib.when_(items.first().aired)}" to items) } }
                note = if (l.isEmpty()) "Nothing from this day in other years" else ""
                layout(); s.invalidate()
            }
        }
        s.invalidate()
    }
    private fun ago(n: Int) = if (n == 1) "1 year ago" else "$n years ago"

    private fun one(g: Int, fail: () -> Unit, empty: String, work: () -> List<Item>) {
        PhotoLib.run(work, fail) { l ->
            if (g != gen) return@run
            val b = Block(0, ""); b.items = l; b.asked = true; b.groups = listOf("" to l)
            blocks = listOf(b); note = if (l.isEmpty()) empty else ""
            layout(); s.invalidate()
        }
    }

    private fun load(bi: Int) {
        val b = blocks.getOrNull(bi) ?: return
        if (b.asked || b.items != null) return
        if (SystemClock.uptimeMillis() - b.failedAt < 10000) return
        b.asked = true; val g = gen
        PhotoLib.run({ PhotoLib.both(sec, "year=${b.year}") }, { if (g == gen) { b.asked = false; b.failedAt = SystemClock.uptimeMillis(); s.invalidate() } }) { l ->
            if (g != gen) return@run
            b.items = l
            b.groups = l.groupBy { it.aired.take(7) }.map { (k, v) -> PhotoLib.month(k) to v }
            layout()
            if (want == bi) { want = -1; if (b.count > 0) { zone = 1; go(if (wantEnd) b.first + b.count - 1 else b.first, true) }; wantEnd = false }
            s.invalidate()
        }
    }

    /** Asks for the years that are on screen, or nearly. */
    private fun fill() {
        if (view != 0) return
        val a = sy.v - Kit.H; val z = sy.v + 2 * Kit.H
        for (i in blocks.indices) { val b = blocks[i]; if (b.items == null && b.top + b.h >= a && b.top <= z) load(i) }
    }

    // ---- layout: rows as wide as the page, each picture keeping its shape

    private fun ar(i: Item) = i.aspect.coerceIn(.5f, 2.6f)

    private fun layout() {
        val keep = cells.getOrNull(sel); val keepY = keep?.let { it.y - sy.v }
        cells.clear(); rowFirst.clear(); heads.clear()
        var y = 0f
        blocks.forEachIndexed { bi, b ->
            b.top = y; b.first = cells.size
            if (b.items == null) {
                heads.add(y to b.head); y += HEAD + 2 * (RH + GAP)
            } else for ((h, l) in b.groups) {
                if (h.isNotEmpty()) { heads.add(y to h); y += HEAD }
                y = rows(l, y, bi)
            }
            b.count = cells.size - b.first; b.h = y - b.top
            y += 24f
        }
        contentH = y
        if (keep != null) {
            val i = cells.indexOfFirst { it.item === keep.item }
            if (i >= 0) { sel = i; prev = -1; if (keepY != null) { val d = cells[i].y - keepY - sy.v; sy.v += d; sy.to += d } }
        }
        sel = sel.coerceIn(0, (cells.size - 1).coerceAtLeast(0))
    }

    /** Folders are bigger squares than the photos: two across on an upright phone, four on a TV. */
    private val folderRH get() = if (Kit.portrait) (width - GAP) / 2 else (width - 3 * GAP) / 4
    private fun rows(l: List<Item>, y0: Float, bi: Int): Float {
        // folders first, in their bigger squares, then the pictures
        val fo = l.filter { it.isFolder }
        if (fo.isNotEmpty() && fo.size < l.size) return rows(l.filter { !it.isFolder }, rows(fo, y0, bi), bi)
        val rh = if (fo.isNotEmpty()) folderRH else RH
        var y = y0; var i = 0; val wd = width
        while (i < l.size) {
            var sum = 0f; var j = i
            while (j < l.size) { sum += ar(l[j]); j++; if (sum * rh + (j - i - 1) * GAP >= wd - 1) break }
            val full = sum * rh + (j - i - 1) * GAP >= wd - 1
            val h = if (full) (wd - (j - i - 1) * GAP) / sum else rh
            var x = Kit.M; val r = rowFirst.size; rowFirst.add(cells.size)
            for (k in i until j) { val w = ar(l[k]) * h; cells.add(Cell(l[k], x, y, w, h, r, bi)); x += w + GAP }
            y += h + GAP; i = j
        }
        return y
    }

    // ---- moving about

    private val maxY get() = (contentH - viewH + 40).coerceAtLeast(0f)

    private fun go(n: Int, jump: Boolean = false) {
        if (cells.isEmpty()) return
        val t = n.coerceIn(0, cells.size - 1)
        if (t != sel) { prev = sel; sel = t; f = 0f }
        free = false
        val c = cells[t]
        val ry = cells[rowFirst[c.row]].y
        val head = if (heads.any { abs(it.first + HEAD - ry) < 1f }) HEAD else 0f
        sy.to = (c.y - head - viewH * .28f).coerceIn(0f, maxY)
        if (jump) sy.jump(sy.to)
        yearAt = c.block
    }

    private fun near(r: Int, from: Cell): Int {
        if (r < 0 || r >= rowFirst.size) return sel
        val a = rowFirst[r]; val e = if (r + 1 < rowFirst.size) rowFirst[r + 1] else cells.size
        val cx = from.x + from.w / 2
        var best = a
        for (k in a until e) if (abs(cells[k].x + cells[k].w / 2 - cx) < abs(cells[best].x + cells[best].w / 2 - cx)) best = k
        return best
    }

    /** A year between here and the row we're moving to hasn't arrived: ask for it and wait. */
    private fun gapBetween(b0: Int, b1: Int): Boolean {
        val lo = minOf(b0, b1); val hi = maxOf(b0, b1)
        for (k in lo + 1 until hi) if (blocks[k].items == null) { load(k); return true }
        return false
    }

    private fun step(d: Int) {
        val c = cells.getOrNull(sel) ?: return
        val r = c.row + d
        if (r < 0 || r >= rowFirst.size) {
            // past the last picture we have: the next year down may not have arrived yet
            val bi = c.block + d
            if (bi in blocks.indices && blocks[bi].items == null) load(bi)
            return
        }
        val t = near(r, c)
        if (gapBetween(c.block, cells[t].block)) return
        go(t)
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        holding = ev.repeatCount > 2; lastMove = SystemClock.uptimeMillis()
        if (zone == 0) return chipKey(code, ev)
        if (zone == 2) return yearKey(code, ev)
        val c = cells.getOrNull(sel)
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (c != null && sel > 0 && cells[sel - 1].row == c.row) go(sel - 1) else return ev.repeatCount > 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (c != null && sel + 1 < cells.size && cells[sel + 1].row == c.row) go(sel + 1)
                else if (strip && ev.repeatCount == 0) { zone = 2; yearAt = c?.block ?: 0; stripAt = yearAt + 2 }
            KeyEvent.KEYCODE_DPAD_UP -> if (c == null || c.row == 0 && (c.block == 0 || blocks[c.block - 1].items != null)) { if (ev.repeatCount > 0) return true; zone = 0; chip = if (section == null) 0 else view } else step(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> step(1)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_PAGE_DOWN -> page(1)
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_PAGE_UP -> page(-1)
            KeyEvent.KEYCODE_MOVE_END -> end(true)
            KeyEvent.KEYCODE_MOVE_HOME -> end(false)
            else -> {
                val i = c?.item ?: return false
                if (ev.repeatCount > 0) return CanvasScreen.isOk(code) || CanvasScreen.isPlay(code) || code == KeyEvent.KEYCODE_MENU
                when {
                    code == KeyEvent.KEYCODE_MENU -> menu(i)
                    CanvasScreen.isOk(code) -> look(i, false)
                    CanvasScreen.isPlay(code) -> if (i.isFolder) act.playAny(i) else look(i, true)
                    else -> return false
                }
            }
        }
        return true
    }

    private fun chipKey(code: Int, ev: KeyEvent): Boolean {
        val n = chips.size
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (chip > 0) chip-- else return false
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (chip < n - 1) chip++
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (cells.isNotEmpty()) { zone = 1; f = 0f } }
            KeyEvent.KEYCODE_DPAD_UP -> return false
            else -> {
                if (!CanvasScreen.isOk(code)) return false
                if (ev.repeatCount > 0) return true
                pressChip(chip)
            }
        }
        return true
    }

    private fun pressChip(k: Int) {
        val name = chips[k]
        if (section != null && k < views.size) {
            if (k != view) { view = k; P.edit().putInt("picView$sec", k).apply(); start() }
            return
        }
        when (name) {
            "Mixed up" -> slideshow(true)
            "Jump" -> jumpMenu()
            "Slideshow" -> if (section == null) slideshow(false) else s.openMenu("Slideshow", listOf("In order, from the picture you're on", "Everything here, mixed up"), 0) { slideshow(it == 1) }
        }
    }

    private fun yearKey(code: Int, ev: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                stripAt = (stripAt + if (code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1).coerceIn(0, stripN - 1)
                // moving onto a year shows it at once; the other entries wait for OK
                val y = stripAt - 2
                if (y in blocks.indices) { yearAt = y; jumpTo(y) }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> { zone = 1; f = 0f }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {}
            else -> if (CanvasScreen.isOk(code)) { if (ev.repeatCount == 0) pressStrip(stripAt) } else return false
        }
        return true
    }

    private fun pressStrip(k: Int) {
        val keep = 2
        when (k) {
            0 -> { end(false); zone = keep }
            1 -> { page(-1); zone = keep }
            stripN - 2 -> { page(1); zone = keep }
            stripN - 1 -> { end(true); zone = keep }
            else -> if (cells.isNotEmpty()) { zone = 1; f = 0f }
        }
        val c = cells.getOrNull(sel); if (c != null) yearAt = c.block
    }
    private fun stripLabel(k: Int) = when (k) { 0 -> "Newest"; 1 -> "▲ Page"; stripN - 2 -> "▼ Page"; stripN - 1 -> "Oldest"; else -> blocks[k - 2].head }

    /** A screenful of rows up or down (Fast forward / Rewind on the remote). */
    private fun page(d: Int) {
        val n = (viewH * .85f / (RH + GAP)).toInt().coerceAtLeast(1)
        repeat(n) { step(d) }
    }

    /** To the newest picture, or the oldest (the last year is fetched first if it hasn't come yet). */
    private fun end(oldest: Boolean) {
        if (blocks.isEmpty()) return
        zone = 1; f = 0f; free = false
        if (!oldest) { val b = blocks.indexOfFirst { it.items == null || it.count > 0 }; if (b >= 0 && blocks[b].items == null) { want = b; wantEnd = false; load(b); sy.to = 0f } else go(0); return }
        val bi = blocks.indexOfLast { it.items == null || it.count > 0 }.coerceAtLeast(0)
        val b = blocks[bi]
        if (b.items != null) { go(cells.size - 1); return }
        want = bi; wantEnd = true; load(bi)
        sy.to = maxY
    }

    private fun jumpMenu() {
        val l = ArrayList<Pair<String, () -> Unit>>()
        l.add("Down a page" to { page(1) })
        l.add("Up a page" to { page(-1) })
        l.add("To the newest" to { end(false) })
        l.add("To the oldest" to { end(true) })
        if (blocks.size > 1) l.add("To a year  ›" to { s.openMenu("Jump to a year", blocks.map { it.head }, yearAt, { jumpMenu() }, yearAt) { zone = 1; jumpTo(it) } })
        s.openMenu("Jump\t" + if (App.touch) "" else "Also on the right, beside the years", l.map { it.first }, 0) { l[it].second() }
    }

    private fun jumpTo(bi: Int) {
        val b = blocks.getOrNull(bi) ?: return
        free = false
        if (b.items != null && b.count > 0) { want = -1; val keep = zone; go(b.first); zone = keep; yearAt = bi; return }
        want = bi; wantEnd = false; load(bi)
        sy.to = b.top.coerceIn(0f, maxY)
    }

    override fun back(): Boolean {
        if (zone != 1) { zone = 1; f = 0f; return true }
        return false
    }

    // ---- opening

    /** The pictures the viewer steps through: everything loaded around the one picked (folders left out),
     *  and for a timeline the year after the last of them, so the viewer can carry on into it. */
    private fun around(i: Item): Triple<List<Item>, Int, Int> {
        val c = cells.firstOrNull { it.item === i }
        if (view == 0 && c != null) {
            var a = c.block; var z = c.block
            while (a > 0 && blocks[a - 1].items != null) a--
            while (z < blocks.size - 1 && blocks[z + 1].items != null) z++
            val l = (a..z).flatMap { blocks[it].items ?: emptyList() }
            return Triple(l, l.indexOf(i).coerceAtLeast(0), z + 1)
        }
        val l = cells.map { it.item }.filter { !it.isFolder }
        return Triple(l, l.indexOf(i).coerceAtLeast(0), -1)
    }

    /** When the viewer reaches the end of what it has, the next year down is fetched, then the one after, and so on. */
    private fun more(from: Int): (((List<Item>) -> Unit) -> Unit)? {
        if (view != 0 || from < 0) return null
        var next = from
        return { give ->
            val b = blocks.getOrNull(next); next++
            when {
                b == null -> give(emptyList())
                b.items != null -> give(b.items!!)
                else -> PhotoLib.run({ PhotoLib.both(sec, "year=${b.year}") }, { give(emptyList()) }) { l ->
                    if (b.items == null) { b.items = l; b.asked = true; b.groups = l.groupBy { it.aired.take(7) }.map { (k, v) -> PhotoLib.month(k) to v }; layout(); s.invalidate() }
                    give(l)
                }
            }
        }
    }

    private fun look(i: Item, show: Boolean) {
        if (i.isFolder) { if (show) act.playAny(i) else act.open(i); return }
        val (l, at, z) = around(i)
        act.photoList(l, at, show, false, more(z))
    }

    private fun slideshow(mixed: Boolean) {
        if (section == null) {
            // a folder: everything under it, sub-folders too
            val p = all.ifEmpty { path }
            act.photos(p, "", true, mixed); return
        }
        if (mixed || view == 1) { act.photos("/library/sections/$sec/search?type=13&sort=random&${Plex.MEDIA}", "", true); return }
        val c = cells.getOrNull(sel)
        if (c == null) { s.say("Nothing to show yet"); return }
        if (c.item.isFolder) { act.playAny(c.item); return }
        val (l, at, z) = around(c.item)
        act.photoList(l, at, true, false, more(z))
    }

    private fun menu(i: Item) {
        if (i.isFolder) { act.quick(s, i, null) { }; return }
        val l = ArrayList<Pair<String, () -> Unit>>()
        l.add((if (i.isPhotoClip) "Play" else "Open") to { look(i, false) })
        l.add("Slideshow from here" to { look(i, true) })
        if (view == 0) l.add("Jump  ›" to { jumpMenu() })
        l.add((if (PhotoLib.isFav(i)) "Take off favourites" else "Add to favourites") to {
            val on = !PhotoLib.isFav(i); PhotoLib.setFav(i, on); s.say(if (on) "Added to favourites" else "Taken off favourites")
            if (view == 2 && !on) start()
        })
        if (i.parentId.isNotEmpty() && (section != null && view != 1)) l.add("Go to its folder" to { openFolder(act, i.parentId) })
        s.openMenu(PhotoLib.when_(i.aired).ifEmpty { i.title }, l.map { it.first }, 0) { l[it].second() }
    }

    // ---- drawing

    override fun draw(c: Canvas, dt: Float, now: Long, focused: Boolean): Boolean {
        var x = Kit.M
        val cy = topY + 12
        if (section == null) { val t = Kit.cut(title, Kit.head, 800f); c.drawText(t, x, cy + 44, Kit.head); x += Kit.head.measureText(t) + 30 }
        var py = cy; var rowsNow = 1
        chips.forEachIndexed { i, t ->
            val on = section != null && i == view
            val w0 = Kit.btn.measureText(t) + 56
            if (x + w0 > Kit.W - Kit.M && x > Kit.M) { x = Kit.M; py += 74; rowsNow++ }
            val w = Kit.pill(c, t, x, py, focused && zone == 0 && chip == i, on, 58f)
            if (on && !(focused && zone == 0 && chip == i)) Kit.round(c, x + 22, py + 63, w - 44, 5f, 2.5f, Kit.LIME)
            val hx = x; val hy = py
            CanvasScreen.hit(c, hx, hy, w, 58f) { zone = 0; chip = i }
            x += w + 16
        }
        if (rowsNow != chipRows) { chipRows = rowsNow; layout() }
        val n = cells.count { !it.item.isFolder }
        if (view != 0 && blocks.isNotEmpty() && n > 0) c.drawText(if (n == 1) "1 picture" else String.format("%,d", n) + if (view == 1 && cells.any { it.item.isFolder }) " items" else " pictures", x + 14, cy + 40, Kit.small)

        var busy = sy.step(dt, 14f) or coast.step(sy, dt, maxY)
        if (f < 1f) { f = (f + dt * 8).coerceAtMost(1f); busy = true }
        fill()
        if (note.isNotEmpty()) c.drawText(note, Kit.M, top + 80, Kit.bodyDim)
        val rush = now - lastMove < 130 && holding
        if (rush) { App.ui.removeCallbacks(nudge); App.ui.postDelayed(nudge, 150) }

        c.save(); c.clipRect(0f, top - 12, Kit.W, Kit.H)
        val a = sy.v - 30; val z = sy.v + viewH
        for ((hy, t) in heads) if (hy + HEAD >= a && hy <= z) c.drawText(t, Kit.M, top + hy - sy.v + 42, Kit.head)
        // years not here yet: grey rows
        for (b in blocks) if (b.items == null && b.top + b.h >= a && b.top <= z) {
            val y = top + b.top - sy.v + HEAD
            for (r in 0..1) { var px = Kit.M; var k = 0; while (px < Kit.M + width - 40) { val w = RH * (if ((k + r) % 3 == 0) 0.75f else 1.5f); Kit.round(c, px, y + r * (RH + GAP), minOf(w, Kit.M + width - px), RH, 8f, Kit.SURF); px += w + GAP; k++ } }
            c.drawText(if (b.failedAt > 0 && !b.asked) "Can't reach Plex, trying again…" else "Loading…", Kit.M + 24, y + RH / 2 + 10, Kit.bodyDim)
        }
        val on = focused && zone == 1 && !App.touch
        var r0 = rowAt(a)
        while (r0 < rowFirst.size) {
            val s0 = rowFirst[r0]; if (cells[s0].y > z) break
            val e = if (r0 + 1 < rowFirst.size) rowFirst[r0 + 1] else cells.size
            for (k in s0 until e) if (!(on && k == sel)) busy = tile(c, k, if (on && k == prev) 1 - f else 0f, !rush, now) || busy
            r0++
        }
        if (on && sel < cells.size) busy = tile(c, sel, f, !rush, now) || busy
        c.restore()
        if (!rush) { var r = r0; var k = 0; while (r < rowFirst.size && k < 3) { val e = if (r + 1 < rowFirst.size) rowFirst[r + 1] else cells.size; for (q in rowFirst[r] until e) Img.prefetch(cells[q].item.let { it.tileKey(if (it.isFolder) 440 else TH) }); r++; k++ } }

        if (strip) years(c, focused)
        return busy
    }

    private fun rowAt(y: Float): Int {
        var lo = 0; var hi = rowFirst.size - 1; var ans = rowFirst.size
        while (lo <= hi) { val m = (lo + hi) / 2; val cl = cells[rowFirst[m]]; if (cl.y + cl.h >= y) { ans = m; hi = m - 1 } else lo = m + 1 }
        return ans
    }

    private fun tile(c: Canvas, k: Int, fz: Float, load: Boolean, now: Long): Boolean {
        val e = cells[k]; val i = e.item
        val x = e.x; val y = top + e.y - sy.v
        CanvasScreen.hit(c, x, y, e.w, e.h) { zone = 1; if (sel != k) { prev = sel; sel = k; f = 0f } }
        val th = if (i.isFolder) 440 else TH
        val key = i.tileKey(th)
        val p = if (key.isEmpty()) null else if (load) Img.get(key) else Img.peek(key)
        var busy = false
        c.save(); c.translate(x, y)
        if (fz > 0f) { val sc = 1f + .05f * fz; c.scale(sc, sc, e.w / 2, e.h / 2) }
        if (p == null || now - p.at < 140) Kit.round(c, 0f, 0f, e.w, e.h, 8f, Kit.SURF)
        if (p != null) {
            val kw = (th * ar(i)).toInt().toFloat(); val kh = th.toFloat()
            val al = ((now - p.at) * 255 / 140).coerceIn(0, 255).toInt(); if (al < 255) busy = true
            c.save(); c.scale(e.w / kw, e.h / kh)
            Kit.pic.alpha = al; Kit.pic.shader = p.shader
            val rr = 8f * kh / e.h
            c.drawRoundRect(0f, 0f, kw, kh, rr, rr, Kit.pic)
            c.restore()
        } else if (key.isEmpty() || Img.failed(key)) c.drawText(Kit.cut(i.title, Kit.small, e.w - 24), 12f, e.h / 2, Kit.small)
        if (i.isFolder) {
            Kit.round(c, 0f, e.h - 56, e.w, 56f, 8f, 0xB0000000.toInt())
            Kit.fill.color = Kit.LIME; c.drawRoundRect(14f, e.h - 38, 28f, e.h - 28, 3f, 3f, Kit.fill); c.drawRoundRect(14f, e.h - 34, 42f, e.h - 17, 3f, 3f, Kit.fill)
            c.drawText(Kit.cut(i.title, Kit.label, e.w - 70), 54f, e.h - 19, Kit.label)
        } else if (i.isPhotoClip) {
            val t = if (i.duration > 0) "▶ " + Kit.clock(i.duration) else "▶"
            val w = Kit.small.measureText(t) + 20
            Kit.round(c, 8f, e.h - 42, w, 34f, 8f, 0xC0000000.toInt()); Kit.small.color = Kit.TEXT; c.drawText(t, 18f, e.h - 18, Kit.small); Kit.small.color = Kit.DIM
        }
        if (!i.isFolder && PhotoLib.isFav(i)) { Kit.fill.color = 0xC0000000.toInt(); c.drawCircle(e.w - 25, 25f, 18f, Kit.fill); PhotoLib.heart(c, e.w - 25, 26f, 10f, Kit.LIME) }
        if (fz > 0f) { Kit.ring.alpha = (fz * 255).toInt(); c.drawRoundRect(-5f, -5f, e.w + 5, e.h + 5, 12f, 12f, Kit.ring); Kit.ring.alpha = 255 }
        c.restore()
        return busy
    }

    private fun years(c: Canvas, focused: Boolean) {
        val n = blocks.size; if (n == 0) return
        val y0 = top + 10; val ah = 44f
        val lh = minOf(36f, (Kit.H - y0 - 30 - 4 * ah - 24) / n)
        val x = Kit.W - Kit.M - 74
        if (zone != 2) { yearAt = cells.getOrNull(sel)?.block ?: yearAt; stripAt = yearAt + 2 }
        // only some labels when the years are packed tight
        val every = if (lh >= 26f) 1 else (26f / lh).toInt() + 1
        fun row(k: Int, y: Float, h: Float, label: Boolean) {
            val on = k == stripAt && zone == 2 && focused
            CanvasScreen.hit(c, x - 14, y - h * .7f, 100f, h) { zone = 2; stripAt = k; val yr = k - 2; if (yr in blocks.indices) { yearAt = yr; jumpTo(yr) } else pressStrip(k) }
            val t = stripLabel(k)
            if (on) { Kit.round(c, x - 12, y - 26, 98f, 34f, 8f, Kit.LIME); c.drawText(t, x, y, Kit.badge) }
            else if (k >= 2 && k - 2 == yearAt) c.drawText(t, x, y, Kit.label)
            else if (label) c.drawText(t, x, y, Kit.small)
        }
        row(0, y0 + ah * .7f, ah, true); row(1, y0 + ah * 1.7f, ah, true)
        val ys = y0 + 2 * ah + 12
        for (i in 0 until n) row(i + 2, ys + i * lh + lh * .7f, lh, i % every == 0)
        val ye = ys + n * lh + 12
        row(n + 2, ye + ah * .7f, ah, true); row(n + 3, ye + ah * 1.7f, ah, true)
    }

    // ---- touch

    override fun drag(dx: Float, dy: Float, x: Float, y: Float): Boolean {
        if (dy == 0f) return false
        free = true; coast.v = 0f; sy.jump((sy.v - dy).coerceIn(0f, maxY)); s.invalidate(); return true
    }
    override fun fling(vx: Float, vy: Float, x: Float, y: Float) { if (vy != 0f) { free = true; coast.v = -vy; s.invalidate() } }

    companion object {
        /** A picture's folder, from its number. */
        fun openFolder(act: MainActivity, id: String) {
            Plex.load("/library/metadata/$id?${Plex.MEDIA}", { act.top?.say("Can't reach Plex") }) { p ->
                val f = p.items.firstOrNull() ?: return@load
                act.push(PicsScreen(act, f.title, "/library/metadata/$id/children?${Plex.MEDIA}", "/library/metadata/$id/allLeaves?${Plex.MEDIA}"))
            }
        }
    }
}

/** A folder of pictures on its own page. */
class PicsScreen(a: MainActivity, title: String, path: String, all: String) : CanvasScreen(a) {
    private val g = PicsBody(this, title, null, path, all, 40f)
    override fun onShow() { super.onShow(); g.show() }
    override fun paint(c: Canvas, dt: Float, now: Long) = g.draw(c, dt, now, true)
    override fun key(code: Int, ev: KeyEvent) = g.key(code, ev) || code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
    override fun back() = g.back()
    override fun drag(dx: Float, dy: Float, x: Float, y: Float) = g.drag(dx, dy, x, y)
    override fun fling(vx: Float, vy: Float, x: Float, y: Float) = g.fling(vx, vy, x, y)
}

/** A library on a page of its own (one hidden from the side menu, opened by a link). */
class LibScreen(a: MainActivity, x: Item) : CanvasScreen(a) {
    private val g: Body = if (x.type == "photo") (if (x.key in Locks.ids()) LockedBody(this, x.key, x.title) { PicsBody(this, x.title, x, topY = 40f) } else PicsBody(this, x.title, x, topY = 40f)) else if (x.type == "artist") MusicBody(this, x, 40f) else GridBody(this, x.title, x, "", 40f)
    override fun onShow() { super.onShow(); g.show() }
    override fun paint(c: Canvas, dt: Float, now: Long) = g.draw(c, dt, now, true)
    override fun key(code: Int, ev: KeyEvent) = g.key(code, ev) || code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
    override fun back() = g.back()
    override fun held() = g.held()
    override fun drag(dx: Float, dy: Float, x: Float, y: Float) = g.drag(dx, dy, x, y)
    override fun fling(vx: Float, vy: Float, x: Float, y: Float) = g.fling(vx, vy, x, y)
}
