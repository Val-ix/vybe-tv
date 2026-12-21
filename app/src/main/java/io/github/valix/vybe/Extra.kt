package io.github.valix.vybe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.text.TextOutput
import java.net.HttpURLConnection
import java.net.URL

/** Titles saved for later. Kept on the stick, one list per profile. */
object MyList {
    private val key get() = "mylist" + Profile.suffix
    val ids: List<String> get() = App.prefs.getString(key, "")!!.split(',').filter { it.isNotEmpty() }
    operator fun contains(id: String) = id in ids
    fun toggle(id: String): Boolean {
        val on = id !in ids
        val n = if (on) listOf(id) + ids else ids - id
        P.edit().putString(key, n.take(100).joinToString(",")).apply()
        return on
    }
    /** Stands in for the path of My list pinned to the side menu, so the page always shows the list as it is now. */
    const val LIVE = "mylist:"
    val path get() = ids.let { if (it.isEmpty()) "" else "/library/metadata/${it.joinToString(",")}?${Plex.LITE}" }
}

/** A playlist or a shuffled show being played through. */
class Queue(private val ids: List<String>, private var at: Int) {
    @Volatile private var ahead: Item? = null
    /** What plays after this. Skips anything deleted since. Blocking. */
    fun peek(): Item? {
        ahead?.let { return it }
        var k = at + 1
        while (k < ids.size) {
            val x = try { Plex.page(Plex.full(ids[k])).items.firstOrNull() } catch (e: java.io.IOException) { if (e.message == "HTTP 404") null else throw e }
            if (x != null) { at = k - 1; ahead = x; return x }
            k++
        }
        return null
    }
    fun advance() { at++; ahead = null }
    private var behind = -1
    /** What played before this. Blocking. */
    fun prev(): Item? {
        for (k in at - 1 downTo 0) {
            val x = try { Plex.page(Plex.full(ids[k])).items.firstOrNull() } catch (e: java.io.IOException) { if (e.message == "HTTP 404") null else throw e }
            if (x != null) { behind = k; return x }
        }
        return null
    }
    fun retreat() { if (behind >= 0) at = behind; behind = -1; ahead = null }
}

object Sleep {
    var until = 0L; var afterThis = false; var warned = false
    val on get() = until > 0 || afterThis
    fun set(minutes: Int) { until = if (minutes > 0) SystemClock.uptimeMillis() + minutes * 60000L else 0L; afterThis = false; warned = false }
    fun atEnd() { until = 0; afterThis = true }
    fun off() { until = 0; afterThis = false }
    fun label() = if (afterThis) "when this ends" else if (until > 0) "${((until - SystemClock.uptimeMillis()) / 60000 + 1).coerceAtLeast(1)} min left" else "Off"
}

/** Sound and subtitle shifts in microseconds, read by the player as it runs. Positive means later. */
object Shift {
    @Volatile var audio = 0L
    @Volatile var subs = 0L
    fun label(ms: Int) = if (ms == 0) "in step" else if (ms > 0) "${sec(ms)} later" else "${sec(-ms)} earlier"
    private fun sec(ms: Int) = if (ms % 1000 == 0) "${ms / 1000} s" else if (ms < 1000) "$ms ms" else String.format("%.2f s", ms / 1000f)
}

@OptIn(UnstableApi::class)
class ShiftRenderers(c: android.content.Context) : DefaultRenderersFactory(c) {
    override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink? {
        val s = super.buildAudioSink(context, enableFloatOutput, enableAudioOutputPlaybackParams) ?: return null
        // The picture follows the sound's clock, so moving the clock moves one against the other.
        return object : ForwardingAudioSink(s) {
            override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
                val p = super.getCurrentPositionUs(sourceEnded)
                return if (p == AudioSink.CURRENT_POSITION_NOT_SET) p else p + Shift.audio
            }
            // Night mode and Clearer voices work on decoded sound, so Dolby/DTS is decoded on the stick while they're on.
            private fun encoded(f: androidx.media3.common.Format) = f.sampleMimeType != null && f.sampleMimeType != androidx.media3.common.MimeTypes.AUDIO_RAW
            override fun supportsFormat(format: androidx.media3.common.Format) = if ((Night.wanted || Opt.decodeAudio) && encoded(format)) false else super.supportsFormat(format)
            override fun getFormatSupport(format: androidx.media3.common.Format) = if ((Night.wanted || Opt.decodeAudio) && encoded(format)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(format)
        }
    }

    override fun buildTextRenderers(context: android.content.Context, output: TextOutput, outputLooper: android.os.Looper, mode: Int, out: ArrayList<Renderer>) {
        val l = ArrayList<Renderer>()
        super.buildTextRenderers(context, output, outputLooper, mode, l)
        for (r in l) out.add(object : ForwardingRenderer(r) {
            override fun render(positionUs: Long, elapsedRealtimeUs: Long) = super.render(positionUs - Shift.subs, elapsedRealtimeUs)
        })
    }
}

/**
 * "Someone's at the door", sent by Home Assistant while Vybe is on screen:
 *   am broadcast -a io.github.valix.vybe.DOORBELL -p io.github.valix.vybe [--es pic http://<home-assistant>:8123/api/camera_proxy/...]
 * Only the shell (adb) can send it, as the receiver needs the DUMP permission.
 */
object Door {
    const val ACTION = "io.github.valix.vybe.DOORBELL"
    private var until = 0L; private var bmp: Bitmap? = null; private var asked = 0
    val up get() = SystemClock.uptimeMillis() < until
    fun dismiss() { until = 0; bmp = null; asked++ }

    /** [any]: from the doorbell link (which needs the TV's secret code), so any picture address is allowed. */
    fun ring(pic: String, any: Boolean = false, redraw: () -> Unit) {
        if (!P.getBoolean("door", true)) return
        // The link sends one message with the picture; adb sends the ring first, then the picture.
        if (pic.isEmpty() || (any && !up)) { bmp = null; until = SystemClock.uptimeMillis() + 45000 }
        else if (!up) return // already closed by hand, or too long ago
        val me = ++asked
        redraw()
        App.ui.postDelayed({ if (!up) bmp = null; redraw() }, 46000)
        // Only ever Home Assistant's camera pictures.
        if (!any && !Regex("^https?://[^/?#@]+/api/camera_proxy/").containsMatchIn(pic)) return
        if (any && !Regex("^https?://").containsMatchIn(pic)) return
        App.io.execute {
            val b = try {
                val c = URL(pic).openConnection() as HttpURLConnection
                c.connectTimeout = 4000; c.readTimeout = 8000; c.instanceFollowRedirects = false
                val d = c.inputStream.use { it.readBytes() }
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(d, 0, d.size, o)
                val p = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE; inSampleSize = 1; while (o.outHeight / (inSampleSize * 2) >= 600) inSampleSize *= 2 }
                // Anything tiny is eufy's garbled thumbnail.
                if (o.outWidth < 400) null else BitmapFactory.decodeByteArray(d, 0, d.size, p)
            } catch (_: Exception) { null }
            App.ui.post { if (b != null && me == asked && up) { bmp = b; until = maxOf(until, SystemClock.uptimeMillis() + 25000); redraw() } }
        }
    }

    fun draw(c: Canvas) {
        if (!up) return
        val b = bmp
        var w = 520f; var h = 0f
        if (b != null) { val k = minOf(560f / b.width, 620f / b.height); w = maxOf(520f, b.width * k + 40); h = b.height * k }
        val x = Kit.W - Kit.M - w; val y = 60f
        Kit.round(c, x, y, w, 96f + (if (b != null) h + 20 else 0f), 24f, Kit.SURF2)
        Kit.fill.color = Kit.LIME; c.drawCircle(x + 46, y + 48, 13f, Kit.fill)
        c.drawText("Someone's at the door", x + 78, y + 59, Kit.head)
        if (b != null) {
            Kit.pic.shader = null; Kit.pic.alpha = 255
            val bw = b.width * h / b.height; Kit.rf.set(x + (w - bw) / 2, y + 96, x + (w + bw) / 2, y + 96 + h)
            c.drawBitmap(b, null, Kit.rf, Kit.pic)
        }
    }
}

/** Finds and adds a subtitle through Plex. Blocking parts run off the UI thread. */
object Subs {
    fun find(s: CanvasScreen, id: String, media: Int, alive: () -> Boolean, done: (Item, Stream) -> Unit) {
        s.say("Looking for subtitles…")
        App.io.execute {
            val l = try { Plex.streams("/library/metadata/$id/subtitles?language=en&hearingImpaired=0&forced=0") } catch (_: Exception) { null }
            App.ui.post {
                if (!alive()) return@post
                if (l == null) { s.say("The subtitle search didn't answer"); return@post }
                if (l.isEmpty()) { s.say("No subtitles found"); return@post }
                s.openMenu("Subtitles found", l.map { it.title.ifEmpty { it.display } }, 0) { x -> add(s, id, media, l[x], alive, done) }
            }
        }
    }

    private fun add(s: CanvasScreen, id: String, media: Int, hit: Stream, alive: () -> Boolean, done: (Item, Stream) -> Unit) {
        s.say("Adding subtitles…")
        App.io.execute {
            var out: Pair<Item, Stream>? = null
            try {
                fun now() = Plex.page(Plex.full(id)).items.first()
                fun subs(i: Item) = i.media.getOrNull(media)?.parts?.firstOrNull()?.streams?.filter { it.type == 3 } ?: emptyList()
                val before = subs(now()).map { it.id }.toSet()
                Plex.bytes("/library/metadata/$id/subtitles?key=${Plex.enc(hit.key)}", "PUT")
                for (k in 0 until 14) {
                    Thread.sleep(1200)
                    val i = now(); val n = subs(i).firstOrNull { it.id !in before }
                    if (n != null) { out = i to n; break }
                }
            } catch (_: Exception) {}
            App.ui.post { if (alive()) { val o = out; if (o == null) s.say("Couldn't add those subtitles") else { s.say("Subtitles added"); done(o.first, o.second) } } }
        }
    }
}
