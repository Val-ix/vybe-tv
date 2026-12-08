package io.github.valix.vybe

import android.graphics.Canvas
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URL

/** Rows pinned to the side menu (☰ on a Home row → Pin to the side menu), for each person. */
object Pinned {
    class Pin(val id: String, val title: String, val path: String)
    private val key get() = "pins" + Profile.suffix
    fun list(): List<Pin> = try {
        val a = JSONArray(App.prefs.getString(key, "[]")); (0 until a.length()).map { a.getJSONArray(it) }.map { Pin(it.getString(0), it.getString(1), it.getString(2)) }
    } catch (_: Exception) { emptyList() }
    private fun save(l: List<Pin>) = App.prefs.edit().putString(key, JSONArray(l.map { JSONArray(listOf(it.id, it.title, it.path)) }).toString()).apply()
    fun has(id: String) = list().any { it.id == id }
    fun add(id: String, title: String, path: String) { if (!has(id)) save(list() + Pin(id, title, path)) }
    fun remove(id: String) = save(list().filter { it.id != id })
    /** A row's address without its page size, so the library page can ask for as much as it needs. */
    fun base(path: String): String {
        val p = path.replace(Regex("&?X-Plex-Container-(Start|Size)=\\d+"), "").replace("?&", "?")
        return if ('?' in p) p else "$p?"
    }
}

/** "Build your own row": library, unseen or not, genre, length, quality and order, one choice at a time. */
class Builder(private val s: CanvasScreen, private val libs: List<Item>, private val done: (String, String, String) -> Unit) {
    private lateinit var lib: Item
    private var unseen = true; private var genre: Item? = null; private var len = 0; private var hd = 0; private var sort = 0
    private val film get() = lib.type == "movie"
    private val LENS: List<Pair<String, String>> = listOf("Any length" to "", "Under 90 minutes" to "&duration%3C=5400000", "Under 2 hours" to "&duration%3C=7200000", "Over 2 hours" to "&duration%3E=7200000")
    private val HDS: List<Pair<String, String>> = listOf("Any quality" to "", "4K only" to "&resolution=4k", "HD (1080p)" to "&resolution=1080")
    private val SORTS: List<Pair<String, String>> = listOf("Recently added" to "addedAt:desc", "Newest releases" to "originallyAvailableAt:desc", "Best rated" to "audienceRating:desc", "Random" to "random", "A to Z" to "titleSort")

    fun start(): Unit { if (libs.size == 1) { lib = libs[0]; seen() } else s.openMenu("Build your own row\tWhich library?", libs.map { it.title }, 0) { lib = libs[it]; seen() } }
    private fun seen(): Unit = s.openMenu("Build your own row\t${lib.title}", listOf("Only ones I haven't seen", "Everything"), 0, { start() }) { unseen = it == 0; genres() }
    private fun genres(): Unit {
        Plex.load("/library/sections/${lib.key}/genre", { s.say("Can't reach Plex") }) { p ->
            val g = p.items
            s.openMenu("Build your own row\tGenre", listOf("Any genre") + g.map { it.title }, 0, { seen() }) { genre = if (it == 0) null else g[it - 1]; if (film) length() else order() }
        }
    }
    private fun length(): Unit = s.openMenu("Build your own row\tLength", LENS.map { it.first }, 0, { genres() }) { len = it; quality() }
    private fun quality(): Unit = s.openMenu("Build your own row\tPicture", HDS.map { it.first }, 0, { length() }) { hd = it; order() }
    private fun order(): Unit = s.openMenu("Build your own row\tIn what order?", SORTS.map { it.first }, 0, { if (film) quality() else genres() }) { sort = it; finish() }

    private fun finish() {
        val t = if (film) 1 else 2
        var p = "/library/sections/${lib.key}/all?type=$t&sort=${SORTS[sort].second}"
        if (unseen) p += if (film) "&unwatched=1" else "&unwatchedLeaves=1"
        genre?.let { p += "&genre=${it.key}" }
        if (film) p += LENS[len].second + HDS[hd].second
        val words = ArrayList<String>()
        if (unseen) words.add("Unseen")
        genre?.let { words.add(it.title.lowercase()) }
        words.add(if (film) "films" else "shows")
        if (film && len > 0) words.add(LENS[len].first.lowercase())
        if (film && hd == 1) words.add("in 4K") else if (film && hd == 2) words.add("in HD")
        var title = words.joinToString(" ").replaceFirstChar { it.uppercase() }
        if (sort > 0) title += " · " + SORTS[sort].first.lowercase()
        if (libs.size > 1) title += " (${lib.title})"
        done("cus:" + Integer.toHexString(p.hashCode()), title, p)
    }
}

/**
 * Copying settings to another TV on the same network: this TV shows a four-digit code and answers
 * for ten minutes; the other TV finds it by a broadcast and fetches the settings with the code.
 * Sign-in, server, saved PINs and the TV's own identity are never sent.
 */
object Share {
    const val PORT = 8790
    private val PRIVATE = Regex("^(token|homeTok|acct|cid|base|profId|profName|profUuid|homeUsers|lastTab|seerrCookie|doorKey|doorLink|update.*|upd.*|crash.*|pin_.*|indexAt|rowsFollow.*)$")

    fun export(): String {
        val o = JSONObject()
        for ((k, v) in App.prefs.all) {
            if (PRIVATE.matches(k.substringBefore('@'))) continue
            when (v) {
                is Boolean -> o.put(k, JSONArray(listOf("b", v))); is Int -> o.put(k, JSONArray(listOf("i", v)))
                is Long -> o.put(k, JSONArray(listOf("l", v))); is Float -> o.put(k, JSONArray(listOf("f", v.toDouble())))
                is String -> o.put(k, JSONArray(listOf("s", v)))
            }
        }
        return o.toString()
    }

    fun import(json: String): Int {
        val o = JSONObject(json); val e = App.prefs.edit(); var n = 0
        for (k in o.keys()) {
            if (PRIVATE.matches(k.substringBefore('@'))) continue
            val a = o.getJSONArray(k)
            when (a.getString(0)) {
                "b" -> e.putBoolean(k, a.getBoolean(1)); "i" -> e.putInt(k, a.getInt(1)); "l" -> e.putLong(k, a.getLong(1))
                "f" -> e.putFloat(k, a.getDouble(1).toFloat()); "s" -> e.putString(k, a.getString(1)); else -> continue
            }
            n++
        }
        e.commit(); return n
    }

    @Volatile private var serving = false
    private var tcp: ServerSocket? = null; private var udp: DatagramSocket? = null

    /** Answers for ten minutes (or until stopped) to the other TV's broadcast and its request with [code]. */
    fun serve(code: String, got: () -> Unit) {
        stop(); serving = true
        val until = System.currentTimeMillis() + 10 * 60000
        Thread {
            try {
                val u = DatagramSocket(PORT).also { udp = it }; u.soTimeout = 1000
                val buf = ByteArray(64)
                while (serving && System.currentTimeMillis() < until) {
                    try {
                        val p = DatagramPacket(buf, buf.size); u.receive(p)
                        if (String(p.data, 0, p.length) == "VYBE?") { val r = "VYBE!".toByteArray(); u.send(DatagramPacket(r, r.size, p.address, p.port)) }
                    } catch (_: SocketTimeoutException) {}
                }
            } catch (_: Exception) {} finally { try { udp?.close() } catch (_: Exception) {} }
        }.start()
        Thread {
            try {
                val ss = ServerSocket(PORT).also { tcp = it }; ss.soTimeout = 1000
                while (serving && System.currentTimeMillis() < until) {
                    val sock = try { ss.accept() } catch (_: SocketTimeoutException) { continue }
                    sock.use { c ->
                        c.soTimeout = 5000
                        val line = c.getInputStream().bufferedReader().readLine() ?: ""
                        val ok = line.startsWith("GET /settings?code=$code ")
                        val body = (if (ok) export() else "no").toByteArray()
                        c.getOutputStream().write(("HTTP/1.0 ${if (ok) "200 OK" else "403 Forbidden"}\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray() + body)
                        if (ok) App.ui.post(got)
                    }
                }
            } catch (_: Exception) {} finally { try { tcp?.close() } catch (_: Exception) {}; serving = false }
        }.start()
    }

    fun stop() { serving = false; try { tcp?.close() } catch (_: Exception) {}; try { udp?.close() } catch (_: Exception) {} }

    /** Finds the TV showing a code and copies its settings. [done] gets how many were copied, or an error. */
    fun fetch(code: String, done: (Int, String) -> Unit) {
        Thread {
            var n = -1; var err = "No TV on this network is sharing its settings. Choose Send on the other TV first."
            try {
                val found = ArrayList<InetAddress>()
                DatagramSocket().use { u ->
                    u.broadcast = true; u.soTimeout = 700
                    val q = "VYBE?".toByteArray()
                    u.send(DatagramPacket(q, q.size, InetAddress.getByName("255.255.255.255"), PORT))
                    val buf = ByteArray(64); val end = System.currentTimeMillis() + 1800
                    while (System.currentTimeMillis() < end) try { val p = DatagramPacket(buf, buf.size); u.receive(p); if (String(p.data, 0, p.length) == "VYBE!") found.add(p.address) } catch (_: SocketTimeoutException) {}
                }
                for (a in found.distinct()) {
                    val c = URL("http://${a.hostAddress}:$PORT/settings?code=$code").openConnection() as HttpURLConnection
                    c.connectTimeout = 3000; c.readTimeout = 5000
                    if (c.responseCode == 200) { n = import(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }); break }
                    else err = "That code isn't right. Check the number on the other TV."
                }
            } catch (_: Exception) { err = "Couldn't reach the other TV." }
            App.ui.post { done(n, err) }
        }.start()
    }

    /** Text and poster sizes are set when the app starts, so start it again. */
    fun restart(act: MainActivity) {
        val i = act.packageManager.getLaunchIntentForPackage(act.packageName) ?: return
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        act.startActivity(i)
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}

/** Shows the code while this TV shares its settings. */
class ShareScreen(a: MainActivity) : CanvasScreen(a) {
    private val code = (1000..9999).random().toString()
    private var note = "Waiting for the other TV…"
    override fun onShow() { super.onShow(); Share.serve(code) { note = "Sent. The other TV now has these settings."; invalidate() } }
    override fun destroy() { Share.stop() }
    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        fun centre(t: String, y: Float, p: android.graphics.Paint) = c.drawText(t, Kit.W / 2 - p.measureText(t) / 2, y, p)
        centre("Send settings to another TV", 260f, Kit.title)
        centre("On the other TV: Settings, Phone, doorbell & other TVs, Get settings from another TV, and enter", 340f, Kit.bodyDim)
        centre(code, 560f, Kit.big)
        centre(note, 680f, Kit.body)
        centre("Both TVs need to be on the same network. Sign-in and saved PINs are never sent. Back stops sharing.", 1000f, Kit.small)
        return false
    }
    override fun key(code: Int, ev: KeyEvent) = false
}

/**
 * Staying connected: the account lists several addresses for the server (secure home address,
 * plain home address, internet address, Plex's relay). If the one in use stops answering, the next
 * working one is used, and the first is tried again every ten minutes.
 */
object Conn {
    private val lock = Any()
    val alts: List<String> get() = try { val a = JSONArray(App.prefs.getString("alts", "[]")); (0 until a.length()).map { a.getString(it) } } catch (_: Exception) { emptyList() }
    val name: String get() = App.prefs.getString("serverName", "") ?: ""
    fun remember(uris: List<String>, name: String) { App.prefs.edit().putString("alts", JSONArray(uris).toString()).putString("serverName", name).apply() }

    private fun down(e: Exception) = e !is Unauthorized && e.message?.startsWith("HTTP ") != true

    /** Off the UI thread, after a request to [failed] couldn't connect. Returns the address now in use, or null. */
    fun recover(failed: String, e: Exception): String? {
        if (!down(e)) return null
        synchronized(lock) {
            if (Plex.base != failed) return Plex.base
            for (u in alts) if (u.trimEnd('/') != failed && Find.open(u, Plex.token) == 200) {
                Plex.useBase(u); Logs.note("Server: ${failed.take(40)} stopped answering, now using ${u.take(40)}")
                back(); return Plex.base
            }
        }
        return null
    }

    private fun back() {
        App.ui.postDelayed({ App.slow.execute {
            val first = alts.firstOrNull()?.trimEnd('/') ?: return@execute
            if (Plex.base == first) return@execute
            if (Find.open(first, Plex.token) == 200) { Plex.useBase(first); Logs.note("Server: back on ${first.take(40)}") } else back()
        } }, 10 * 60000L)
    }

    /** Installs signed in before this existed learn the server's other addresses once. */
    fun refresh() {
        val acct = Profile.home
        if (alts.isNotEmpty() || acct.isEmpty() || Plex.base.isEmpty()) return
        App.slow.execute {
            try {
                val l = Find.servers(acct)
                val r = l.firstOrNull { x -> x.uris.any { it.trimEnd('/') == Plex.base } } ?: Find.matching(l, Plex.base)
                if (r != null) remember(r.uris, r.name)
            } catch (_: Exception) {}
        }
    }
}

/** Settings → People → Lock Settings with a PIN: asked once, then open until Vybe is left. */
object Lock {
    val on get() = (App.prefs.getString("setPin", "") ?: "").isNotEmpty()
    val switchToo get() = App.prefs.getBoolean("lockSwitch", false)
    @Volatile private var open = false
    fun close() { open = false }
    val isOpen get() = open
    private fun hash(p: String) = java.security.MessageDigest.getInstance("SHA-256").digest(("vybe-settings:" + p).toByteArray()).joinToString("") { "%02x".format(it) }

    fun check(act: MainActivity, then: () -> Unit) {
        if (!on || open) { then(); return }
        val t = android.widget.EditText(act).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD; hint = "PIN" }
        android.app.AlertDialog.Builder(act).setTitle("Settings are locked").setMessage("Enter the Settings PIN").setView(t)
            .setPositiveButton("OK") { _, _ -> if (hash(t.text.toString().trim()) == App.prefs.getString("setPin", "")) { open = true; then() } else act.top?.say("That PIN isn't right") }
            .setNegativeButton("Cancel", null).show()
    }

    fun set(act: MainActivity, done: () -> Unit) {
        val t = android.widget.EditText(act).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD; hint = "4 to 8 digits" }
        android.app.AlertDialog.Builder(act).setTitle("New Settings PIN").setView(t)
            .setPositiveButton("Save") { _, _ -> val p = t.text.toString().trim(); if (p.length in 4..8) { App.prefs.edit().putString("setPin", hash(p)).apply(); open = true; done() } else act.top?.say("Use 4 to 8 digits") }
            .setNegativeButton("Cancel", null).show()
    }
    fun clear() { App.prefs.edit().remove("setPin").remove("lockSwitch").apply() }
}
