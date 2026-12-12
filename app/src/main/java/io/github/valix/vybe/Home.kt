package io.github.valix.vybe

import android.graphics.Canvas
import android.os.SystemClock
import android.text.StaticLayout
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject

/** The rows you chose: order, hidden ones and extras, saved per profile. */
class RowPlan {
    private val key = "rows" + Profile.suffix
    var order = ArrayList<String>(); val hidden = HashSet<String>(); val custom = LinkedHashMap<String, Pair<String, String>>()
    /** Rows switched between posters and wide pictures (true = wide). */
    val looks = HashMap<String, Boolean>()
    init {
        try {
            val j = JSONObject(App.prefs.getString(key, "{}")!!)
            j.optJSONArray("order")?.let { a -> for (i in 0 until a.length()) order.add(a.getString(i)) }
            j.optJSONArray("hidden")?.let { a -> for (i in 0 until a.length()) hidden.add(a.getString(i)) }
            j.optJSONObject("custom")?.let { o -> for (k in o.keys()) o.getJSONArray(k).let { v -> custom[k] = v.getString(0) to v.getString(1) } }
            j.optJSONObject("looks")?.let { o -> for (k in o.keys()) looks[k] = o.getBoolean(k) }
        } catch (_: Exception) {}
    }
    fun save() {
        val c = JSONObject(); for ((k, v) in custom) c.put(k, JSONArray(listOf(v.first, v.second)))
        val lk = JSONObject(); for ((k, v) in looks) lk.put(k, v)
        P.edit().putString(key, JSONObject().put("order", JSONArray(order)).put("hidden", JSONArray(hidden.toList())).put("custom", c).put("looks", lk).toString()).apply()
    }
    /** Puts the rows of each library in the same order as the libraries, leaving all other rows where they are. */
    fun follow(libs: List<String>) {
        fun kind(id: String) = when (id.substringBefore(':', "")) { "new", "lib" -> "main"; "rel" -> "rel"; "top" -> "top"; "gen" -> "gen"; else -> "" }
        fun place(id: String) = libs.indexOf(id.substringAfter(':').substringBefore(':')).let { if (it < 0) Int.MAX_VALUE else it }
        for (k in listOf("main", "rel", "top", "gen")) {
            val slots = order.indices.filter { kind(order[it]) == k }
            slots.map { order[it] }.sortedBy { place(it) }.forEachIndexed { n, id -> order[slots[n]] = id }
        }
    }
    companion object { fun reset() = P.edit().remove("rows" + Profile.suffix).apply() }
}

class HomeBody(s: CanvasScreen, private val sections: List<Item>) : Body(s) {
    private class Row(val id: String, val title: String, val path: () -> String, wide: Boolean = false, val min: Int = 1, val list: String = "") {
        val cw = id == "cw"
        val photos get() = list.isNotEmpty()
        val strip = Strip(title, wide)
        var asked = ""
    }
    private var gone: Set<String> = LibPlan().hidden
    private var shutWas = ""
    private val plan = RowPlan()
    private val all = LinkedHashMap<String, Row>()
    private var rows: List<Row> = emptyList()
    private var live: List<Row> = emptyList()
    private var sel = 0                  // live.size = the buttons under the last row
    private var bi = 0; private var moving = false
    private val sy = Glide(); private val coast = Coast()
    /** Scrolled by a finger: the page stays where it was left until the arrow keys are used again. */
    private var free = false; private var maxY = 0f
    /** Where each row was last drawn (top, bottom), to find the row under a finger. */
    private var rowTops = FloatArray(0); private var rowBottoms = FloatArray(0)
    private var dragRow: Strip? = null
    private val back = Backdrop(s)
    private var at = 0L
    private var heroItem: Item? = null; private var heroTitle = ""; private var heroMeta = ""; private var heroText: StaticLayout? = null
    private val actions = listOf("+  Add a row", "Play something")
    private val aw = actions.map { Kit.btn.measureText(it) + 68 }
    private val page = "X-Plex-Container-Start=0&X-Plex-Container-Size=24&${Plex.LITE}"

    init {
        fun add(id: String, title: String, path: String, wide: Boolean = false, min: Int = 1) { all[id] = Row(id, title, { path }, wide, min) }
        if (sections.isNotEmpty()) {
            add("cw", "Continue watching", "/hubs/continueWatching/items?$page", Opt.cwLook == 0)
            all["cw"]?.strip?.lines = 2 - Opt.cwText
            // Christmas, Halloween or Valentine's films while one is on (Season); out of sight the rest of the year.
            all["sea"] = Row("sea", Season.now()?.row ?: "Seasonal films", { Season.path() }, false, 3)
            all["mylist"] = Row("mylist", "My list", { MyList.path })
        }
        val libs = LibPlan()
        val sections = libs.sort(sections)
        for (x in sections) {
            if (x.type == "artist") { add("new:${x.key}", "New in ${x.title}", "/library/sections/${x.key}/all?type=9&sort=addedAt:desc&$page"); continue }
            if (x.type == "photo") {
                val p = "/library/sections/${x.key}/all?sort=titleSort:desc&${Plex.MEDIA}"
                all["lib:${x.key}"] = Row("lib:${x.key}", x.title, { "$p&X-Plex-Container-Start=0&X-Plex-Container-Size=24" }, list = p)
                // Plex keeps these off its own Home, so they wait under "Add a row".
                if (x.hidden != 0 && "lib:${x.key}" !in plan.order) plan.hidden.add("lib:${x.key}")
                // Pictures taken on today's date in other years; shown only when there are some.
                all["otd:${x.key}"] = Row("otd:${x.key}", "On this day: ${x.title}", { "otd:${x.key}" }, list = "otd:${x.key}")
                if ((x.hidden != 0 || "lib:${x.key}" in plan.hidden) && "otd:${x.key}" !in plan.order) plan.hidden.add("otd:${x.key}")
                continue
            }
            if (x.hidden != 0 || x.agent.endsWith(".none")) continue
            add("new:${x.key}", "New in ${x.title}", "/library/sections/${x.key}/all?type=${if (x.type == "movie") "1&sort=addedAt:desc" else "2&sort=episode.addedAt:desc"}&$page")
            // A film library's other rows sit straight under its New row.
            if (x.type == "movie") {
                add("rel:${x.key}", "Just released: ${x.title}", "/library/sections/${x.key}/all?type=1&unwatched=1&sort=originallyAvailableAt:desc&$page", false, 20)
                add("top:${x.key}", "Top rated: ${x.title}", "/library/sections/${x.key}/all?type=1&unwatched=1&sort=audienceRating:desc&$page", false, 20)
            }
        }
        for (x in sections) if (x.type != "artist" && x.type != "photo" && (x.hidden != 0 || x.agent.endsWith(".none")))
            add("lib:${x.key}", x.title, "/library/sections/${x.key}/all?type=${if (x.type == "show") 2 else 1}&sort=addedAt:desc&$page")
        // Once: rows saved before 2.6 had Just released and Top rated after every library's New row (under music); move them up under their films.
        val relOnce = "rowsRelNext2" + Profile.suffix
        if (sections.isNotEmpty() && !P.getBoolean(relOnce, false)) {
            if (plan.order.isNotEmpty()) {
                val o = plan.order
                for (x in sections) if (x.type == "movie") {
                    val n = "new:${x.key}"; if (n !in o) continue
                    val move = listOf("rel:${x.key}", "top:${x.key}").filter { it in o }
                    o.removeAll(move.toSet()); o.addAll(o.indexOf(n) + 1, move)
                }
                plan.save()
            }
            P.edit().putBoolean(relOnce, true).apply()
        }
        val once = "rowsFollow" + Profile.suffix
        if (sections.isNotEmpty() && !P.getBoolean(once, false)) {
            if (libs.order.isNotEmpty() && plan.order.isNotEmpty()) { for (k in all.keys) if (k !in plan.order) plan.order.add(k); plan.follow(sections.map { it.key }); plan.save() }
            P.edit().putBoolean(once, true).apply()
        }
        arrange()
        shutWas = shutKey()
        // Once: the seasonal row goes under the first film library's Just released row (no such row: under Continue watching).
        val seaOnce = "rowsSeaRel" + Profile.suffix
        if (sections.isNotEmpty() && !P.getBoolean(seaOnce, false)) {
            val o = plan.order; o.remove("sea")
            val rel = o.firstOrNull { it.startsWith("rel:") && it !in plan.hidden && !away(it) }
            o.add(if (rel != null) o.indexOf(rel) + 1 else o.indexOf("cw") + 1, "sea")
            plan.save(); P.edit().putBoolean(seaOnce, true).apply()
            arrange()
        }
    }

    /** The libraries were moved in the side menu. */
    fun follow(libs: List<String>) { plan.follow(libs); plan.save(); arrange() }

    /** Libraries hidden in the side menu are off Home too. */
    private fun away(id: String): Boolean {
        if (id.substringBefore(':', "") !in setOf("new", "lib", "rel", "top", "gen", "otd")) return false
        val lib = id.substringAfter(':').substringBefore(':')
        return lib in gone || Locks.shut(lib)
    }
    /** Which libraries are hidden or still locked; leaving the app re-checks the locks, so this keeps Home from reloading when nothing changed. */
    private fun shutKey() = LibPlan().hidden.sorted().joinToString(",") + "|" + sections.filter { Locks.shut(it.key) }.joinToString(",") { it.key }
    fun rehide() { val k = shutKey(); if (k == shutWas) return; shutWas = k; gone = LibPlan().hidden; arrange(); sel = sel.coerceAtMost(live.size); aim(); refresh() }

    private fun arrange() {
        for ((k, v) in plan.custom) if (k !in all) all[k] = Row(k, v.first, { v.second + (if ('?' in v.second) "&" else "?") + page })
        for ((k, w) in plan.looks) all[k]?.let { if (!it.cw) it.strip.wide = w }
        if (sections.isEmpty()) return
        val o = ArrayList(plan.order.filter { it in all })
        for (k in all.keys) if (k !in o) o.add(k)
        o.remove("cw"); o.add(0, "cw"); plan.hidden.remove("cw")
        plan.order = o
        rows = o.filter { it !in plan.hidden && !away(it) }.map { all[it]!! }
        relive()
    }

    private fun relive() {
        val cur = live.getOrNull(sel); val onButtons = live.isNotEmpty() && sel == live.size
        live = rows.filter { it.strip.items.size >= it.min }
        // Rows filling in above must not shove the focus down before the user has moved.
        sel = if (onButtons) live.size else if (cur == null || !moved) 0 else live.indexOf(cur).let { if (it >= 0) it else sel.coerceIn(0, (live.size - 1).coerceAtLeast(0)) }
        aim(); s.invalidate()
    }

    override fun show() {
        val now = SystemClock.uptimeMillis()
        if (at != 0L && now - at < 8000) { all["mylist"]?.let { if (it.asked != it.path()) load(it, false) }; return }
        val initial = at == 0L
        at = now
        for (r in rows) load(r, initial)
    }

    fun freshen() = refresh()
    private fun refresh() { at = 1; show() }

    private fun load(r: Row, initial: Boolean) {
        val p = r.path(); r.asked = p
        if (p.isEmpty()) { r.strip.update(emptyList()); relive(); return }
        if (p.startsWith("sea:")) {
            val h = Season.now() ?: run { r.strip.update(emptyList()); relive(); return }
            val libs = LibPlan().sort(sections).filter { it.type == "movie" && it.hidden == 0 && !it.agent.endsWith(".none") && !away("new:${it.key}") }
            // a little after the rest, so Home's main rows arrive first
            App.ui.postDelayed({
                Season.ids(h, libs) { ids ->
                    if (r.asked != p) return@ids
                    if (ids.isEmpty()) { r.strip.update(emptyList()); relive(); return@ids }
                    Plex.cached("/library/metadata/${ids.joinToString(",")}?${Plex.LITE}") { x -> if (r.asked == p) { r.strip.update(x.items.sortedBy { ids.indexOf(it.id) }); relive() } }
                }
            }, if (initial) 2500 else 0)
            return
        }
        if (p.startsWith("otd:")) {
            // a few seconds after the rest, so Home's main rows arrive first
            App.ui.postDelayed({ PhotoLib.run({ PhotoLib.onThisDay(p.substring(4)).flatMap { it.second } }) { l -> if (r.asked == p) { r.strip.update(l.take(60)); relive() } } }, if (initial) 4000 else 0)
            return
        }
        Plex.cached(p) { x ->
            if (r.asked != p) return@cached
            var l = x.items
            if (r.id == "mylist") { val o = MyList.ids; l = l.sortedBy { o.indexOf(it.id) } }
            if (r.cw && Opt.cwLook == 1) for (i in l) i.bySeason = true
            if (r.cw) for (i in l) i.lines = 2 - Opt.cwText
            r.strip.update(l, !r.cw || !initial && r.strip.sel > 0)
            relive()
        }
    }
    private var moved = false

    override fun enter() { live.getOrNull(sel)?.strip?.refocus() }

    override fun drag(dx: Float, dy: Float, x: Float, y: Float): Boolean {
        if (moving || live.isEmpty()) return false
        if (dy != 0f) { free = true; coast.v = 0f; sy.jump((sy.v - dy).coerceIn(0f, maxY)); return true }
        if (dragRow == null) dragRow = rowTops.indices.firstOrNull { y >= rowTops[it] && y < rowBottoms[it] }?.let { live.getOrNull(it)?.strip }
        return dragRow?.drag(dx) ?: false
    }
    override fun fling(vx: Float, vy: Float, x: Float, y: Float) {
        if (vy != 0f) { free = true; coast.v = -vy } else dragRow?.fling(vx)
        dragRow = null
    }

    private fun aim() {
        if (free) return
        var y = 0f; for (i in 0 until minOf(sel, live.size)) y += live[i].strip.height
        if (sel >= live.size && live.isNotEmpty()) y -= live.last().strip.height
        sy.to = y.coerceAtLeast(0f)
    }

    private fun hero(i: Item?) {
        if (i === heroItem) return
        heroItem = i
        if (i == null) { heroText = null; return }
        heroTitle = Kit.cut(i.line1, Kit.title, Kit.TW); heroMeta = Kit.meta(i)
        heroText = Kit.para(i.summary, Kit.body, minOf(960, (Kit.W - 2 * Kit.M).toInt()), if (Kit.hasScores(i)) 2 else 3)
        // Classic Home without its banner needs only the colours, which come with the row: no picture to fetch.
        if (Kit.STYLE == 1 && Opt.banner == 2 && i.blur != null) back.tint(i.blur) else { back.aim(i.artKey); back.tint(i.blur) }
        App.ui.removeCallbacks(wake)
        if (moved && live.getOrNull(sel)?.cw == true) App.ui.postDelayed(wake, 900)
    }
    private val wake = Runnable { heroItem?.let { if (it.playable && live.getOrNull(sel)?.cw == true) Plex.wakeId(it.id) } }

    override fun draw(c: Canvas, dt: Float, now: Long, focused: Boolean): Boolean {
        hero((live.getOrNull(sel) ?: live.lastOrNull())?.strip?.current)
        // Upright on a phone the banner is part of the page and scrolls away with it.
        val up = Kit.portrait
        var busy = sy.step(dt) or coast.step(sy, dt, maxY)
        val lift = if (up) sy.v else 0f
        val bn = if (up && App.phone) 2 else Opt.banner   // upright phones go straight to the rows
        val top = intArrayOf(440, 300, 110)[bn]
        c.save(); c.translate(0f, -lift)
        busy = (if (bn == 2) (Kit.STYLE == 1 && back.draw(c, dt, false)) else back.draw(c, dt)) || busy
        if (up && bn < 2) Kit.scrim(c, top + 20f)
        if (heroItem != null && bn < 2) {
            c.drawText(heroTitle, Kit.M, 212f, Kit.title)
            c.drawText(heroMeta, Kit.M, 266f, Kit.meta)
        }
        if (heroItem != null && bn == 0) {
            val hi = heroItem
            val sc = hi != null && Kit.hasScores(hi)
            if (sc) Kit.scoreRow(c, hi!!, Kit.M, 284f)
            heroText?.let { c.save(); c.translate(Kit.M, if (sc) 334f else 294f); it.draw(c); c.restore() }
        }
        c.restore()
        c.save(); c.clipRect(0f, if (up) 0f else top.toFloat(), Kit.W, Kit.H)
        var y = top + 20f - sy.v
        if (rowTops.size != live.size) { rowTops = FloatArray(live.size); rowBottoms = FloatArray(live.size) }
        val y0 = y
        for (i in live.indices) {
            val st = live[i].strip; val h = st.height
            rowTops[i] = y; rowBottoms[i] = y + h
            if (y + h > (if (up) 0 else top) && y < Kit.H) {
                st.onPick = { k -> sel = i; st.select(k) }
                busy = st.draw(c, y, focused && i == sel, dt, now, true) || busy
                if (moving && i == sel) { val w = Kit.head.measureText(st.title); c.drawText("↕  Up and Down move this row, OK when done", Kit.M + w + 30, y + 34, Kit.meta) }
            } else if (y >= Kit.H && y < Kit.H + 420) for (k in 0 until minOf(6, st.items.size)) Img.prefetch(if (st.wide) st.items[k].wideKey else st.items[k].posterKey)
            y += h
        }
        // How far a finger can scroll: to the buttons under the last row.
        maxY = (y - y0 + 120f - (Kit.H - (if (up) 0f else top + 20f))).coerceAtLeast(0f)
        if (live.isNotEmpty() && y < Kit.H) {
            var x = Kit.M
            for (k in actions.indices) {
                val on = focused && sel == live.size && k == bi
                CanvasScreen.hit(c, x, y + 10, aw[k], 72f) { sel = live.size; bi = k }
                Kit.round(c, x, y + 10, aw[k], 72f, 36f, if (on) Kit.LIME else Kit.SURF)
                c.drawText(actions[k], x + 34, y + 57, if (on) Kit.btnOn else Kit.btn)
                x += aw[k] + 24
            }
        }
        c.restore()
        // Upright, the page slides under the top bar, which gains a background as it does.
        if (up && (sy.v > 0f || bn == 2)) { Kit.fill.color = (((if (bn == 2) 1f else (sy.v / 120f).coerceAtMost(1f)) * 255).toInt() shl 24) or (if (Kit.STYLE == 1) 0 else Kit.BG and 0xFFFFFF); c.drawRect(0f, 0f, Kit.W, 110f, Kit.fill) }
        return busy
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        if (code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT && free) { free = false; coast.v = 0f }
        if (moving) {
            when {
                code == KeyEvent.KEYCODE_DPAD_UP -> shift(-1)
                code == KeyEvent.KEYCODE_DPAD_DOWN -> shift(1)
                CanvasScreen.isOk(code) -> if (ev.repeatCount == 0) moving = false
            }
            return true
        }
        if (sel == live.size && live.isNotEmpty()) {
            when {
                code == KeyEvent.KEYCODE_DPAD_UP -> { sel--; aim(); live[sel].strip.refocus() }
                code == KeyEvent.KEYCODE_DPAD_LEFT -> if (bi > 0) bi-- else return false
                code == KeyEvent.KEYCODE_DPAD_RIGHT -> if (bi < actions.size - 1) bi++
                CanvasScreen.isOk(code) -> if (ev.repeatCount == 0) { if (bi == 0) addMenu() else something() }
                code == KeyEvent.KEYCODE_DPAD_DOWN -> {}
                else -> return false
            }
            return true
        }
        val r = live.getOrNull(sel) ?: return false
        moved = true
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> return r.strip.move(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> r.strip.move(1)
            KeyEvent.KEYCODE_DPAD_UP -> { if (sel == 0) return false; sel--; aim(); live[sel].strip.refocus() }
            KeyEvent.KEYCODE_DPAD_DOWN -> { sel++; if (sel < live.size) live[sel].strip.refocus() else bi = 0; aim() }
            KeyEvent.KEYCODE_MENU -> if (ev.repeatCount == 0) {
                val mine = r.id in plan.custom
                val more = if (r.cw) emptyList() else listOf<Pair<String, () -> Unit>>(
                    "Move this row" to { moving = true; s.invalidate() },
                    (if (r.strip.wide) "Show as posters" else "Show as wide pictures") to { r.strip.wide = !r.strip.wide; plan.looks[r.id] = r.strip.wide; plan.save(); r.strip.update(r.strip.items); aim(); s.invalidate() },
                    (if (r.id == "sea") "" else if (Pinned.has(r.id)) "Unpin from the side menu" else "Pin to the side menu") to { if (Pinned.has(r.id)) { Pinned.remove(r.id); s.say("Unpinned") } else { Pinned.add(r.id, r.title, Pinned.base(r.path())); s.say("Pinned to the side menu") }; act.main.repin() },
                    (if (mine) "Remove this row" else "Hide this row") to { drop(r) }).filter { it.first.isNotEmpty() }
                val i = r.strip.current
                if (i == null) { if (more.isNotEmpty()) s.openMenu(r.title, more.map { it.first }, 0) { more[it].second() } }
                else act.quick(s, i, if (r.cw) ({ r.strip.update(r.strip.items - i); relive() }) else null, more) { refresh() }
            }
            else -> {
                val i = r.strip.current ?: return false
                if (CanvasScreen.isOk(code)) { if (ev.repeatCount == 0) { if (r.cw) { if (i.isEpisode) act.openEpisode(i) else act.playAsk(i) } else if (r.list.startsWith("otd:")) act.photoList(r.strip.items, r.strip.sel) else if (r.photos && i.isPhoto) act.photos(r.list, i.id) else act.open(i) } }
                else if (CanvasScreen.isPlay(code)) { if (ev.repeatCount == 0) act.playAny(i) }
                else return false
            }
        }
        return true
    }

    private fun shift(d: Int) {
        val a = live.getOrNull(sel) ?: return; val b = live.getOrNull(sel + d) ?: return
        if (b.cw) return
        val o = plan.order; o.remove(a.id); o.add(o.indexOf(b.id) + (if (d > 0) 1 else 0), a.id)
        plan.save(); sel += d
        rows = o.filter { it !in plan.hidden && !away(it) }.map { all[it]!! }
        relive()
    }

    private fun drop(r: Row) {
        val mine = r.id in plan.custom
        if (mine) { plan.custom.remove(r.id); plan.order.remove(r.id); all.remove(r.id) } else plan.hidden.add(r.id)
        plan.save(); rows = rows - r; relive(); sel = sel.coerceAtMost(live.size); aim()
        if (!mine) s.say("Hidden. “Add a row” at the bottom brings it back.")
    }

    private fun addMenu() {
        val l = ArrayList<Pair<String, () -> Unit>>()
        for (id in plan.order) if (id in plan.hidden && !away(id)) all[id]?.let { r -> l.add("Show: ${r.title}" to { plan.hidden.remove(id); plan.save(); arrange(); load(r, true) }) }
        val libs = sections.filter { it.hidden == 0 && it.key !in gone && (it.type == "movie" || it.type == "show") }
        for (x in libs) l.add("Collection from ${x.title}" to { choose("Collections", "/library/sections/${x.key}/collections?sort=titleSort&${Plex.LITER}") { i -> insert("col:${i.id}", i.title, "/library/collections/${i.id}/children") } })
        for (x in libs) if (!x.agent.endsWith(".none")) l.add("Genre from ${x.title}" to { choose("Genres", "/library/sections/${x.key}/genre") { i ->
            insert("gen:${x.key}:${i.key}", "${i.title}: ${x.title}", "/library/sections/${x.key}/all?type=${if (x.type == "show") "2&unwatchedLeaves=1" else "1&unwatched=1"}&genre=${i.key}&sort=addedAt:desc") } })
        l.add("Playlist" to { choose("Playlists", Plex.PLAYLISTS) { i -> insert("pl:${i.id}", i.title, "/playlists/${i.id}/items?unwatched=1") } })
        if (libs.isNotEmpty()) l.add(0, "Build your own row  ›" to { Builder(s, libs) { id, title, path -> insert(id, title, path) }.start() })
        s.openMenu("Add a row", l.map { it.first }, 0) { l[it].second() }
    }

    private fun choose(title: String, path: String, pick: (Item) -> Unit) {
        Plex.load(path, { s.say("Can't reach Plex") }) { p ->
            if (p.items.isEmpty()) s.say("There aren't any") else s.openMenu(title, p.items.map { it.title }, 0) { pick(p.items[it]) }
        }
    }

    private fun insert(id: String, title: String, path: String) {
        if (id in all) { s.say("That row is already there"); return }
        plan.custom[id] = title to path
        plan.order.add(id); arrange(); plan.save()
        load(all[id]!!, true); s.say("Added “$title” at the bottom. ☰ on it to move it.")
    }

    private fun something() {
        val libs = sections.filter { it.hidden == 0 && it.key !in gone && (it.type == "movie" || it.type == "show") && !it.agent.endsWith(".none") }
        if (libs.isEmpty()) return
        s.openMenu("Play something", libs.map { "Something unseen from ${it.title}" }, libs.indexOfFirst { it.title == "Movies" }) { act.roll(Plex.random(libs[it])) }
    }

    /** Back to the first title of the first row. */
    fun toTop() { moving = false; live.firstOrNull()?.strip?.select(0); sel = 0; aim(); sy.jump(sy.to) }

    override fun held(): Item? = if (sel < live.size) live[sel].strip.current else null

    override fun back(): Boolean {
        if (moving) { moving = false; return true }
        if (sel == 0 && (live.firstOrNull()?.strip?.sel ?: 0) == 0) return false
        live.getOrNull(sel)?.strip?.select(0)
        sel = 0; aim(); live.firstOrNull()?.strip?.let { it.select(0); it.refocus() }
        return true
    }
}
