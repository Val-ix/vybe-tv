package io.github.valix.vybe

import android.graphics.Canvas
import android.os.SystemClock
import android.text.StaticLayout
import android.view.KeyEvent
import java.util.Calendar

/** One page of the main screen. key() returns false when the press should open the side menu (Left at the edge). */
abstract class Body(val s: CanvasScreen) {
    val act get() = s.act
    abstract fun draw(c: Canvas, dt: Float, now: Long, focused: Boolean): Boolean
    abstract fun key(code: Int, ev: KeyEvent): Boolean
    open fun back() = false
    open fun show() {}
    open fun enter() {}
    /** The title in focus, for hold-OK. */
    open fun held(): Item? = null
    /** Touch scrolling (see CanvasScreen.drag). */
    open fun drag(dx: Float, dy: Float, x: Float, y: Float) = false
    open fun fling(vx: Float, vy: Float, x: Float, y: Float) {}
}

/** Which libraries the side menu shows and in what order, saved per profile. Plex itself is not changed. */
class LibPlan {
    private val k = "libs" + Profile.suffix
    private fun read(n: String) = App.prefs.getString(k + n, "")!!.split(',').filter { it.isNotEmpty() }
    var order = read("Order"); val hidden = read("Hidden").toMutableSet()
    /** Libraries new to Plex go at the end. */
    fun sort(l: List<Item>) = l.sortedBy { x -> order.indexOf(x.key).let { if (it < 0) Int.MAX_VALUE else it } }
    fun save() = P.edit().putString(k + "Order", order.joinToString(",")).putString(k + "Hidden", hidden.joinToString(",")).apply()
}

class MainScreen(a: MainActivity) : CanvasScreen(a) {
    var sections: List<Item> = emptyList()
    private class Tab(val name: String, val gap: Boolean, val lib: Item? = null, val press: (() -> Unit)? = null, val icon: String = "", val label: String = "", val pin: String = "", val make: () -> Body) { var body: Body? = null }
    private var tabs: List<Tab> = emptyList()
    private var music = false
    private var plan = LibPlan(); private var moving = false
    private var cur = H; private var hover = H; private var open = false
    private val slide = Glide(); private val my = Glide()
    private val body get() = libPage ?: tabs.getOrNull(cur)?.let { t -> t.body ?: t.make().also { t.body = it } }
    /** Phones: the Libraries tab shows this list in the page instead of the side menu. */
    private var libPage: Body? = null
    /** A library asked for by a link, kept while the library list is still arriving (which puts the page back to Home). */
    private var wantLib = ""

    /** Libraries, pinned rows and Playlists as a list to tap (phones). */
    private inner class LibsBody : Body(this) {
        private val sy = Glide(); private val coast = Coast(); private var maxY = 0f
        private val rows get() = tabs.indices.filter { tabs[it].lib != null || tabs[it].pin.isNotEmpty() || tabs[it].name == "Playlists" }
        override fun drag(dx: Float, dy: Float, x: Float, y: Float): Boolean { if (dy == 0f) return false; coast.v = 0f; sy.jump((sy.v - dy).coerceIn(0f, maxY)); return true }
        override fun fling(vx: Float, vy: Float, x: Float, y: Float) { if (vy != 0f) coast.v = -vy }
        override fun key(code: Int, ev: KeyEvent) = false
        override fun draw(c: Canvas, dt: Float, now: Long, focused: Boolean): Boolean {
            val busy = sy.step(dt) or coast.step(sy, dt, maxY)
            c.save(); c.clipRect(0f, 104f, Kit.W, Kit.H)
            c.drawText("Libraries", Kit.M, 170f - sy.v, Kit.headBold)
            var y = 210f - sy.v; var lastLabel = ""
            for (i in rows) {
                val t = tabs[i]
                val label = if (t.lib != null) "" else if (t.pin.isNotEmpty()) "PINNED" else ""
                if (label.isNotEmpty() && label != lastLabel) { y += 30f; c.drawText(label, Kit.M, y + 20, Kit.small); y += 40f }
                lastLabel = label
                Kit.round(c, Kit.M, y, Kit.W - 2 * Kit.M, 104f, 22f, Kit.SURF)
                Icons.draw(c, t.icon.ifEmpty { "List" }, Kit.M + 56, y + 52, Kit.LIME, .9f)
                c.drawText(Kit.cut(t.name, Kit.tabOn, Kit.W - 2 * Kit.M - 180), Kit.M + 110, y + 62, Kit.tabOn)
                c.drawText("›", Kit.W - Kit.M - 44, y + 64, Kit.tab)
                CanvasScreen.hit(c, Kit.M, y, Kit.W - 2 * Kit.M, 104f, false) { libPage = null; go(i) }
                y += 120f
            }
            c.restore()
            maxY = (y + sy.v + 40f - Kit.H).coerceAtLeast(0f)
            return busy
        }
    }
    private var error = ""
    private var noteOf: Item? = null; private var note = ""
    /** Refresh and Settings beside the clock: Up from the top of a page reaches them. -1 = not there. */
    private var top = -1

    init { build(emptyList()); load() }

    fun load() {
        if (Plex.base.isEmpty()) { error = "No Plex server yet. Press OK to look for one."; invalidate(); return }
        Plex.cached("/library/sections", { e -> if (sections.isEmpty()) onError(e) else if (e is Unauthorized) act.push(SignInScreen(act)) }) { p ->
            error = ""
            val n = p.items.filter { it.type == "movie" || it.type == "show" || it.type == "artist" || it.type == "photo" }
            Plex.music = n.firstOrNull { it.type == "artist" }?.key ?: ""
            if (n.map { it.key + it.title } != sections.map { it.key + it.title }) { sections = n; build(n); if (act.top === this) body?.show() }
            Index.start(n)
            invalidate()
        }
    }

    fun freshen() { if (act.top === this) (tabs.getOrNull(H)?.body as? HomeBody)?.freshen() }
    /** The PIN was given (or Vybe was left, shutting them again): locked libraries' rows come and go on Home. */
    fun locksChanged() { (tabs.getOrNull(H)?.body as? HomeBody)?.rehide() }
    /** Opens a library's page by its number (vybe://lib/<number>); waits for the library list if it isn't here yet. */
    fun openLib(key: String) {
        wantLib = key; App.ui.postDelayed({ if (wantLib == key) wantLib = "" }, 15000)
        val i = tabs.indexOfFirst { it.lib?.key == key }
        if (i >= 0) { shut(); go(i); invalidate(); return }
        // hidden from the menu: on a page of its own
        val x = sections.firstOrNull { it.key == key } ?: return
        wantLib = ""
        act.push(LibScreen(act, x))
    }
    /** Picture libraries were locked or opened in Settings: their pages are made again. */
    fun relayLibs() { for (t in tabs) if (t.lib?.type == "photo") t.body = null; lay(sections); locksChanged() }
    fun home() { cur = H; hover = H; top = -1; shut(); slide.jump(0f) }
    fun toTop() { home(); (tabs.getOrNull(H)?.body as? HomeBody)?.toTop() }
    override fun held(): Item? = if (open || top >= 0) null else body?.held()

    fun restart() { sections = emptyList(); build(emptyList()); load() }

    private val retry: Runnable = Runnable { if (error.isNotEmpty() && Plex.base.isNotEmpty()) { if (act.top === this) load() else App.ui.postDelayed(retry, 10000) } }
    private fun onError(e: Exception) {
        if (e is Unauthorized) { act.push(SignInScreen(act)); return }
        error = "Can't reach your Plex server just now. It may be restarting, so Vybe will keep trying.   OK: look for it   Play: try now"
        invalidate()
        App.ui.removeCallbacks(retry); App.ui.postDelayed(retry, 10000)
    }

    private fun build(n: List<Item>) {
        plan = LibPlan(); tabs = emptyList(); lay(n)
        cur = H; hover = H; open = false; moving = false; slide.jump(0f)
        if (n.isNotEmpty() && !started) { started = true; startAt() }
        if (wantLib.isNotEmpty()) { val k = wantLib; tabs.indexOfFirst { it.lib?.key == k }.let { if (it >= 0) { cur = it; hover = it } else App.ui.post { openLib(k) } } }
    }
    private var started = false
    /** Settings → Customise → Start page: Home, where you left off, or a library. */
    private fun startAt() {
        val want = Opt.startPage
        val i = when (want) {
            "home" -> -1
            "last" -> P.getString("lastTab", "").let { n -> tabs.indexOfFirst { it.press == null && (it.lib?.key ?: it.name) == n } }
            else -> tabs.indexOfFirst { it.lib?.key == want }
        }
        if (i > 0) { cur = i; hover = i }
    }
    /** The side menu again, after something was pinned or unpinned. */
    fun repin() { lay(sections); invalidate() }

    /** Lays the menu out again, keeping the pages already open. */
    private fun lay(n: List<Item>) {
        val old = tabs; val at = old.getOrNull(cur)
        val l = ArrayList<Tab>()
        l.add(Tab(Profile.name.ifEmpty { "Switch user" }, false, null, {
            if (Profile.home.isEmpty()) act.push(SignInScreen(act, true) { act.push(ProfilesScreen(act)) }) else act.push(ProfilesScreen(act))
        }, "Avatar") { HomeBody(this, n) })
        l.add(Tab("Search", true, icon = "Search") { SearchBody(this) })
        l.add(Tab("Home", false, icon = "Home") { HomeBody(this, n) })
        music = Music.on
        if (music) l.add(Tab("Now playing", false, null, { act.push(NowPlayingScreen(act)) }, "Music") { HomeBody(this, n) })
        plan.sort(n).filter { it.key !in plan.hidden }.forEachIndexed { i, x ->
            val ic = when (x.type) { "show" -> "Tv"; "artist" -> "Music"; "photo" -> "Photo"; else -> "Film" }
            l.add(Tab(x.title, i == 0, x, null, ic, if (i == 0) "LIBRARIES" else "") {
                val make = { if (x.type == "photo") PicsBody(this, x.title, x) else if (x.type == "artist") MusicBody(this, x) else GridBody(this, x.title, x, "") }
                if (x.type == "photo" && x.key in Locks.ids()) LockedBody(this, x.key, x.title, make) else make()
            })
        }
        // Playlists sit with the libraries, so the PINNED group holds only pinned rows.
        if (n.isNotEmpty()) l.add(Tab("Playlists", false, icon = "Playlist") { GridBody(this, "Playlists", null, Plex.PLAYLISTS) })
        Pinned.list().forEachIndexed { i, p -> l.add(Tab(p.title, i == 0, null, null, "List", if (i == 0) "PINNED" else "", p.id) { GridBody(this, p.title, null, if (p.id == "mylist") MyList.LIVE else p.path) }) }
        l.add(Tab("Settings", true, icon = "Gear") { SettingsBody(this) })
        fun same(a: Tab, b: Tab) = a.name == b.name && a.lib?.key == b.lib?.key
        for (t in l) t.body = old.firstOrNull { same(it, t) }?.body
        tabs = l
        cur = if (at == null) H else l.indexOfFirst { same(it, at) }.let { if (it < 0) H else it }
        hover = hover.coerceIn(0, l.size - 1)
    }

    private fun shiftLib(d: Int) {
        val x = tabs.getOrNull(hover)?.lib ?: return; val y = tabs.getOrNull(hover + d)?.lib ?: return
        val o = plan.sort(sections).map { it.key }.toMutableList()
        o.remove(x.key); o.add(o.indexOf(y.key) + (if (d > 0) 1 else 0), x.key)
        plan.order = o; plan.save(); lay(sections); hover += d
        (tabs[H].body as? HomeBody)?.follow(o)
    }

    private fun setHidden(x: Item, on: Boolean) {
        if (on) plan.hidden.add(x.key) else plan.hidden.remove(x.key)
        val was = cur; val page = tabs.getOrNull(cur)
        plan.save(); lay(sections)
        (tabs[H].body as? HomeBody)?.rehide()
        if (cur != was && page?.lib?.key == x.key) body?.show()
        follow(); say(if (on) "${x.title} hidden. Settings, Libraries brings it back." else "${x.title} is back in the menu.")
    }

    private fun hiddenLibs() = plan.sort(sections).filter { it.key in plan.hidden }
    val libState get() = hiddenLibs().size.let { if (it == 0) "All shown" else "$it hidden" }

    private fun showLibs() = hiddenLibs().map { x -> "Show ${x.title}" to { setHidden(x, false) } }

    /** ☰ in the side menu. */
    private fun libMenu() {
        val x = tabs[hover].lib
        val l = ArrayList<Pair<String, () -> Unit>>()
        if (x != null) { l.add("Move" to { moving = true; invalidate() }); l.add("Hide" to { setHidden(x, true) }) }
        l.addAll(showLibs())
        if (l.isNotEmpty()) openMenu(x?.title ?: "Hidden libraries", l.map { it.first }, 0) { l[it].second() }
    }

    /** Settings, Libraries. */
    fun libSettings() {
        val l = ArrayList<Pair<String, () -> Unit>>()
        l.add("Move or hide in the menu" to { pop(); hover = tabs.indexOfFirst { it.lib != null }.coerceAtLeast(0); follow(); say("☰ on a library to move or hide it") })
        l.addAll(showLibs())
        l.add("Show all, in Plex's order" to { plan.hidden.clear(); plan.order = emptyList(); plan.save(); lay(sections); (tabs[H].body as? HomeBody)?.let { it.follow(sections.map { x -> x.key }); it.rehide() }; say("Libraries reset") })
        openMenu("Libraries", l.map { it.first }, 0) { l[it].second() }
    }

    override fun onShow() { super.onShow(); body?.show(); invalidate() }

    private fun ty(i: Int): Float { var y = 140f + i * IH; for (k in 1..i) if (tabs[k].gap) y += if (tabs[k].label.isNotEmpty()) 64f else 28f; return y }

    private fun pop() { if (music != Music.on) lay(sections); open = true; top = -1; moving = false; hover = cur; slide.to = 1f; follow(); invalidate() }
    private fun shut() { open = false; moving = false; slide.to = 0f; invalidate() }
    private fun follow() { my.to = (ty(hover) - 700f).coerceIn(0f, (ty(tabs.size - 1) + IH + 130 - Kit.H).coerceAtLeast(0f)) }
    private fun go(i: Int) {
        if (tabs[i].name == "Settings" && Lock.on) { Lock.check(act) { goNow(i) }; return }
        if (tabs[i].icon == "Avatar" && Lock.on && Lock.switchToo) { Lock.check(act) { goNow(i) }; return }
        goNow(i)
    }
    private fun goNow(i: Int) {
        tabs[i].press?.let { shut(); it(); return }
        val was = cur; cur = i; shut(); if (was != i) body?.show(); body?.enter()
        P.edit().putString("lastTab", tabs[i].lib?.key ?: tabs[i].name).apply()
    }

    private fun s0() = clickAreas.size
    private val BAR = 150f
    /** Bottom tab bar on upright phones: Home, Search, Libraries (opens the side menu), Settings. */
    private fun drawBar(c: Canvas) {
        val y0 = Kit.H - BAR
        Kit.fill.color = PANEL; c.drawRect(0f, y0, Kit.W, Kit.H, Kit.fill)
        Kit.fill.color = 0x22FFFFFF; c.drawRect(0f, y0, Kit.W, y0 + 2, Kit.fill)
        val items = listOf("Home" to "Home", "Search" to "Search", "Libraries" to "List", "Settings" to "Gear")
        val w = Kit.W / items.size
        items.forEachIndexed { k, (name, icon) ->
            val idx = tabs.indexOfFirst { it.name == name }
            val here = if (name == "Libraries") libPage != null || tabs.getOrNull(cur)?.lib != null || tabs.getOrNull(cur)?.pin?.isNotEmpty() == true || tabs.getOrNull(cur)?.name == "Playlists" else idx == cur && libPage == null
            val col = if (here) Kit.LIME else Kit.DIM
            val cx = w * k + w / 2
            Icons.draw(c, icon, cx, y0 + 52, col, .9f)
            val p = if (here) Kit.small.also { it.color = Kit.LIME } else Kit.small
            c.drawText(name, cx - p.measureText(name) / 2, y0 + 112, p); Kit.small.color = Kit.DIM
            CanvasScreen.hit(c, w * k, y0, w, BAR, false) { top = -1; act.stopTyping(); if (open) shut(); if (name == "Libraries") { libPage = LibsBody(); invalidate() } else if (idx >= 0) { libPage = null; go(idx) } }
        }
    }
    override fun drag(dx: Float, dy: Float, x: Float, y: Float) = !open && body?.drag(dx, dy, x, y) == true
    override fun fling(vx: Float, vy: Float, x: Float, y: Float) { if (!open) body?.fling(vx, vy, x, y) }
    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        val n0 = s0()
        // Phones held upright get a tab bar along the bottom; the page is drawn above it.
        val bar = App.phone && Kit.portrait
        val fullH = Kit.H
        if (bar) { Kit.H = fullH - BAR; c.save(); c.clipRect(0f, 0f, Kit.W, Kit.H) }
        var busy = body?.draw(c, dt, now, !open && top < 0) ?: false
        if (bar) { c.restore(); Kit.H = fullH }
        // Clicking on the page itself leaves the top icons.
        for (k in n0 until clickAreas.size) { val f0 = clickAreas[k].focus; clickAreas[k].focus = { top = -1; f0() } }
        busy = slide.step(dt) or my.step(dt) || busy
        if (bar) {
            // Phones upright: logo on the left (Home), refresh and the person watching on the right; the phone's own clock is above.
            Kit.fill.color = Kit.BG; c.drawRect(0f, 0f, Kit.W, 104f, Kit.fill)
            Logo.full(c, Kit.M, 30f, 44f)
            if (!open) CanvasScreen.hit(c, Kit.M - 10, 10f, 220f, 84f, false) { libPage = null; tabs.indexOfFirst { it.name == "Home" }.let { if (it >= 0) go(it) } }
            val ax = Kit.W - Kit.M - 30; val ay = 52f
            Avatar.draw(c, ax, ay, 30f, Kit.TEXT) { invalidate() }
            if (!open) CanvasScreen.hit(c, ax - 44, ay - 44, 88f, 88f, false) { tabs.firstOrNull()?.press?.invoke() }
            val rx = ax - 100
            Icons.draw(c, "Refresh", rx, ay, Kit.DIM, .85f)
            if (!open) CanvasScreen.hit(c, rx - 44, ay - 44, 88f, 88f, false) { (body as? HomeBody)?.freshen(); say("Refreshing") }
        } else {
        if (!open) CanvasScreen.hit(c, Kit.M - 20, 20f, 80f, 80f, false) { pop() }
        val name = tabs.getOrNull(cur)?.name ?: ""
        c.drawText("☰", Kit.M, 73f, Kit.tab); c.drawText(name, Kit.M + 52, 73f, Kit.tabOn)
        val cal = Calendar.getInstance()
        val clock = Kit.hm(cal)
        val cx = Kit.W - Kit.M - Kit.tabOn.measureText(clock)
        c.drawText(clock, cx, 73f, Kit.tabOn)
        for (k in 0..1) {
            val x = cx - 60 - (1 - k) * 84f; val on = top == k && !open
            if (!open) CanvasScreen.hit(c, x - 34, 28f, 68f, 68f) { top = k }
            if (on) { Kit.fill.color = Kit.LIME; c.drawCircle(x, 62f, 32f, Kit.fill) }
            Icons.draw(c, if (k == 0) "Refresh" else "Gear", x, 62f, if (on) Kit.INK else Kit.DIM, .85f)
            if (on) { val t = if (k == 0) "Refresh" else "Settings"; c.drawText(t, x - Kit.small.measureText(t) / 2, 124f, Kit.small) }
        }
        Music.now?.let { m ->
            if (m !== noteOf) { noteOf = m; note = Kit.cut("♪  ${m.title}", Kit.bodyDim, 640f) }
            c.drawText(note, cx - 250 - Kit.bodyDim.measureText(note), 72f, Kit.bodyDim)
        }
        }
        if (error.isNotEmpty()) c.drawText(error, Kit.M, 560f, Kit.body)
        if (bar) drawBar(c)
        val f = slide.v
        if (f > .01f) {
            Kit.fill.color = ((f * 240).toInt() shl 24); c.drawRect(0f, 0f, Kit.W, Kit.H, Kit.fill)
            if (open) CanvasScreen.hit(c, 0f, 0f, Kit.W, Kit.H, false) { shut() }
            c.save(); c.translate((f - 1) * (DW + 40), 0f)
            Kit.fill.color = PANEL; c.drawRect(0f, 0f, DW, Kit.H, Kit.fill)
            if (open) CanvasScreen.hit(c, 0f, 0f, DW, Kit.H, false) { }
            // soft edge instead of a hard line
            for (k in 0 until 4) { Kit.fill.color = (0x16 - k * 5 shl 24); c.drawRect(DW + k * 8f, 0f, DW + k * 8f + 8, Kit.H, Kit.fill) }
            Logo.full(c, Kit.M - 16, 52f, 38f)
            c.save(); c.clipRect(0f, 116f, DW, FOOT)
            val x0 = Kit.M - 24; val w = DW - x0 - 36
            for (i in tabs.indices) {
                val y = ty(i) - my.v
                if (y < 40 || y > FOOT) continue
                val t = tabs[i]
                if (t.label.isNotEmpty()) c.drawText(t.label, Kit.M - 4, y - 18, Kit.small)
                val on = i == hover; val here = i == cur
                if (open) CanvasScreen.hit(c, x0, y, w, 60f) { hover = i }
                if (on) Kit.round(c, x0, y, w, 60f, 30f, Kit.LIME)
                else if (here) Kit.round(c, x0, y, w, 60f, 30f, 0x1FFFFFFF)
                val col = if (on) Kit.INK else if (here) Kit.LIME else Kit.DIM
                if (t.icon == "Avatar") Avatar.draw(c, Kit.M + 14, y + 30, 22f, col) { invalidate() }
                else if (t.icon.isNotEmpty()) Icons.draw(c, t.icon, Kit.M + 14, y + 30, col, .78f)
                val name = Kit.cut(if (moving && on) "↕  ${t.name}" else t.name, Kit.tabOn, w - 110)
                c.drawText(name, Kit.M + 54, y + 41, if (on) Kit.btnOn else if (here) Kit.tabOn else Kit.tab)
            }
            // More below than fits: fade the last row out rather than cutting it through the middle of the words.
            // Scrolled down: rows slide away under the logo through a fade, not cut in half.
            if (my.v > 1f) for (k in 0 until 6) { Kit.fill.color = ((6 - k) * 40 shl 24) or (PANEL and 0xFFFFFF); c.drawRect(0f, 116f + k * 10f, DW, 126f + k * 10f, Kit.fill) }
            if (tabs.isNotEmpty() && ty(tabs.size - 1) - my.v + 60f > FOOT) for (k in 0 until 6) { Kit.fill.color = ((k + 1) * 40 shl 24) or (PANEL and 0xFFFFFF); c.drawRect(0f, FOOT - 60f + k * 10f, DW, FOOT - 50f + k * 10f, Kit.fill) }
            c.restore()
            val tip = if (moving) "Up and Down move it, OK when done" else if (tabs[hover].lib != null) "☰  Move or hide" else if (tabs[hover].pin.isNotEmpty()) "☰  Unpin" else ""
            if (tip.isNotEmpty()) { Kit.fill.color = 0x1AFFFFFF; c.drawRect(Kit.M - 4, FOOT + 4, DW - 40, FOOT + 6, Kit.fill); c.drawText(tip, Kit.M - 4, 1044f, Kit.bodyDim) }
            c.restore()
        }
        return busy
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        if (error.isNotEmpty() && isPlay(code)) { load(); return true }
        if (error.isNotEmpty() && isOk(code) && sections.isEmpty()) { if (ev.repeatCount == 0) act.push(SetupScreen(act)); return true }
        if (open && moving) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> shiftLib(-1)
                KeyEvent.KEYCODE_DPAD_DOWN -> shiftLib(1)
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {}
                else -> if (isOk(code) || code == KeyEvent.KEYCODE_MENU) { if (ev.repeatCount == 0) moving = false } else return false
            }
            follow()
            return true
        }
        if (open) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> if (hover > 0) hover--
                KeyEvent.KEYCODE_DPAD_DOWN -> if (hover < tabs.size - 1) hover++
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (ev.repeatCount == 0) go(hover)
                KeyEvent.KEYCODE_MENU -> if (ev.repeatCount == 0) { val t = tabs.getOrNull(hover); if (t != null && t.pin.isNotEmpty()) openMenu(t.name, listOf("Unpin from the side menu"), 0) { Pinned.remove(t.pin); repin(); hover = hover.coerceAtMost(tabs.size - 1); say("Unpinned") } else libMenu() }
                KeyEvent.KEYCODE_DPAD_LEFT -> {}
                else -> if (isOk(code)) { if (ev.repeatCount == 0) go(hover) } else return false
            }
            follow()
            return true
        }
        if (top >= 0) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (top > 0) top--
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (top < 1) top++
                KeyEvent.KEYCODE_DPAD_DOWN -> { top = -1; body?.enter() }
                KeyEvent.KEYCODE_DPAD_UP -> {}
                else -> if (isOk(code)) { if (ev.repeatCount == 0) { val k = top; top = -1; if (k == 0) refresh() else go(tabs.indexOfFirst { it.name == "Settings" }) } } else return false
            }
            return true
        }
        if (body?.key(code, ev) == true) return true
        if (code == KeyEvent.KEYCODE_DPAD_UP && ev.repeatCount == 0) { top = 0; return true }
        if (code == KeyEvent.KEYCODE_DPAD_LEFT && ev.repeatCount == 0) { pop(); return true }
        return code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_DOWN
    }

    /** Fetches the page again from Plex. */
    private fun refresh() {
        load()
        val t = tabs.getOrNull(cur) ?: return
        val h = t.body as? HomeBody
        if (h != null) h.freshen() else if (t.body != null) { t.body = null; body?.show() }
        say("Refreshing")
    }

    override fun back(): Boolean {
        invalidate()
        if (top >= 0) { top = -1; body?.enter(); return true }
        if (moving) { moving = false; return true }
        if (!open && App.phone && Kit.portrait) {
            // Phones: Back goes library → Libraries list → Home → out, with no side menu.
            if (body?.back() == true) return true
            val t = tabs.getOrNull(cur)
            if (libPage != null) { libPage = null; go(H); return true }
            if (t != null && (t.lib != null || t.pin.isNotEmpty() || t.name == "Playlists")) { libPage = LibsBody(); return true }
            if (cur != H) { go(H); return true }
            return false
        }
        if (!open) { if (body?.back() == true) return true; pop(); return true }
        if (cur != H) { go(H); return true }
        return false
    }

    companion object { /** Home's place in the menu: after the person and Search. */ const val H = 2; const val DW = 500f; const val FOOT = 1000f; const val IH = 66f; private const val PANEL = 0xFF0E1518.toInt() }
}

/** A whole library, collection or actor: loads pages as you reach them. */
class GridBody(s: CanvasScreen, private val title: String, private val section: Item?, private val fixed: String, private val topY: Float = 110f, private val list: String = "", m: Int = 0, private val photo: String = "", private val bio: String = "") : Body(s) {
    /** An actor's page: their life story under the name (Bio), opened in full with OK. */
    private var info: Bio.Info? = null; private var blurb: StaticLayout? = null
    private var reading: StaticLayout? = null; private val readY = Glide()
    private val bioOn get() = blurb != null
    /** Actor pages opened from a cast list get a big header (photo, name, born line, bio) that scrolls away with the posters. */
    private val big get() = bio.isNotEmpty()
    /** A page opened from the side menu: its name is already in the bar at the top. */
    private val inTab get() = topY >= 100f
    private val bioX get() = Kit.M + 260
    private val bioW get() = (Kit.W - bioX - Kit.M).toInt()
    /** 0 films and shows, 1 music (picture libraries have their own page, PicsBody) */
    private val mode = when (section?.type) { "artist" -> 1; null -> m; else -> 0 }
    private val cols get() = Kit.COLS; private val rowH = if (mode == 0) Kit.PH + 110f else Kit.PW + 110f; private val pageSize = 70
    private var items = arrayOfNulls<Item>(0)
    private var loaded = false
    private val asked = HashSet<Int>()
    private var gen = 0
    private var sel = 0; private var prev = -1; private var f = 1f
    private val sy = Glide()
    private var zone = 1                 // 0 chips, 1 grid, 2 letters
    private var chip = 0
    private var sort = if (section == null) 0 else P.getInt("sort" + section.key, 0)
    private var unseen = false
    private var genre: Item? = null; private var genres: List<Item> = emptyList()
    private var collections = false
    private class Filter(val name: String, val opts: List<Pair<String, String>>) { var on = 0 }
    private val filters: List<Filter> = if (section == null || mode != 0) emptyList() else {
        val y = Calendar.getInstance().get(Calendar.YEAR); val any = "Any" to ""
        val l = ArrayList<Filter>()
        l.add(Filter("Picture", if (section.type == "show") listOf(any, "4K" to "&resolution=4k") else listOf(any, "4K" to "&resolution=4k", "HDR" to "&hdr=1", "Dolby Vision" to "&dovi=1")))
        l.add(Filter("Year", listOf(any, "This year" to "&year=$y", "Last 3 years" to "&year%3E=${y - 2}") + (y / 10 * 10 downTo 1950 step 10).map { "${it}s" to "&year%3E=$it&year%3C=${it + 9}" } + listOf("Older" to "&year%3C=1949")))
        l.add(Filter("Rating", listOf(any) + (9 downTo 5).map { "$it and up" to "&audienceRating%3E=$it" }))
        if (section.type == "movie") l.add(Filter("Length", listOf(any, "Under 90 minutes" to "&duration%3C=5400000", "Under 2 hours" to "&duration%3C=7200000", "Over 2 hours" to "&duration%3E=7200000")))
        l.add(Filter("Age", listOf(any) + listOf("U", "PG", "12", "15", "18").map { it to "&contentRating=$it,gb%2F$it" + if (it == "12") ",12A,gb%2F12A" else "" }))
        l
    }
    private val filtered get() = filters.count { it.on > 0 }
    private var letters: List<Item> = emptyList(); private var letter = 0
    private var lastMove = 0L; private var letterW = FloatArray(0)
    private val sorts = if (mode == 1) listOf("Artists" to "type=8&sort=titleSort", "Albums" to "type=9&sort=titleSort", "Albums just added" to "type=9&sort=addedAt:desc", "Newest albums" to "type=9&sort=originallyAvailableAt:desc", "Albums played most" to "type=9&sort=viewCount:desc")
    else if (section?.type == "show")
        listOf("A to Z" to "titleSort", "Newest episodes" to "episode.addedAt:desc", "Newest shows" to "originallyAvailableAt:desc", "Best rated" to "audienceRating:desc")
    else listOf("A to Z" to "titleSort", "Just added" to "addedAt:desc", "Newest releases" to "originallyAvailableAt:desc", "Best rated" to "audienceRating:desc")
    private val nudge = Runnable { s.invalidate() }

    private val path: String get() {
        val x = section ?: return if (mine) MyList.path else fixed
        if (mode == 1) return "/library/sections/${x.key}/all?${sorts[sort].second}&${Plex.LITER}" + (genre?.let { "&genre=${it.key}" } ?: "")
        if (collections) return "/library/sections/${x.key}/collections?sort=titleSort&${Plex.LITER}"
        val t = if (x.type == "show") 2 else 1
        var p = "/library/sections/${x.key}/all?type=$t&sort=${sorts[sort].second}&${Plex.LITER}"
        if (unseen) p += if (t == 2) "&unwatchedLeaves=1" else "&unwatched=1"
        genre?.let { p += "&genre=${it.key}" }
        for (f in filters) p += f.opts[f.on].second
        return p
    }

    override fun show() {
        if (mine && loaded && path != mineAsked) reload()
        else if (!loaded && asked.isEmpty()) reload() else if (loaded) refreshVisible()
        if (bio.isNotEmpty() && info == null) Bio.get(bio) { i -> info = i; if (i.text.isNotEmpty()) blurb = preview(i.text); s.invalidate() }
        if (section != null && mode == 0 && genres.isEmpty()) Plex.cached("/library/sections/${section.key}/genre") { genres = it.items }
    }

    private fun reload() {
        gen++; asked.clear(); loaded = false; items = arrayOfNulls(0); sel = 0; sy.jump(0f); letters = emptyList()
        fetch(0)
        if (section != null && sort == 0 && !unseen && genre == null && !collections && filtered == 0)
            Plex.cached("/library/sections/${section.key}/firstCharacter") { letters = it.items; letterW = FloatArray(it.items.size) { k -> Kit.small.measureText(it.items[k].title) }; s.invalidate() }
        s.invalidate()
    }

    private val person get() = path.startsWith("/library/people/")
    /** My list pinned to the side menu: read afresh each time, in the list's own order. */
    private val mine get() = fixed == MyList.LIVE
    private var mineAsked = ""
    private fun fetch(p: Int) {
        if ((person || mine) && p > 0) return
        if (mine) { mineAsked = path; if (path.isEmpty()) { items = arrayOfNulls(0); loaded = true; s.invalidate(); return } }
        if (!asked.add(p)) return
        val g = gen
        val done = { r: Page ->
            if (g == gen) {
                if (items.size != r.total) { items = items.copyOf(r.total); sel = sel.coerceIn(0, (r.total - 1).coerceAtLeast(0)) }
                if (person) r.items.forEach { x -> x.yearLine = true }
                (if (person) Plex.newestFirst(r.items) else if (mine) MyList.ids.let { o -> r.items.sortedBy { o.indexOf(it.id) } } else r.items).forEachIndexed { i, x -> val k = p * pageSize + i; if (k < items.size) items[k] = x }
                loaded = true; s.invalidate()
            }
        }
        // An actor's titles come in one go so they can be put newest first.
        val u = if (mine) path else if (person) "$path&X-Plex-Container-Start=0&X-Plex-Container-Size=1000" else "$path&X-Plex-Container-Start=${p * pageSize}&X-Plex-Container-Size=$pageSize"
        val bad = { _: Exception -> if (g == gen) asked.remove(p); Unit }
        if (p == 0) Plex.cached(u, bad, done) else Plex.load(u, bad, done)
    }

    /** After watching something: re-ask for the page you are on so ticks are right. */
    private fun refreshVisible() { val p = sel / pageSize; asked.remove(p); fetch(p) }

    private val chips: List<String> get() {
        if (mode == 1 && section != null) return listOf("Show: ${sorts[sort].first}", if (genre != null) "${genre!!.title}  ✕" else "Genre", if (genre != null) "Shuffle these" else "Shuffle everything", "Playlists")
        if (section == null) return if (list.isEmpty()) emptyList() else listOf("Carry on", "Play from the start", "Shuffle")
        return if (collections) listOf("Collections  ✕") else listOf("Sort: ${sorts[sort].first}", if (unseen) "Not seen  ✕" else "Not seen", if (genre != null) "${genre!!.title}  ✕" else "Genre", if (filtered > 0) "Filters: $filtered" else "Filters", "Collections", "Play something")
    }

    /** Where the posters start; an actor's page leaves room under their round picture. */
    private val gridTop get() = if (big) topY + HDR else topY + 96 + (if (photo.isNotEmpty()) 44f else 16f)
    private val HDR = 380f

    /** The bio's first four lines as one paragraph, cut at a word with a single "…" (never "…."). */
    private fun preview(t: String): StaticLayout {
        val one = t.replace(Regex("\\s*\n+\\s*"), " ").trim()
        val l = Kit.para(one, Kit.body, bioW, 4)
        val last = l.lineCount - 1
        if (last < 0 || l.getEllipsisCount(last) == 0) return l
        var end = l.getLineStart(last) + l.getEllipsisStart(last)
        end = one.lastIndexOf(' ', end).let { if (it > l.getLineStart(last)) it else end }
        val cut = one.substring(0, end).trimEnd(' ', '.', ',', ';', ':', '-', '–') + "…"
        return Kit.para(cut, Kit.body, bioW, 4)
    }

    /** The actor's header, moved up by the posters' scroll. */
    private fun drawHeader(c: Canvas, focused: Boolean) {
        val y0 = topY - sy.v
        if (y0 + HDR < 0) return
        val d = 220f
        val p = Img.get(Img.key(photo, d.toInt(), d.toInt()))
        if (p != null) { c.save(); c.translate(Kit.M, y0 + 10); Kit.pic.alpha = 255; Kit.pic.shader = p.shader; c.drawCircle(d / 2, d / 2, d / 2, Kit.pic); c.restore() }
        else { Kit.fill.color = Kit.SURF2; c.drawCircle(Kit.M + d / 2, y0 + 10 + d / 2, d / 2, Kit.fill); val n = title.take(1); c.drawText(n, Kit.M + d / 2 - Kit.title.measureText(n) / 2, y0 + 10 + d / 2 + 20, Kit.title) }
        c.drawText(Kit.cut(title, Kit.title, bioW.toFloat()), bioX, y0 + 62, Kit.title)
        info?.line?.takeIf { it.isNotEmpty() }?.let { c.drawText(Kit.cut(it, Kit.bodyDim, bioW.toFloat()), bioX, y0 + 112, Kit.bodyDim) }
        blurb?.let { b ->
            val by = y0 + 140f
            if (focused && zone == 0) { Kit.round(c, bioX - 18f, by - 12, bioW + 36f, b.height + 24f, 14f, Kit.SURF2); Kit.ring.color = Kit.FOCUS; c.drawRoundRect(bioX - 18f, by - 12, bioX + bioW + 18f, by + b.height + 12, 14f, 14f, Kit.ring) }
            c.save(); c.translate(bioX, by); b.draw(c); c.restore()
            CanvasScreen.hit(c, bioX - 18f, by - 12, bioW + 36f, b.height + 24f) { zone = 0 }
        }
        if (loaded) c.drawText(count, Kit.M, y0 + HDR - 34, Kit.head)
    } 

    override fun draw(c: Canvas, dt: Float, now: Long, focused: Boolean): Boolean {
        var x = Kit.M
        val cy = topY + 12
        if (big) drawHeader(c, focused)
        else if (photo.isNotEmpty()) {
            // An actor's page: their picture beside the name.
            val p = Img.get(Img.key(photo, 72, 72))
            if (p != null) { c.save(); c.translate(x, cy - 4); Kit.pic.alpha = 255; Kit.pic.shader = p.shader; c.drawCircle(36f, 36f, 36f, Kit.pic); c.restore() }
            else { Kit.fill.color = Kit.SURF2; c.drawCircle(x + 36, cy + 32, 36f, Kit.fill) }
            x += 92
        }
        if (section == null && !big && !inTab) { val t = Kit.cut(title, Kit.head, if (chips.isEmpty() && list.isEmpty()) 1300f else 800f); c.drawText(t, x, cy + 44, Kit.head); x += Kit.head.measureText(t) + 30 }
        chips.forEachIndexed { i, t -> val w = Kit.pill(c, t, x, cy, focused && zone == 0 && chip == i, false, 58f); CanvasScreen.hit(c, x, cy, w, 58f) { zone = 0; chip = i }; x += w + 16 }
        if (loaded && !big) { val cx = if (x == Kit.M) x else x + 14; c.drawText(Kit.cut(count, Kit.small, Kit.W - cx - Kit.M), cx, cy + 40, Kit.small) }
        val top = gridTop
        var busy = sy.step(dt, 14f)
        if (f < 1f) { f = (f + dt * 8).coerceAtMost(1f); busy = true }
        if (loaded && items.isEmpty()) c.drawText(if (mine) "Nothing on your list. Choose Add to My list on any film or show." else "Nothing here", Kit.M, top + 80, Kit.bodyDim)
        // While a direction is held, cards fly past: don't fetch pictures nobody will see.
        val rush = now - lastMove < 130 && holding
        if (rush) { App.ui.removeCallbacks(nudge); App.ui.postDelayed(nudge, 150) }
        c.save(); c.clipRect(0f, if (big) 0f else top - 25, Kit.W, Kit.H)
        val a = (if (big) ((sy.v - top) / rowH).toInt() else ((sy.v + 24) / rowH).toInt()).coerceAtLeast(0); val b = ((sy.v + Kit.H - top) / rowH).toInt()
        for (r in a..b) for (k in 0 until cols) {
            val i = r * cols + k
            if (i >= items.size) break
            if (focused && zone == 1 && i == sel) continue
            busy = cell(c, i, top, if (focused && zone == 1 && i == prev) 1 - f else 0f, !rush, now) || busy
        }
        if (focused && zone == 1 && sel < items.size) busy = cell(c, sel, top, f, !rush, now) || busy
        c.restore()
        if (!rush && loaded) {
            for (r in b + 1..b + 2) for (k in 0 until cols) items.getOrNull(r * cols + k)?.let { Img.prefetch(it.posterKey) }
            val ahead = (b + 5) * cols
            if (ahead < items.size && items[ahead] == null) fetch(ahead / pageSize)
        }
        if (letters.isNotEmpty()) {
            val n = letters.size; val lh = minOf(32f, 830f / n)
            var here = 0; var sum = 0
            for (i in 0 until n) { if (sel >= sum) here = i; sum += letters[i].size }
            if (zone != 2) letter = here
            for (i in 0 until n) {
                val y = top + 20 + i * lh; val on = i == letter
                if (on && zone == 2 && focused) Kit.round(c, 1852f, y - 24, 44f, 32f, 8f, Kit.LIME)
                val p = if (on && zone == 2 && focused) Kit.badge else if (on) Kit.label else Kit.small
                val t = letters[i].title; c.drawText(t, 1874f - letterW[i] / 2, y, p)
            }
        }
        reading?.let { r -> busy = readY.step(dt) || busy; drawReading(c, r) }
        return busy
    }

    private fun drawReading(c: Canvas, r: StaticLayout) {
        Kit.fill.color = 0xD0000000.toInt(); c.drawRect(0f, 0f, Kit.W, Kit.H, Kit.fill)
        CanvasScreen.hit(c, 0f, 0f, Kit.W, Kit.H, false) { reading = null }
        val w = minOf(1400f, Kit.W - 80f); val h = (r.height + 230f).coerceAtMost(minOf(940f, Kit.H - 160f)); val x = (Kit.W - w) / 2; val y = (Kit.H - h) / 2
        Kit.round(c, x, y, w, h, 24f, Kit.SURF)
        c.drawText(Kit.cut(title, Kit.head, w - 140), x + 80, y + 86, Kit.head)
        val top = y + 120; val bottom = y + h - 70
        c.save(); c.clipRect(x, top, x + w, bottom); c.translate(x + 80, top + 10 - readY.v); r.draw(c); c.restore()
        val more = r.height > bottom - top - 10
        val hint = if (more) "Up and Down to scroll      Back to close" else "Back or OK to close"
        c.drawText(hint, x + w - 80 - Kit.small.measureText(hint), y + h - 30, Kit.small)
    }

    private fun openBio() {
        val i = info ?: return
        val t = if (i.line.isEmpty()) i.text else i.line + "\n\n" + i.text
        reading = Kit.para(t, Kit.body, (minOf(1400f, Kit.W - 80f) - 160f).toInt(), 400); readY.jump(0f); s.invalidate()
    }

    private val count: String get() {
        val n = items.size
        val w = if (mode == 0) "title" else if (section == null) "playlist" else if (sort == 0) "artist" else "album"
        if (person) return "$n in your library"
        return if (n == 1) "1 $w" else String.format("%,d %ss", n, w)
    }
    private var holding = false

    private fun cell(c: Canvas, i: Int, top: Float, foc: Float, load: Boolean, now: Long): Boolean {
        val gap = if (cols > 1) ((Kit.W - 2 * Kit.M - cols * Kit.PW) / (cols - 1)).coerceIn(24f, 60f) else 24f
        val x0 = maxOf(Kit.M, (Kit.W - cols * Kit.PW - (cols - 1) * gap) / 2)
        val x = x0 + (i % cols) * (Kit.PW + gap); val y = top + (i / cols) * rowH - sy.v
        val it = items[i]
        CanvasScreen.hit(c, x, y, Kit.PW.toFloat(), (if (mode == 0) Kit.PH else Kit.PW).toFloat()) { zone = 1; if (sel != i) { prev = sel; sel = i; f = 0f } }
        if (it == null) { if (load) fetch(i / pageSize); Kit.round(c, x, y, Kit.PW.toFloat(), (if (mode == 0) Kit.PH else Kit.PW).toFloat(), 10f, if (foc > .5f) Kit.SURF2 else Kit.SURF); return false }
        return Kit.card(c, it, x, y, false, if (App.touch) 0f else foc, load, now)
    }

    private fun go(t: Int) {
        if (items.isEmpty()) return
        val n = t.coerceIn(0, items.size - 1)
        if (n == sel) return
        prev = sel; sel = n; f = 0f
        val far = kotlin.math.abs(n - prev) > cols * 6
        val rows = (items.size - 1) / cols + 1
        sy.to = if (big) { val r = sel / cols; if (r == 0) 0f else (HDR + r * rowH - 20f).coerceAtMost((topY + HDR + rows * rowH + 20f - Kit.H).coerceAtLeast(0f)) }
        else ((sel / cols) * rowH - 20f).coerceIn(0f, (rows * rowH - (Kit.H - gridTop)).coerceAtLeast(0f))
        if (far) sy.jump(sy.to)
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        holding = ev.repeatCount > 2; lastMove = SystemClock.uptimeMillis()
        reading?.let { r ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> readY.to = (readY.to - 140f).coerceAtLeast(0f)
                KeyEvent.KEYCODE_DPAD_DOWN -> readY.to = (readY.to + 140f).coerceAtMost((r.height - 600f).coerceAtLeast(0f))
                else -> if (CanvasScreen.isOk(code) && ev.repeatCount == 0) reading = null
            }
            return true
        }
        if (zone == 0 && bioOn) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> { zone = 1; f = 0f }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {}
                else -> if (CanvasScreen.isOk(code)) { if (ev.repeatCount == 0) openBio() } else return false
            }
            return true
        }
        if (zone == 0) return chipKey(code, ev)
        if (zone == 2) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BACK -> { zone = 1; f = 0f }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    letter = (letter + if (code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1).coerceIn(0, letters.size - 1)
                    var sum = 0; for (i in 0 until letter) sum += letters[i].size
                    go(sum)
                }
                else -> if (CanvasScreen.isOk(code)) { zone = 1; f = 0f } else return code == KeyEvent.KEYCODE_DPAD_RIGHT
            }
            return true
        }
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (sel % cols > 0) go(sel - 1) else return ev.repeatCount > 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (sel % cols < cols - 1 && sel < items.size - 1) go(sel + 1) else if (letters.isNotEmpty() && ev.repeatCount == 0) zone = 2
            KeyEvent.KEYCODE_DPAD_UP -> if (sel >= cols) go(sel - cols) else { if (chips.isEmpty() && !bioOn || ev.repeatCount > 0) return ev.repeatCount > 0; zone = 0 }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel / cols < (items.size - 1) / cols) go(sel + cols)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_PAGE_DOWN -> go(sel + cols * 2)
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_PAGE_UP -> go(sel - cols * 2)
            else -> {
                val i = items.getOrNull(sel) ?: return false
                if (ev.repeatCount > 0) return CanvasScreen.isOk(code) || CanvasScreen.isPlay(code)
                if (code == KeyEvent.KEYCODE_MENU) act.quick(s, i, null) { if (mine) reload() else refreshVisible() }
                else if (CanvasScreen.isOk(code)) { if (list.isNotEmpty()) playFrom(i) else act.open(i) }
                else if (CanvasScreen.isPlay(code)) { if (list.isNotEmpty()) playFrom(i) else act.playAny(i) }
                else return false
            }
        }
        return true
    }

    private fun mediaChip() {
        val x = section ?: return
        when (chip) {
            0 -> s.openMenu("Show", sorts.map { it.first }, sort) { if ((it == 0) != (sort == 0)) genre = null; sort = it; P.edit().putInt("sort" + x.key, it).apply(); reload() }
            1 -> if (genre != null) { genre = null; reload() } else Plex.load("/library/sections/${x.key}/genre?type=${if (sort == 0) 8 else 9}", { s.say("Can't reach Plex") }) { p ->
                if (p.items.isEmpty()) s.say("There aren't any") else s.openMenu("Genre", p.items.map { it.title }, 0) { genre = p.items[it]; reload() }
            }
            2 -> Music.load(s, "/library/sections/${x.key}/all?type=10&sort=random&${Plex.MEDIA}&X-Plex-Container-Start=0&X-Plex-Container-Size=500" + (genre?.let { "&${if (sort == 0) "artist" else "album"}.genre=${it.key}" } ?: ""), true)
            3 -> act.push(GridScreen(act, "Music playlists", "/playlists?playlistType=audio&sort=titleSort", "", 1))
        }
    }

    private fun playFrom(i: Item) = act.playList(list, from = i.id, s = s)

    private fun filterMenu() {
        val l = filters.map { "${it.name}: ${it.opts[it.on].first}" } + if (filtered > 0) listOf("Clear filters") else emptyList()
        s.openMenu("Filters", l, 0) { k ->
            val f = filters.getOrNull(k)
            if (f == null) { filters.forEach { it.on = 0 }; reload() }
            else s.openMenu(f.name, f.opts.map { it.first }, f.on) { f.on = it; reload() }
        }
    }

    private fun chipKey(code: Int, ev: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (chip > 0) chip-- else return ev.repeatCount > 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (chip < chips.size - 1) chip++
            KeyEvent.KEYCODE_DPAD_DOWN -> { zone = 1; f = 0f }
            KeyEvent.KEYCODE_DPAD_UP -> return false
            else -> {
                if (!CanvasScreen.isOk(code) || ev.repeatCount > 0) return CanvasScreen.isOk(code)
                if (mode != 0) { mediaChip(); return true }
                if (list.isNotEmpty()) { act.playList(list, shuffle = chip == 2, carryOn = chip == 0, s = s); return true }
                if (collections) { collections = false; chip = 4; reload(); return true }
                when (chip) {
                    0 -> s.openMenu("Sort", sorts.map { it.first }, sort) { sort = it; P.edit().putInt("sort" + section!!.key, it).apply(); reload() }
                    1 -> { unseen = !unseen; reload() }
                    2 -> if (genre != null) { genre = null; reload() } else s.openMenu("Genre", genres.map { it.title }, 0) { genre = genres.getOrNull(it); reload() }
                    3 -> filterMenu()
                    4 -> { collections = true; chip = 0; reload() }
                    5 -> act.roll(path.replace("sort=${sorts[sort].second}", "sort=random") + if (unseen) "" else if (section!!.type == "show") "&unwatchedLeaves=1" else "&unwatched=1")
                }
            }
        }
        return true
    }

    override fun held(): Item? = if (zone == 1 && mode == 0) items.getOrNull(sel) else null

    override fun back(): Boolean {
        if (reading != null) { reading = null; s.invalidate(); return true }
        if (zone == 2) { zone = 1; return true }
        if (zone == 1 && sel >= cols * 3) { go(0); return true }
        return false
    }
}

class GridScreen(a: MainActivity, title: String, path: String, list: String = "", mode: Int = 0, photo: String = "", bio: String = "") : CanvasScreen(a) {
    private val g = GridBody(this, title, null, path, 40f, list, mode, photo, bio)
    override fun onShow() { super.onShow(); g.show() }
    override fun paint(c: Canvas, dt: Float, now: Long) = g.draw(c, dt, now, true)
    override fun key(code: Int, ev: KeyEvent) = g.key(code, ev) || code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
    override fun back() = g.back()
    override fun held() = g.held()
}

class SearchBody(s: CanvasScreen) : Body(s) {
    private val keys = ("abcdefghijklmnopqrstuvwxyz0123456789").map { it.toString() } + listOf("Space", "Delete", "Clear", "Request a film or show")
    private val kc = 6
    private var k = 0; private var q = ""
    private var res: List<Item> = emptyList()
    private var inRes = false; private var sel = 0; private var f = 1f
    private val sy = Glide(); private var gen = 0; private var busyQ = false
    private val cols = 5; private val rowH = 455f

    override fun enter() { inRes = false; if (App.touch && Kit.portrait) act.type(q) { t -> if (t != q) { q = t; run() } } }
    override fun held(): Item? = if (inRes) res.getOrNull(sel) else null

    private fun run() {
        val g = ++gen; val t = q
        busyQ = true
        App.io.execute {
            val r = if (Index.size > 0) Index.search(t) else if (t.length < 2) emptyList()
            else try { Plex.page("/library/search?query=${Plex.enc(t)}&limit=30&searchTypes=movies,tv").items.filter { it.type == "movie" || it.type == "show" } } catch (_: Exception) { emptyList() }
            App.ui.post { if (g == gen) { busyQ = false; res = r; sel = 0; sy.jump(0f); s.invalidate() } }
        }
    }

    // ---- Phones: a search box with the phone's keyboard, results three across underneath, scrolled by finger.
    private val coast = Coast(); private var maxY = 0f
    override fun drag(dx: Float, dy: Float, x: Float, y: Float): Boolean {
        if (!App.touch || !Kit.portrait || dy == 0f) return false
        act.stopTyping(); coast.v = 0f; sy.jump((sy.v - dy).coerceIn(0f, maxY)); return true
    }
    override fun fling(vx: Float, vy: Float, x: Float, y: Float) { if (App.touch && Kit.portrait && vy != 0f) coast.v = -vy }
    private fun drawPhone(c: Canvas, dt: Float, now: Long): Boolean {
        var busy = sy.step(dt) or coast.step(sy, dt, maxY)
        val fw = Kit.W - 2 * Kit.M
        Kit.round(c, Kit.M, 130f, fw, 84f, 42f, Kit.SURF)
        Icons.draw(c, "Search", Kit.M + 46, 172f, Kit.DIM, .7f)
        c.drawText(if (q.isEmpty()) "Films, shows or music" else Kit.cut(q, Kit.body, fw - 130), Kit.M + 90, 182f, if (q.isEmpty()) Kit.bodyDim else Kit.body)
        CanvasScreen.hit(c, Kit.M, 130f, fw, 84f, false) { act.type(q) { t -> if (t != q) { q = t; run() } } }
        val rq = "Request a film or show"
        val rw = Kit.btn.measureText(rq) + 56
        Kit.round(c, Kit.M, 236f, rw, 64f, 32f, Kit.SURF)
        c.drawText(rq, Kit.M + 28, 278f, Kit.btn)
        CanvasScreen.hit(c, Kit.M, 236f, rw, 64f, false) { if (q.trim().length < 2) s.say("Type its name first") else { act.stopTyping(); act.push(RequestScreen(act, q.trim())) } }
        if (q.isNotEmpty() && res.isEmpty()) c.drawText(if (busyQ) "Searching…" else "Not in your library. Request it above.", Kit.M, 360f, Kit.bodyDim)
        val step = Kit.PW + 24f; val per = ((fw + 24) / step).toInt().coerceAtLeast(2); val rh = Kit.PH + 110f
        val top = 330f
        c.save(); c.clipRect(0f, top, Kit.W, Kit.H)
        res.forEachIndexed { i, it ->
            val x = Kit.M + (i % per) * step; val y = top + 10 + (i / per) * rh - sy.v
            if (y + rh < top || y > Kit.H) return@forEachIndexed
            busy = Kit.card(c, it, x, y, false, 0f, true, now) || busy
            CanvasScreen.hit(c, x, y, Kit.PW.toFloat(), Kit.PH + 80f) { act.stopTyping(); inRes = true; sel = i }
        }
        c.restore()
        maxY = (((res.size + per - 1) / per) * rh + 40f - (Kit.H - top)).coerceAtLeast(0f)
        return busy
    }

    override fun draw(c: Canvas, dt: Float, now: Long, focused: Boolean): Boolean {
        if (App.touch && Kit.portrait) return drawPhone(c, dt, now)
        var busy = sy.step(dt)
        if (f < 1f) { f = (f + dt * 8).coerceAtMost(1f); busy = true }
        c.drawText(if (q.isEmpty()) "Type a film, show or music" else Kit.cut(q, Kit.head, 400f) + "|", Kit.M, 190f, if (q.isEmpty()) Kit.bodyDim else Kit.head)
        Kit.round(c, Kit.M, 212f, 420f, 4f, 2f, Kit.SURF2)
        for (i in keys.indices) {
            val x: Float; val y: Float; val w: Float
            if (i < 36) { x = Kit.M + (i % kc) * 71f; y = 240f + (i / kc) * 71f; w = 62f } else if (i == 39) { x = Kit.M; y = 240f + 7 * 71f + 10; w = 416f } else { x = Kit.M + (i - 36) * 142f; y = 240f + 6 * 71f; w = 132f }
            val on = focused && !inRes && i == k
            Kit.round(c, x, y, w, 62f, 12f, if (on) Kit.LIME else Kit.SURF)
            val p = if (on) Kit.btnOn else Kit.btn; val t = if (i < 36) keys[i].uppercase() else keys[i]
            c.drawText(t, x + (w - p.measureText(t)) / 2, y + 41, p)
        }
        if (q.isNotEmpty() && res.isEmpty()) c.drawText(if (busyQ) "Searching…" else "Not in Plex. Request it with the button on the left.", 580f, 190f, Kit.bodyDim)
        if (q.isEmpty()) {
            Icons.draw(c, "Search", 600f, 178f, Kit.DIM, 1f)
            c.drawText("Search your films, shows and music", 640f, 190f, Kit.head)
            c.drawText("Results appear as you type. Not here? Request it with the button on the left.", 580f, 240f, Kit.bodyDim)
        }
        c.save(); c.clipRect(540f, 110f, Kit.W, Kit.H)
        val a = (sy.v / rowH).toInt().coerceAtLeast(0); val b = ((sy.v + 950) / rowH).toInt()
        for (r in a..b) for (n in 0 until cols) {
            val i = r * cols + n
            val it = res.getOrNull(i) ?: break
            busy = Kit.card(c, it, 580f + n * 254f, 150f + r * rowH - sy.v, false, if (focused && inRes && i == sel) f else 0f, true, now) || busy
        }
        c.restore()
        return busy
    }

    private fun press() {
        when (val t = keys[k]) { "Space" -> if (q.isNotEmpty()) q += " "; "Delete" -> q = q.dropLast(1); "Clear" -> q = ""; keys[39] -> { if (q.trim().length < 2) s.say("Type its name first") else act.push(RequestScreen(act, q.trim())); return }; else -> q += t }
        run()
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        if (inRes) {
            val n = when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (sel % cols == 0) { inRes = false; return true } else sel - 1
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (sel % cols == cols - 1) sel else sel + 1
                KeyEvent.KEYCODE_DPAD_UP -> if (sel < cols) return false else sel - cols
                KeyEvent.KEYCODE_DPAD_DOWN -> if (sel / cols < (res.size - 1) / cols) minOf(sel + cols, res.size - 1) else sel
                else -> {
                    val i = res.getOrNull(sel) ?: return false
                    if (CanvasScreen.isOk(code)) { if (ev.repeatCount == 0) act.open(i); return true }
                    if (CanvasScreen.isPlay(code)) { if (ev.repeatCount == 0) act.playAny(i); return true }
                    if (code == KeyEvent.KEYCODE_MENU) { if (ev.repeatCount == 0) act.quick(s, i, null) {}; return true }
                    return false
                }
            }
            if (n in res.indices && n != sel) { sel = n; f = 0f; sy.to = ((sel / cols) * rowH - 60).coerceAtLeast(0f) }
            return true
        }
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (if (k < 36) k % kc > 0 else k in 37..38) k-- else return ev.repeatCount > 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (if (k < 36) k % kc < kc - 1 else k < 38) k++ else if (res.isNotEmpty()) { inRes = true; f = 0f }
            KeyEvent.KEYCODE_DPAD_UP -> if (k == 39) k = 36 else if (k >= 36) k = 30 + (k - 36) * 2 else if (k >= kc) k -= kc else return false
            KeyEvent.KEYCODE_DPAD_DOWN -> if (k < 30) k += kc else if (k < 36) k = 36 + (k - 30) / 2 else k = 39
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_MEDIA_REWIND -> { q = q.dropLast(1); run() }
            else -> {
                if (CanvasScreen.isOk(code)) { if (ev.repeatCount == 0 || keys[k] == "Delete") press(); return true }
                val u = ev.unicodeChar
                if (u != 0 && (u.toChar().isLetterOrDigit() || u == 32)) { q += u.toChar().lowercaseChar(); run() } else return false
            }
        }
        return true
    }
}
