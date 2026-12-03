package io.github.valix.vybe

import android.graphics.Canvas
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import android.text.StaticLayout
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import java.util.Calendar
import java.util.UUID

/** The one music player. It carries on while you look round the app, and stops when a film starts or you leave. */
@OptIn(UnstableApi::class)
object Music : Player.Listener {
    var q: List<Item> = emptyList(); private set
    private var base: List<Item> = emptyList()
    var at = 0; private set
    var shuffled = false; private set
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private val conv = HashSet<String>()
    private var sid = ""; private var bad = 0; private var lastReport = 0L
    var act: MainActivity? = null
    private var reported: Item? = null; private var reportedPos = 0L

    val on get() = q.isNotEmpty()
    val now get() = q.getOrNull(at)
    val playing get() = player?.let { it.playWhenReady && it.playbackState != Player.STATE_ENDED && it.playbackState != Player.STATE_IDLE } ?: false
    val pos get() = player?.currentPosition ?: 0L
    val dur: Long get() { val d = player?.duration ?: 0L; return if (d > 0) d else now?.duration ?: 0L }
    val repeat get() = player?.repeatMode ?: Player.REPEAT_MODE_OFF

    fun start(list: List<Item>, from: Int = 0, shuffle: Boolean = false) {
        val l = list.filter { it.type == "track" && it.media.firstOrNull()?.parts?.isNotEmpty() == true }
        if (l.isEmpty()) { act?.top?.say("Nothing to play"); return }
        val first = list.getOrNull(from)
        stop(false)
        base = l
        q = if (shuffle) l.shuffled() else l
        at = if (shuffle) 0 else l.indexOf(first).coerceAtLeast(0)
        shuffled = shuffle; bad = 0
        sid = "m" + UUID.randomUUID().toString()
        val p = make()
        p.setMediaItems(q.map { media(it) }, at, 0L)
        fadeF = 1f; level = 1f; gains.clear(); want(now); want(q.getOrNull(at + 1)); applyVol()
        p.prepare(); p.playWhenReady = true
        told()
    }

    // ---- even volume (Plex's loudness analysis) and fading between songs

    private val gains = HashMap<String, Float>()
    private var level = 1f; private var fadeF = 1f; private var fadeInAt = 0L
    /** Asks Plex for a track's loudness once (lists don't carry it). */
    private fun want(i: Item?) {
        if (i == null || !Opt.musicLevel || gains.containsKey(i.id)) return
        gains[i.id] = Float.NaN
        App.io.execute {
            val g = try { Plex.page("/library/metadata/${i.id}").items.firstOrNull()?.media?.firstOrNull()?.parts?.firstOrNull()?.streams?.firstOrNull { it.type == 2 }?.gain } catch (_: Exception) { null }
            App.ui.post { gains[i.id] = g ?: Float.NaN; applyVol() }
        }
    }
    /** Volume: each track brought to the same level, with room left (6 dB) so quiet ones can be lifted; times the fade. */
    private fun applyVol() {
        val p = player ?: return
        val g = now?.let { gains[it.id] } ?: Float.NaN
        level = if (!Opt.musicLevel) 1f else Math.pow(10.0, ((if (g.isNaN()) 0f else g) - 6f) / 20.0).toFloat().coerceIn(.05f, 1f)
        p.volume = (level * fadeF).coerceIn(0f, 1f)
    }
    /** Settings → Music → Fade between songs: the end of a song fades out and the next fades in. */
    private val fader = object : Runnable {
        override fun run() {
            val p = player ?: return
            var f = 1f
            val fd = Opt.musicFade * 1000L
            if (fd > 0) {
                val d = p.duration; val left = d - p.currentPosition
                if (d > fd * 3 && left in 0..fd && p.hasNextMediaItem() && p.repeatMode != Player.REPEAT_MODE_ONE) f = left.toFloat() / fd
                val since = SystemClock.uptimeMillis() - fadeInAt
                if (since in 0..1499) f = minOf(f, since / 1500f)
            }
            if (f != fadeF || p.volume != level * f) { fadeF = f; applyVol() }
            App.ui.removeCallbacks(this)
            if (p.isPlaying && (fd > 0 || fadeF < 1f)) App.ui.postDelayed(this, 50)
        }
    }

    // ---- loving tracks (Plex's own rating, so the ❤️ playlists fill themselves)

    fun loved(i: Item) = i.userRating > 0f
    fun love(i: Item, on: Boolean) { Plex.rate(i.id, if (on) 5 else 0); i.userRating = if (on) 10f else 0f; q.filter { it.id == i.id }.forEach { it.userRating = i.userRating }; told() }

    // ---- stations

    private val sonicNote = "Plex is still learning how your music sounds (it works through it between 2 and 6 am). Try again in a day or two."
    private fun sec(i: Item?) = i?.sectionId?.ifEmpty { null } ?: Plex.music

    /** An artist and the similar artists in your library, mixed: the artist's best-known songs and some of each of theirs. */
    fun artistRadio(s: CanvasScreen, artistId: String, name: String) {
        if (artistId.isEmpty()) return
        s.say("Making a station from $name…")
        App.io.execute {
            val l = ArrayList<Item>()
            try {
                val sc = Plex.music
                fun top(id: String, n: Int) = try { Plex.page("/library/sections/$sc/all?type=10&artist.id=$id&sort=ratingCount:desc&${Plex.MEDIA}&X-Plex-Container-Start=0&X-Plex-Container-Size=${n * 2}").items.shuffled().take(n) } catch (_: Exception) { emptyList() }
                l.addAll(top(artistId, 12))
                val sim = Plex.page("/library/metadata/$artistId/similar?${Plex.LITER}").items.filter { it.type == "artist" }.take(10)
                // few close matches: go one step further out
                val far = if (sim.size >= 4) emptyList() else sim.flatMap { x -> try { Plex.page("/library/metadata/${x.id}/similar?${Plex.LITER}").items } catch (_: Exception) { emptyList() } }
                    .filter { it.type == "artist" && it.id != artistId && sim.none { o -> o.id == it.id } }.distinctBy { it.id }.take(6)
                for (x in sim + far) l.addAll(top(x.id, 6))
            } catch (_: Exception) {}
            App.ui.post { play(s, spread(l.distinctBy { it.id }), "Couldn't find music to go with $name") }
        }
    }

    /** Songs that sound like this one (Plex's sonic analysis). */
    fun trackRadio(s: CanvasScreen, t: Item) {
        s.say("Finding songs that sound like ${t.title}…")
        Plex.load("/library/metadata/${t.id}/nearest?limit=60&maxDistance=0.25&${Plex.MEDIA}", { s.say("Can't reach Plex") }) { p ->
            val l = p.items.filter { it.type == "track" && it.id != t.id }
            if (l.isEmpty()) { s.say(sonicNote); return@load }
            play(s, listOf(t) + l.shuffled(), "")
        }
    }

    /** A path of songs that gradually changes from one sound to another. */
    fun adventure(s: CanvasScreen, from: Item, to: Item) {
        s.say("Plotting a path from ${from.title} to ${to.title}…")
        Plex.load("/library/sections/${sec(to)}/computePath?startID=${from.id}&endID=${to.id}&${Plex.MEDIA}", { s.say(sonicNote) }) { p ->
            val l = p.items.filter { it.type == "track" }
            if (l.size < 2) { s.say(sonicNote); return@load }
            play(s, l, "")
        }
    }

    private fun play(s: CanvasScreen, l: List<Item>, none: String) {
        if (l.isEmpty()) { if (none.isNotEmpty()) s.say(none); return }
        start(l)
        if (on && s.act.top === s) s.act.push(NowPlayingScreen(s.act))
    }

    /** Shuffled so the same artist rarely comes twice in a row. */
    private fun spread(l: List<Item>): List<Item> {
        val m = l.shuffled().toMutableList()
        for (k in 1 until m.size) if (m[k].artist == m[k - 1].artist) { val j = (k + 1 until m.size).firstOrNull { m[it].artist != m[k - 1].artist } ?: continue; val t = m[k]; m[k] = m[j]; m[j] = t }
        return m
    }

    fun add(list: List<Item>) {
        val l = list.filter { it.type == "track" && it.media.firstOrNull()?.parts?.isNotEmpty() == true }
        if (!on) { start(l); return }
        q = q + l; base = base + l
        player?.addMediaItems(l.map { media(it) })
        want(q.getOrNull(at + 1))
        told()
    }

    private fun make(): ExoPlayer {
        val http = DefaultHttpDataSource.Factory().setConnectTimeoutMs(6000).setReadTimeoutMs(20000).setDefaultRequestProperties(Plex.headers.filterKeys { it != "Accept" } + mapOf("X-Plex-Session-Identifier" to sid))
        val lc = DefaultLoadControl.Builder().setBufferDurationsMs(30000, 90000, 300, 1000).setTargetBufferBytes(8 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build()
        val p = ExoPlayer.Builder(App.ctx, DefaultRenderersFactory(App.ctx)).setLoadControl(lc)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http, DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NONE).build()
        p.addListener(this)
        player = p
        session = MediaSession(App.ctx, "Vybe music").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { player?.play() }
                override fun onPause() { player?.pause() }
                override fun onStop() { stop() }
                override fun onSeekTo(p: Long) { seek(p) }
                override fun onSkipToNext() { next() }
                override fun onSkipToPrevious() { prev() }
            })
            isActive = true
        }
        return p
    }

    /** Formats the stick can't decode are sent by the server as MP3. */
    private fun needsConvert(i: Item): Boolean {
        val m = i.media[0]
        return i.id in conv || m.container !in setOf("mp3", "flac", "mp4", "m4a", "aac", "ogg", "wav", "opus") || !(m.audioCodec in setOf("mp3", "flac", "aac", "vorbis", "opus") || m.audioCodec.startsWith("pcm"))
    }

    private fun media(i: Item): MediaItem = MediaItem.fromUri(if (needsConvert(i))
        "${Plex.base}/music/:/transcode/universal/start.mp3?path=${Plex.enc("/library/metadata/${i.id}")}&protocol=http&mediaIndex=0&partIndex=0&directPlay=0&directStream=0&musicBitrate=320&hasMDE=1&session=$sid-${i.id}" +
            "&X-Plex-Client-Identifier=${Plex.clientId}&X-Plex-Session-Identifier=$sid-${i.id}&X-Plex-Product=Vybe&X-Plex-Platform=Android"
        else Plex.base + i.media[0].parts[0].key)

    fun toggle() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        if (p.playWhenReady) p.pause() else p.play()
    }
    fun next() { player?.let { if (it.hasNextMediaItem()) it.seekToNextMediaItem() else act?.top?.say("That was the last one") } }
    /** Back to the start of this one first, as on any player. */
    fun prev() { player?.let { if (it.currentPosition > 4000 || !it.hasPreviousMediaItem()) it.seekTo(0) else it.seekToPreviousMediaItem() } }
    fun jump(i: Int) { player?.let { if (i in q.indices) { it.seekTo(i, 0L); it.play() } } }
    fun seek(ms: Long) { player?.let { if (it.isCurrentMediaItemSeekable) it.seekTo(ms.coerceIn(0, (dur - 1000).coerceAtLeast(0))) else act?.top?.say("Can't skip inside this one") }; told() }
    fun cycleRepeat() {
        val p = player ?: return
        p.repeatMode = when (p.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }
        told()
    }
    fun setShuffle(s: Boolean) {
        val p = player ?: return; val cur = now ?: return
        val n = if (s) listOf(cur) + (q - cur).shuffled() else base
        val k = n.indexOf(cur).coerceAtLeast(0)
        // Swap everything round the one that is playing, so it carries on without a gap.
        if (at + 1 < q.size) p.removeMediaItems(at + 1, q.size)
        if (at > 0) p.removeMediaItems(0, at)
        q = n; at = k; shuffled = s
        if (k + 1 < n.size) p.addMediaItems(1, n.subList(k + 1, n.size).map { media(it) })
        if (k > 0) p.addMediaItems(0, n.subList(0, k).map { media(it) })
        at = p.currentMediaItemIndex
        told()
    }

    fun stop(tell: Boolean = true) {
        report("stopped")
        App.ui.removeCallbacks(tick); App.ui.removeCallbacks(fader)
        player?.removeListener(this); player?.release(); player = null
        session?.release(); session = null
        for (i in conv) Plex.fire("/music/:/transcode/universal/stop?session=$sid-$i")
        reported = null; q = emptyList(); base = emptyList(); at = 0
        if (tell) { act?.awake(); act?.top?.let { if (it is NowPlayingScreen) act?.pop() else it.invalidate() } }
    }

    private fun told() {
        val p = player
        val i = now
        if (p != null && i != null) {
            session?.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, i.title).putString(MediaMetadata.METADATA_KEY_ARTIST, i.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, i.parentTitle).putLong(MediaMetadata.METADATA_KEY_DURATION, i.duration).build())
            val st = when { p.isPlaying -> PlaybackState.STATE_PLAYING; p.playWhenReady && p.playbackState == Player.STATE_BUFFERING -> PlaybackState.STATE_BUFFERING; else -> PlaybackState.STATE_PAUSED }
            session?.setPlaybackState(PlaybackState.Builder().setState(st, p.currentPosition, 1f).setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS).build())
        }
        act?.awake(); act?.top?.invalidate()
    }

    private fun report(state: String) {
        val i = if (state == "ended") reported else now
        if (i == null) return
        lastReport = SystemClock.uptimeMillis()
        val d = if (state == "ended") i.duration else dur
        val t = (if (state == "ended") reportedPos else pos).coerceIn(0, d.coerceAtLeast(0))
        val s = if (state == "ended") "stopped" else state
        val u = "/:/timeline?ratingKey=${i.id}&key=${Plex.enc("/library/metadata/${i.id}")}&state=$s&time=$t&duration=$d&identifier=com.plexapp.plugins.library&hasMDE=1"
        val h = mapOf("X-Plex-Session-Identifier" to sid)
        App.report.execute { try { Plex.bytes(u, "GET", h) } catch (_: Exception) {} }
        reported = i; reportedPos = t
    }

    override fun onMediaItemTransition(m: MediaItem?, reason: Int) {
        val p = player ?: return
        val old = reported
        if (old != null && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) { reportedPos = old.duration; report("ended") }
        at = p.currentMediaItemIndex
        want(now); want(q.getOrNull(at + 1))
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && Opt.musicFade > 0) { fadeInAt = SystemClock.uptimeMillis(); fadeF = 0f; App.ui.post(fader) } else { fadeF = 1f }
        applyVol()
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && Sleep.afterThis) { Sleep.off(); stop(); act?.top?.say("Sleep timer: stopped"); return }
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) report("playing")
        told()
    }

    override fun onIsPlayingChanged(p: Boolean) {
        if (p) { bad = 0; App.ui.removeCallbacks(tick); tick.run(); App.ui.post(fader) } else if (player?.playWhenReady == false) report("paused")
        if (p) report("playing")
        told()
    }

    override fun onPlaybackStateChanged(st: Int) {
        if (st == Player.STATE_ENDED) { Sleep.afterThis = false; stop() } else told()
    }

    override fun onPlayerError(e: PlaybackException) {
        val p = player ?: return; val i = now ?: return
        val net = e.errorCode in 2000..2999 && e.errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && e.errorCode != PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
        if (net) { p.pause(); act?.top?.say("Lost the connection to Plex. Press Play to carry on."); return }
        if (!needsConvert(i)) { conv.add(i.id); p.replaceMediaItem(at, media(i)); p.prepare(); p.play(); return }
        if (++bad >= 3 || !p.hasNextMediaItem()) { act?.top?.say("Can't play this music"); stop(); return }
        act?.top?.say("Can't play ${i.title}")
        p.seekToNextMediaItem(); p.prepare(); p.play()
    }

    private val tick = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (Sleep.until > 0 && SystemClock.uptimeMillis() >= Sleep.until) { Sleep.off(); stop(); act?.top?.say("Sleep timer: stopped"); return }
            if (SystemClock.uptimeMillis() - lastReport > 10000) report("playing")
            (act?.top as? NowPlayingScreen)?.invalidate()
            if (p.isPlaying) App.ui.postDelayed(this, 1000)
        }
    }

    /** Fetches tracks and plays them. */
    fun load(s: CanvasScreen, path: String, shuffle: Boolean = false, add: Boolean = false, from: String = "", show: Boolean = true) {
        s.say(if (add) "Adding…" else if (shuffle) "Shuffling…" else "Starting…")
        Plex.load(path, { s.say("Can't reach Plex") }) { p ->
            val l = p.items.filter { it.type == "track" }
            if (add) { add(l); s.say(if (l.size == 1) "Added to the queue" else "Added ${l.size} tracks to the queue"); return@load }
            if (s.act.top !== s) return@load
            start(l, l.indexOfFirst { it.id == from }.coerceAtLeast(0), shuffle)
            if (show && on) s.act.push(NowPlayingScreen(s.act))
        }
    }

    /** Everything under an artist or album. */
    fun leaves(i: Item) = when (i.type) {
        "track" -> "/library/metadata/${i.id}?${Plex.MEDIA}"
        "playlist" -> "/playlists/${i.id}/items?${Plex.MEDIA}&X-Plex-Container-Start=0&X-Plex-Container-Size=1000"
        else -> "/library/metadata/${i.id}/allLeaves?${Plex.MEDIA}"
    }
    /** A big playlist is shuffled across all of it, not just the start. */
    fun shuffle(s: CanvasScreen, i: Item) {
        if (i.type != "playlist" || i.leafCount <= 1000) { load(s, leaves(i), true); return }
        s.say("Shuffling…")
        App.io.execute {
            val l = ArrayList<Item>()
            try { for (k in 0 until 6) l.addAll(Plex.page("/playlists/${i.id}/items?${Plex.MEDIA}&X-Plex-Container-Start=${(Math.random() * (i.leafCount - 100)).toInt()}&X-Plex-Container-Size=100").items) } catch (_: Exception) {}
            App.ui.post { if (s.act.top === s) { start(l.distinctBy { it.id }, 0, true); if (on) s.act.push(NowPlayingScreen(s.act)) } }
        }
    }
}

/** What is playing, and what comes next. */
class NowPlayingScreen(a: MainActivity) : CanvasScreen(a) {
    private val back = Backdrop(this)
    private val sy = Glide()
    private var sel = Music.at; private var lastKey = SystemClock.uptimeMillis(); private var moved = 0L
    private var shown: Item? = null; private var t1 = ""; private var t2 = ""; private var t3 = ""; private var cover = ""; private var small = ""
    private val still get() = SystemClock.uptimeMillis() - lastKey > 90000 && Music.playing

    override fun onShow() { super.onShow(); lastKey = SystemClock.uptimeMillis(); act.awake(); if (!Music.on) App.ui.post { if (act.top === this) act.pop() } }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        val i = Music.now ?: return false
        if (i !== shown) {
            shown = i; t1 = Kit.cut(i.title, Kit.title, Kit.TW); t2 = Kit.cut(i.artist, Kit.head, Kit.TW)
            t3 = Kit.cut(i.parentTitle + if (i.year > 0) "  ·  ${i.year}" else "", Kit.bodyDim, Kit.TW)
            val p = i.thumb.ifEmpty { i.parentThumb.ifEmpty { i.grandThumb } }
            cover = if (p.isEmpty()) "" else Img.key(p, 560, 560); small = if (p.isEmpty()) "" else Img.key(p, 360, 360)
            back.aim(i.artKey, 0)
            if (now - moved > 15000) sel = Music.at
        }
        if (still) { rest(c, now); return false }
        if (Kit.portrait) return upright(c, i, dt, now)
        var busy = back.draw(c, dt)
        sy.to = ((sel - 2) * RH).coerceIn(0f, ((Music.q.size - 7) * RH).coerceAtLeast(0f))
        busy = sy.step(dt) || busy
        pic(c, cover, Kit.M, 190f, 560f)
        c.drawText(t1, 700f, 250f, Kit.title); c.drawText(t2, 700f, 310f, Kit.head); c.drawText(t3, 700f, 358f, Kit.bodyDim)
        if (Music.loved(i)) { val hx = 700f + Kit.title.measureText(t1) + 34; if (hx < Kit.W - 40) PhotoLib.heart(c, hx, 232f, 16f, Kit.LIME) }
        val d = Music.dur; val p = Music.pos
        Kit.round(c, 700f, 400f, 1148f, 8f, 4f, Kit.SURF2)
        if (d > 0) Kit.round(c, 700f, 400f, (1148f * p / d).coerceIn(8f, 1148f), 8f, 4f, Kit.LIME)
        c.drawText(Kit.clock(p), 700f, 446f, Kit.label)
        val e = Kit.clock(d); c.drawText(e, 1848f - Kit.label.measureText(e), 446f, Kit.label)
        val st = (if (Music.playing) "" else "Paused      ") + (if (Music.shuffled) "Shuffle      " else "") + when (Music.repeat) { 1 -> "Repeat one"; 2 -> "Repeat all"; else -> "" }
        c.drawText(st, 1000f, 446f, Kit.meta)
        // what's next, and how long the rest of the queue lasts
        val nx = Music.q.getOrNull(Music.at + 1)
        if (nx != null) { c.drawText("Next", Kit.M, 796f, Kit.small); c.drawText(Kit.cut(nx.title + "  ·  " + nx.artist, Kit.label, 560f), Kit.M, 830f, Kit.label) }
        val rest = (d - p).coerceAtLeast(0) + Music.q.drop(Music.at + 1).sumOf { it.duration }
        c.drawText("${Music.at + 1} of ${Music.q.size}" + if (Music.q.size > 1) "  ·  ${Kit.dur(rest)} left" else "", Kit.M, 880f, Kit.small)
        c.drawText("Left and Right: previous, next      OK: pause", Kit.M, 926f, Kit.small)
        c.drawText("☰  love, radio, shuffle, repeat, sleep timer", Kit.M, 966f, Kit.small)
        // Song words, when the server has them and the queue isn't being browsed.
        val cur = Music.q.getOrNull(Music.at)
        if (Opt.lyrics && cur != null) Lyrics.load(cur.id) { invalidate() }
        if (Opt.lyrics && cur != null && Lyrics.forId == cur.id && Lyrics.lines.isNotEmpty() && now - moved > 8000) { words(c); return busy }
        c.save(); c.clipRect(680f, 490f, Kit.W, Kit.H)
        val a = (sy.v / RH).toInt().coerceAtLeast(0)
        for (k in a..minOf(a + 10, Music.q.size - 1)) {
            val y = 500f + k * RH - sy.v; val on = k == sel; val x = Music.q[k]
            if (on) Kit.round(c, 692f, y, 1164f, RH - 8, 14f, Kit.LIME)
            val cur = k == Music.at
            c.drawText(Kit.cut((if (cur) "♪  " else "") + x.title, Kit.btn, 620f), 716f, y + 45, if (on) Kit.btnOn else if (cur) Kit.meta else Kit.btn)
            c.drawText(Kit.cut(x.artist, Kit.small, 330f), 1360f, y + 43, if (on) Kit.badge else Kit.small)
            val l = Kit.clock(x.duration); c.drawText(l, 1836f - Kit.small.measureText(l), y + 43, if (on) Kit.badge else Kit.small)
        }
        c.restore()
        return busy
    }

    // ---- held upright on a phone: cover on top, then the song, a bar to tap, big buttons, and the words or the queue below
    private val qy = Glide(); private var qFree = false; private var listTop = 0f
    private fun upright(c: Canvas, i: Item, dt: Float, now: Long): Boolean {
        val W = Kit.W; val m = Kit.M
        var busy = false
        val s = minOf(W - 2 * m, 600f)
        pic(c, cover, (W - s) / 2, 30f, s)
        var y = 30f + s + 80
        val tw = W - 2 * m - (if (Music.loved(i)) 50 else 0)
        c.drawText(Kit.cut(i.title, Kit.title, tw), m, y, Kit.title)
        if (Music.loved(i)) PhotoLib.heart(c, W - m - 18, y - 22, 16f, Kit.LIME)
        y += 54; c.drawText(Kit.cut(i.artist, Kit.head, W - 2 * m), m, y, Kit.head)
        y += 42; c.drawText(Kit.cut(i.parentTitle + if (i.year > 0) "  ·  ${i.year}" else "", Kit.bodyDim, W - 2 * m), m, y, Kit.bodyDim)
        // the bar: tap anywhere on it to jump there
        y += 40
        val d = Music.dur; val p = Music.pos; val bw = W - 2 * m
        Kit.round(c, m, y, bw, 10f, 5f, Kit.SURF2)
        if (d > 0) Kit.round(c, m, y, (bw * p / d).coerceIn(10f, bw), 10f, 5f, Kit.LIME)
        CanvasScreen.hit(c, m, y - 30, bw, 70f, false) { if (d > 0) Music.seek(((CanvasScreen.clickX - m) / bw * d).toLong()) }
        y += 46
        c.drawText(Kit.clock(p), m, y, Kit.label)
        val e = Kit.clock(d); c.drawText(e, W - m - Kit.label.measureText(e), y, Kit.label)
        val st = (if (Music.shuffled) "Shuffle  " else "") + when (Music.repeat) { 1 -> "Repeat one"; 2 -> "Repeat all"; else -> "" }
        if (st.isNotBlank()) c.drawText(st.trim(), (W - Kit.meta.measureText(st.trim())) / 2, y, Kit.meta)
        // big buttons
        y += 90
        val cx = W / 2
        fun btn(id: String, x: Float, r: Float, main: Boolean, act: () -> Unit) {
            if (main) { Kit.fill.color = Kit.LIME; c.drawCircle(x, y, r, Kit.fill) }
            Icons.draw(c, id, x, y, if (main) Kit.INK else Kit.TEXT, if (main) 1.9f else 1.6f)
            CanvasScreen.hit(c, x - r, y - r, 2 * r, 2 * r, false) { act(); invalidate() }
        }
        btn("Shuffle", m + 40, 44f, false) { Music.setShuffle(!Music.shuffled); sel = Music.at }
        btn("Prev", cx - 170, 50f, false) { Music.prev(); sel = Music.at }
        btn(if (Music.playing) "Pause" else "Play", cx, 64f, true) { Music.toggle() }
        btn("Next", cx + 170, 50f, false) { Music.next(); sel = Music.at }
        btn("Menu", W - m - 40, 44f, false) { menu() }
        y += 100
        // the words, in time; otherwise what's next
        val cur = Music.q.getOrNull(Music.at)
        if (Opt.lyrics && cur != null) Lyrics.load(cur.id) { invalidate() }
        val words = Opt.lyrics && cur != null && Lyrics.forId == cur.id && Lyrics.lines.isNotEmpty() && now - moved > 8000
        if (words) {
            val l = Lyrics.lines
            c.save(); c.clipRect(0f, y - 10, W, Kit.H)
            if (Lyrics.synced) {
                val k = l.indexOfLast { it.at <= Music.pos }.coerceAtLeast(0)
                for (j in -2..8) { val ln = l.getOrNull(k + j) ?: continue; val pt = if (j == 0) wordOn else if (j < 0) Kit.small else Kit.bodyDim; c.drawText(Kit.cut(ln.text, pt, W - 2 * m), m, y + 60 + (j + 2) * 58f, pt) }
            } else {
                val first = ((Music.pos.toFloat() / d.coerceAtLeast(1)) * (l.size - 10).coerceAtLeast(0)).toInt()
                for (j in 0 until 14) { val ln = l.getOrNull(first + j) ?: break; c.drawText(Kit.cut(ln.text, Kit.body, W - 2 * m), m, y + 40 + j * 54f, Kit.body) }
            }
            c.restore()
            CanvasScreen.hit(c, 0f, y, W, Kit.H - y, false) { moved = SystemClock.uptimeMillis(); invalidate() }
            return true
        }
        val rest = (d - p).coerceAtLeast(0) + Music.q.drop(Music.at + 1).sumOf { it.duration }
        c.drawText("${Music.at + 1} of ${Music.q.size}" + if (Music.q.size > 1) "  ·  ${Kit.dur(rest)} left" else "", m, y, Kit.small)
        y += 24; listTop = y
        val rh = 90f
        if (!qFree) qy.to = ((sel - 1) * rh).coerceIn(0f, ((Music.q.size * rh) - (Kit.H - y)).coerceAtLeast(0f))
        busy = qy.step(dt) || busy
        c.save(); c.clipRect(0f, y, W, Kit.H)
        val a = (qy.v / rh).toInt().coerceAtLeast(0)
        for (k in a..minOf(a + 14, Music.q.size - 1)) {
            val ry = y + k * rh - qy.v; val x = Music.q[k]; val here = k == Music.at
            CanvasScreen.hit(c, m, ry, W - 2 * m, rh - 8, false) { Music.jump(k); sel = k; invalidate() }
            Kit.round(c, m, ry, W - 2 * m, rh - 8, 14f, if (here) Kit.SURF2 else Kit.SURF)
            val l = Kit.clock(x.duration); val lw = Kit.small.measureText(l)
            c.drawText(Kit.cut((if (here) "♪  " else "") + x.title, Kit.btn, W - 2 * m - lw - 70), m + 24, ry + 38, if (here) Kit.meta else Kit.btn)
            c.drawText(Kit.cut(x.artist, Kit.small, W - 2 * m - lw - 70), m + 24, ry + 70, Kit.small)
            c.drawText(l, W - m - 24 - lw, ry + 52, Kit.small)
        }
        c.restore()
        return true
    }
    override fun drag(dx: Float, dy: Float, x: Float, y: Float): Boolean {
        if (!Kit.portrait || dy == 0f || y < listTop) return false
        qFree = true; moved = SystemClock.uptimeMillis(); qy.jump((qy.v - dy).coerceIn(0f, (Music.q.size * 90f - (Kit.H - listTop)).coerceAtLeast(0f))); invalidate(); return true
    }

    private val wordOn by lazy { android.text.TextPaint(Kit.head).apply { color = Kit.LIME } }
    /** The words: the line being sung in the highlight colour with a few either side, or the whole text drifting with the song. */
    private fun words(c: Canvas) {
        val l = Lyrics.lines
        c.save(); c.clipRect(680f, 480f, Kit.W, Kit.H)
        if (Lyrics.synced) {
            val k = l.indexOfLast { it.at <= Music.pos }.coerceAtLeast(0)
            for (j in -3..5) {
                val ln = l.getOrNull(k + j) ?: continue
                val p = if (j == 0) wordOn else if (j < 0) Kit.small else Kit.bodyDim
                c.drawText(Kit.cut(ln.text, p, 1140f), 700f, 700f + j * 62f, p)
            }
        } else {
            val d = Music.dur.coerceAtLeast(1)
            val first = ((Music.pos.toFloat() / d) * (l.size - 8).coerceAtLeast(0)).toInt()
            for (j in 0 until 9) { val ln = l.getOrNull(first + j) ?: break; c.drawText(Kit.cut(ln.text, Kit.body, 1140f), 700f, 530f + j * 56f, Kit.body) }
        }
        c.restore()
        c.drawText("Up or Down shows the queue", 700f, 1050f, Kit.small)
    }

    private fun pic(c: Canvas, key: String, x: Float, y: Float, s: Float) {
        val p = Img.get(key)
        if (p == null) { Kit.round(c, x, y, s, s, 16f, Kit.SURF); c.drawText("♪", x + s / 2 - 34, y + s / 2 + 44, Kit.big) }
        else { c.save(); c.translate(x, y); Kit.pic.alpha = 255; Kit.pic.shader = p.shader; c.drawRoundRect(0f, 0f, s, s, 16f, 16f, Kit.pic); c.restore() }
    }

    /** Left alone: a dark screen whose picture moves about, so nothing is burnt into the TV. */
    private fun rest(c: Canvas, now: Long) {
        Kit.fill.color = 0xFF000000.toInt(); c.drawRect(0f, 0f, Kit.W, Kit.H, Kit.fill)
        val n = (now / 40000).toInt()
        val cal = Calendar.getInstance()
        if (Kit.portrait) {
            // upright: picture with the words under it, wandering about
            val x = 40f + (n * 617) % (Kit.W - 440).coerceAtLeast(1f); val y = 120f + (n * 283) % (Kit.H - 760).coerceAtLeast(1f)
            pic(c, small, x, y, 360f)
            c.drawText(Kit.cut(t1, Kit.head, 400f), x, y + 420, Kit.head); c.drawText(Kit.cut(t2, Kit.bodyDim, 400f), x, y + 466, Kit.bodyDim); c.drawText(Kit.hm(cal), x, y + 540, Kit.tab)
            return
        }
        val x = 90f + (n * 617) % 1000; val y = 110f + (n * 283) % 440
        pic(c, small, x, y, 360f)
        c.drawText(Kit.cut(t1, Kit.head, 420f), x + 390, y + 150, Kit.head); c.drawText(Kit.cut(t2, Kit.bodyDim, 420f), x + 390, y + 200, Kit.bodyDim)
        c.drawText(Kit.hm(cal), x + 390, y + 290, Kit.tab)
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        val asleep = still
        lastKey = SystemClock.uptimeMillis()
        App.ui.removeCallbacks(dim); App.ui.postDelayed(dim, 90500)
        if (asleep) { sel = Music.at; return true }
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> { if (sel > 0) sel--; moved = lastKey }
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (sel < Music.q.size - 1) sel++; moved = lastKey }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (ev.repeatCount == 0) { Music.prev(); sel = Music.at }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (ev.repeatCount == 0) { Music.next(); sel = Music.at }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> Music.seek(Music.pos + 10000)
            KeyEvent.KEYCODE_MEDIA_REWIND -> Music.seek(Music.pos - 10000)
            KeyEvent.KEYCODE_MENU -> if (ev.repeatCount == 0) menu()
            else -> {
                if (!isOk(code)) return false
                if (ev.repeatCount == 0) { if (sel == Music.at) Music.toggle() else Music.jump(sel) }
            }
        }
        return true
    }
    private val dim = Runnable { invalidate() }

    private fun menu() {
        val i = Music.now ?: return
        val l = ArrayList<Pair<String, () -> Unit>>()
        l.add((if (Music.loved(i)) "Unlove this song" else "Love this song") to { val on = !Music.loved(i); Music.love(i, on); say(if (on) "Loved. It's in ❤️ Tracks." else "No longer loved") })
        if (i.grandId.isNotEmpty()) l.add("Radio from ${i.artist}" to { Music.artistRadio(this, i.grandId, i.artist) })
        l.add("Songs that sound like this" to { Music.trackRadio(this, i) })
        l.add((if (Music.shuffled) "Shuffle off" else "Shuffle on") to { Music.setShuffle(!Music.shuffled); sel = Music.at })
        l.add("Repeat: ${when (Music.repeat) { 1 -> "one"; 2 -> "all"; else -> "off" }}" to { Music.cycleRepeat(); say("Repeat ${when (Music.repeat) { 1 -> "this one"; 2 -> "all"; else -> "off" }}") })
        l.add("Sleep timer: ${Sleep.label()}" to {
            openMenu("Sleep timer", listOf("Off", "When this track ends", "15 minutes", "30 minutes", "45 minutes", "1 hour", "2 hours"), 0) { k ->
                when (k) { 0 -> Sleep.off(); 1 -> Sleep.atEnd(); else -> Sleep.set(listOf(15, 30, 45, 60, 120)[k - 2]) }
            }
        })
        if (i.parentId.isNotEmpty()) l.add("Go to album" to { act.album(i) })
        if (i.grandId.isNotEmpty()) l.add("Go to artist" to { act.artist(i) })
        l.add("Stop the music" to { Music.stop() })
        openMenu(i.title, l.map { it.first }, 0) { l[it].second() }
    }

    override fun destroy() { App.ui.removeCallbacks(dim) }
    companion object { const val RH = 74f }
}

/** An album or a music playlist. */
class TracksScreen(a: MainActivity, private val it: Item) : CanvasScreen(a) {
    private val back = Backdrop(this)
    private val sy = Glide()
    private var tracks: List<Item> = emptyList(); private var total = 0
    private var sel = 0; private var b = 0; private var inList = false
    private val list = it.type == "playlist"
    private val cover = it.thumb.let { t -> if (t.isEmpty()) "" else Img.key(t, 440, 440) }
    private val name: StaticLayout = Kit.para(it.title, Kit.head, 440, 3)
    private var sub = ""; private var discs = false
    private val btns = ArrayList<Pair<String, () -> Unit>>()

    init {
        btns.add("Play" to { go(0) })
        btns.add("Shuffle" to { if (list && total > 1000) Music.shuffle(this, it.also { x -> x.leafCount = total }) else { Music.start(tracks, 0, true); show() } })
        btns.add("Add to the queue" to { Music.add(tracks); say("Added to the queue") })
        if (!list && it.parentId.isNotEmpty()) btns.add("Go to artist" to { act.artist(it) })
        meta()
    }

    private fun meta() {
        val p = ArrayList<String>()
        if (it.year > 0) p.add("${it.year}")
        if (total > 0) { p.add(if (total == 1) "1 track" else String.format("%,d tracks", total)); if (tracks.size == total) p.add(Kit.dur(tracks.sumOf { x -> x.duration })) }
        sub = p.joinToString("  ·  ")
    }

    override fun onShow() {
        super.onShow()
        back.aim(it.artKey, 0)
        if (tracks.isEmpty()) Plex.cached(if (list) Music.leaves(it) else "/library/metadata/${it.id}/children?${Plex.MEDIA}", { say("Can't reach Plex") }) { p ->
            tracks = p.items.filter { x -> x.type == "track" }; total = maxOf(p.total, tracks.size); discs = !list && tracks.any { x -> x.parentIndex > 1 }
            meta(); invalidate()
        }
    }

    private fun show() { if (Music.on) act.push(NowPlayingScreen(act)) }
    private fun go(k: Int) { if (tracks.isEmpty()) return; Music.start(tracks, k); show() }

    // ---- upright: small cover with the title beside it, buttons in rows, then the tracks across the whole width
    private val upName by lazy { Kit.para(it.title, Kit.head, (Kit.W - 2 * Kit.M - 300).toInt().coerceAtLeast(200), 4) }
    private val py = Glide(); private var pFree = false; private var listY = 0f; private var maxPy = 0f
    private val URH = 96f
    private fun upright(c: Canvas, dt: Float, now: Long): Boolean {
        val W = Kit.W; val m = Kit.M
        var busy = py.step(dt)
        c.save(); c.translate(0f, -py.v)
        val p = Img.get(cover); val cs = 270f
        if (p == null) Kit.round(c, m, 30f, cs, cs, 14f, Kit.SURF)
        else { c.save(); c.translate(m, 30f); c.scale(cs / 440f, cs / 440f); Kit.pic.alpha = 255; Kit.pic.shader = p.shader; c.drawRoundRect(0f, 0f, 440f, 440f, 22f, 22f, Kit.pic); c.restore() }
        val tx = m + cs + 30
        c.save(); c.translate(tx, 40f); upName.draw(c); c.restore()
        var ty = 40f + upName.height + 40
        if (it.parentTitle.isNotEmpty()) { c.drawText(Kit.cut(it.parentTitle, Kit.meta, W - tx - m), tx, ty, Kit.meta); ty += 40 }
        // the details may not fit beside a small cover: let them wrap under the title
        c.drawText(Kit.cut(sub, Kit.small, W - tx - m), tx, ty, Kit.small)
        var y = maxOf(30f + cs, ty) + 40
        var x = m
        for (k in btns.indices) {
            val w = Kit.btn.measureText(btns[k].first) + 56
            if (x + w > W - m && x > m) { x = m; y += 80 }
            val on = !inList && k == b && !App.touch
            Kit.round(c, x, y, w, 64f, 32f, if (on || k == 0) Kit.LIME else Kit.SURF)
            c.drawText(btns[k].first, x + 28, y + 42, if (on || k == 0) Kit.btnOn else Kit.btn)
            CanvasScreen.hit(c, x, y - py.v * 0, w, 64f) { inList = false; b = k }
            x += w + 16
        }
        y += 100; listY = y
        val cur = Music.now?.id
        val a = ((py.v - y) / URH).toInt().coerceAtLeast(0)
        val z = minOf(tracks.size - 1, ((py.v + Kit.H - y) / URH).toInt() + 1)
        for (k in a..z) {
            val ry = y + k * URH; val t = tracks[k]; val on = inList && k == sel && !App.touch
            Kit.round(c, m, ry, W - 2 * m, URH - 10, 14f, if (on) Kit.LIME else (0xC0 shl 24) or (Kit.SURF and 0xFFFFFF))
            CanvasScreen.hit(c, m, ry, W - 2 * m, URH - 10) { inList = true; sel = k }
            val n = if (t.id == cur) "♪" else if (list) "${k + 1}" else if (discs) "${t.parentIndex}-${t.index}" else if (t.index > 0) "${t.index}" else ""
            c.drawText(n, m + 20, ry + 54, if (on) Kit.badge else if (t.id == cur) Kit.meta else Kit.small)
            val l = Kit.clock(t.duration); val lw = Kit.small.measureText(l)
            val who = list || t.by.isNotEmpty() && t.by != it.parentTitle
            val nx = m + 90; val nw = W - m - 24 - lw - 20 - nx
            c.drawText(Kit.cut(t.title, Kit.btn, nw), nx, ry + (if (who) 40 else 56), if (on) Kit.btnOn else Kit.btn)
            if (who) c.drawText(Kit.cut(t.artist, Kit.small, nw), nx, ry + 72, if (on) Kit.badge else Kit.small)
            c.drawText(l, W - m - 24 - lw, ry + 56, if (on) Kit.badge else Kit.small)
        }
        c.restore()
        maxPy = (y + tracks.size * URH + 40 - Kit.H).coerceAtLeast(0f)
        if (!pFree) py.to = (if (inList) (y + sel * URH - Kit.H / 2) else 0f).coerceIn(0f, maxPy)
        return busy
    }
    override fun drag(dx: Float, dy: Float, x: Float, y: Float): Boolean {
        if (!Kit.portrait || dy == 0f) return false
        pFree = true; py.jump((py.v - dy).coerceIn(0f, maxPy)); invalidate(); return true
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        if (Kit.portrait) { val bb = back.draw(c, dt); Kit.fill.color = (0xD0 shl 24) or (Kit.BG and 0xFFFFFF); c.drawRect(0f, 0f, Kit.W, Kit.H, Kit.fill); return upright(c, dt, now) || bb }
        var busy = back.draw(c, dt)
        busy = sy.step(dt) || busy
        val p = Img.get(cover)
        if (p == null) Kit.round(c, Kit.M, 70f, 440f, 440f, 14f, Kit.SURF)
        else { c.save(); c.translate(Kit.M, 70f); Kit.pic.alpha = 255; Kit.pic.shader = p.shader; c.drawRoundRect(0f, 0f, 440f, 440f, 14f, 14f, Kit.pic); c.restore() }
        c.save(); c.translate(Kit.M, 530f); name.draw(c); c.restore()
        var y = 530f + name.height + 40
        if (it.parentTitle.isNotEmpty()) { c.drawText(Kit.cut(it.parentTitle, Kit.meta, 440f), Kit.M, y, Kit.meta); y += 42 }
        c.drawText(sub, Kit.M, y, Kit.bodyDim); y += 30
        for (k in btns.indices) { val on = !inList && k == b; Kit.round(c, Kit.M, y, 440f, 64f, 32f, if (on) Kit.LIME else Kit.SURF); c.drawText(btns[k].first, Kit.M + 32, y + 42, if (on) Kit.btnOn else Kit.btn); y += 76 }
        c.save(); c.clipRect(560f, 50f, Kit.W, Kit.H)
        val a = (sy.v / RH).toInt().coerceAtLeast(0)
        val cur = Music.now?.id
        for (k in a..minOf(a + 15, tracks.size - 1)) {
            val ty = 70f + k * RH - sy.v; val x = tracks[k]; val on = inList && k == sel
            Kit.round(c, 580f, ty, 1268f, RH - 8, 14f, if (on) Kit.LIME else (0xC0 shl 24) or (Kit.SURF and 0xFFFFFF))
            val n = if (x.id == cur) "♪" else if (list) "${k + 1}" else if (discs) "${x.parentIndex}-${x.index}" else if (x.index > 0) "${x.index}" else ""
            c.drawText(n, 604f, ty + 43, if (on) Kit.badge else if (x.id == cur) Kit.meta else Kit.small)
            val who = list || x.by.isNotEmpty() && x.by != it.parentTitle
            c.drawText(Kit.cut(x.title, Kit.btn, if (who) 620f else 960f), 690f, ty + 43, if (on) Kit.btnOn else Kit.btn)
            if (who) c.drawText(Kit.cut(x.artist, Kit.small, 340f), 1340f, ty + 42, if (on) Kit.badge else Kit.small)
            val l = Kit.clock(x.duration); c.drawText(l, 1824f - Kit.small.measureText(l), ty + 42, if (on) Kit.badge else Kit.small)
        }
        c.restore()
        return busy
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (inList) { if (sel > 0) sel-- } else if (b > 0) b--
            KeyEvent.KEYCODE_DPAD_DOWN -> if (inList) { if (sel < tracks.size - 1) sel++ } else if (b < btns.size - 1) b++
            KeyEvent.KEYCODE_DPAD_LEFT -> inList = false
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (tracks.isNotEmpty()) inList = true
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { inList = true; sel = (sel + 12).coerceAtMost((tracks.size - 1).coerceAtLeast(0)) }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { inList = true; sel = (sel - 12).coerceAtLeast(0) }
            KeyEvent.KEYCODE_MENU -> if (ev.repeatCount == 0 && inList) tracks.getOrNull(sel)?.let { x -> act.quick(this, x, null) {} }
            else -> {
                if (!isOk(code) && !isPlay(code)) return false
                if (ev.repeatCount == 0) { if (inList) go(sel) else if (isPlay(code)) go(0) else btns[b].second() }
            }
        }
        sy.to = (sel * RH - 420f).coerceIn(0f, (tracks.size * RH - 1000f).coerceAtLeast(0f))
        pFree = false
        return true
    }
    companion object { const val RH = 70f }
}

class ArtistScreen(a: MainActivity, private var it: Item) : CanvasScreen(a) {
    private val back = Backdrop(this)
    private val albums = Strip("Albums", false)
    private val similar = Strip("Similar artists in your library", false)
    private val videos = Strip("Music videos", true)
    /** Rows under the buttons that have something in them. */
    private val rows get() = listOf(albums, similar, videos).filter { s -> s.items.isNotEmpty() }
    private var row = 0; private var b = 0
    private val sy = Glide()
    private var bio: StaticLayout? = null; private var count = ""
    private val btns: List<Pair<String, () -> Unit>> = listOf(
        "Play" to { Music.load(this, Music.leaves(it)) },
        "Shuffle" to { Music.load(this, Music.leaves(it), true) },
        "Artist radio" to { Music.artistRadio(this, it.id, it.title) },
        "Add to the queue" to { Music.load(this, Music.leaves(it), false, true) })

    override fun onShow() {
        super.onShow()
        back.aim(it.artKey, 0)
        if (albums.items.isEmpty()) {
            Plex.cached("/library/metadata/${it.id}") { p -> p.items.firstOrNull()?.let { n -> it = n; bio = Kit.para(n.summary, Kit.body, minOf(1000, (Kit.W - 2 * Kit.M).toInt()), if (Kit.portrait) 7 else 5); back.aim(n.artKey, 0); invalidate() } }
            val s = it.sectionId.ifEmpty { Plex.music }
            Plex.cached("/library/sections/$s/all?type=9&artist.id=${it.id}&sort=year:desc&${Plex.LITER}", { say("Can't reach Plex") }) { p ->
                p.items.forEach { x -> x.inShow = true }
                albums.update(p.items); count = if (p.items.size == 1) "1 album" else "${p.items.size} albums"; invalidate()
            }
            Plex.cached("/library/metadata/${it.id}/similar?${Plex.LITER}") { p -> similar.update(p.items.filter { x -> x.type == "artist" }); invalidate() }
            Plex.cached("/library/metadata/${it.id}/extras?${Plex.MEDIA}") { p -> videos.update(p.items.filter { x -> x.type == "clip" }); invalidate() }
        }
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        var busy = back.draw(c, dt)
        val rs = rows
        row = row.coerceIn(0, rs.size)
        // further rows scroll up into view; the first stays where it always was
        // the buttons sit under the words, wrapping onto more lines when the screen is narrow
        val bioH = bio?.height?.toFloat() ?: 0f
        val by0 = if (Kit.portrait) 232f + bioH + 40 else 500f
        var bx = Kit.M; var by = by0
        val pos = btns.map { (t, _) -> val w = Kit.btn.measureText(t) + 56; if (bx + w > Kit.W - Kit.M && bx > Kit.M) { bx = Kit.M; by += 80 }; val r = floatArrayOf(bx, by, w); bx += w + 20; r }
        val rowsTop = by + 120
        var off = 0f; for (k in 0 until (row - 1).coerceAtLeast(0)) off += rs[k].height
        if (Kit.portrait) { if (!aFree) sy.to = if (row == 0) 0f else (rowsTop + off - 300f).coerceAtLeast(0f) } else sy.to = off
        busy = sy.step(dt) || busy
        aMax = (rowsTop + rs.sumOf { it.height.toDouble() }.toFloat() - Kit.H + 60).coerceAtLeast(0f)
        c.save(); c.translate(0f, -sy.v)
        c.drawText(Kit.cut(it.title, Kit.title, Kit.TW), Kit.M, 150f, Kit.title)
        c.drawText(count, Kit.M, 204f, Kit.meta)
        bio?.let { c.save(); c.translate(Kit.M, 232f); it.draw(c); c.restore() }
        for (k in btns.indices) { val (x, yy, w) = Triple(pos[k][0], pos[k][1], pos[k][2]); Kit.pill(c, btns[k].first, x, yy, row == 0 && k == b && !App.touch); CanvasScreen.hit(c, x, yy, w, 64f) { row = 0; b = k } }
        var y = if (Kit.portrait) rowsTop else 620f
        rs.forEachIndexed { k, st -> st.onPick = { i -> row = k + 1; st.select(i); invalidate() }; busy = st.draw(c, y, row == k + 1, dt, now, true) || busy; y += st.height }
        c.restore()
        return busy
    }

    private val cur get() = rows.getOrNull(row - 1)
    private var aFree = false; private var aMax = 0f
    override fun drag(dx: Float, dy: Float, x: Float, y: Float): Boolean {
        if (!Kit.portrait) return false
        if (dy != 0f) { aFree = true; sy.jump((sy.v - dy).coerceIn(0f, aMax)); invalidate(); return true }
        return false
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        aFree = false
        val rs = rows
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (row > 0) { row--; cur?.refocus() }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row < rs.size) { row++; cur?.refocus() }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (row == 0) { if (b > 0) b-- } else cur?.move(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (row == 0) { if (b < btns.size - 1) b++ } else cur?.move(1)
            KeyEvent.KEYCODE_MENU -> if (ev.repeatCount == 0 && row > 0) cur?.current?.let { x -> act.quick(this, x, null) {} }
            else -> {
                if (!isOk(code) && !isPlay(code)) return false
                if (ev.repeatCount > 0) return true
                val x = cur?.current
                if (row == 0) btns[if (isPlay(code)) 0 else b].second()
                else if (x != null) when {
                    x.type == "clip" -> act.play(x, false)
                    isPlay(code) -> Music.load(this, Music.leaves(x))
                    else -> act.open(x)
                }
            }
        }
        return true
    }
}
