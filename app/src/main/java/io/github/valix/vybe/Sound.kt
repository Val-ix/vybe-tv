package io.github.valix.vybe

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.DynamicsProcessing
import android.net.Uri
import android.os.Build

/**
 * Night mode (evens out loud bangs against quiet talk) and Clearer voices (lifts the speech range),
 * using Android's own sound processing on the player's audio, so it costs nothing in speed.
 * It can't change Dolby or DTS sound that goes to the TV untouched, so while either is on the
 * player decodes that sound on the stick instead (see ShiftRenderers).
 */
object Night {
    private var fx: DynamicsProcessing? = null
    private var session = 0
    val wanted get() = Opt.night || Opt.voices

    fun attach(id: Int) { session = id; apply() }

    fun apply() {
        release()
        if (!wanted || session <= 0 || Build.VERSION.SDK_INT < 28) return
        try {
            val ch = 8   // enough for 7.1; extra channels are simply unused
            val cfg = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, ch,
                Opt.voices, 4, Opt.night, 1, false, 0, true).build()
            val cut = floatArrayOf(250f, 1000f, 4000f, 20000f); val gain = floatArrayOf(-3f, 1.5f, 5f, 0f)
            for (c in 0 until ch) {
                if (Opt.voices) {
                    val eq = cfg.getPreEqByChannelIndex(c)
                    for (k in 0..3) eq.setBand(k, DynamicsProcessing.EqBand(true, cut[k], gain[k]))
                    cfg.setPreEqByChannelIndex(c, eq)
                }
                if (Opt.night) {
                    val m = cfg.getMbcByChannelIndex(c)
                    // One band over everything: above -30 dB, squeeze 4:1, then lift the whole lot back up.
                    m.setBand(0, DynamicsProcessing.MbcBand(true, 20000f, 10f, 250f, 4f, -30f, 6f, -90f, 1f, 0f, 9f))
                    cfg.setMbcByChannelIndex(c, m)
                }
                cfg.setLimiterByChannelIndex(c, DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -2f, 0f))
            }
            fx = DynamicsProcessing(0, session, cfg).apply { enabled = true }
        } catch (_: Exception) { fx = null }
    }

    fun release() { try { fx?.release() } catch (_: Exception) {}; fx = null }
}

/** A show's theme tune, quietly, on its page: starts after a moment, fades in, stops when you leave. */
object Theme {
    private var mp: MediaPlayer? = null
    private var want = ""
    private const val LOUD = 0.22f

    fun play(path: String) {
        if (!Opt.themeMusic || path.isEmpty() || Music.on || path == want) return
        stop(); want = path
        App.ui.postDelayed({ if (want == path) begin(path) }, 1200)
    }

    private fun begin(path: String) {
        try {
            val m = MediaPlayer()
            m.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            m.setDataSource(App.ctx, Uri.parse(Plex.base + path), Plex.headers.filterKeys { it != "Accept" })
            m.setVolume(0f, 0f)
            m.setOnPreparedListener { if (mp === it && want == path) { it.start(); fade(it, 0f) } }
            m.setOnCompletionListener { if (mp === it) stop() }
            m.setOnErrorListener { p, _, _ -> if (mp === p) stop(); true }
            mp = m
            m.prepareAsync()
        } catch (_: Exception) { stop() }
    }

    private fun fade(m: MediaPlayer, v: Float) {
        if (mp !== m) return
        val n = (v + 0.015f).coerceAtMost(LOUD)
        try { m.setVolume(n, n) } catch (_: Exception) { return }
        if (n < LOUD) App.ui.postDelayed({ fade(m, n) }, 90)
    }

    fun stop() {
        want = ""
        val m = mp ?: return
        mp = null
        try { m.stop() } catch (_: Exception) {}
        try { m.release() } catch (_: Exception) {}
    }
}

/** Song words from the server (Plex keeps them as a lyrics stream on the track), timed when they come as LRC. */
object Lyrics {
    class Line(val at: Long, val text: String)
    var forId = ""; private set
    var lines: List<Line> = emptyList(); private set
    var synced = false; private set
    private val stamp = Regex("""\[(\d+):(\d+(?:[.:]\d+)?)\]""")

    fun load(id: String, ready: () -> Unit) {
        if (id == forId) return
        forId = id; lines = emptyList(); synced = false
        if (id.isEmpty()) return
        App.io.execute {
            try {
                val t = Plex.page(Plex.full(id)).items.firstOrNull() ?: return@execute
                val s = t.media.flatMap { m -> m.parts }.flatMap { p -> p.streams }.firstOrNull { it.type == 4 && it.key.isNotEmpty() } ?: return@execute
                // asked for as plain text: asked for as JSON, Plex wraps LyricFind words in its own structure
                val text = String(Plex.bytes(s.key, "GET", mapOf("Accept" to "text/plain, */*")), Charsets.UTF_8)
                val out = ArrayList<Line>(); var timed = false
                for (raw in text.lines()) {
                    val ms = stamp.findAll(raw).toList()
                    val words = raw.replace(stamp, "").trim()
                    if (ms.isNotEmpty()) {
                        if (raw.trimStart().startsWith("[") && Regex("""^\[[a-z]+:""").containsMatchIn(raw.trim())) continue   // [ar:…] tags
                        timed = true
                        for (m in ms) {
                            val sec = m.groupValues[2].replace(':', '.').toDoubleOrNull() ?: 0.0
                            out.add(Line(m.groupValues[1].toLong() * 60000 + (sec * 1000).toLong(), words))
                        }
                    } else if (!timed && words.isNotEmpty()) out.add(Line(-1, words))
                }
                val l = if (timed) out.filter { it.at >= 0 }.sortedBy { it.at } else out
                App.ui.post { if (forId == id) { lines = l; synced = timed; ready() } }
            } catch (_: Exception) {}
        }
    }
}
