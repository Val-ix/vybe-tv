package io.github.valix.vybe

import android.graphics.Canvas
import android.view.KeyEvent
import org.json.JSONArray
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL

/** Finding a Plex server: on the home network first, then through the Plex account. */
object Find {
    class Lan(val name: String, val base: String)
    class Res(val name: String, val token: String, val owned: Boolean, val uris: List<String>, val hosts: Set<String>)

    /** Plex servers answer this broadcast within a second or two. */
    fun lan(): List<Lan> {
        val out = LinkedHashMap<String, Lan>()
        try {
            DatagramSocket().use { s ->
                s.broadcast = true; s.soTimeout = 400
                val msg = "M-SEARCH * HTTP/1.1\r\n\r\n".toByteArray()
                for (to in listOf("239.0.0.250", "255.255.255.255")) try { s.send(DatagramPacket(msg, msg.size, InetAddress.getByName(to), 32414)) } catch (_: Exception) {}
                val end = System.currentTimeMillis() + 2000; val buf = ByteArray(2048)
                while (System.currentTimeMillis() < end) {
                    val p = DatagramPacket(buf, buf.size)
                    try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                    val t = String(p.data, 0, p.length)
                    fun field(k: String) = Regex("(?im)^$k:\\s*(.+)$").find(t)?.groupValues?.get(1)?.trim() ?: ""
                    val ip = p.address.hostAddress ?: continue
                    val port = field("Port").ifEmpty { "32400" }
                    out[ip] = Lan(field("Name").ifEmpty { ip }, "http://$ip:$port")
                }
            }
        } catch (_: Exception) {}
        return out.values.toList()
    }

    /** 200 = opens without signing in, 401 = needs an account, -1 = no answer. */
    fun open(base: String, token: String = ""): Int = try {
        val c = URL("$base/library/sections").openConnection() as HttpURLConnection
        c.connectTimeout = 2500; c.readTimeout = 4000
        for ((k, v) in Plex.headers) if (k != "X-Plex-Token") c.setRequestProperty(k, v)
        if (token.isNotEmpty()) c.setRequestProperty("X-Plex-Token", token)
        c.responseCode.also { c.disconnect() }
    } catch (_: Exception) { -1 }

    /** Every server this account can use: its own and any shared with it. */
    fun servers(acct: String): List<Res> {
        val a = JSONArray(Tv.call("resources?includeHttps=1&includeRelay=1", "GET", acct))
        val l = ArrayList<Res>()
        for (i in 0 until a.length()) {
            val r = a.getJSONObject(i)
            if (!r.optString("provides").contains("server")) continue
            val cs = r.optJSONArray("connections") ?: JSONArray()
            val all = (0 until cs.length()).map { cs.getJSONObject(it) }
            // Home network first, then the internet, then Plex's relay.
            val order = all.sortedBy { c -> if (c.optBoolean("relay")) 2 else if (c.optBoolean("local")) 0 else 1 }.map { it.optString("uri") }.filter { it.isNotEmpty() }
            l.add(Res(r.optString("name"), r.optString("accessToken"), r.optBoolean("owned"), order, all.map { c -> c.optString("address") + ":" + c.optInt("port") }.toSet()))
        }
        return l.sortedBy { if (it.owned) 0 else 1 }
    }

    /** The account's server that lists [base] as one of its own addresses, if any. */
    fun matching(l: List<Res>, base: String): Res? {
        val u = try { URL(base) } catch (_: Exception) { return null }
        val key = u.host + ":" + (if (u.port > 0) u.port else 32400)
        return l.firstOrNull { key in it.hosts }
    }

    /**
     * Signed in to Plex (for profiles) but still reaching the server without a key: switch to the
     * account's own listed address for that server (secure first) and its key. Runs in the background.
     */
    fun upgrade(done: () -> Unit) {
        val acct = App.prefs.getString("homeTok", "")!!
        if (acct.isEmpty() || Plex.token.isNotEmpty() || Plex.base.isEmpty()) return
        App.io.execute {
            val r = try { matching(servers(acct), Plex.base) } catch (_: Exception) { null }
            if (r != null && connect(r, acct)) App.ui.post(done)
        }
    }

    /** Uses the first address of [r] that answers (Plex's own list, secure addresses first); false if none do. */
    fun connect(r: Res, acct: String): Boolean {
        for (u in r.uris) if (open(u, r.token) == 200) {
            Plex.saveServer(u); Plex.saveToken(r.token); Profile.signedIn(acct); Conn.remember(r.uris, r.name); return true
        }
        return false
    }
}

/** First start, or the server has gone. Signing in is the one big step; the other ways sit behind a small link. */
class SetupScreen(a: MainActivity) : CanvasScreen(a) {
    private class Way(val name: String, val about: String)
    private val main = Way("Sign in with Plex", "Use your Plex account to reach your own servers, at home or away, plus any shared with you.")
    private val others = listOf(
        Way("Find a server on this network", "For a Plex server in the house that lets the home network in without an account."),
        Way("Type the server address", "If you know where the server is, for example 192.168.1.20:32400."))
    private var sel = 0; private var more = false; private var running = false; private var status = ""

    private fun search() {
        running = true; status = "Looking for Plex on your network…"; invalidate()
        App.io.execute {
            val l = Find.lan()
            val open = l.filter { Find.open(it.base) == 200 }
            App.ui.post {
                running = false
                if (act.top !== this) return@post
                when {
                    open.size == 1 -> use(open[0].base)
                    open.size > 1 -> openMenu("Which Plex server?", open.map { it.name }, 0) { use(open[it].base) }
                    // Found, but it wants an account: sign in, and the account's own addresses for it are used.
                    l.isNotEmpty() -> { Plex.saveServer(l[0].base); act.replace(SignInScreen(act)) }
                    else -> { status = "No Plex server found on this network. Signing in is the easiest way."; sel = 0 }
                }
                invalidate()
            }
        }
    }

    private fun type() {
        val t = android.widget.EditText(act).apply { hint = "192.168.1.20:32400"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
        android.app.AlertDialog.Builder(act).setTitle("Plex server address").setView(t).setPositiveButton("Connect") { _, _ ->
            var u = t.text.toString().trim(); if (u.isEmpty()) return@setPositiveButton
            if (!u.startsWith("http")) u = "http://$u"
            if (u.indexOf(':', 7) < 0) u += ":32400"
            running = true; status = "Connecting…"; invalidate()
            App.io.execute {
                val code = Find.open(u)
                App.ui.post {
                    running = false
                    when (code) {
                        200 -> use(u)
                        401, 403 -> { Plex.saveServer(u); act.replace(SignInScreen(act)) }
                        else -> status = "Nothing answered at $u. Check the address and try again."
                    }
                    invalidate()
                }
            }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun use(base: String) { Plex.saveServer(base); Plex.saveToken(""); act.pop(); act.main.restart() }

    private fun card(c: Canvas, w: Way, y: Float, h: Float, on: Boolean, big: Boolean) {
        Kit.round(c, Kit.M, y, 1500f, h, 20f, if (on) Kit.LIME else Kit.SURF)
        c.drawText(w.name, Kit.M + 40, y + (if (big) 62 else 50), if (on) Kit.headOn else Kit.head)
        val p = if (on) Kit.btnOn else Kit.bodyDim
        c.drawText(Kit.cut(w.about, p, 1420f), Kit.M + 40, y + (if (big) 112 else 94), p)
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        Logo.full(c, Kit.M, 96f, 78f)
        c.drawText("Welcome to Vybe", Kit.M, 260f, Kit.title)
        c.drawText("Plays films, shows, music and pictures from Plex.", Kit.M, 316f, Kit.bodyDim)
        if (!running) CanvasScreen.hit(c, Kit.M, 380f, 1500f, 150f) { sel = 0 }
        card(c, main, 380f, 150f, sel == 0 && !running, true)
        var y = 566f
        if (!more) {
            val on = sel == 1 && !running; val t = "Other ways to connect"
            if (!running) CanvasScreen.hit(c, Kit.M, y, Kit.btn.measureText(t) + 64, 56f) { sel = 1 }
            if (on) Kit.round(c, Kit.M, y, Kit.btn.measureText(t) + 64, 56f, 28f, Kit.LIME)
            c.drawText(t, Kit.M + 32, y + 37, if (on) Kit.btnOn else Kit.tab)
            y += 90
        } else {
            c.drawText("OTHER WAYS TO CONNECT", Kit.M + 4, y + 20, Kit.small); y += 40
            others.forEachIndexed { i, w -> if (!running) CanvasScreen.hit(c, Kit.M, y, 1500f, 128f) { sel = i + 1 }; card(c, w, y, 128f, sel == i + 1 && !running, false); y += 148 }
        }
        if (status.isNotEmpty()) c.drawText(status, Kit.M, y + 30, Kit.body)
        if (running) { for (i in 0..2) { val s = kotlin.math.sin((now % 900) / 900f * 6.283f - i * .9f); Kit.fill.color = Kit.LIME; c.drawCircle(Kit.M + 14 + i * 40, y + 90, 9f + 5f * s, Kit.fill) }; return true }
        return false
    }

    override fun back(): Boolean { if (more) { more = false; sel = 1; invalidate(); return true }; return false }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        if (running) return true
        val last = if (more) others.size else 1
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (sel > 0) sel--
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel < last) sel++
            else -> {
                if (!isOk(code)) return false
                if (ev.repeatCount == 0) when {
                    sel == 0 -> { Plex.saveServer(""); act.replace(SignInScreen(act)) }
                    !more -> { more = true; sel = 1 }
                    sel == 1 -> search()
                    else -> type()
                }
            }
        }
        return true
    }
}
