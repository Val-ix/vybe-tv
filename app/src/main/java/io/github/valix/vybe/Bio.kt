package io.github.valix.vybe

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * An actor's life story from Plex's online catalogue (the house server has none). Asked for only when their
 * page is opened: one ~3 KB answer, kept in filesDir/bio for 30 days. Needs the plex.tv account key, which goes
 * only to Plex's own discover.provider.plex.tv (never the server key).
 */
object Bio {
    class Info(val text: String, val line: String)
    private const val URL_BASE = "https://discover.provider.plex.tv/library/people/"
    private const val KEEP = 30L * 24 * 3600 * 1000
    private val mem = HashMap<String, Info>()
    private val dir by lazy { File(App.ctx.filesDir, "bio").apply { mkdirs() } }

    /** [key] is the person's Plex tagKey. [ok] runs on the UI thread, only if there is something to show. */
    fun get(key: String, ok: (Info) -> Unit) {
        val k = key.filter { it.isLetterOrDigit() }
        if (k.isEmpty()) return
        mem[k]?.let { ok(it); return }
        App.io.execute {
            val f = File(dir, k)
            val old = try { if (f.exists()) f.readBytes() else null } catch (_: Exception) { null }
            var b = if (old != null && System.currentTimeMillis() - f.lastModified() < KEEP) old else null
            if (b == null) b = try { fetch(k).also { val t = File(dir, "$k.tmp"); t.writeBytes(it); t.renameTo(f) } } catch (e: Exception) {
                if (Opt.debugLog) Logs.note("bio $k: ${e.message}"); old
            }
            val i = b?.let { parse(it) } ?: return@execute
            App.ui.post { mem[k] = i; ok(i) }
        }
    }

    private fun fetch(k: String): ByteArray {
        val c = URL(URL_BASE + k).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 10000
        for ((h, v) in Plex.headers) if (h != "X-Plex-Token") c.setRequestProperty(h, v)
        Profile.acct.takeIf { it.isNotEmpty() }?.let { c.setRequestProperty("X-Plex-Token", it) }
        val code = c.responseCode
        if (code >= 400) { c.errorStream?.use { it.readBytes() }; throw java.io.IOException("HTTP $code") }
        return c.inputStream.use { it.readBytes() }
    }

    private fun parse(b: ByteArray): Info? = try {
        val m = JSONObject(String(b, Charsets.UTF_8)).getJSONObject("MediaContainer").optJSONArray("Metadata")?.optJSONObject(0)
        if (m == null) null else {
            val text = m.optString("summary").trim()
            val born = day(m.optString("bornAt")); val died = day(m.optString("diedAt"))
            val place = m.optString("birthPlace").trim()
            val parts = ArrayList<String>()
            if (born != null) parts.add("Born ${show(born)}" + if (place.isNotEmpty()) " in $place" else "")
            else if (place.isNotEmpty()) parts.add("Born in $place")
            if (died != null) parts.add("Died ${show(died)}" + (born?.let { ", aged ${age(it, died)}" } ?: ""))
            else if (born != null) parts.add("Age ${age(born, Calendar.getInstance())}")
            val line = parts.joinToString("   ·   ")
            if (text.isEmpty() && line.isEmpty()) null else Info(text, line)
        }
    } catch (_: Exception) { null }

    private fun day(s: String): Calendar? = try {
        if (s.length < 10) null else Calendar.getInstance().apply { time = SimpleDateFormat("yyyy-MM-dd", Locale.UK).parse(s.take(10))!! }
    } catch (_: Exception) { null }
    private fun show(c: Calendar) = SimpleDateFormat("d MMMM yyyy", Locale.UK).format(c.time)
    private fun age(b: Calendar, to: Calendar): Int {
        var a = to.get(Calendar.YEAR) - b.get(Calendar.YEAR)
        val tm = to.get(Calendar.MONTH); val bm = b.get(Calendar.MONTH)
        if (tm < bm || tm == bm && to.get(Calendar.DAY_OF_MONTH) < b.get(Calendar.DAY_OF_MONTH)) a--
        return a
    }
}
