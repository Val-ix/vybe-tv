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
        reading = Kit.para(x.summary, Kit.body, (minOf(1400f, Kit.W - 80f) - 160f).toInt(), 400); readY.jump(0f); invalidate()
    }
    private var seasons: List<Item> = emptyList(); private var season = 0; private val seaX = Glide()
    private val eps = Strip("", true); private val epCache = HashMap<String, List<Item>>()
    /** Classic on a TV: a "Show" tab before the seasons, listing them as posters (where a show opens, unless sent to an episode). */
    private val showTab = Kit.STYLE == 1 && !App.phone && it.isShow
    private var onShow = showTab && wantSeason.isEmpty() && wantEp.isEmpty()
    private var seaStrip = Strip("Seasons", false)
    private val tabsOn get() = it.isShow && (if (showTab) seasons.isNotEmpty() else seasons.size > 1)
    /** The tab that is chosen: 0 is Show when there is one. */
    private val tabAt get() = if (onShow) 0 else season + (if (showTab) 1 else 0)
    private fun tabLabel(k: Int) = if (showTab && k == 0) "Show" else seasonName(seasons[k - (if (showTab) 1 else 0)])
    private val tabCount get() = seasons.size + (if (showTab) 1 else 0)
    private fun pickTab(k: Int) {
        if (showTab && k == 0) { if (!onShow) { onShow = true; aimSeason() }; return }
        val sk = k - (if (showTab) 1 else 0)
        if (onShow || season != sk) { onShow = false; season = sk; seasonMoved() }
    }
    private val cast = Strip("Cast", false)
    private val like = Strip("More like this", false)
    /** The show's own cast; on a season, the row shows the highlighted episode's cast instead. */
    private var showCast: List<Item> = emptyList()
    private val epCast = HashMap<String, List<Item>>()
    private var castWant = ""
    private fun people(l: List<Role>, max: Int) = l.take(max).map { r -> Item().apply { id = r.id; key = r.key; type = "person"; title = r.name; thumb = r.thumb; year = 0; contentRating = r.role } }
    /** One small request (~6 KB) per episode, only once the remote rests on it; kept for this page. */
    private val castLoad = Runnable {
        val id = castWant
        if (id.isEmpty() || epCast.containsKey(id)) { castShow(); return@Runnable }
        Plex.load("/library/metadata/$id?excludeElements=Media,Image,Guid,Rating,Director,Writer,Producer,Country,Genre,Collection,Field,Label,Marker,Chapter&excludeFields=summary,tagline", { }) { p ->
            epCast[id] = people(p.items.firstOrNull()?.roles ?: emptyList(), 60)
            if (castWant == id) { castShow(); invalidate() }
        }
    }
    private fun castShow() {
        val l = if (castWant.isEmpty()) null else epCast[castWant]
        if (l != null && l.isNotEmpty()) { cast.title = "Cast in this episode"; cast.update(l, false) }
        else { cast.title = "Cast"; cast.update(showCast, false) }
    }
    private fun castCheck() {
        val want = if (it.isShow && !onShow) eps.current?.id ?: "" else ""
        if (want == castWant) return
        castWant = want; App.ui.removeCallbacks(castLoad)
        if (want.isEmpty() || epCast.containsKey(want)) castShow() else App.ui.postDelayed(castLoad, 400)
    }
    private var trailer: Item? = null
    private val py = Glide(); private val bx = Glide()
    /** How far the buttons and rows sit above their usual place, when the description is short. */
    private val liftG = Glide(); private var liftSet = false
    private val lift get() = liftG.v
    private var extras = false
    private var pickedEp = false; private var media = 0
    private val seasonLoad = Runnable { loadSeason() }

    override fun onHide() { super.onHide(); Theme.stop() }
    override fun destroy() { super.destroy(); Theme.stop(); App.ui.removeCallbacks(castLoad) }
    override fun onShow() {
        super.onShow()
        if (it.isShow && it.theme.isNotEmpty()) Theme.play(it.theme)
        art.aim(it.artKey, 0); art.tint(it.blur, 0)
        rebuild()
        load()
    }

    private fun load() {
        Plex.load(Plex.full(it.id), { e -> say(if (e is Unauthorized) "Sign-in needed" else "Can't reach Plex") }) { p ->
            val n = p.items.firstOrNull() ?: return@load
            full = n; it = n
            if ((n.isShow || n.type == "season") && act.top === this) Theme.play(n.theme)
            if (n.isShow) n.onDeck?.let { d -> Plex.wakeId(d.id) } else Plex.wake(n)
            art.aim(n.artKey, 0); art.tint(n.blur, 0)
            if (n.roles.isNotEmpty() && showCast.isEmpty()) { showCast = people(n.roles, if (n.isShow) 20 else 60); if (castWant.isEmpty()) cast.update(showCast, false) }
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
            if (showTab) { seaStrip = Strip(if (n.size == 1) "1 Season" else "${n.size} Seasons", false).apply { update(n, false) } }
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
        if (classic && Opt.iconButtons && !App.phone && b.size > 5) {
            // Classic: play, then My list, rating and seen, with everything else under More.
            val keep = setOf("Bookmark", "BookmarkOn", "Star", "Check")
            val main = ArrayList(b.take(1) + b.drop(1).filter { x -> iconFor(x.first) in keep })
            val more = b.drop(1).filter { x -> iconFor(x.first) !in keep }
            if (more.isNotEmpty()) main.add("More" to { openMenu("More", more.map { x -> x.first }, 0) { k -> more[k].second() } })
            b.clear(); b.addAll(main)
            b.indexOfFirst { x -> x.first == on }.let { x -> if (btn > 0 && x >= 0) btn = x }
        }
        buttons = b; btn = btn.coerceIn(0, b.size - 1); textFor = null
    }

    private fun verName(m: Media) = (if (m.resolution == "4k") "4K" else m.resolution + if (m.resolution.all { c -> c.isDigit() }) "p" else "") + " " + m.videoCodec.uppercase()
    private val classic = Kit.STYLE == 1
    private val strips get() = (if (it.isShow) listOf(if (onShow) seaStrip else eps, cast, like) else listOf(cast, like)).filter { x -> x.items.isNotEmpty() }
    private fun aimPage() {
        if (Kit.portrait) {
            if (free) return
            // Upright: keep the row in use on screen, with the page top showing while on the buttons.
            py.to = if (zone >= 2) (stripTops.getOrElse(zone - 2) { 0f } - Kit.H * .45f).coerceIn(0f, maxPy) else 0f
            return
        }
        val l = strips; py.to = if (zone > 2 && l.size > 1) 548f - lift + l.take(zone - 2).sumOf { x -> x.height.toDouble() }.toFloat() - 330f else 0f
    }
    private fun aimButtons() { var w = 0f; for (k in 0..btn.coerceAtMost(buttons.size - 1)) w += btnW(k) + 18; bx.to = (w - 1760f).coerceAtLeast(0f) }
    private fun btnW(k: Int): Float { val t = buttons[k].first; return if (!Opt.iconButtons) Kit.btn.measureText(t) + 56 else if (k == 0) Kit.btn.measureText(t) + 96 else 64f }

    /** Icon buttons: the first is a pill with its words, the rest round icons named when highlighted. */
    private fun iconButton(c: Canvas, k: Int, t: String, x: Float, on: Boolean, by: Float = 440f): Float {
        val ic = iconFor(t)
        val hi = if (classic) Kit.TEXT else Kit.LIME
        if (k == 0) {
            val w = btnW(0)
            // Classic: the play button is always white, with an outline when chosen.
            val lit = on || classic
            Kit.round(c, x, by, w, 64f, 32f, if (lit) hi else Kit.SURF2)
            if (on && classic) { Kit.ring.alpha = 255; c.drawRoundRect(x - 6, by - 6, x + w + 6, by + 70, 38f, 38f, Kit.ring) }
            Icons.draw(c, ic, x + 36, by + 32, if (lit) Kit.INK else Kit.TEXT, .62f)
            c.drawText(t, x + 62, by + 42, if (lit) Kit.btnOn else Kit.btn)
            return w
        }
        Kit.fill.color = if (on) hi else if (classic) 0x33FFFFFF else Kit.SURF2; c.drawCircle(x + 32, by + 32, 32f, Kit.fill)
        Icons.draw(c, ic, x + 32, by + 32, if (on) Kit.INK else Kit.TEXT, .72f)
        if (on) c.drawText(t, x + 32 - Kit.small.measureText(t) / 2, by + 94, Kit.small)
        return 64f
    }
    /** Short names under the round buttons on a phone. */
    private fun shortName(t: String) = when {
        t == "Mark as seen" -> "Seen"
        t == "Mark not seen" -> "Not seen"
        t == "Add to My list" -> "My list"
        t == "Take off My list" -> "On my list"
        t == "Find subtitles" -> "Find subs"
        t == "Play from the start" || t == "From the start" -> "Restart"
        t.startsWith("Your rating") -> "Rated"
        t == "Another one" -> "Another"
        else -> t.substringBefore("  ")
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
    private fun tabWk(k: Int) = Kit.tab.measureText(tabLabel(k)) + 40
    /** Upright: where the seasons bar was drawn (page units, -1 = not shown) and how far it can slide. */
    private var seaY = -1f; private var seaMax = 0f
    private fun drawSeasons(c: Canvas, dt: Float): Boolean {
        val busy = seaX.step(dt)
        var total = 8f; for (k in 0 until tabCount) total += tabWk(k) + 4
        val bw = total.coerceAtMost(Kit.W - 2 * Kit.M)
        seaMax = (total - bw).coerceAtLeast(0f)
        Kit.round(c, Kit.M, 18f, bw, 54f, 27f, 0x99000000.toInt())
        c.save(); c.clipRect(Kit.M + 4, 18f, Kit.M + bw - 4, 72f)
        var sx = Kit.M + 4 - seaX.v
        for (k in 0 until tabCount) {
            val w = tabWk(k)
            if (sx < Kit.W && sx + w > 0) {
                val f = zone == 1 && k == tabAt
                CanvasScreen.hit(c, sx, 23f, w, 44f, false) { zone = 1; pickTab(k) }
                if (f) Kit.round(c, sx, 23f, w, 44f, 22f, if (classic) Kit.TEXT else Kit.LIME)
                else if (k == tabAt) { Kit.ring.color = 0xCCFFFFFF.toInt(); Kit.ring.strokeWidth = 2.5f; c.drawRoundRect(sx + 1, 24f, sx + w - 1, 66f, 21f, 21f, Kit.ring); Kit.ring.strokeWidth = 5f; Kit.ring.color = Kit.FOCUS }
                c.drawText(tabLabel(k), sx + 20, 54f, if (f) tabInk else if (k == tabAt) Kit.tabOn else Kit.tab)
            }
            sx += w + 4
        }
        c.restore()
        return busy
    }

    // ---- Touch (phones and tablets): the page and its rows follow the finger.
    private val coast = Coast(); private var free = false; private var maxPy = 0f
    private var stripTops = FloatArray(0); private var dragRow: Strip? = null
    override fun drag(dx: Float, dy: Float, x: Float, y: Float): Boolean {
        if (reading != null) return false
        if (dy != 0f) { if (maxPy > 0f) { free = true; coast.v = 0f; py.jump((py.v - dy).coerceIn(0f, maxPy)) }; return Kit.portrait }
        if (seaY >= 0f && y + py.v in seaY..seaY + 60f) { seaX.jump((seaX.v - dx).coerceIn(0f, seaMax)); return true }
        if (dragRow == null) { val yy = y + py.v; val l = strips; dragRow = l.indices.firstOrNull { k -> yy >= stripTops.getOrElse(k) { 1e9f } && yy < stripTops.getOrElse(k) { 1e9f } + l[k].height }?.let { k -> l[k] } }
        return dragRow?.drag(dx) ?: false
    }
    override fun fling(vx: Float, vy: Float, x: Float, y: Float) { if (vy != 0f) { free = true; coast.v = -vy } else dragRow?.fling(vx); dragRow = null }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        // Upright on a phone: picture across the top, then title, words, buttons and rows in one column that scrolls.
        val up = Kit.portrait
        var busy = py.step(dt) or bx.step(dt) or coast.step(py, dt, maxPy)
        val D = if (up) 450f else 0f
        if (up) { c.save(); c.translate(0f, -py.v); busy = art.draw(c, dt) || busy; Kit.scrim(c, 648f); c.restore() } else busy = art.draw(c, dt) || busy
        c.save(); c.translate(0f, -py.v)
        val i = it
        val epFocus = i.isShow && zone == 2 && !onShow
        val e = if (epFocus) eps.current else null
        castCheck()
        val wide = if (up) Kit.W - 2 * Kit.M else 1300f
        // Classic: the title as its logo artwork, like the big streaming apps; the writing is the fallback.
        val lk = if (classic && !up && i.logo.isNotEmpty()) Img.key("^" + i.logo, 620, 150) else ""
        val logoOk = lk.isNotEmpty() && !Img.failed(lk)
        val L = if (logoOk) 84f else 0f
        val lp = if (logoOk) Img.get(lk) else null
        if (lp != null) {
            val s = minOf(620f / lp.bmp.width, 150f / lp.bmp.height)
            val lw = lp.bmp.width * s; val lh = lp.bmp.height * s
            Kit.pic.shader = null; Kit.pic.alpha = 255; Kit.rf.set(Kit.M, 82f + (150f - lh) / 2, Kit.M + lw, 82f + (150f - lh) / 2 + lh); c.drawBitmap(lp.bmp, null, Kit.rf, Kit.pic)
        } else c.drawText(Kit.cut(i.grandTitle.ifEmpty { i.title }, Kit.title, wide), Kit.M, 150f + D + L / 2, Kit.title)
        val m = if (e != null) "S${e.parentIndex} · E${e.index}   ${e.title}" + (if (e.duration > 0) "   " + Kit.dur(e.duration) else "") + (if (e.aired.length == 10) "   " + e.aired.substring(8) + "/" + e.aired.substring(5, 7) + "/" + e.aired.substring(0, 4) else "") + ends(e)
        else Kit.meta(i) + ends(i) + tech() + (if (classic && i.genres.isNotEmpty()) "   " + i.genres.take(2).joinToString(", ") else "")
        c.drawText(Kit.cut(m, Kit.meta, if (up) wide else 1400f), Kit.M, 206f + D + L, Kit.meta)
        var y = 236f + D + L; var gy = 246f + D + L
        // Scores sit on their own row under the date line, with the sites' badges.
        val scored = e == null && Kit.hasScores(i)
        if (scored) { Kit.scoreRow(c, i, Kit.M, 224f + D + L); y = 276f + D + L; gy = 290f + D + L }
        val genred = e == null && !classic && (i.genres.isNotEmpty() || i.directors.isNotEmpty())
        if (genred) {
            val g = i.genres.take(4).joinToString(", ") + if (i.directors.isNotEmpty()) (if (i.genres.isNotEmpty()) "   ·   " else "") + "Directed by " + i.directors.take(2).joinToString(", ") else ""
            c.drawText(Kit.cut(g, Kit.small, if (up) wide else 1200f), Kit.M, gy, Kit.small); y = gy + 24
        }
        val src: Any = e ?: i
        if (textFor !== src) { textFor = src; text = Kit.para((e ?: i).summary, Kit.body, Kit.TW.toInt(), if (up) 6 else if (L > 0f) 2 else if (scored && genred) 3 else 4) }
        fun words(y: Float) = text?.let { t ->
            val tw = if (up) Kit.TW + 36f else 1116f
            if (zone == -1) { Kit.round(c, Kit.M - 18, y - 10, tw, t.height + 20f, 14f, Kit.SURF2) }
            c.save(); c.translate(Kit.M, y); t.draw(c); c.restore()
            if (cutOff) {
                val src2 = e ?: i
                CanvasScreen.hit(c, Kit.M - 18, y - 10, tw, t.height + 20f, false) { read(src2) }
                if (zone == -1) { val h = if (up) "Tap to read it all" else "OK to read it all"; c.drawText(h, Kit.M + tw - 16 - Kit.small.measureText(h), y + t.height + 34, Kit.small) }
            }
        }
        if (!up) words(y)
        // A short description leaves no hole: the buttons and rows move up under it (never lower than before).
        if (!up) {
            val want = (440f - ((y + (text?.height ?: 0)) + if (cutOff) 70f else 44f)).coerceIn(if (L > 0f) -140f else 0f, 200f)
            // Moving between episodes the rows slide to their new place; on opening they start there.
            if (!liftSet) { liftG.jump(want); liftSet = text != null } else { liftG.to = want; busy = liftG.step(dt, 12f) || busy }
        }
        var sy = 548f - lift
        if (!up) {
            var x = Kit.M - bx.v
            if (Opt.iconButtons) buttons.forEachIndexed { k, b -> val w = iconButton(c, k, b.first, x, zone == 0 && k == btn, 440f - lift); CanvasScreen.hit(c, x, 430f - lift, w, 84f) { zone = 0; btn = k }; x += w + 18 }
            else buttons.forEachIndexed { k, b -> val w = Kit.pill(c, b.first, x, 440f - lift, zone == 0 && k == btn); CanvasScreen.hit(c, x, 440f - lift, w, 64f) { zone = 0; btn = k }; x += w + 18 }
            if (tabsOn) busy = drawSeasons(c, dt) || busy
        } else {
            // Phone upright: Play across the full width, the other buttons as round icons with their names under them,
            // then the description, then what will play (picture, sound, subtitles) as lines to tap.
            var by = maxOf(y + 20f, 300f + D)
            val fw = Kit.W - 2 * Kit.M
            buttons.firstOrNull()?.let { b ->
                val on = zone == 0 && btn == 0
                Kit.round(c, Kit.M, by, fw, 84f, 42f, Kit.LIME)
                if (on && !App.touch) { Kit.ring.color = Kit.TEXT; c.drawRoundRect(Kit.M - 6, by - 6, Kit.M + fw + 6, by + 90, 48f, 48f, Kit.ring); Kit.ring.color = Kit.FOCUS }
                val tw = Kit.btnOn.measureText(b.first)
                Icons.draw(c, iconFor(b.first), Kit.M + fw / 2 - tw / 2 - 24, by + 42, Kit.INK, .7f)
                c.drawText(b.first, Kit.M + fw / 2 - tw / 2 + 8, by + 52, Kit.btnOn)
                CanvasScreen.hit(c, Kit.M, by, fw, 84f) { zone = 0; btn = 0 }
            }
            by += 120f
            val lined = setOf("Audio", "Subtitles")
            val rest = buttons.indices.drop(1).filter { k -> buttons[k].first !in lined && !buttons[k].first.startsWith("Version") }
            val per = 5; val cell = fw / per
            rest.forEachIndexed { n, k ->
                if (n > 0 && n % per == 0) by += 150f
                val cx = Kit.M + cell * (n % per) + cell / 2
                val on = zone == 0 && btn == k && !App.touch
                Kit.fill.color = if (on) Kit.LIME else Kit.SURF2; c.drawCircle(cx, by + 38, 38f, Kit.fill)
                Icons.draw(c, iconFor(buttons[k].first), cx, by + 38, if (on) Kit.INK else Kit.TEXT, .8f)
                val name = Kit.cut(shortName(buttons[k].first), Kit.small, cell - 6)
                c.drawText(name, cx - Kit.small.measureText(name) / 2, by + 108, Kit.small)
                CanvasScreen.hit(c, cx - cell / 2, by - 6, cell, 130f) { zone = 0; btn = k }
            }
            if (rest.isNotEmpty()) by += 150f
            words(by + 10f)
            by += (text?.height ?: 0) + 50f
            // Picture / Sound / Subtitles: tap to change (the same choices as the buttons on a TV).
            val f = full
            if (f != null && !i.isShow) {
                val m = f.media.getOrNull(media); val part = m?.parts?.firstOrNull()
                val lines = ArrayList<Triple<String, String, String>>()
                if (m != null) lines.add(Triple("Picture", verName(m), buttons.firstOrNull { b -> b.first.startsWith("Version") }?.first ?: ""))
                part?.streams?.filter { st -> st.type == 2 }?.let { au -> if (au.isNotEmpty()) lines.add(Triple("Sound", (au.firstOrNull { st -> st.selected } ?: au[0]).display, "Audio")) }
                part?.streams?.filter { st -> st.type == 3 }?.let { su -> lines.add(Triple("Subtitles", su.firstOrNull { st -> st.selected }?.let { st -> subName(st) } ?: "Off", if (su.isEmpty()) "" else "Subtitles")) }
                for ((name, value, action) in lines) {
                    c.drawText(name, Kit.M, by + 34, Kit.bodyDim)
                    val vx = Kit.M + 220
                    c.drawText(Kit.cut(value, Kit.body, Kit.W - Kit.M - vx), vx, by + 34, if (action.isNotEmpty()) Kit.body else Kit.bodyDim)
                    if (action.isNotEmpty()) CanvasScreen.hit(c, Kit.M, by - 10, fw, 60f) { buttons.firstOrNull { b -> b.first == action }?.second?.invoke() }
                    by += 60f
                }
                by += 20f
            }
            sy = by + 16f
            if (tabsOn) { c.save(); c.translate(0f, sy - 18f); busy = drawSeasons(c, dt) || busy; c.restore(); seaY = sy; sy += 80f } else seaY = -1f
        }
        val l = strips
        if (stripTops.size != l.size) stripTops = FloatArray(l.size)
        l.forEachIndexed { k, st -> stripTops[k] = sy; st.onPick = { j -> zone = 2 + k; aimPage(); st.select(j) }; if (sy - py.v < Kit.H && sy + st.height - py.v > 0) busy = st.draw(c, sy, zone == 2 + k, dt, now, true) || busy; sy += st.height }
        maxPy = if (up) (sy + 60f - Kit.H).coerceAtLeast(0f) else 0f
        c.restore()
        if (App.touch && reading == null) {
            // Back arrow for touch screens, always at the top left; once the picture has scrolled away a slim bar with the title sits behind it.
            if (Kit.portrait && py.v > 420f) {
                Kit.fill.color = Kit.BG; c.drawRect(0f, 0f, Kit.W, 132f, Kit.fill)
                val t = Kit.cut(it.grandTitle.ifEmpty { it.title }, Kit.tabOn, Kit.W - 2 * Kit.M - 160)
                c.drawText(t, Kit.W / 2 - Kit.tabOn.measureText(t) / 2, 76f, Kit.tabOn)
            }
            val bx = Kit.M + 22; val byy = 66f
            Kit.fill.color = 0x88000000.toInt(); c.drawCircle(bx, byy, 38f, Kit.fill)
            Kit.ring.color = Kit.TEXT; Kit.ring.strokeWidth = 5f
            c.drawLine(bx - 16, byy, bx + 16, byy, Kit.ring); c.drawLine(bx - 16, byy, bx - 2, byy - 14, Kit.ring); c.drawLine(bx - 16, byy, bx - 2, byy + 14, Kit.ring)
            Kit.ring.color = Kit.FOCUS
            CanvasScreen.hit(c, bx - 48, byy - 48, 96f, 96f, false) { if (act.top === this) act.pop() }
        }
        reading?.let { r -> busy = readY.step(dt) || busy; drawReading(c, r) }
        return busy
    }

    private fun drawReading(c: Canvas, r: StaticLayout) {
        Kit.fill.color = 0xD0000000.toInt(); c.drawRect(0f, 0f, Kit.W, Kit.H, Kit.fill)
        CanvasScreen.hit(c, 0f, 0f, Kit.W, Kit.H, false) { reading = null }
        val w = minOf(1400f, Kit.W - 80f); val h = (r.height + 230f).coerceAtMost(minOf(940f, Kit.H - 160f)); val x = (Kit.W - w) / 2; val y = (Kit.H - h) / 2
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
    private fun aimSeason() {
        var w = 0f; for (k in 0 until tabAt) w += tabWk(k) + 4
        // Upright the bar is narrow, so the chosen season sits in the middle of it.
        seaX.to = if (Kit.portrait) (w - (Kit.W - 2 * Kit.M) / 2 + (seasons.getOrNull(season)?.let { tabW(it) } ?: 0f) / 2).coerceAtLeast(0f) else (w - 900).coerceAtLeast(0f)
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        if (code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT && free) { free = false; coast.v = 0f }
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
        if (isPlay(code) && ev.repeatCount == 0) { if (zone == 2 && it.isShow && !onShow) eps.current?.let { e -> act.playAsk(e) } else if (zone > 1 && strips.getOrNull(zone - 2) === like) like.current?.let { e -> act.playAny(e) } else buttons.firstOrNull()?.second?.invoke(); return true }
        when (zone) {
            -1 -> when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> zone = 0
                KeyEvent.KEYCODE_DPAD_UP -> if (tabsOn) zone = 1
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {}
                else -> if (ok) read(it) else return false
            }
            0 -> when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (btn > 0) btn--
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (btn < buttons.size - 1) btn++
                KeyEvent.KEYCODE_DPAD_DOWN -> if (strips.isNotEmpty()) { zone = 2; strips[0].refocus() }
                KeyEvent.KEYCODE_DPAD_UP -> if (cutOff) zone = -1 else if (tabsOn) zone = 1
                else -> if (ok) buttons.getOrNull(btn)?.second?.invoke() else return false
            }
            1 -> when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (tabAt > 0) pickTab(tabAt - 1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (tabAt < tabCount - 1) pickTab(tabAt + 1)
                KeyEvent.KEYCODE_DPAD_UP -> {}
                KeyEvent.KEYCODE_DPAD_DOWN -> zone = if (cutOff) -1 else 0
                else -> if (ok) { strips.firstOrNull()?.let { st -> if (st === eps || st === seaStrip) { zone = 2; st.refocus() } } } else return false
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
                        else if (st === seaStrip) { pickTab(seaStrip.sel + 1); zone = 2; eps.refocus() }
                        else act.push(GridScreen(act, r.title, "/library/people/${r.id}/media?${Plex.LITER}", photo = r.thumb, bio = r.key))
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
