package io.github.valix.vybe

import android.graphics.Canvas
import android.text.StaticLayout
import android.view.KeyEvent

/** Film, episode or show page. Draws at once from what the card already knew, then fills in. */
class DetailScreen(a: MainActivity, private var it: Item, private var wantSeason: String = "", private val reroll: (() -> Unit)? = null, private var wantEp: String = "") : CanvasScreen(a) {
    private val art = Backdrop(this)
    private var full: Item? = null
    private var buttons: List<Pair<String, () -> Unit>> = emptyList()
    private var zone = 0; private var btn = 0
    private var text: StaticLayout? = null; private var textFor: Any? = null
    /** The whole description, open in a panel in the middle of the screen. */
    private var reading: StaticLayout? = null; private var readTitle = ""; private val readY = Glide()
    private val cutOff get() = text?.let { t -> t.lineCount > 0 && t.getEllipsisCount(t.lineCount - 1) > 0 } ?: false
    private fun read(x: Item) {
        if (x.summary.isEmpty()) return
        readTitle = if (x.isEpisode) "S${x.parentIndex} · E${x.index}   ${x.title}" else x.grandTitle.ifEmpty { x.title }
        reading = Kit.para(x.summary, Kit.body, 1240, 400); readY.jump(0f); invalidate()
    }
    private var seasons: List<Item> = emptyList(); private var season = 0; private val seaX = Glide()
    private val eps = Strip("", true); private val epCache = HashMap<String, List<Item>>()
    private val cast = Strip("Cast", false)
    private val like = Strip("More like this", false)
    private var trailer: Item? = null
    private val py = Glide(); private val bx = Glide()
    private var extras = false
    private var pickedEp = false; private var media = 0
    private val seasonLoad = Runnable { loadSeason() }

    override fun onHide() { super.onHide(); Theme.stop() }
    override fun destroy() { super.destroy(); Theme.stop() }
    override fun onShow() {
        super.onShow()
        if (it.isShow && it.theme.isNotEmpty()) Theme.play(it.theme)
        art.aim(it.artKey, 0)
        rebuild()
        load()
    }

    private fun load() {
        Plex.load(Plex.full(it.id), { e -> say(if (e is Unauthorized) "Sign-in needed" else "Can't reach Plex") }) { p ->
            val n = p.items.firstOrNull() ?: return@load
            full = n; it = n
            if ((n.isShow || n.type == "season") && act.top === this) Theme.play(n.theme)
            if (n.isShow) n.onDeck?.let { d -> Plex.wakeId(d.id) } else Plex.wake(n)
            art.aim(n.artKey, 0)
            if (n.roles.isNotEmpty() && cast.items.isEmpty() && !n.isShow) cast.update(n.roles.take(20).map { r ->
                Item().apply { id = r.id; type = "person"; title = r.name; thumb = r.thumb; year = 0; contentRating = r.role }
            }, false)
            rebuild(); invalidate()
        }
        if (!extras && !it.isEpisode && it.type != "clip") {
            extras = true
            Plex.cached("/library/metadata/${it.id}/extras") { p -> trailer = p.items.firstOrNull { x -> x.subtype == "trailer" && x.media.isNotEmpty() }; rebuild(); invalidate() }
            Plex.cached("/library/metadata/${it.id}/similar?count=20&${Plex.LITER}") { p -> like.update(p.items.filter { x -> x.id != it.id }.take(20)); invalidate() }
        }
        if (it.isShow) Plex.cached("/library/metadata/${it.id}/children?excludeAllLeaves=1&${Plex.LITER}") { p ->
            val n = p.items.filter { s -> s.type == "season" }
            val first = seasons.isEmpty()
            seasons = n
            if (first) {
                season = n.indexOfFirst { s -> s.id == wantSeason }
                if (season < 0) season = n.indexOfFirst { s -> s.index > 0 && s.viewedLeafCount < s.leafCount }
                if (season < 0) season = 0
            }
            epCache.clear(); loadSeason(); aimSeason(); invalidate()
        }
    }

    private fun loadSeason() {
        val s = seasons.getOrNull(season) ?: return
        epCache[s.id]?.let { show(s, it); return }
        Plex.cached("/library/metadata/${s.id}/children?${Plex.LITE}") { p ->
            for (e in p.items) e.inShow = true
            epCache[s.id] = p.items
            if (seasons.getOrNull(season)?.id == s.id) show(s, p.items)
        }
    }

    private var shownSeason = ""
    private fun show(s: Item, l: List<Item>) {
        val same = shownSeason == s.id
        shownSeason = s.id
        val old = eps.current?.id; val fresh = eps.items.isEmpty()
        eps.update(l, same)
        val want = if (wantEp.isEmpty()) -1 else l.indexOfFirst { e -> e.id == wantEp }
        if (want >= 0) {
            // Opened from Continue watching: that episode, highlighted and ready to play.
            wantEp = ""; eps.select(want); pickedEp = true; zone = 2; eps.refocus(); aimPage()
        } else if (!same || (same && !pickedEp)) {
            val u = l.indexOfFirst { e -> !e.watched }
            if (u > 0) eps.select(u)
        }
        if (old != eps.current?.id || fresh) textFor = null
        invalidate()
    }

    private fun rebuild() {
        val b = ArrayList<Pair<String, () -> Unit>>()
        val i = it
        if (i.isShow) {
            val d = full?.onDeck
            if (d != null) b.add((if (d.viewOffset > 0) "Resume" else "Play") + " S${d.parentIndex} · E${d.index}" to { act.play(d) })
            if (d != null && d.viewOffset > 0) b.add("From the start" to { act.play(d, false) })
            else if (full != null) b.add("Play from the start" to { eps.items.firstOrNull()?.let { e -> act.play(e, false) }; Unit })
        } else {
            if (i.viewOffset > 0) { b.add("Resume  ${Kit.clock(i.viewOffset)}" to { act.play(full ?: i, true, media) }); b.add("From the start" to { act.play(full ?: i, false, media) }) }
            else b.add("Play" to { act.play(full ?: i, false, media) })
            val f = full
            if (f != null) {
                if (f.media.size > 1) b.add("Version: ${verName(f.media[media.coerceAtMost(f.media.size - 1)])}" to {
                    openMenu("Version", f.media.map { m -> verName(m) }, media) { x -> media = x; rebuild() }
                })
                val part = f.media.getOrNull(media)?.parts?.firstOrNull()
                if (part != null) {
                    val au = part.streams.filter { s -> s.type == 2 }
                    if (au.size > 1) b.add("Audio" to { openMenu("Audio", au.map { s -> s.display }, au.indexOfFirst { s -> s.selected }) { x -> Plex.fire("/library/parts/${part.id}?audioStreamID=${au[x].id}&allParts=1", "PUT"); au.forEachIndexed { k, s -> s.selected = k == x } } })
                    val su = part.streams.filter { s -> s.type == 3 }
                    if (su.isNotEmpty()) b.add("Subtitles" to {
                        openMenu("Subtitles", listOf("Off") + su.map { s -> subName(s) }, su.indexOfFirst { s -> s.selected } + 1) { x ->
                            Plex.fire("/library/parts/${part.id}?subtitleStreamID=${if (x == 0) "0" else su[x - 1].id}&allParts=1", "PUT"); su.forEachIndexed { k, s -> s.selected = k == x - 1 }
                        }
                    })
                }
            }
        }
        trailer?.let { t -> b.add("Trailer" to { act.trailer(t) }) }
        b.add((if (i.userRating > 0f) "Your rating  " + "★".repeat((i.userRating / 2).toInt().coerceIn(1, 5)) else "Rate") to {
            val now = (i.userRating / 2).toInt().coerceIn(0, 5)
            val l = listOf("No rating") + (1..5).map { "★".repeat(it) + "☆".repeat(5 - it) }
            openMenu("Your rating\tSaved to Plex", l, now, null, now) { k -> Plex.rate(i.id, k); i.userRating = k * 2f; full?.userRating = k * 2f; rebuild(); say(if (k == 0) "Rating cleared" else "Rated " + "★".repeat(k)) }
        })
        b.add((if (i.watched) "Mark not seen" else "Mark as seen") to {
            val w = !i.watched
            Plex.setWatched(i.id, w)
            if (i.isShow) i.viewedLeafCount = if (w) i.leafCount else 0 else { i.viewCount = if (w) 1 else 0; i.viewOffset = 0 }
            rebuild(); App.ui.postDelayed({ if (act.top === this) load() }, 700); Unit
        })
        if (i.isEpisode && i.grandId.isNotEmpty()) b.add("Go to show" to {
            val s = Item(); s.id = i.grandId; s.type = "show"; s.title = i.grandTitle; s.thumb = i.grandThumb; s.art = i.grandArt
            act.push(DetailScreen(act, s, i.parentId))
        })
        if (i.isShow) b.add("Shuffle" to { act.playList("/library/metadata/${i.id}/allLeaves?${Plex.LITER}", shuffle = true, s = this) })
        if (!i.isEpisode && i.type != "clip") b.add((if (i.id in MyList) "Take off My list" else "Add to My list") to { MyList.toggle(i.id); rebuild() })
        if (!i.isShow && full?.media?.isNotEmpty() == true) b.add("Find subtitles" to { Subs.find(this, i.id, media, { act.top === this }) { n, st ->
            Plex.fire("/library/parts/${n.media[media].parts[0].id}?subtitleStreamID=${st.id}&allParts=1", "PUT"); full = n; it = n
            n.media[media].parts[0].streams.forEach { x -> if (x.type == 3) x.selected = x === st }; rebuild(); invalidate()
        } })
        reroll?.let { r -> b.add(1, "Another one" to { r() }) }
        // Buttons that arrive late must not move the one you are on.
        val on = buttons.getOrNull(btn)?.first
        b.indexOfFirst { x -> x.first == on }.let { x -> if (btn > 0 && x >= 0) btn = x }
        buttons = b; btn = btn.coerceIn(0, b.size - 1); textFor = null
    }

    private fun verName(m: Media) = (if (m.resolution == "4k") "4K" else m.resolution + if (m.resolution.all { c -> c.isDigit() }) "p" else "") + " " + m.videoCodec.uppercase()
    private val strips get() = listOf(if (it.isShow) eps else cast, like).filter { x -> x.items.isNotEmpty() }
    private fun aimPage() { val l = strips; py.to = if (zone > 2 && l.size > 1) 548f + l[0].height - 330f else 0f }
    private fun aimButtons() { var w = 0f; for (k in 0..btn.coerceAtMost(buttons.size - 1)) w += btnW(k) + 18; bx.to = (w - 1760f).coerceAtLeast(0f) }
    private fun btnW(k: Int): Float { val t = buttons[k].first; return if (!Opt.iconButtons) Kit.btn.measureText(t) + 56 else if (k == 0) Kit.btn.measureText(t) + 96 else 64f }

    /** Icon buttons: the first is a pill with its words, the rest round icons named when highlighted. */
    private fun iconButton(c: Canvas, k: Int, t: String, x: Float, on: Boolean): Float {
        val ic = iconFor(t)
        if (k == 0) {
            val w = btnW(0)
            Kit.round(c, x, 440f, w, 64f, 32f, if (on) Kit.LIME else Kit.SURF2)
            Icons.draw(c, ic, x + 36, 472f, if (on) Kit.INK else Kit.TEXT, .62f)
            c.drawText(t, x + 62, 482f, if (on) Kit.btnOn else Kit.btn)
            return w
        }
        Kit.fill.color = if (on) Kit.LIME else Kit.SURF2; c.drawCircle(x + 32, 472f, 32f, Kit.fill)
        Icons.draw(c, ic, x + 32, 472f, if (on) Kit.INK else Kit.TEXT, .72f)
        if (on) c.drawText(t, x + 32 - Kit.small.measureText(t) / 2, 534f, Kit.small)
        return 64f
    }
    private fun iconFor(t: String) = when {
        t.startsWith("Play from") || t == "From the start" -> "Restart"
        t.startsWith("Play") || t.startsWith("Resume") -> "Play"
        t == "Trailer" -> "Film"
        t.startsWith("Mark") -> "Check"
        t == "Shuffle" -> "Shuffle"
        t == "Add to My list" -> "Bookmark"
        t == "Take off My list" -> "BookmarkOn"
        t == "Subtitles" -> "Subs"
        t == "Audio" -> "Audio"
        t == "Find subtitles" -> "Search"
        t.startsWith("Version") -> "List"
        t == "Rate" || t.startsWith("Your rating") -> "Star"
        t == "Go to show" -> "Tv"
        t == "Another one" -> "Refresh"
        else -> "Menu"
    }

    /** Seasons as a slim tab bar along the top. */
    private val tabInk = android.text.TextPaint(Kit.tabOn).apply { color = Kit.INK }
    private fun tabW(s: Item) = Kit.tab.measureText(seasonName(s)) + 40
    private fun drawSeasons(c: Canvas, dt: Float): Boolean {
        val busy = seaX.step(dt)
        var total = 8f; for (s in seasons) total += tabW(s) + 4
        val bw = total.coerceAtMost(1920 - 2 * Kit.M)
        Kit.round(c, Kit.M, 18f, bw, 54f, 27f, 0x99000000.toInt())
        c.save(); c.clipRect(Kit.M + 4, 18f, Kit.M + bw - 4, 72f)
        var sx = Kit.M + 4 - seaX.v
        seasons.forEachIndexed { k, s ->
            val w = tabW(s)
            if (sx < 1920 && sx + w > 0) {
                val f = zone == 1 && k == season
                CanvasScreen.hit(c, sx, 23f, w, 44f, false) { zone = 1; if (season != k) { season = k; seasonMoved() } }
                if (f) Kit.round(c, sx, 23f, w, 44f, 22f, Kit.LIME)
                else if (k == season) { Kit.ring.color = 0xCCFFFFFF.toInt(); Kit.ring.strokeWidth = 2.5f; c.drawRoundRect(sx + 1, 24f, sx + w - 1, 66f, 21f, 21f, Kit.ring); Kit.ring.strokeWidth = 5f; Kit.ring.color = Kit.LIME }
                c.drawText(seasonName(s), sx + 20, 54f, if (f) tabInk else if (k == season) Kit.tabOn else Kit.tab)
            }
            sx += w + 4
        }
        c.restore()
        return busy
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        var busy = art.draw(c, dt) or py.step(dt) or bx.step(dt)
        c.save(); c.translate(0f, -py.v)
        val i = it
        val epFocus = i.isShow && zone == 2
        val e = if (epFocus) eps.current else null
        c.drawText(Kit.cut(i.grandTitle.ifEmpty { i.title }, Kit.title, 1300f), Kit.M, 150f, Kit.title)
        val m = if (e != null) "S${e.parentIndex} · E${e.index}   ${e.title}" + (if (e.duration > 0) "   " + Kit.dur(e.duration) else "") + (if (e.aired.length == 10) "   " + e.aired.substring(8) + "/" + e.aired.substring(5, 7) + "/" + e.aired.substring(0, 4) else "") + ends(e)
        else Kit.meta(i) + ends(i) + tech()
        c.drawText(Kit.cut(m, Kit.meta, 1400f), Kit.M, 206f, Kit.meta)
        var y = 236f; var gy = 246f
        // Scores sit on their own row under the date line, with the sites' badges.
        val scored = e == null && Kit.hasScores(i)
        if (scored) { Kit.scoreRow(c, i, Kit.M, 224f); y = 276f; gy = 290f }
        val genred = e == null && (i.genres.isNotEmpty() || i.directors.isNotEmpty())
        if (genred) {
            val g = i.genres.take(4).joinToString(", ") + if (i.directors.isNotEmpty()) (if (i.genres.isNotEmpty()) "   ·   " else "") + "Directed by " + i.directors.take(2).joinToString(", ") else ""
            c.drawText(Kit.cut(g, Kit.small, 1200f), Kit.M, gy, Kit.small); y = gy + 24
        }
        val src: Any = e ?: i
        if (textFor !== src) { textFor = src; text = Kit.para((e ?: i).summary, Kit.body, 1080, if (scored && genred) 3 else 4) }
        text?.let { t ->
            if (zone == -1) { Kit.round(c, Kit.M - 18, y - 10, 1116f, t.height + 20f, 14f, Kit.SURF2) }
            c.save(); c.translate(Kit.M, y); t.draw(c); c.restore()
            if (cutOff) {
                val src2 = e ?: i
                CanvasScreen.hit(c, Kit.M - 18, y - 10, 1116f, t.height + 20f, false) { read(src2) }
                if (zone == -1) c.drawText("OK to read it all", Kit.M + 1100 - Kit.small.measureText("OK to read it all"), y + t.height + 34, Kit.small)
            }
        }
        var x = Kit.M - bx.v
        if (Opt.iconButtons) buttons.forEachIndexed { k, b -> val w = iconButton(c, k, b.first, x, zone == 0 && k == btn); CanvasScreen.hit(c, x, 430f, w, 84f) { zone = 0; btn = k }; x += w + 18 }
        else buttons.forEachIndexed { k, b -> val w = Kit.pill(c, b.first, x, 440f, zone == 0 && k == btn); CanvasScreen.hit(c, x, 440f, w, 64f) { zone = 0; btn = k }; x += w + 18 }
        if (i.isShow && seasons.size > 1) busy = drawSeasons(c, dt) || busy
        var sy = 548f
        strips.forEachIndexed { k, st -> st.onPick = { j -> zone = 2 + k; aimPage(); st.select(j) }; if (sy - py.v < 1080) busy = st.draw(c, sy, zone == 2 + k, dt, now, true) || busy; sy += st.height }
        c.restore()
        reading?.let { r -> busy = readY.step(dt) || busy; drawReading(c, r) }
        return busy
    }

    private fun drawReading(c: Canvas, r: StaticLayout) {
        Kit.fill.color = 0xD0000000.toInt(); c.drawRect(0f, 0f, 1920f, 1080f, Kit.fill)
        CanvasScreen.hit(c, 0f, 0f, 1920f, 1080f, false) { reading = null }
        val w = 1400f; val h = (r.height + 230f).coerceAtMost(940f); val x = (1920 - w) / 2; val y = (1080 - h) / 2
        Kit.round(c, x, y, w, h, 24f, Kit.SURF)
        c.drawText(Kit.cut(readTitle, Kit.head, w - 140), x + 80, y + 86, Kit.head)
        val top = y + 120; val bottom = y + h - 70
        c.save(); c.clipRect(x, top, x + w, bottom); c.translate(x + 80, top + 10 - readY.v); r.draw(c); c.restore()
        val more = r.height > bottom - top - 10
        val hint = if (more) "Up and Down to scroll      Back to close" else "Back or OK to close"
        c.drawText(hint, x + w - 80 - Kit.small.measureText(hint), y + h - 30, Kit.small)
    }

    /** When it would finish if started now (from where you left off). */
    private fun ends(x: Item) = if (x.isShow || x.duration <= 0) "" else "   Ends " + Kit.hmIn(x.duration - x.viewOffset)

    private fun tech(): String {
        val m = full?.media?.getOrNull(media) ?: return ""
        val au = when (m.channels) { 8 -> "7.1"; 6 -> "5.1"; 2 -> "Stereo"; else -> "" }
        return "   " + verName(m) + (if (m.audioCodec.isNotEmpty()) "   ${m.audioCodec.uppercase()} $au" else "")
    }

    /** "Season 2  6/10", or a tick once all are watched. */
    private fun seasonName(s: Item) = s.title + if (s.leafCount <= 0) "" else if (s.viewedLeafCount >= s.leafCount) "  ✓" else if (s.viewedLeafCount > 0) "  ${s.viewedLeafCount}/${s.leafCount}" else ""
    private fun aimSeason() { var w = 0f; for (k in 0 until season) w += tabW(seasons[k]) + 4; seaX.to = (w - 900).coerceAtLeast(0f) }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        val ok = isOk(code)
        reading?.let { r ->
            val max = (r.height - 600f).coerceAtLeast(0f)
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> readY.to = (readY.to - 140f).coerceAtLeast(0f)
                KeyEvent.KEYCODE_DPAD_DOWN -> readY.to = (readY.to + 140f).coerceAtMost(max)
                else -> if (ok && ev.repeatCount == 0) reading = null
            }
            return true
        }
        if (ok && ev.repeatCount > 0) return true
        if (isPlay(code) && ev.repeatCount == 0) { if (zone == 2 && it.isShow) eps.current?.let { e -> act.playAsk(e) } else if (zone > 1 && strips.getOrNull(zone - 2) === like) like.current?.let { e -> act.playAny(e) } else buttons.firstOrNull()?.second?.invoke(); return true }
        when (zone) {
            -1 -> when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> zone = 0
                KeyEvent.KEYCODE_DPAD_UP -> if (it.isShow && seasons.size > 1) zone = 1
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {}
                else -> if (ok) read(it) else return false
            }
            0 -> when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (btn > 0) btn--
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (btn < buttons.size - 1) btn++
                KeyEvent.KEYCODE_DPAD_DOWN -> if (strips.isNotEmpty()) { zone = 2; strips[0].refocus() }
                KeyEvent.KEYCODE_DPAD_UP -> if (cutOff) zone = -1 else if (it.isShow && seasons.size > 1) zone = 1
                else -> if (ok) buttons.getOrNull(btn)?.second?.invoke() else return false
            }
            1 -> when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (season > 0) { season--; seasonMoved() }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (season < seasons.size - 1) { season++; seasonMoved() }
                KeyEvent.KEYCODE_DPAD_UP -> {}
                KeyEvent.KEYCODE_DPAD_DOWN -> zone = if (cutOff) -1 else 0
                else -> if (ok) { if (eps.items.isNotEmpty()) { zone = 2; eps.refocus() } } else return false
            }
            else -> {
                val st = strips.getOrNull(zone - 2)
                if (st == null) { zone = 0; aimPage(); return true }
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { if (st === eps) pickedEp = true; st.move(-1) }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { if (st === eps) pickedEp = true; st.move(1) }
                    KeyEvent.KEYCODE_DPAD_UP -> if (zone > 2) { zone--; strips[zone - 2].refocus() } else zone = 0
                    KeyEvent.KEYCODE_DPAD_DOWN -> if (zone - 1 < strips.size) { zone++; strips[zone - 2].refocus() }
                    KeyEvent.KEYCODE_MENU -> if (ev.repeatCount == 0 && st !== cast) st.current?.let { e -> act.quick(this, e, null, if (e.summary.isNotEmpty()) listOf("Read the description" to { read(e) }) else emptyList()) { load() } }
                    else -> if (ok) st.current?.let { r ->
                        if (st === eps) act.playAsk(r) else if (st === like) act.open(r)
                        else act.push(GridScreen(act, r.title, "/library/people/${r.id}/media?${Plex.LITER}", photo = r.thumb))
                    } else return false
                }
            }
        }
        aimPage(); aimButtons()
        return true
    }

    private fun seasonMoved() { pickedEp = false; aimSeason(); App.ui.removeCallbacks(seasonLoad); App.ui.postDelayed(seasonLoad, 120) }

    /** Asked when OK is held; marking an episode must not move the focus on to the next one. */
    override fun held(): Item? = strips.getOrNull(zone - 2)?.takeIf { it !== cast && it !== like }?.current?.also { if (zone == 2) pickedEp = true }

    override fun back(): Boolean {
        if (reading != null) { reading = null; invalidate(); return true }
        if (zone == -1) { zone = 0; invalidate(); return true }
        if (zone > 2) { zone = 2; strips.firstOrNull()?.refocus(); aimPage(); invalidate(); return true }
        val st = strips.firstOrNull()
        if (zone == 2 && st != null && st.sel > 6) { st.select(0); invalidate(); return true }
        return false
    }

    companion object { fun subName(s: Stream) = s.display + if (s.external) "  (file)" else "" }
}
