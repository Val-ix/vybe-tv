package io.github.valix.vybe

import android.app.AlertDialog
import android.graphics.Canvas
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** plex.tv, used only for sign-in and profiles. */
object Tv {
    const val BASE = "https://plex.tv/api/v2/"
    fun call(path: String, method: String = "GET", token: String = ""): String {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = 6000; c.readTimeout = 10000
        for ((k, v) in Plex.headers) if (k != "X-Plex-Token") c.setRequestProperty(k, v)
        if (token.isNotEmpty()) c.setRequestProperty("X-Plex-Token", token)
        val code = c.responseCode
        if (code >= 400) { c.errorStream?.use { it.readBytes() }; throw if (code == 401 || code == 403) Unauthorized() else IOException("HTTP $code") }
        return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    /** The key this account uses on the house server, or "" if it has no access. */
    fun serverToken(acct: String): String {
        // /identity needs no sign-in, so the right server is picked by its id.
        val idc = URL(Plex.base + "/identity").openConnection() as HttpURLConnection
        idc.connectTimeout = 4000; idc.readTimeout = 8000; idc.setRequestProperty("Accept", "application/json")
        val mid = JSONObject(idc.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }).getJSONObject("MediaContainer").getString("machineIdentifier")
        val rs = JSONArray(call("resources?includeHttps=0", "GET", acct)); var st = ""
        for (i in 0 until rs.length()) { val r = rs.getJSONObject(i); if (r.optString("clientIdentifier") == mid) st = r.optString("accessToken") }
        return st
    }
}

/** Who is watching. With nobody picked, the server treats the house as its owner. */
object Profile {
    val suffix get() = App.prefs.getString("profId", "")!!.let { if (it.isEmpty()) "" else "_$it" }
    val name get() = App.prefs.getString("profName", "")!!
    /** The signed-in account that the profiles belong to. */
    val home get() = App.prefs.getString("homeTok", "")!!
    /** The account of whoever is watching now. */
    val acct get() = App.prefs.getString("acct", "")!!.ifEmpty { home }

    fun signedIn(t: String) = P.edit().putString("homeTok", t).apply()
    /** Plex Home uuid of whoever is watching now ("" if nobody was picked). */
    val uuid get() = App.prefs.getString("profUuid", "")!!
    fun use(id: String, name: String, acct: String, server: String, uuid: String = "") {
        P.edit().putString("profId", id).putString("profName", name).putString("acct", acct).putString("profUuid", uuid).apply()
        Plex.saveToken(server); Plex.clearCache(); Seerr.forget()
    }
    fun signOut() {
        P.edit().remove("homeTok").remove("profId").remove("profName").remove("acct").remove("homeUsers").remove("profUuid").apply()
        Plex.saveToken(""); Plex.clearCache(); Seerr.forget()
    }
}

/** The usual plex.tv/link code. Shown if the server refuses local access, or for profiles and requests. */
class SignInScreen(a: MainActivity, private val account: Boolean = false, private val after: (() -> Unit)? = null) : CanvasScreen(a) {
    private var code = ""; private var pin = ""; private var status = "Getting a code…"; private var live = false

    override fun onShow() { super.onShow(); if (!live) { live = true; start() } }
    override fun destroy() { live = false }

    private fun start() {
        App.io.execute {
            try { val j = JSONObject(Tv.call("pins", "POST")); pin = j.getString("id"); code = j.getString("code"); status = "Waiting for you to enter the code…" }
            catch (e: Exception) { code = ""; status = "Can't reach plex.tv. Press OK to try again." }
            App.ui.post { invalidate(); if (code.isNotEmpty()) poll() }
        }
    }

    private fun poll() {
        if (!live) return
        App.io.execute {
            var done = false
            try {
                val t = JSONObject(Tv.call("pins/$pin")).optString("authToken", "").let { if (it == "null") "" else it }
                if (t.isNotEmpty()) {
                    if (account) { Profile.signedIn(t); done = true; Find.upgrade { act.main.restart() } }
                    else {
                        status = "Finding your servers…"
                        // Only addresses Plex lists for the account are used, so nothing pretending to be a server is handed its key.
                        val l = Find.servers(t)
                        val known = Find.matching(l, Plex.base)
                        if (known != null && Find.connect(known, t)) done = true
                        else {
                            when {
                                l.isEmpty() -> { status = "This account doesn't have any Plex servers yet. Once someone shares one with it, press OK."; code = ""; acct = t }
                                l.size == 1 -> { status = "Connecting to ${l[0].name}…"; if (Find.connect(l[0], t)) done = true else { status = "Can't reach ${l[0].name} just now. Press OK to try again."; code = ""; acct = t } }
                                else -> { choices = l; acct = t; code = "" }
                            }
                        }
                    }
                }
            } catch (e: IOException) { if (e.message == "HTTP 404") { code = ""; status = "That code ran out. Press OK for a new one." } } catch (_: Exception) {}
            App.ui.post {
                invalidate()
                if (!live) return@post
                choices?.let { l -> choices = null; status = "Which server?"; openMenu("Which server?", l.map { it.name + if (it.owned) "" else "  (shared)" }, 0) { k -> pick(l[k]) } }
                if (done) { if (act.top === this) act.pop(); if (!account) act.main.restart(); if (after == null) Who.askIfNeeded(act); after?.invoke() } else if (code.isNotEmpty()) App.ui.postDelayed({ poll() }, 2500)
            }
        }
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        c.drawText("Sign in to Plex", Kit.M, 200f, Kit.title)
        c.drawText("On your phone or computer go to  plex.tv/link  and enter:", Kit.M, 290f, Kit.body)
        c.drawText(code, Kit.M, 470f, Kit.big)
        c.drawText(status, Kit.M, 580f, Kit.bodyDim)
        if (account) c.drawText("You only do this once. It's for profiles and for requesting films and shows.", Kit.M, 640f, Kit.bodyDim)
        return false
    }
    private var acct = ""; private var choices: List<Find.Res>? = null

    private fun pick(r: Find.Res) {
        status = "Connecting to ${r.name}…"; invalidate()
        App.io.execute {
            val ok = Find.connect(r, acct)
            App.ui.post { if (ok) { if (act.top === this) act.pop(); act.main.restart() } else { status = "Can't reach ${r.name} just now. Press OK to try again."; invalidate() } }
        }
    }

    /** Signed in already: look at the account's servers again rather than asking for a new code. */
    private fun again() {
        val t = acct; status = "Finding your servers…"; invalidate()
        App.io.execute {
            val l = try { Find.servers(t) } catch (_: Exception) { null }
            App.ui.post {
                when {
                    l == null -> status = "Can't reach plex.tv. Press OK to try again."
                    l.isEmpty() -> status = "This account doesn't have any Plex servers yet. Once someone shares one with it, press OK."
                    l.size == 1 -> pick(l[0])
                    else -> openMenu("Which server?", l.map { it.name + if (it.owned) "" else "  (shared)" }, 0) { k -> pick(l[k]) }
                }
                invalidate()
            }
        }
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        if (isOk(code) && ev.repeatCount == 0 && this.code.isEmpty()) { if (acct.isNotEmpty()) again() else { status = "Getting a code…"; start() }; return true }
        return false
    }
}


/** Who is watching. With nobody picked, the server treats the house as its owner. */
class ProfilesScreen(a: MainActivity, private val must: Boolean = false) : CanvasScreen(a) {
    private var users: List<Who.User> = Who.users(); private var sel = 0; private var note = ""; private var busy = false
    init { sel = users.indexOfFirst { it.name == Profile.name }.coerceAtLeast(0) }

    override fun onShow() {
        super.onShow()
        App.io.execute {
            try {
                val j = Tv.call("home/users", "GET", Profile.home); P.edit().putString("homeUsers", j).apply()
                App.ui.post { if (!busy) { users = Who.users(j); sel = sel.coerceIn(0, (users.size - 1).coerceAtLeast(0)) }; if (users.isEmpty()) note = "This Plex account has no Home users yet. Add them at plex.tv under Plex Home."; invalidate() }
            }
            catch (e: Unauthorized) { App.ui.post { note = "Plex signed this stick out. Sign in again from Settings."; Profile.signedIn(""); invalidate() } }
            catch (_: Exception) { App.ui.post { if (users.isEmpty()) note = "Can't reach plex.tv"; invalidate() } }
        }
    }

    /** When someone has to be picked (first sign-in, or "Ask who's watching"), Back doesn't skip it. */
    override fun back(): Boolean { if (!must || users.isEmpty()) return false; say("Pick who's watching"); return true }

    private fun pick(u: Who.User) {
        if (busy) return
        Who.pick(act, u, { b -> busy = b; note = if (b) "Switching to ${u.name}…" else ""; invalidate() }) { err -> note = err; invalidate() }
    }

    /** ☰ on a person: open the app as them, or forget their saved PIN. */
    private fun options(u: Who.User) {
        val l = ArrayList<Pair<String, () -> Unit>>()
        if (Who.startAs == u.uuid) l.add("Stop opening the app as ${u.name}" to { Who.startAs = ""; say("The app will carry on as the last person") })
        else l.add("Open the app as ${u.name}" to { Who.startAs = u.uuid; say(if (u.locked && !Pins.has(u.uuid)) "Opens as ${u.name}. Tick Remember PIN next time to skip the PIN." else "The app will open as ${u.name}") })
        if (Pins.has(u.uuid)) l.add("Forget saved PIN" to { Pins.forget(u.uuid); say("PIN forgotten for ${u.name}") })
        openMenu(u.name, l.map { it.first }, 0) { k -> l[k].second(); invalidate() }
    }

    private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = 7f }
    private companion object { const val PER = 5; const val R = 92f; const val STEP = 300f; const val ROW = 360f }

    /** Centre of person [i]: rows of up to five, each row centred on the screen. */
    private fun spot(i: Int): Pair<Float, Float> {
        // Narrow (upright) screens fit fewer people per row; everything centres on the screen's middle.
        val per = ((Kit.W - 2 * Kit.M) / STEP).toInt().coerceIn(1, PER)
        val row = i / per; val inRow = minOf(per, users.size - row * per)
        val x = Kit.W / 2 - (inRow - 1) * STEP / 2 + (i % per) * STEP
        val rows = (users.size + per - 1) / per
        val y = Kit.H / 2 - (rows - 1) * ROW / 2 + row * ROW - 30f
        return x to y
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        fun centre(t: String, y: Float, p: android.graphics.Paint, cx: Float = Kit.W / 2) = c.drawText(t, cx - p.measureText(t) / 2, y, p)
        val top = if (users.isEmpty()) Kit.H / 2 else spot(0).second - R - 130f
        centre("Who's watching?", top, Kit.title)
        val hint = note.ifEmpty { if (users.isEmpty()) "" else if (App.touch) "Tap to pick     hold for options" else "OK to pick     ☰ for options" }
        centre(hint, top + 56f, Kit.bodyDim)
        users.forEachIndexed { i, u ->
            val (x, y) = spot(i); val on = i == sel
            CanvasScreen.hit(c, x - R - 10, y - R - 10, 2 * R + 20, 2 * R + 120) { sel = i }
            val r = if (on) R * 1.08f else R
            Avatar.draw(c, x, y, r, if (on) Kit.INK else Kit.DIM, u) { invalidate() }
            if (on) { ring.color = Kit.LIME; c.drawCircle(x, y, r + 10f, ring) }
            val name = Kit.cut(u.name, if (on) Kit.tabOn else Kit.tab, STEP - 30f)
            centre(name, y + R + 62f, if (on) Kit.tabOn else Kit.tab, x)
            val tags = listOfNotNull(if (u.name == Profile.name) "Watching now" else null, if (Who.startAs == u.uuid) "Opens as" else null,
                if (u.locked) (if (Pins.has(u.uuid)) "PIN saved" else "PIN") else null).joinToString("  ·  ")
            if (tags.isNotEmpty()) centre(Kit.cut(tags, Kit.small, STEP - 20f), y + R + 98f, Kit.small, x)
        }
        return false
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        val n = users.size
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (sel > 0) sel--
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (sel < n - 1) sel++
            KeyEvent.KEYCODE_DPAD_UP -> if (sel >= PER) sel -= PER
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel + PER < n) sel += PER else if (sel / PER < (n - 1) / PER) sel = n - 1
            KeyEvent.KEYCODE_MENU -> { if (ev.repeatCount == 0 && !busy) users.getOrNull(sel)?.let { options(it) } }
            else -> { if (!isOk(code)) return false; if (ev.repeatCount == 0) users.getOrNull(sel)?.let { pick(it) } }
        }
        invalidate()
        return true
    }
}

/** Film and show requests. Signs in to Seerr as whoever is watching, with their Plex account. */
object Seerr {
    /** Typed in Settings (wins), else the address the search found. */
    private val typed get() = App.prefs.getString("seerr", "")!!
    val base get() = typed.ifEmpty { live ?: App.prefs.getString("seerrFound", "")!!.ifEmpty { guess() } }
    /** What Settings shows. */
    val label get() = typed.ifEmpty { live ?: App.prefs.getString("seerrFound", "")!!.ifEmpty { "Not found yet (press to search)" } }
    @Volatile private var live: String? = null
    private var cookie: String? = null
    fun forget() { cookie = null; live = null }

    private fun hostOf(b: String): String? {
        val host = Regex("^https?://([^/:]+)").find(b)?.groupValues?.get(1) ?: return null
        return Regex("^(\\d+)-(\\d+)-(\\d+)-(\\d+)\\..*plex\\.direct$").find(host)?.groupValues?.drop(1)?.joinToString(".") ?: host
    }
    /** Port 5055 on the Plex machine (its plain address, not Plex's secure name). */
    private fun guess() = "http://" + (hostOf(Plex.base) ?: "") + ":5055"

    /** Is Seerr (or Overseerr/Jellyseerr) answering at this address? */
    private fun answers(u: String, ms: Int = 1500): Boolean = try {
        val c = URL("$u/api/v1/status").openConnection() as HttpURLConnection
        c.connectTimeout = ms; c.readTimeout = ms + 1500
        c.responseCode == 200 && c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }.contains("\"version\"")
    } catch (_: Exception) { false }

    /** Blocking. An address that answers: the typed one, the one found before, its outside address, else a fresh search. */
    fun reach(): String? {
        live?.let { return it }
        if (typed.isNotEmpty()) return typed.also { live = it }
        val found = App.prefs.getString("seerrFound", "")!!
        if (found.isNotEmpty() && answers(found)) return keep(found)   // keep() also refreshes the outside address
        val away = App.prefs.getString("seerrAway", "")!!
        if (away.isNotEmpty() && answers(away)) { live = away; return away }
        return search()
    }

    /** Blocking. Looks for Seerr on port 5055: first at the Plex server's addresses, then at every device on this network. */
    fun search(): String? {
        val hosts = LinkedHashSet<String>()
        (listOf(Plex.base) + Conn.alts).forEach { b -> hostOf(b)?.let { h -> hosts.add(h) } }
        for (h in hosts) { val u = "http://$h:5055"; if (answers(u)) return keep(u) }
        val me = try { java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address && it.isSiteLocalAddress }?.hostAddress } catch (_: Exception) { null } ?: return null
        val pre = me.substringBeforeLast('.')
        val hit = java.util.concurrent.atomic.AtomicReference<String?>()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(32)
        try {
            (1..254).map { n -> pool.submit { if (hit.get() == null && "$pre.$n" !in hosts) { val u = "http://$pre.$n:5055"; if (answers(u, 500)) hit.compareAndSet(null, u) } } }
                .forEach { f -> try { f.get() } catch (_: Exception) {} }
        } finally { pool.shutdownNow() }
        return hit.get()?.let { keep(it) }
    }

    /** Remembers what was found, and Seerr's own outside address (its Application URL) for when this device is away from home. */
    private fun keep(u: String): String {
        live = u; App.prefs.edit().putString("seerrFound", u).apply()
        try {
            val c = URL("$u/api/v1/settings/public").openConnection() as HttpURLConnection; c.connectTimeout = 3000; c.readTimeout = 5000
            val a = JSONObject(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }).optString("applicationUrl").trimEnd('/')
            if (a.startsWith("http")) App.prefs.edit().putString("seerrAway", a).apply()
        } catch (_: Exception) {}
        return u
    }

    private fun call(path: String, body: String? = null, first: Boolean = true): String {
        val b = reach() ?: throw IOException("Seerr: couldn't find it on this network. Type its address in Settings, Server")
        // An address that stops answering (left the house, Seerr moved) is dropped, so the next try looks again.
        if (cookie == null) try { signIn(b) } catch (e: java.net.SocketException) { live = null; throw e } catch (e: java.net.SocketTimeoutException) { live = null; throw e }
        val c = URL("$b/api/v1/$path").openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 20000; c.setRequestProperty("Cookie", cookie ?: "")
        if (body != null) { c.requestMethod = "POST"; c.setRequestProperty("Content-Type", "application/json"); c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
        val code = try { c.responseCode } catch (e: IOException) { live = null; cookie = null; throw e }
        if ((code == 401 || code == 403) && first && body == null) { c.errorStream?.use { it.readBytes() }; cookie = null; return call(path, body, false) }
        if (code >= 400) { val e = c.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""; throw IOException(try { JSONObject(e).optString("message") } catch (_: Exception) { "" }.ifEmpty { "Seerr said $code" }) }
        return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun signIn(b: String) {
        if (Profile.acct.isEmpty()) throw Unauthorized()
        val c = URL("$b/api/v1/auth/plex").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 4000; c.readTimeout = 20000
        c.setRequestProperty("Content-Type", "application/json"); c.doOutput = true
        c.outputStream.use { it.write(JSONObject().put("authToken", Profile.acct).toString().toByteArray()) }
        if (c.responseCode >= 400) { c.errorStream?.use { it.readBytes() }; throw IOException("Seerr wouldn't let this Plex account in") }
        c.inputStream.use { it.readBytes() }
        cookie = c.headerFields.entries.filter { it.key.equals("Set-Cookie", true) }.flatMap { it.value }.map { it.substringBefore(';') }.joinToString("; ")
    }

    class Hit(val item: Item, val tmdb: Int, val tv: Boolean, val status: Int, val plexId: String) {
        val state get() = when (status) { 5 -> "In your library"; 4 -> "Partly in your library"; 3 -> "On its way"; 2 -> "Requested"; else -> "" }
    }

    /** Blocking. */
    fun search(q: String): List<Hit> {
        val arr = JSONObject(call("search?query=${Plex.enc(q)}&page=1&language=en")).getJSONArray("results")
        val out = ArrayList<Hit>()
        for (k in 0 until arr.length()) {
            val o = arr.getJSONObject(k); val tv = o.optString("mediaType") == "tv"
            if (!tv && o.optString("mediaType") != "movie") continue
            val i = Item(); i.type = if (tv) "show" else "movie"
            fun s(n: String) = if (o.isNull(n)) "" else o.optString(n)
            i.title = s(if (tv) "name" else "title"); i.summary = s("overview")
            i.year = s(if (tv) "firstAirDate" else "releaseDate").take(4).toIntOrNull() ?: 0
            if (s("posterPath").isNotEmpty()) i.thumb = "https://image.tmdb.org/t/p/w342" + s("posterPath")
            if (s("backdropPath").isNotEmpty()) i.art = "https://image.tmdb.org/t/p/w1280" + s("backdropPath")
            i.rating = o.optDouble("voteAverage", 0.0).toFloat()
            val mi = o.optJSONObject("mediaInfo")
            out.add(Hit(i, o.getInt("id"), tv, mi?.optInt("status") ?: 0, mi?.let { if (it.isNull("ratingKey")) "" else it.optString("ratingKey") } ?: ""))
        }
        return out
    }

    /** Season numbers, without the specials. Blocking. */
    fun seasons(tmdb: Int): List<Int> {
        val a = JSONObject(call("tv/$tmdb")).optJSONArray("seasons") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it).optInt("seasonNumber") }.filter { it > 0 }
    }

    fun request(h: Hit, seasons: List<Int>?) {
        val j = JSONObject().put("mediaType", if (h.tv) "tv" else "movie").put("mediaId", h.tmdb)
        if (h.tv) j.put("seasons", if (seasons == null) "all" else JSONArray(seasons))
        call("request", j.toString())
    }
}

/** Search results from Seerr, for things Plex doesn't have. */
class RequestScreen(a: MainActivity, private val q: String) : CanvasScreen(a) {
    private var hits: List<Seerr.Hit> = emptyList(); private var sel = 0; private var f = 1f; private var note = "Searching…"
    private val art = Backdrop(this); private val sy = Glide(); private val cols get() = Kit.COLS; private val rowH = Kit.PH + 110f
    private var started = false

    override fun onShow() { super.onShow(); if (!started || hits.isEmpty()) { started = true; load() } }

    private fun load() {
        note = "Searching…"; invalidate()
        App.io.execute {
            try { val l = Seerr.search(q); App.ui.post { hits = l; sel = sel.coerceIn(0, (l.size - 1).coerceAtLeast(0)); note = if (l.isEmpty()) "Nothing found for “$q”" else ""; invalidate() } }
            catch (e: Unauthorized) { App.ui.post { note = "Sign in to Plex to make requests"; invalidate(); if (act.top === this && !asked) { asked = true; act.push(SignInScreen(act, true)) } } }
            catch (e: Exception) { App.ui.post { note = e.message?.takeIf { it.startsWith("Seerr") } ?: "Can't reach Seerr at ${Seerr.base}"; invalidate() } }
        }
    }
    private var asked = false

    private fun pick(h: Seerr.Hit) {
        if (h.plexId.isNotEmpty() && h.status == 5) { act.open(h.plexItem()); return }
        val l = ArrayList<Pair<String, () -> Unit>>()
        if (h.plexId.isNotEmpty()) l.add("Open" to { act.open(h.plexItem()) })
        if (h.status == 2 || h.status == 3 || h.status == 5) { if (l.isEmpty()) { say("${h.state} already"); return } }
        if (!h.tv) { if (h.status < 2) l.add("Request this film" to { send(h, null) }) }
        else {
            l.add("Request every season" to { send(h, null) })
            l.add("Request the first season" to { send(h, listOf(1)) })
            l.add("Request the latest season" to { latest(h) })
        }
        openMenu(h.item.title, l.map { it.first }, 0) { x -> l[x].second() }
    }
    private fun Seerr.Hit.plexItem() = Item().also { it.id = plexId; it.type = item.type; it.title = item.title; it.year = item.year; it.summary = item.summary }

    private fun latest(h: Seerr.Hit) { App.io.execute { val n = try { Seerr.seasons(h.tmdb).maxOrNull() } catch (_: Exception) { null }; App.ui.post { if (n == null) say("Seerr doesn't list any seasons") else send(h, listOf(n)) } } }

    private fun send(h: Seerr.Hit, seasons: List<Int>?) {
        say("Requesting…")
        App.io.execute {
            val err = try { Seerr.request(h, seasons); null } catch (e: Exception) { e.message ?: "Can't reach Seerr" }
            App.ui.post { say(err ?: "Requested ${h.item.title}"); if (err == null) load() }
        }
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        var busy = art.draw(c, dt) or sy.step(dt)
        if (f < 1f) { f = (f + dt * 8).coerceAtMost(1f); busy = true }
        val h = hits.getOrNull(sel)
        c.drawText("Request", Kit.M, 92f, Kit.head)
        c.drawText(Kit.cut(note.ifEmpty { h!!.item.title + (if (h.state.isNotEmpty()) "   ·   " + h.state else "") }, Kit.bodyDim, 1300f), Kit.M + 170, 92f, Kit.bodyDim)
        h?.let { art.aim(it.item.artKey) }
        c.save(); c.clipRect(0f, 130f, Kit.W, Kit.H)
        for (i in hits.indices) {
            val y = 160f + (i / cols) * rowH - sy.v
            if (y > Kit.H || y < -rowH) continue
            val x = Kit.M + (i % cols) * (Kit.PW + 24f)
            CanvasScreen.hit(c, x, y, Kit.PW.toFloat(), Kit.PH.toFloat()) { if (sel != i) { sel = i; f = 0f } }
            busy = Kit.card(c, hits[i].item, x, y, false, if (i == sel) f else 0f, true, now) || busy
            val st = hits[i].state
            if (st.isNotEmpty()) { val w = Kit.badge.measureText(st); Kit.round(c, x + 10, y + 10, w + 24, 36f, 8f, Kit.LIME); c.drawText(st, x + 22, y + 36, Kit.badge) }
        }
        c.restore()
        return busy
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        val n = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (sel % cols > 0) sel - 1 else sel
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (sel % cols < cols - 1) sel + 1 else sel
            KeyEvent.KEYCODE_DPAD_UP -> sel - cols
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel / cols < (hits.size - 1) / cols) minOf(sel + cols, hits.size - 1) else sel
            else -> {
                if (!isOk(code)) return false
                if (ev.repeatCount == 0) { val h = hits.getOrNull(sel); if (h != null) pick(h) else load() }
                return true
            }
        }
        if (n in hits.indices && n != sel) { sel = n; f = 0f; sy.to = ((sel / cols) * rowH - 30f).coerceAtLeast(0f) }
        return true
    }
}
