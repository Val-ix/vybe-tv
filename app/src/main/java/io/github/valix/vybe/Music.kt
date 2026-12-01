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
        p.prepare(); p.playWhenReady = true
        told()
    }

    fun add(list: List<Item>) {
        val l = list.filter { it.type == "track" && it.media.firstOrNull()?.parts?.isNotEmpty() == true }
        if (!on) { start(l); return }
        q = q + l; base = base + l
        player?.addMediaItems(l.map { media(it) })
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
        App.ui.removeCallbacks(tick)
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
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && Sleep.afterThis) { Sleep.off(); stop(); act?.top?.say("Sleep timer: stopped"); return }
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) report("playing")
        told()
    }

    override fun onIsPlayingChanged(p: Boolean) {
        if (p) { bad = 0; App.ui.removeCallbacks(tick); tick.run() } else if (player?.playWhenReady == false) report("paused")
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
        var busy = back.draw(c, dt)
        sy.to = ((sel - 2) * RH).coerceIn(0f, ((Music.q.size - 7) * RH).coerceAtLeast(0f))
        busy = sy.step(dt) || busy
        pic(c, cover, Kit.M, 190f, 560f)
        c.drawText(t1, 700f, 250f, Kit.title); c.drawText(t2, 700f, 310f, Kit.head); c.drawText(t3, 700f, 358f, Kit.bodyDim)
        val d = Music.dur; val p = Music.pos
        Kit.round(c, 700f, 400f, 1148f, 8f, 4f, Kit.SURF2)
        if (d > 0) Kit.round(c, 700f, 400f, (1148f * p / d).coerceIn(8f, 1148f), 8f, 4f, Kit.LIME)
        c.drawText(Kit.clock(p), 700f, 446f, Kit.label)
        val e = Kit.clock(d); c.drawText(e, 1848f - Kit.label.measureText(e), 446f, Kit.label)
        val st = (if (Music.playing) "" else "Paused      ") + (if (Music.shuffled) "Shuffle      " else "") + when (Music.repeat) { 1 -> "Repeat one"; 2 -> "Repeat all"; else -> "" }
        c.drawText(st, 1000f, 446f, Kit.meta)
        c.drawText("${Music.at + 1} of ${Music.q.size}", Kit.M, 800f, Kit.small)
        c.drawText("Left and Right: previous, next      OK: pause", Kit.M, 846f, Kit.small)
        c.drawText("☰  shuffle, repeat, sleep timer", Kit.M, 886f, Kit.small)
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
        val x = 90f + (n * 617) % 1000; val y = 110f + (n * 283) % 440
        pic(c, small, x, y, 360f)
        c.drawText(Kit.cut(t1, Kit.head, 420f), x + 390, y + 150, Kit.head); c.drawText(Kit.cut(t2, Kit.bodyDim, 420f), x + 390, y + 200, Kit.bodyDim)
        val cal = Calendar.getInstance(); c.drawText(Kit.hm(cal), x + 390, y + 290, Kit.tab)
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

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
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
        return true
    }
    companion object { const val RH = 70f }
}

class ArtistScreen(a: MainActivity, private var it: Item) : CanvasScreen(a) {
    private val back = Backdrop(this)
    private val albums = Strip("Albums", false)
    private var row = 0; private var b = 0
    private var bio: StaticLayout? = null; private var count = ""
    private val btns: List<Pair<String, () -> Unit>> = listOf(
        "Play" to { Music.load(this, Music.leaves(it)) },
        "Shuffle" to { Music.load(this, Music.leaves(it), true) },
        "Add to the queue" to { Music.load(this, Music.leaves(it), false, true) })

    override fun onShow() {
        super.onShow()
        back.aim(it.artKey, 0)
        if (albums.items.isEmpty()) {
            Plex.cached("/library/metadata/${it.id}") { p -> p.items.firstOrNull()?.let { n -> it = n; bio = Kit.para(n.summary, Kit.body, 1000, 5); back.aim(n.artKey, 0); invalidate() } }
            val s = it.sectionId.ifEmpty { Plex.music }
            Plex.cached("/library/sections/$s/all?type=9&artist.id=${it.id}&sort=year:desc&${Plex.LITER}", { say("Can't reach Plex") }) { p ->
                p.items.forEach { x -> x.inShow = true }
                albums.update(p.items); count = if (p.items.size == 1) "1 album" else "${p.items.size} albums"; invalidate()
            }
        }
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        val busy = back.draw(c, dt)
        c.drawText(Kit.cut(it.title, Kit.title, Kit.TW), Kit.M, 150f, Kit.title)
        c.drawText(count, Kit.M, 204f, Kit.meta)
        bio?.let { c.save(); c.translate(Kit.M, 232f); it.draw(c); c.restore() }
        var x = Kit.M
        for (k in btns.indices) x += Kit.pill(c, btns[k].first, x, 500f, row == 0 && k == b) + 20
        return albums.draw(c, 620f, row == 1, dt, now, true) || busy
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> row = 0
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row == 0 && albums.items.isNotEmpty()) { row = 1; albums.refocus() }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (row == 0) { if (b > 0) b-- } else albums.move(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (row == 0) { if (b < btns.size - 1) b++ } else albums.move(1)
            KeyEvent.KEYCODE_MENU -> if (ev.repeatCount == 0 && row == 1) albums.current?.let { x -> act.quick(this, x, null) {} }
            else -> {
                if (!isOk(code) && !isPlay(code)) return false
                if (ev.repeatCount > 0) return true
                val al = albums.current
                if (row == 0) btns[if (isPlay(code)) 0 else b].second() else if (al != null) { if (isPlay(code)) Music.load(this, Music.leaves(al)) else act.open(al) }
            }
        }
        return true
    }
}
