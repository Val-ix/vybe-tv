package io.github.valix.vybe

import android.content.Context
import android.net.wifi.WifiManager
import android.view.KeyEvent
import java.net.DatagramPacket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Control from a phone: Vybe answers as a Plex player on the home network, so the Plex app
 * (or anything that speaks Plex's player protocol) can send it a title to play, pause, seek,
 * skip, and move round the screen. It also tells your Plex account it's a player, which is how
 * newer Plex apps list them. Settings → Playing → Control from your phone turns it off.
 */
object Companion {
    const val PORT = 32500
    private const val GDM_PORT = 32412
    private var running = false
    private lateinit var act: MainActivity
    private val pool = Executors.newFixedThreadPool(3)
    private class Sub(val host: String, val port: Int, val protocol: String, var cmd: String, var at: Long, var fails: Int = 0)
    private val subs = ConcurrentHashMap<String, Sub>()
    private var lock: WifiManager.MulticastLock? = null
    @Volatile private var lastState = ""
    /** The Plex server's own id, for the timelines phones read. */
    @Volatile private var machine = ""
    private fun learnMachine() = try {
        val c = URL(Plex.base + "/identity").openConnection() as HttpURLConnection; c.connectTimeout = 4000; c.readTimeout = 6000; c.setRequestProperty("Accept", "application/json")
        machine = org.json.JSONObject(c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }).getJSONObject("MediaContainer").getString("machineIdentifier")
    } catch (_: Exception) {}

    private val name get() = "Vybe (${Plex.device})"

    private var httpOn = false; private var plexOn = false
    /** The little web server runs for phone control and/or the doorbell link; the Plex player parts only for phone control. */
    fun start(a: MainActivity) {
        act = a
        if (!httpOn && (Opt.phoneControl || DoorLink.on)) { httpOn = true; running = true; Thread({ http() }, "vybe-companion").start() }
        if (plexOn || !Opt.phoneControl) return
        plexOn = true; running = true
        try { lock = (a.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createMulticastLock("vybe").apply { setReferenceCounted(false); acquire() } } catch (_: Exception) {}
        Thread({ gdm() }, "vybe-gdm").start()
        Thread({ timelines() }, "vybe-timeline").start()
        App.slow.execute { learnMachine(); publish() }
    }

    fun localIp(): String = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress ?: ""
    } catch (_: Exception) { "" }

    // ---- Discovery: answer "who's there?" from Plex apps on the network.
    private fun gdm() {
        try {
            val s = MulticastSocket(GDM_PORT); s.reuseAddress = true
            try { s.joinGroup(InetAddress.getByName("239.0.0.250")) } catch (_: Exception) {}
            hello()
            val buf = ByteArray(1024)
            while (running) {
                val p = DatagramPacket(buf, buf.size); s.receive(p)
                if (String(p.data, 0, p.length).startsWith("M-SEARCH")) {
                    val r = ("HTTP/1.0 200 OK\r\n" + header("")).toByteArray()
                    s.send(DatagramPacket(r, r.size, p.address, p.port))
                }
            }
        } catch (_: Exception) {}
    }
    private fun header(extra: String) = "Content-Type: plex/media-player\r\nName: $name\r\nPort: $PORT\r\nProduct: Vybe\r\nProtocol: plex\r\n" +
        "Protocol-Capabilities: timeline,playback,navigation\r\nProtocol-Version: 1\r\nResource-Identifier: ${Plex.clientId}\r\nVersion: ${BuildConfig.VERSION_NAME}\r\nDevice-Class: stb\r\n$extra\r\n"
    private fun hello() = try {
        java.net.DatagramSocket().use { u -> val h = ("HELLO * HTTP/1.0\r\n" + header("")).toByteArray(); u.send(DatagramPacket(h, h.size, InetAddress.getByName("239.0.0.250"), 32413)) }
    } catch (_: Exception) {}

    /** Tells your Plex account this TV is a player and where to reach it. */
    private fun publish() {
        val acct = Profile.acct.ifEmpty { Plex.token }; val ip = localIp()
        if (acct.isEmpty() || ip.isEmpty()) return
        try {
            val c = URL("https://plex.tv/devices/${Plex.clientId}?Connection[][uri]=" + Plex.enc("http://$ip:$PORT")).openConnection() as HttpURLConnection
            c.requestMethod = "PUT"; c.connectTimeout = 6000; c.readTimeout = 8000
            for ((k, v) in Plex.headers) if (k != "X-Plex-Token") c.setRequestProperty(k, v)
            c.setRequestProperty("X-Plex-Token", acct); c.setRequestProperty("X-Plex-Provides", "player")
            Logs.note("Phone control: registered with Plex (${c.responseCode})")
        } catch (_: Exception) {}
    }

    // ---- The player's little web server.
    private fun http() {
        try {
            val ss = ServerSocket(PORT)
            while (running) { val c = ss.accept(); pool.execute { serve(c) } }
        } catch (_: Exception) {}
    }

    private fun serve(c: Socket) = c.use {
        try {
            c.soTimeout = 8000
            val inp = c.getInputStream().bufferedReader()
            val first = inp.readLine() ?: return
            val heads = HashMap<String, String>()
            while (true) { val l = inp.readLine() ?: break; if (l.isEmpty()) break; val i = l.indexOf(':'); if (i > 0) heads[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim() }
            val parts = first.split(" "); val method = parts.getOrNull(0) ?: ""; val target = parts.getOrNull(1) ?: "/"
            val path = target.substringBefore('?')
            val q = HashMap<String, String>()
            target.substringAfter('?', "").split('&').filter { '=' in it }.forEach { q[URLDecoder.decode(it.substringBefore('='), "UTF-8")] = URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val cmd = q["commandID"] ?: "0"
            val body = if (method == "OPTIONS") "" else handle(path, q, heads, c.inetAddress.hostAddress ?: "", cmd)
            val code = if (body == null) "404 Not Found" else "200 OK"
            val b = (body ?: "<Response code=\"404\" status=\"Not found\"/>").toByteArray()
            c.getOutputStream().write(("HTTP/1.1 $code\r\nContent-Type: text/xml; charset=utf-8\r\nContent-Length: ${b.size}\r\n" +
                "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: *\r\nAccess-Control-Expose-Headers: X-Plex-Client-Identifier\r\n" +
                "X-Plex-Client-Identifier: ${Plex.clientId}\r\nConnection: close\r\n\r\n").toByteArray() + b)
        } catch (_: Exception) {}
    }

    private const val OK = "<Response code=\"200\" status=\"OK\"/>"

    private fun handle(path: String, q: Map<String, String>, h: Map<String, String>, from: String, cmd: String): String? {
        if (path == "/doorbell") return if (DoorLink.handle(q, from) { pic -> App.ui.post { Door.ring(pic, any = true) { act.top?.invalidate() } } }) OK else null
        if (!Opt.phoneControl) return null
        val who = h["x-plex-client-identifier"] ?: from
        return when {
            path == "/resources" -> "<MediaContainer><Player title=\"$name\" protocol=\"plex\" protocolVersion=\"1\" protocolCapabilities=\"timeline,playback,navigation\" machineIdentifier=\"${Plex.clientId}\" product=\"Vybe\" platform=\"Android\" platformVersion=\"${android.os.Build.VERSION.RELEASE}\" deviceClass=\"stb\"/></MediaContainer>"
            path == "/player/timeline/subscribe" -> {
                val port = q["port"]?.toIntOrNull() ?: 32400
                subs[who] = Sub(from, port, q["protocol"] ?: "http", cmd, System.currentTimeMillis()); pool.execute { push(subs[who] ?: return@execute) }; OK
            }
            path == "/player/timeline/unsubscribe" -> { subs.remove(who); OK }
            path == "/player/timeline/poll" -> { if (q["wait"] == "1") Thread.sleep(900); timeline(cmd) }
            path == "/player/playback/playMedia" -> {
                val id = (q["key"] ?: "").substringAfterLast('/')
                val off = q["offset"]?.toLongOrNull() ?: 0L
                if (id.all { it.isDigit() } && id.isNotEmpty()) App.ui.post { act.playRemote(id, off) }; OK
            }
            path.startsWith("/player/playback/") -> {
                val p = act.top as? PlayerScreen
                val w = path.substringAfterLast('/')
                App.ui.post {
                    if (p != null && act.top === p) when (w) {
                        "pause" -> p.remote("pause"); "play" -> p.remote("play"); "stop" -> p.remote("stop")
                        "seekTo" -> p.remote("seek", q["offset"]?.toLongOrNull() ?: 0L)
                        "skipNext" -> p.remote("next"); "skipPrevious" -> p.remote("prev")
                        "stepForward" -> p.remote("fwd"); "stepBack" -> p.remote("back")
                    } else if (w == "play" || w == "pause") act.press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                }
                OK
            }
            path.startsWith("/player/navigation/") -> {
                val k = when (path.substringAfterLast('/')) {
                    "moveUp" -> KeyEvent.KEYCODE_DPAD_UP; "moveDown" -> KeyEvent.KEYCODE_DPAD_DOWN; "moveLeft" -> KeyEvent.KEYCODE_DPAD_LEFT
                    "moveRight" -> KeyEvent.KEYCODE_DPAD_RIGHT; "select" -> KeyEvent.KEYCODE_DPAD_CENTER; "back" -> KeyEvent.KEYCODE_BACK
                    "home" -> -1; "contextMenu" -> KeyEvent.KEYCODE_MENU; else -> 0
                }
                if (k == -1) App.ui.post { act.home() } else if (k != 0) App.ui.post { act.press(k) }
                OK
            }
            else -> null
        }
    }

    // ---- Timelines: what's playing, sent to phones that asked, about once a second.
    private fun snapshot(): Array<Any> {
        val r = arrayOf<Any>("stopped", "", 0L, 0L)
        val l = CountDownLatch(1)
        App.ui.post {
            (act.top as? PlayerScreen)?.let { p -> r[0] = if (p.remotePlaying) "playing" else "paused"; r[1] = p.remoteId; r[2] = p.remoteTime(); r[3] = p.remoteDur() }
            l.countDown()
        }
        l.await(500, TimeUnit.MILLISECONDS)
        return r
    }

    private fun timeline(cmd: String): String {
        val s = snapshot(); val state = s[0] as String; val id = s[1] as String
        val u = try { URL(Plex.base) } catch (_: Exception) { null }
        val video = if (state == "stopped" || id.isEmpty()) "<Timeline type=\"video\" state=\"stopped\"/>"
        else "<Timeline type=\"video\" state=\"$state\" time=\"${s[2]}\" duration=\"${s[3]}\" ratingKey=\"$id\" key=\"/library/metadata/$id\" " +
            "machineIdentifier=\"$machine\" address=\"${u?.host ?: ""}\" port=\"${if ((u?.port ?: -1) > 0) u!!.port else 32400}\" protocol=\"${u?.protocol ?: "http"}\" controllable=\"playPause,stop,seekTo,skipPrevious,skipNext,stepBack,stepForward\"/>"
        return "<MediaContainer commandID=\"$cmd\" location=\"${if (state == "stopped") "navigation" else "fullScreenVideo"}\">$video" +
            "<Timeline type=\"music\" state=\"stopped\"/><Timeline type=\"photo\" state=\"stopped\"/></MediaContainer>"
    }

    private fun push(sub: Sub) {
        try {
            val c = URL("${sub.protocol}://${sub.host}:${sub.port}/:/timeline").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 2000; c.readTimeout = 3000
            c.setRequestProperty("Content-Type", "text/xml"); c.setRequestProperty("X-Plex-Client-Identifier", Plex.clientId)
            c.outputStream.use { it.write(timeline(sub.cmd).toByteArray()) }
            if (c.responseCode in 200..299) sub.fails = 0 else sub.fails++
        } catch (_: Exception) { sub.fails++ }
    }

    private fun timelines() {
        while (running) {
            try {
                Thread.sleep(1000)
                val now = System.currentTimeMillis()
                subs.entries.removeIf { it.value.fails > 3 || now - it.value.at > 120000 }
                if (subs.isEmpty()) continue
                val st = snapshot().let { "${it[0]}${it[1]}" }
                for (s in subs.values) if (st != lastState || st.startsWith("playing")) push(s)
                lastState = st
            } catch (_: Exception) {}
        }
    }
}
