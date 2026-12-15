package io.github.valix.vybe

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import java.util.Calendar
import java.util.UUID

@androidx.annotation.OptIn(UnstableApi::class)
class PlayerScreen(a: MainActivity, private var item: Item, private val resume: Boolean, private var mediaIndex: Int, private val autoCount: Int,
    private val queue: Queue? = null, private val trailer: Boolean = false) : CanvasScreen(a), Player.Listener {
    private val holder = FrameLayout(a as Context)
    private val aspect = AspectRatioFrameLayout(a)
    private val surface = SurfaceView(a)
    private val subs = SubtitleView(a)
    override val root: View get() = holder

    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private var part: Part? = null
    private var http: DefaultHttpDataSource.Factory? = null; private var retried = false
    private var transcoding = false
    /** The stick can decode the video itself, so the server only repackages it (no re-encode, no quality loss). */
    private var copyVideo = true
    private var sid = UUID.randomUUID().toString()
    private var dead = false; private var started = false; private var firstFrame = false
    // The TV was switched to the film's rate for this start; noRate = it went wrong once, play this film at the usual rate.
    private var rateOn = false; private var noRate = false; private var slowFrom = 0L; private var slowPos = 0L; private var seeked = false
    private var message = ""
    private val born = SystemClock.uptimeMillis()

    private var showUntil = 0L; private var oldTurn = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private var seekTo = -1L; private var seekHeld = 0
    private var marker: Marker? = null; private val skipped = HashSet<Marker>()
    private var next: Item? = null; private var nextAsked = false; private var nextKnown = false
    private var lastReport = 0L; private var buffering = true
    /** Bytes of the film received so far (from the loader thread), and when the first ones came. */
    @Volatile private var got = 0L; private var firstByteAt = 0L; private var startAt = 0L
    private var extSub: Stream? = null; private var tracksDone = false; private var keyPressed = false
    private var titleText = ""; private var subText = ""; private var info = ""
    private var resumeAt = 0L; private var stopped = false
    /** Stats for nerds: decoder names and a running download speed. */
    @Volatile private var vDec = ""; @Volatile private var aDec = ""
    private var rateGot = 0L; private var rateAt = 0L; private var rateBps = 0L; private var nerd = Opt.nerdStats
    private var asking: Item? = null; private val giveUp = Runnable { if (!dead && act.top === this) act.pop() }
    private var adjust = 0; private var subShift = 0
    /** The control bar: row 0 is the progress bar, row 1 the buttons. */
    private var ctl = false; private var ctlRow = 1; private var ctlAt = 0; private var ctlWas = ""
    private var countUntil = 0L; private var noCount = false
    private var ext = Uri.EMPTY

    init {
        holder.setBackgroundColor(Color.BLACK)
        val mp = FrameLayout.LayoutParams.MATCH_PARENT
        aspect.addView(surface, FrameLayout.LayoutParams(mp, mp))
        holder.addView(aspect, FrameLayout.LayoutParams(mp, mp, Gravity.CENTER))
        holder.addView(subs, FrameLayout.LayoutParams(mp, mp))
        holder.addView(this, FrameLayout.LayoutParams(mp, mp))
        styleSubs()
        sizeSubs()
        subs.setBottomPaddingFraction(.07f)
        names()
        Shift.subs = 0; Shift.audio = Opt.soundDelay * 1000L
    }

    /** White with a black outline, or on a soft dark box (Settings, Subtitles on a dark box). */
    private fun styleSubs() {
        val fg = if (Opt.subColour == 1) 0xFFFFE066.toInt() else Color.WHITE
        subs.setStyle(if (Opt.subBox) CaptionStyleCompat(fg, 0xB4000000.toInt(), Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE, Color.BLACK, null)
            else CaptionStyleCompat(fg, Color.TRANSPARENT, Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null))
        subs.setBottomPaddingFraction(floatArrayOf(0.08f, 0.15f, 0.24f)[Opt.subPos.coerceIn(0, 2)])
    }
    private fun sizeSubs() = subs.setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, floatArrayOf(42f, 52f, 64f)[Opt.subSize])

    /** Picture shape and quality last for as long as you stay with the same show or film. */
    private fun keepLook() {
        val id = item.grandId.ifEmpty { item.id }
        if (lookFor != id) { lookFor = id; shape = 0; quality = 0 }
        reshape()
    }

    private fun reshape() {
        aspect.resizeMode = if (shape == 2) AspectRatioFrameLayout.RESIZE_MODE_FILL else if (shape == 1) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
        val k = when (shape) { 3 -> 1.15f; 4 -> 1.33f; else -> 1f }
        val mp = FrameLayout.LayoutParams.MATCH_PARENT
        val w = act.resources.displayMetrics.widthPixels; val h = act.resources.displayMetrics.heightPixels
        aspect.layoutParams = if (k == 1f) FrameLayout.LayoutParams(mp, mp, Gravity.CENTER) else FrameLayout.LayoutParams((w * k).toInt(), (h * k).toInt(), Gravity.CENTER)
    }

    private fun names() {
        titleText = item.grandTitle.ifEmpty { item.title }
        subText = if (item.isEpisode) "S${item.parentIndex} · E${item.index}  ${item.title}" else if (item.year > 0) "${item.year}" else ""
    }

    override fun onShow() {
        super.onShow()
        if (started) return
        started = true
        // Phones turn sideways for the film, as other video apps do, and back afterwards.
        if (App.phone) { oldTurn = act.requestedOrientation; act.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE }
        Music.stop()
        act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Build the player while the server answers, so the two waits overlap.
        makePlayer()
        if (item.media.firstOrNull()?.parts?.firstOrNull()?.streams?.isNotEmpty() == true) begin(item)
        else Plex.load(Plex.full(item.id), { e -> message = if (e is Unauthorized) "Sign-in needed" else "Can't reach Plex"; invalidate() }) { p ->
            val n = p.items.firstOrNull()
            if (!dead) if (n == null || n.media.isEmpty()) { message = "This title has no playable file"; invalidate() } else begin(n)
        }
    }

    private fun makePlayer() {
        http = DefaultHttpDataSource.Factory().setConnectTimeoutMs(6000).setReadTimeoutMs(20000).setAllowCrossProtocolRedirects(false)
            .setTransferListener(object : TransferListener {
                override fun onTransferInitializing(s: DataSource, d: DataSpec, n: Boolean) {}
                override fun onTransferStart(s: DataSource, d: DataSpec, n: Boolean) {}
                override fun onBytesTransferred(s: DataSource, d: DataSpec, n: Boolean, bytes: Int) { got += bytes }
                override fun onTransferEnd(s: DataSource, d: DataSpec, n: Boolean) {}
            })
            
            // Trailers come from the internet, so nothing of the house server goes with them.
            .setDefaultRequestProperties(if (trailer) emptyMap() else Plex.headers.filterKeys { it != "Accept" } + mapOf("X-Plex-Session-Identifier" to sid))
        val lc = DefaultLoadControl.Builder()
            .setBufferDurationsMs(20000, 60000, 400, 1500).setTargetBufferBytes(56 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build()
        val rf = ShiftRenderers(act).setEnableDecoderFallback(true)
        val ex = MkvFixExtractors(DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true))
        val p = ExoPlayer.Builder(act, rf).experimentalSetDynamicSchedulingEnabled(true).setLoadControl(lc).setMediaSourceFactory(DefaultMediaSourceFactory(http!!, ex))
            .setSeekParameters(SeekParameters.CLOSEST_SYNC)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).build()
        p.addListener(this)
        p.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onVideoDecoderInitialized(e: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, name: String, at: Long, took: Long) { vDec = name }
            override fun onAudioDecoderInitialized(e: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, name: String, at: Long, took: Long) { aDec = name }
        })
        Night.attach(p.audioSessionId)
        p.setVideoSurfaceView(surface)
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        player = p
        session = MediaSession(act, "Vybe").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { player?.play() }
                override fun onPause() { player?.pause() }
                override fun onStop() { if (act.top === this@PlayerScreen) act.pop() }
                override fun onSeekTo(pos: Long) { seek(pos) }
                override fun onFastForward() = jump(30000)
                override fun onRewind() = jump(-30000)
                override fun onSkipToNext() { goNext() }
            })
            isActive = true
        }
    }

    private fun jump(ms: Long) { seek((pos() + ms).coerceIn(0, dur())); peek() }
    /** A few files have no usable index and can only be played from the start; the server does the jump for those. */
    private fun seek(ms: Long) {
        val p = player ?: return
        if (!transcoding && ms > 0 && p.playbackState != Player.STATE_IDLE && !p.isCurrentMediaItemSeekable) { fallback(ms); return }
        p.seekTo(ms)
    }

    private fun dur(): Long { val d = player?.duration ?: 0; return if (d > 0) d else item.duration }

    // ---- Control from a phone (Companion): what's playing, and the commands it can send.
    val remoteId get() = item.id
    fun remoteTime() = pos()
    fun remoteDur() = dur()
    val remotePlaying get() = player?.playWhenReady == true
    fun remote(cmd: String, arg: Long = 0) {
        if (dead) return
        when (cmd) {
            "pause" -> if (player?.playWhenReady == true) toggle()
            "play" -> if (player?.playWhenReady == false) toggle()
            "seek" -> { seek(arg.coerceIn(0, (dur() - 2000).coerceAtLeast(0))); peek() }
            "fwd" -> { seek((pos() + 30000).coerceAtMost((dur() - 2000).coerceAtLeast(0))); peek() }
            "back" -> { seek((pos() - 15000).coerceAtLeast(0)); peek() }
            "next" -> goNext()
            "prev" -> goPrev()
            "stop" -> if (act.top === this) act.pop()
        }
        invalidate()
    }
    private fun pos(): Long = player?.currentPosition ?: 0

    private fun begin(full: Item) {
        item = full; names(); keepLook()
        mediaIndex = mediaIndex.coerceIn(0, full.media.size - 1)
        part = full.media[mediaIndex].parts.firstOrNull()
        if (part == null) { message = "This title has no playable file"; invalidate(); return }
        recall(); prefer()
        resumeAt = if (resume) full.viewOffset else 0L
        extSub = part!!.streams.firstOrNull { it.type == 3 && it.selected && it.external }
        val m = full.media[mediaIndex]
        info = (if (m.resolution == "4k") "4K" else m.resolution + "p") + " ${m.videoCodec.uppercase()} · ${m.audioCodec.uppercase()}"
        session?.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, titleText)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, subText).putLong(MediaMetadata.METADATA_KEY_DURATION, full.duration).build())
        if (trailer) { startTrailer(); return }
        if (quality > 0) fallback(resumeAt) else start(resumeAt)
        peek()
    }

    private fun startTrailer() {
        App.io.execute {
            val u = try { Plex.redirect(part!!.key) } catch (_: Exception) { "" }
            App.ui.post { if (!dead) if (u.isEmpty()) { message = "This trailer isn't available"; invalidate() } else { ext = Uri.parse(u); info = "Trailer"; start(0) } }
        }
    }

    private fun start(at: Long) {
        val p = player ?: return
        tracksDone = false
        p.setMediaItem(if (transcoding) hls() else direct(), at)
        if (Opt.matchRate && !trailer && !noRate) {
            val id = Rate.pick(act, part?.streams?.firstOrNull { it.type == 1 }?.frameRate ?: 0f)
            if (id != 0) { rateOn = true; buffering = true; invalidate(); Rate.switch(act, id) { if (!dead && player === p) go(p, at) }; return }
        }
        go(p, at)
    }

    private fun go(p: ExoPlayer, at: Long) {
        got = 0; firstByteAt = 0; startAt = at
        p.prepare(); p.playWhenReady = true
        App.ui.removeCallbacks(stuck); if (!transcoding && !trailer) App.ui.postDelayed(stuck, 1000)
    }

    /**
     * A few files can't be opened as they are even though the data arrives (e.g. MKVs with the
     * track list at the end, after the video). Once data is flowing, a normal file is ready in well
     * under a second; if it still isn't after 5 s (or 96 MB), or nothing at all came for 45 s, the server converts it.
     */
    private val stuck = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (dead || transcoding || firstFrame || p.playbackState == Player.STATE_READY) return
            val now = SystemClock.uptimeMillis()
            if (got > 0 && firstByteAt == 0L) firstByteAt = now
            // A normal film stops loading at the 56 MB buffer limit; reading far past it means no track list was found.
            if (got > 96L * 1024 * 1024 || (firstByteAt > 0 && now - firstByteAt > 5000) || now - born > 45000) {
                Logs.note("not ready after ${now - born} ms with $got bytes in: converting")
                fallback(startAt); return
            }
            App.ui.postDelayed(this, 250)
        }
    }

    private fun direct(): MediaItem {
        if (trailer) return MediaItem.fromUri(ext)
        val b = MediaItem.Builder().setUri(Plex.base + part!!.key)
        extSub?.let { s ->
            val mime = when (s.codec) { "ass", "ssa" -> MimeTypes.TEXT_SSA; "vtt", "webvtt" -> MimeTypes.TEXT_VTT; else -> MimeTypes.APPLICATION_SUBRIP }
            b.setSubtitleConfigurations(listOf(MediaItem.SubtitleConfiguration.Builder(Uri.parse(Plex.base + s.key)).setMimeType(mime).setId("ext").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()))
        }
        return b.build()
    }

    private fun hlsQuery() = "path=${Plex.enc("/library/metadata/${item.id}")}&mediaIndex=$mediaIndex&partIndex=0&protocol=hls&fastSeek=1&directPlay=0&directStream=1&directStreamAudio=1" +
        "&videoQuality=100&videoResolution=${QUALITY[quality].res}&maxVideoBitrate=${QUALITY[quality].rate}&subtitles=burn&copyts=1&session=$sid&X-Plex-Session-Identifier=$sid" +
        "&X-Plex-Client-Identifier=${Plex.clientId}&X-Plex-Product=Vybe&X-Plex-Platform=Android&X-Plex-Device=${Plex.enc(Plex.device)}" +
        "&X-Plex-Client-Profile-Extra=" + Plex.enc("add-transcode-target(type=videoProfile&context=streaming&protocol=hls&container=mpegts&videoCodec=${if (copyVideo) "hevc,h264" else "h264"}&audioCodec=aac,ac3,eac3)" +
            (if (copyVideo) "+append-transcode-target-codec(type=videoProfile&context=streaming&protocol=hls&videoCodec=hevc)" else "")) +
        (if (Plex.token.isNotEmpty()) "&X-Plex-Token=${Plex.token}" else "")

    private fun hls() = MediaItem.Builder().setUri(Plex.base + "/video/:/transcode/universal/start.m3u8?" + hlsQuery()).setMimeType(MimeTypes.APPLICATION_M3U8).build()

    /** The stick can't play this file as it is: ask the server to convert it. */
    private fun fallback(at: Long, copy: Boolean = true): Boolean {
        if (transcoding || part == null || trailer) return false
        copyVideo = copy
        Logs.note("convert at $at quality=$quality copy=$copy from " + Throwable().stackTrace.drop(1).take(3).joinToString { "${it.methodName}:${it.lineNumber}" })
        transcoding = true
        say(if (quality > 0) QUALITY[quality].name else "Converting on the server")
        App.io.execute {
            try { Plex.bytes("/video/:/transcode/universal/decision?" + hlsQuery()) } catch (_: Exception) {}
            App.ui.post { if (!dead) start(at) }
        }
        return true
    }

    /**
     * Sometimes the TV doesn't bring its sound back after switching to the film's rate. With no sound
     * device the film crawls at about half speed with constant buffering (and no sound). If the first
     * 6 s after the switch play much slower than real time, put the TV back to its usual mode (the
     * sound returns) and carry on from the same spot at the usual rate.
     */
    private val slowCheck = Runnable {
        val p = player
        if (dead || p == null || !rateOn || seeked || !p.playWhenReady) return@Runnable
        val wall = SystemClock.uptimeMillis() - slowFrom; val played = pos() - slowPos
        if (played >= wall * 7 / 10) return@Runnable
        Logs.note("rate switch: only $played ms played in $wall ms, TV sound didn't come back: back to the usual rate")
        val at = pos(); rateOn = false; noRate = true
        p.stop(); buffering = true; invalidate()
        Rate.reset(act)
        App.ui.postDelayed({ if (!dead && player === p) start(at) }, 2500)
    }

    override fun onPositionDiscontinuity(o: Player.PositionInfo, n: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) seeked = true
    }

    // ---- player events ----

    override fun onPlayerError(error: PlaybackException) {
        Logs.note("player error ${error.errorCodeName} ${error.cause} transcoding=$transcoding")
        val at = pos()
        val io = error.errorCode in 2000..2999
        if (io && error.errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
            message = "Lost the connection to Plex. Press Play to carry on."; invalidate(); return
        }
        if (!transcoding && !retried && !trailer && error.toString().plus(error.cause).contains("503")) {
            // Plex is busy letting go of something: one more go at the file itself.
            retried = true; App.ui.postDelayed({ if (!dead) start(if (at > 0) at else resumeAt) }, 1500); return
        }
        if (!fallback(if (at > 0) at else resumeAt, copy = false)) { message = if (trailer) "This trailer isn't available" else "Can't play this title (${error.errorCodeName})"; invalidate() }
    }

    override fun onAudioSessionIdChanged(id: Int) { Night.attach(id) }
    override fun onVideoSizeChanged(v: VideoSize) { if (v.height > 0) aspect.setAspectRatio(v.width * v.pixelWidthHeightRatio / v.height) }
    override fun onCues(g: CueGroup) { subs.setCues(g.cues) }
    override fun onRenderedFirstFrame() {
        if (!firstFrame) { firstFrame = true; Logs.note("first frame after ${SystemClock.uptimeMillis() - born} ms, transcoding=$transcoding") }
        if (rateOn && slowFrom == 0L) { slowFrom = SystemClock.uptimeMillis(); slowPos = pos(); seeked = false; App.ui.postDelayed(slowCheck, 6000) }
        invalidate()
    }

    override fun onPlaybackStateChanged(st: Int) {
        buffering = st == Player.STATE_BUFFERING || (st == Player.STATE_IDLE && message.isEmpty())
        if (st == Player.STATE_READY) {
            message = ""
            if (!transcoding && resumeAt > 5000 && player?.isCurrentMediaItemSeekable == false) { val at = resumeAt; resumeAt = 0; fallback(at) }
        }
        if (st == Player.STATE_ENDED) ended()
        tellSession(); invalidate()
    }

    /** Plex drops a paused session after a few minutes without news, so keep telling it while paused
     *  Keeps the server's dashboard and Home Assistant's lamp in step. */
    private val pausedBeat = object : Runnable {
        override fun run() {
            if (dead || stopped || player?.playWhenReady != false) return
            report("paused"); App.ui.postDelayed(this, 20000)
        }
    }

    override fun onIsPlayingChanged(p: Boolean) {
        tellSession()
        lastKey = SystemClock.uptimeMillis()
        if (p) { App.ui.removeCallbacks(tick); tick.run() } else if (!dead && asking == null) report(if (player?.playWhenReady == true) "buffering" else "paused")
        App.ui.removeCallbacks(pausedBeat); if (!p) App.ui.postDelayed(pausedBeat, 20000)
        if (!p) peek()
    }

    private fun tellSession() {
        val p = player ?: return
        val st = when { p.isPlaying -> PlaybackState.STATE_PLAYING; p.playbackState == Player.STATE_BUFFERING -> PlaybackState.STATE_BUFFERING; else -> PlaybackState.STATE_PAUSED }
        session?.setPlaybackState(PlaybackState.Builder().setState(st, p.currentPosition, 1f)
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP or PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND).build())
    }

    override fun onTracksChanged(t: Tracks) {
        if (t.groups.isEmpty() || tracksDone) return
        tracksDone = true
        if (transcoding || trailer) return
        val vids = t.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        if (vids.isNotEmpty() && vids.none { it.isSupported(true) }) { fallback(if (pos() > 0) pos() else resumeAt, copy = false); return }
        val auds = t.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (auds.isNotEmpty() && auds.none { it.isSupported }) { fallback(if (pos() > 0) pos() else resumeAt); return }
        // The server already knows this account's language and subtitle preferences: follow its choice.
        part!!.streams.firstOrNull { it.type == 2 && it.selected }?.let { pickAudio(it) }
        applySub(part!!.streams.firstOrNull { it.type == 3 && it.selected })
    }

    private fun groups(type: Int): List<Tracks.Group> = (player?.currentTracks?.groups ?: emptyList<Tracks.Group>()).filter {
        val f = it.getTrackFormat(0)
        it.type == type && f.id?.endsWith("ext") != true && f.sampleMimeType != MimeTypes.APPLICATION_CEA608 && f.sampleMimeType != MimeTypes.APPLICATION_CEA708
    }

    private fun pickAudio(s: Stream): Boolean {
        val g = groups(C.TRACK_TYPE_AUDIO).getOrNull(s.ordinal) ?: return false
        if (g.isSelected) return true
        if (!g.isSupported) return false
        val p = player ?: return false
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
        return true
    }

    private fun applySub(s: Stream?) {
        val p = player ?: return
        val b = p.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (s == null) { p.trackSelectionParameters = b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build(); subs.setCues(emptyList()); return }
        val g = if (s.external) p.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.getTrackFormat(0).id?.endsWith("ext") == true }
        else groups(C.TRACK_TYPE_TEXT).getOrNull(s.ordinal)
        if (g == null) { p.trackSelectionParameters = b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build(); return }
        p.trackSelectionParameters = b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, 0)).build()
    }

    /** Sound and subtitle languages picked during a show, remembered per person and show and used for its other episodes. */
    private val langKey get() = "lang" + Profile.suffix + "_" + item.grandId.ifEmpty { "x" }
    private fun remember(audio: Stream?, sub: Stream?, subSet: Boolean) {
        if (!item.isEpisode || item.grandId.isEmpty()) return
        val old = App.prefs.getString(langKey, "")!!.split("|")
        val a = audio?.lang ?: old.getOrNull(0) ?: ""
        val st = if (subSet) (sub?.let { it.lang + (if (it.forced) "!" else "") } ?: "off") else old.getOrNull(1) ?: ""
        P.edit().putString(langKey, "$a|$st").apply()
    }
    /** Each person's preferred sound and subtitle language (Settings → Customise), unless this show has its own remembered choice. */
    private fun prefer() {
        val pt = part ?: return
        val mem = if (item.isEpisode && item.grandId.isNotEmpty()) App.prefs.getString(langKey, "")!!.split("|") else emptyList()
        val al = Opt.audioLang; val sl = Opt.subLang
        if (al.isNotEmpty() && mem.getOrNull(0).isNullOrEmpty()) pt.streams.firstOrNull { it.type == 2 && it.lang.startsWith(al) }?.let { m -> pt.streams.filter { it.type == 2 }.forEach { it.selected = it === m } }
        if (sl.isNotEmpty() && mem.getOrNull(1).isNullOrEmpty()) {
            val subs = pt.streams.filter { it.type == 3 }
            if (sl == "off") subs.forEach { it.selected = false }
            else subs.firstOrNull { it.lang.startsWith(sl) && !it.forced }?.let { m -> subs.forEach { it.selected = it === m } }
        }
    }

    private fun recall() {
        if (!item.isEpisode || item.grandId.isEmpty()) return
        val v = App.prefs.getString(langKey, "")!!.split("|"); val pt = part ?: return
        val a = v.getOrNull(0) ?: ""; val st = v.getOrNull(1) ?: ""
        if (a.isNotEmpty()) pt.streams.firstOrNull { it.type == 2 && it.lang == a }?.let { m -> pt.streams.filter { it.type == 2 }.forEach { it.selected = it === m } }
        val subs = pt.streams.filter { it.type == 3 }
        when {
            st == "off" -> subs.forEach { it.selected = false }
            st.isNotEmpty() -> {
                val lang = st.removeSuffix("!"); val forced = st.endsWith("!")
                val m = subs.firstOrNull { it.lang == lang && it.forced == forced } ?: subs.firstOrNull { it.lang == lang }
                if (m != null) subs.forEach { it.selected = it === m }
            }
        }
    }

    private fun chooseAudio(s: Stream) {
        remember(s, null, false)
        val pt = part ?: return
        pt.streams.filter { it.type == 2 }.forEach { it.selected = it === s }
        Plex.fire("/library/parts/${pt.id}?audioStreamID=${s.id}&allParts=1", "PUT")
        if (transcoding) { restartTranscode(); return }
        if (!pickAudio(s)) App.ui.postDelayed({ if (!dead) fallback(pos()) }, 400)
    }

    private fun chooseSub(s: Stream?) {
        remember(null, s, true)
        val pt = part ?: return
        pt.streams.filter { it.type == 3 }.forEach { it.selected = it === s }
        Plex.fire("/library/parts/${pt.id}?subtitleStreamID=${s?.id ?: "0"}&allParts=1", "PUT")
        if (transcoding) { restartTranscode(); return }
        if (s != null && s.external && s !== extSub) { extSub = s; start(pos()) } else applySub(s)
    }

    private fun restartTranscode() {
        val at = pos(); App.io.execute {
            try { Plex.bytes("/video/:/transcode/universal/stop?session=$sid") } catch (_: Exception) {}
            try { Thread.sleep(400); Plex.bytes("/video/:/transcode/universal/decision?" + hlsQuery()) } catch (_: Exception) {}
            App.ui.post { if (!dead) start(at) }
        }
    }

    // ---- twice-a-second housekeeping while playing ----

    private val tick = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (dead) return
            val t = p.currentPosition; val now = SystemClock.uptimeMillis()
            if (now - lastReport > 10000) report("playing")
            val m = item.markers.firstOrNull { it.type != "commercial" && t in it.start until (it.end - 1500) }
            if (m !== marker) {
                marker = m; invalidate()
                if (m != null && m.type == "intro" && skipIntros() && skipped.add(m)) { seek(m.end); say("Intro skipped") }
                if (m != null && m.type == "credits" && !m.final && Opt.autoCredits && skipped.add(m)) { seek(m.end); say("Credits skipped") }
                if (m == null) countUntil = 0
            }
            if (!nextAsked && (dur() - t < 180000 || m != null && last(m))) askNext()
            if (countUntil == 0L && !noCount && m != null && last(m) && !Sleep.afterThis && (if (next != null) Opt.autoNext else Opt.autoCredits && nextKnown)) { countUntil = now + Opt.nextWait * 1000L; invalidate() }
            if (countUntil > 0) { invalidate(); if (now >= countUntil) { countUntil = 0; noCount = true; if (next != null) goNext(true) else finish(); return } }
            if (Sleep.until > 0) {
                if (now >= Sleep.until) { Sleep.off(); act.pop(); act.top?.say("Sleep timer: stopped"); return }
                if (!Sleep.warned && Sleep.until - now < 60000) { Sleep.warned = true; say("Sleep timer: stopping in a minute") }
            }
            if (now < showUntil) invalidate()
            if (p.isPlaying) App.ui.postDelayed(this, 250)
        }
    }

    /** Credits with nothing after them. */
    private fun last(m: Marker) = m.type == "credits" && (m.final || dur() - m.end < 5000)

    private fun askNext() {
        nextAsked = true
        if (trailer || !item.isEpisode && queue == null) { nextKnown = true; return }
        App.io.execute {
            var ok = true
            val n = try { findNext() } catch (_: Exception) { ok = false; null }
            App.ui.post {
                next = n; nextKnown = ok; invalidate()
                if (!ok) App.ui.postDelayed({ nextAsked = false }, 5000)
            }
        }
    }

    /** The closing credits: the next episode at once if there is one, else back to the main screen. */
    private fun skipCredits() {
        if (Sleep.afterThis) { Sleep.off(); finish("Sleep timer: stopped"); return }
        if (countUntil > 0) { countUntil = 0; noCount = true; if (next != null) goNext() else finish(); return }
        if (next != null) { seen(); goNext(); return }
        if (nextKnown) { finish(); return }
        say("One moment…")
        App.io.execute {
            var ok = true
            val n = if (trailer || !item.isEpisode && queue == null) null else try { findNext() } catch (_: Exception) { ok = false; null }
            App.ui.post {
                if (!dead && act.top === this) {
                    if (!ok) say("Can't reach Plex") else if (n != null) { next = n; nextKnown = true; seen(); countDown() } else finish()
                }
            }
        }
    }

    private fun countDown() {
        countUntil = SystemClock.uptimeMillis() + Opt.nextWait * 1000L; noCount = true
        if (player?.isPlaying == true) { App.ui.removeCallbacks(tick); tick.run() } else player?.play()
        invalidate()
    }

    /** Skipping the closing credits counts as watched. Plex usually notes that by itself; if it has not, tell it. */
    private fun seen() {
        if (trailer || stopped) return
        report("stopped")
        val id = item.id; val before = item.viewCount; val a = act
        App.report.execute {
            try {
                Thread.sleep(400)
                val x = Plex.page("/library/metadata/$id").items.firstOrNull()
                if (x != null && (x.viewCount <= before || x.viewOffset > 0)) Plex.bytes("/:/scrobble?key=$id&identifier=com.plexapp.plugins.library")
            } catch (_: Exception) {}
            App.ui.post { a.freshen() }
        }
    }

    /** Nothing more to watch: back to the main screen. */
    private fun finish(say: String = "") { seen(); act.home(); if (say.isNotEmpty()) act.top?.say(say) }

    private fun report(state: String) {
        if (part == null || stopped || trailer) return
        if (state == "stopped") stopped = true
        lastReport = SystemClock.uptimeMillis()
        val u = "/:/timeline?ratingKey=${item.id}&key=${Plex.enc("/library/metadata/${item.id}")}&state=$state&time=${pos().coerceIn(0, dur().coerceAtLeast(0))}&duration=${dur()}&identifier=com.plexapp.plugins.library&hasMDE=1"
        val h = mapOf("X-Plex-Session-Identifier" to sid)
        App.report.execute { try { Plex.bytes(u, "GET", h) } catch (_: Exception) {} }
    }

    private fun ended() {
        report("stopped")
        if (Sleep.afterThis) { Sleep.off(); act.pop(); act.top?.say("Sleep timer: stopped"); return }
        if (trailer || queue == null && !item.isEpisode || !Opt.autoNext) { act.pop(); return }
        goNext(true)
    }

    /** Blocking. */
    private fun findNext(): Item? = if (queue != null) queue.peek() else Plex.next(item)
    /** Blocking. */
    private fun find(): Item? = try { findNext() } catch (_: Exception) { null }

    private fun goNext(auto: Boolean = false) {
        if (trailer) return
        val go = { n: Item? ->
            if (!dead && act.top === this) {
                val count = if (auto && !keyPressed) autoCount + 1 else 0
                if (n == null && !auto) say(if (queue != null) "That was the last one" else "No more episodes")
                else if (n == null) { if (nextKnown && item.isEpisode) finish() else act.pop() }
                else if (count >= 3 && Opt.stillThere) {
                    // Three in a row without a button press: ask, and stop if nobody answers.
                    player?.pause(); if (auto) report("stopped")
                    asking = n; countUntil = 0; App.ui.postDelayed(giveUp, 180000); invalidate()
                } else move(n, count)
            }
        }
        if (next != null) go(next) else App.io.execute { val n = find(); App.ui.post { go(n) } }
    }

    private fun move(n: Item, count: Int) { queue?.advance(); act.replace(PlayerScreen(act, n, false, 0, count, queue)) }

    override fun destroy() {
        if (dead) return
        App.ui.removeCallbacks(saverTick)
        report("stopped")
        dead = true
        App.ui.removeCallbacks(tick); App.ui.removeCallbacks(commit); App.ui.removeCallbacks(redraw); App.ui.removeCallbacks(giveUp); App.ui.removeCallbacks(stuck); App.ui.removeCallbacks(slowCheck)
        if (transcoding) Plex.fire("/video/:/transcode/universal/stop?session=$sid")
        Night.release()
        player?.removeListener(this); player?.release(); player = null
        session?.release(); session = null
        act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Rate.reset(act)
        if (App.phone) act.requestedOrientation = oldTurn
    }

    // ---- controls ----

    private val redraw = Runnable { invalidate() }
    private fun peek(ms: Long = 4000) { showUntil = SystemClock.uptimeMillis() + ms; invalidate(); App.ui.removeCallbacks(redraw); App.ui.postDelayed(redraw, ms + 50) }
    private val commit = Runnable { if (seekTo >= 0) { seek(seekTo); seekTo = -1; seekHeld = 0; peek(2500) } }

    private fun seekBy(dir: Int, ev: KeyEvent) {
        if (ev.repeatCount == 0) seekHeld = 0 else seekHeld++
        val one = Opt.jump * 1000L
        val step = when { seekHeld > 45 -> maxOf(60000L, one); seekHeld > 18 -> maxOf(30000L, one); else -> one }
        val base = if (seekTo >= 0) seekTo else pos()
        // Held key repeats come about 20 times a second: use one in three.
        if (ev.repeatCount == 0 || ev.repeatCount % 3 == 0) seekTo = (base + dir * step).coerceIn(0, (dur() - 2000).coerceAtLeast(0))
        peek()
        App.ui.removeCallbacks(commit); App.ui.postDelayed(commit, 450)
    }

    private fun toggle() {
        val p = player ?: return
        if (message.isNotEmpty()) { message = ""; p.prepare(); p.play(); return }
        if (p.isPlaying || p.playWhenReady) p.pause() else p.play()
        peek()
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        keyPressed = true
        // Any button wakes the screensaver; only Play/Pause also does its job.
        val woke = saving(SystemClock.uptimeMillis()); lastKey = SystemClock.uptimeMillis()
        if (woke) { invalidate(); if (!isPlay(code) && code != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return true }
        asking?.let { n ->
            if ((isOk(code) || isPlay(code)) && ev.repeatCount == 0) { App.ui.removeCallbacks(giveUp); move(n, 0) }
            return true
        }
        if (castOn) { if (castKey(code, ev)) return true }
        if (adjust != 0) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> nudge(-1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> nudge(1)
                else -> if (isOk(code) && ev.repeatCount == 0) adjust = 0
            }
            return true
        }
        if (countUntil > 0 && !isOk(code)) { countUntil = 0; noCount = true }
        if (ctl && !ctlShown()) ctl = false
        if (ctl && ctlKey(code, ev)) return true
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> seekBy(-1, ev)
            KeyEvent.KEYCODE_DPAD_RIGHT -> seekBy(1, ev)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> seekBy(1, ev).also { if (ev.repeatCount == 0 && seekTo >= 0) seekTo = (seekTo + 20000).coerceAtMost((dur() - 2000).coerceAtLeast(0)) }
            KeyEvent.KEYCODE_MEDIA_REWIND -> seekBy(-1, ev).also { if (ev.repeatCount == 0 && seekTo >= 0) seekTo = (seekTo - 20000).coerceAtLeast(0) }
            KeyEvent.KEYCODE_DPAD_UP -> peek(6000)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (ev.repeatCount == 0 && !trailer) { ctl = true; ctlRow = 1; ctlAt = 0; ctlWas = "Play"; peek(HOLD) } else peek()
            KeyEvent.KEYCODE_MENU -> if (ev.repeatCount == 0) when (Opt.menuKey) { 1 -> if (part != null) subsMenu(stay) else mainMenu(); 2 -> if (part != null) audioMenu(stay) else mainMenu(); else -> mainMenu() }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (message.isNotEmpty()) toggle() else player?.play() }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> player?.pause()
            KeyEvent.KEYCODE_MEDIA_NEXT -> goNext()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (ev.repeatCount == 0) goPrev()
            KeyEvent.KEYCODE_MEDIA_STOP -> act.pop()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (ev.repeatCount == 0) toggle()
            else -> {
                if (!isOk(code)) return false
                if (ev.repeatCount > 0) return true
                if (seekTo >= 0) { App.ui.removeCallbacks(commit); commit.run() }
                else when (button()) {
                    1 -> { marker?.let { seek(it.end) }; marker = null }
                    2 -> skipCredits()
                    else -> toggle()
                }
            }
        }
        return true
    }

    private fun ctlShown() = SystemClock.uptimeMillis() < showUntil || player?.playWhenReady == false || menuOpen || seekTo >= 0

    /** Back at the top of a menu: keep the bar up a while longer. */
    private val stay: () -> Unit = { if (ctl) peek(HOLD) }

    /** Everything that isn't an icon on the bar. */
    private fun dec(n: String) = if (n.isEmpty()) "?" else n + if (n.startsWith("c2.android") || n.startsWith("OMX.google") || n.contains("ffmpeg", true)) "  (software)" else "  (hardware)"
    private fun mbps(b: Long) = if (b <= 0) "?" else String.format(java.util.Locale.UK, "%.1f Mb/s", b / 1_000_000.0)
    /** Stats for nerds: a small panel top left, refreshed every second. */
    private fun drawNerd(c: Canvas, now: Long) {
        val p = player ?: return
        if (rateAt == 0L || now - rateAt >= 1000) { if (rateAt > 0) rateBps = (got - rateGot) * 8000 / (now - rateAt).coerceAtLeast(1); rateGot = got; rateAt = now }
        val v = p.videoFormat; val a = p.audioFormat; val m = item.media.getOrNull(mediaIndex)
        val l = ArrayList<String>()
        l.add("Playing: " + if (!transcoding) "Direct play" else if (copyVideo) "Server: video copied, sound converted" else "Server: converting video")
        m?.let { x -> l.add("File: ${x.container.uppercase()} · ${x.resolution} ${x.videoCodec.uppercase()} · ${x.audioCodec.uppercase()} ${x.channels}ch · ${if (x.bitrate > 0) "${x.bitrate / 1000.0} Mb/s".replace(Regex("(\\.\\d)\\d*"), "$1") else "?"}") }
        if (v != null) {
            val hdr = when (v.colorInfo?.colorTransfer) { C.COLOR_TRANSFER_ST2084 -> "  HDR10"; C.COLOR_TRANSFER_HLG -> "  HLG"; else -> "" } + if (v.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION) "  Dolby Vision" else ""
            l.add("Video: ${v.sampleMimeType?.substringAfter('/')} ${v.codecs ?: ""} · ${v.width}×${v.height}" + (if (v.frameRate > 0) String.format(java.util.Locale.UK, " · %.3f fps", v.frameRate) else "") + hdr)
            l.add("Video decoder: ${dec(vDec)}")
        }
        if (a != null) {
            l.add("Sound: ${a.sampleMimeType?.substringAfter('/')} · ${a.channelCount}ch · ${a.sampleRate} Hz" + (a.language?.let { "  · $it" } ?: ""))
            l.add("Sound decoder: " + if (aDec.isEmpty()) "passed to the TV / amp" else dec(aDec))
        }
        p.videoDecoderCounters?.let { d -> l.add("Frames: ${d.renderedOutputBufferCount} shown · ${d.droppedBufferCount} dropped · ${d.skippedOutputBufferCount} skipped") }
        val ahead = ((p.bufferedPosition - p.currentPosition) / 1000).coerceAtLeast(0)
        l.add("Buffer: ${ahead}s ahead · download ${mbps(rateBps)} · ${got / 1_048_576} MB so far")
        act.window.decorView.display?.mode?.let { d -> l.add(String.format(java.util.Locale.UK, "Screen: %d×%d @ %.2f Hz", d.physicalWidth, d.physicalHeight, d.refreshRate)) }
        if (speed != 1f) l.add("Speed: ${speedName(speed)}")
        val lh = 34f; val w = l.maxOf { Kit.small.measureText(it) } + 48
        Kit.round(c, 40f, 40f, w, l.size * lh + 30, 16f, 0xCC000000.toInt())
        l.forEachIndexed { k, t -> c.drawText(t, 64f, 40f + 40 + k * lh, Kit.small) }
        postInvalidateDelayed(1000)
    }
    private fun mainMenu(at: Int = 0) {
        val l = ArrayList<Pair<String, () -> Unit>>()
        if (!trailer && part != null) {
            if (item.isEpisode) l.add("Episodes  ›" to { episodes(item.parentId) })
            l.add("Picture  ›" to { pictureMenu() })
            if (item.isEpisode || item.roles.isNotEmpty()) l.add("Cast" to { openCast() })
            l.add("Sleep timer\t${Sleep.label()}  ›" to { sleepMenu() })
            l.add("Speed\t${speedName(speed)}  ›" to { speedMenu() })
            l.add("Stats for nerds\t${if (nerd) "On" else "Off"}" to { nerd = !nerd; P.edit().putBoolean("nerdStats", nerd).apply(); stay() })
            if (item.isEpisode) l.add("Skip intros for this show\t${listOf("Setting", "Always", "Never")[Opt.perShowSkip(item.grandId)]}  ›" to { skipShowMenu() })
            l.add("Start again" to { seek(0); peek(); Unit })
            l.add("Mark as seen" to { ctl = false; seen(); act.pop(); act.top?.say("Marked as seen") })
        } else l.add("Start again" to { seek(0); Unit })
        menuNames = l.map { it.first }
        openMenu(titleText, menuNames, at, stay) { l[it].second() }
    }
    /** Skip intros: this show's own choice (More → Skip intros for this show), else the setting. */
    private fun skipIntros(): Boolean = when (Opt.perShowSkip(item.grandId.ifEmpty { item.id })) { 1 -> true; 2 -> false; else -> Opt.autoSkip }
    private fun skipShowMenu() {
        val id = item.grandId.ifEmpty { item.id }; val now = Opt.perShowSkip(id)
        val l = listOf("Use the setting (${if (Opt.autoSkip) "skip" else "don't skip"})", "Always skip", "Never skip")
        openMenu("Skip intros for this show", l, now, toMain("Skip intros"), now) { k -> P.edit().putInt("skip@$id", k).apply(); say(l[k]); stay() }
    }
    private var speed = 1f
    private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    private fun speedName(s: Float) = if (s == 1f) "Normal" else (if (s % 1f == 0f) "${s.toInt()}" else "$s".trimEnd('0')) + "×"
    private fun speedMenu() {
        val at = SPEEDS.indexOf(speed).coerceAtLeast(0)
        openMenu("Speed", SPEEDS.map { speedName(it) }, at, toMain("Speed"), at) { k -> speed = SPEEDS[k]; player?.setPlaybackSpeed(speed); say("Speed: ${speedName(speed)}"); stay() }
    }
    private var menuNames: List<String> = emptyList()
    private fun idx(n: String) = menuNames.indexOfFirst { it.startsWith(n) }.coerceAtLeast(0)
    private fun toMain(n: String): () -> Unit = { mainMenu(idx(n)) }

    private fun pictureMenu(at: Int = 0) {
        val l = listOf<Pair<String, () -> Unit>>(
            "Shape\t${SHAPES[shape]}  ›" to { openMenu("Shape", SHAPES, shape, { pictureMenu(0) }, shape) { shape = it; reshape(); stay() } },
            "Quality\t${QUALITY[quality].name}  ›" to { openMenu("Quality", QUALITY.map { it.name }, quality, { pictureMenu(1) }, quality) { pickQuality(it); stay() } })
        openMenu("Picture\t$info" + if (transcoding) " · converting" else "", l.map { it.first }, at, toMain("Picture")) { l[it].second() }
    }

    private fun pickQuality(q: Int) {
        if (q == quality) return
        val at = pos(); quality = q
        if (q == 0) {
            if (!transcoding) return
            // Let go of the converted stream first, then come back as a new session: Plex won't hand out the file to one it is still converting for.
            player?.stop(); player?.clearMediaItems()
            say("Original quality")
            val old = sid
            report("stopped"); stopped = false
            sid = UUID.randomUUID().toString()
            http?.setDefaultRequestProperties(Plex.headers.filterKeys { it != "Accept" } + mapOf("X-Plex-Session-Identifier" to sid))
            transcoding = false; resumeAt = 0; retried = false
            App.io.execute {
                try { Plex.bytes("/video/:/transcode/universal/stop?session=$old") } catch (_: Exception) {}
                App.ui.postDelayed({ if (!dead) start(at) }, 600)
            }
        } else if (transcoding) { say(QUALITY[q].name); restartTranscode() } else { player?.pause(); fallback(at) }
    }

    private fun goPrev() {
        App.io.execute {
            var ok = true
            val n = try { if (queue != null) queue.prev() else Plex.prev(item) } catch (_: Exception) { ok = false; null }
            App.ui.post {
                if (!dead && act.top === this) {
                    if (!ok) say("Can't reach Plex") else if (n == null) say("This is the first one")
                    else { queue?.retreat(); act.replace(PlayerScreen(act, n, false, 0, 0, queue)) }
                }
            }
        }
    }

    private fun episodes(seasonId: String) {
        Plex.load("/library/metadata/$seasonId/children?${Plex.LITE}", { say("Can't reach Plex") }) { p ->
            if (dead) return@load
            val e = p.items.filter { it.isEpisode }
            val here = e.indexOfFirst { it.id == item.id }
            openMenu("Episodes", listOf("Another season  ›") + e.map { (if (it.watched) "✓  " else "") + "S${it.parentIndex} · E${it.index}  ${it.title}" }, here + 1, toMain("Episodes")) { k ->
                if (k == 0) seasons() else if (e[k - 1].id != item.id) act.replace(PlayerScreen(act, e[k - 1], true, 0, 0)) else peek(HOLD)
            }
        }
    }

    private fun seasons() {
        Plex.load("/library/metadata/${item.grandId}/children?excludeAllLeaves=1&${Plex.LITER}", { say("Can't reach Plex") }) { p ->
            val s = p.items.filter { it.type == "season" }
            if (!dead && s.isNotEmpty()) openMenu("Seasons", s.map { it.title }, s.indexOfFirst { it.id == item.parentId }, { episodes(item.parentId) }) { episodes(s[it].id) }
        }
    }

    // ---- cast, over the video ----

    private val people = Strip("Cast", false); private var castOn = false

    private var castAt = 0; private val castX = Glide(); private var castAsked = false
    private fun hasCast() = !trailer && (item.isEpisode || item.roles.isNotEmpty())
    private fun loadCast() {
        if (castAsked) return
        castAsked = true
        fun fill(r: List<Role>) = people.update(r.distinctBy { it.id }.take(40).map { x -> Item().apply { id = x.id; type = "person"; title = x.name; thumb = x.thumb; contentRating = x.role } })
        fill(item.roles)
        if (item.isEpisode) Plex.load(Plex.full(item.grandId)) { p -> fill((p.items.firstOrNull()?.roles ?: emptyList<Role>()) + item.roles); invalidate() }
    }
    /** ☰ Cast: the cast row under the bar. */
    private fun openCast() { loadCast(); ctl = true; ctlRow = 3; castAt = 0; peek(HOLD) }

    /** The cast as round pictures with names, in the same place as the chapters. */
    private fun drawCast(c: Canvas, top: Float, dt: Float): Boolean {
        val l = people.items; val on = ctlRow == 3
        if (l.isEmpty()) { val t = if (castAsked && !item.isEpisode) "Plex has no cast for this" else "Looking for the cast…"; c.drawText(t, Kit.M, top + 60, Kit.small); return false }
        castAt = castAt.coerceIn(0, l.size - 1)
        castX.to = (castAt * CAST_STEP - (Kit.W - 2 * Kit.M - CAST_D) / 2).coerceIn(0f, (l.size * CAST_STEP - (CAST_STEP - CAST_D) - (Kit.W - 2 * Kit.M)).coerceAtLeast(0f))
        val busy = castX.step(dt)
        c.save(); c.clipRect(0f, top - 20, Kit.W, Kit.H)
        for (i in l.indices) {
            val x = Kit.M + i * CAST_STEP - castX.v
            if (x + CAST_STEP < 0 || x > Kit.W) continue
            val w = l[i]; val r = CAST_D / 2; val cx = x + CAST_STEP / 2 - 10
            val p = if (w.thumb.isEmpty()) null else Img.get(Img.key(w.thumb, CAST_D.toInt(), CAST_D.toInt()))
            if (p != null) { c.save(); c.translate(cx - r, top); Kit.pic.alpha = 255; Kit.pic.shader = p.shader; c.drawCircle(r, r, r, Kit.pic); c.restore() }
            else { Kit.fill.color = Kit.SURF2; c.drawCircle(cx, top + r, r, Kit.fill); val n = w.title.take(1); c.drawText(n, cx - Kit.head.measureText(n) / 2, top + r + 12, Kit.head) }
            CanvasScreen.hit(c, cx - r, top, CAST_D, CAST_D + 40f) { ctlRow = 3; castAt = i; peek(HOLD) }
            val sel = on && i == castAt
            if (sel) { Kit.ring.color = Kit.FOCUS; c.drawCircle(cx, top + r, r + 6, Kit.ring) }
            val nm = Kit.cut(w.title, Kit.label, CAST_STEP - 16); c.drawText(nm, cx - Kit.label.measureText(nm) / 2, top + CAST_D + 32, Kit.label)
            if (w.contentRating.isNotEmpty()) { val ro = Kit.cut(w.contentRating, Kit.small, CAST_STEP - 16); c.drawText(ro, cx - Kit.small.measureText(ro) / 2, top + CAST_D + 58, Kit.small) }
        }
        c.restore()
        return busy
    }

    private fun castKey(code: Int, ev: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> people.move(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> people.move(1)
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> {}
            else -> {
                if (!isOk(code)) return false
                if (ev.repeatCount == 0) people.current?.let { w -> also(w) }
            }
        }
        return true
    }

    private fun also(w: Item) = Plex.load("/library/people/${w.id}/media?${Plex.LITER}", { say("Can't reach Plex") }) { p ->
        val l = Plex.newestFirst(p.items.filter { (it.type == "movie" || it.isShow) && it.id != item.id && it.id != item.grandId })
        if (!dead && (castOn || ctl && ctlRow == 3)) if (l.isEmpty()) say("Nothing else with ${w.title}") else openMenu("${w.title} is also in", l.map { it.title + if (it.year > 0) "  (${it.year})" else "" }, 0) { k ->
            if (act.top === this) act.replace(DetailScreen(act, l[k]))
        }
    }

    private class Btn(val id: String, val icon: String, val name: String, val press: () -> Unit) { var x = 0f }

    /** The icons on the bar: Previous, Play and Next in the middle, the rest on the left. Listed left to right. */
    private fun buttons(): List<Btn> {
        val side = ArrayList<Btn>(); val mid = ArrayList<Btn>()
        val run = item.isEpisode || queue != null
        val off = Opt.hiddenBtns
        if (part != null) { if ("Subs" !in off) side.add(Btn("Subs", "Subs", "Subtitles") { subsMenu(stay) }); if ("Audio" !in off) side.add(Btn("Audio", "Audio", "Sound") { audioMenu(stay) }) }
        side.add(Btn("Menu", "Menu", "More") { mainMenu() })
        when (button()) {
            1 -> side.add(Btn("Skip", "Skip", if (marker?.type == "credits") "Skip credits" else "Skip intro") { ctl = false; showUntil = 0; marker?.let { seek(it.end) }; marker = null })
            2 -> side.add(Btn("Skip", "Skip", creditsLabel()) { ctl = false; skipCredits() })
        }
        if (run && "Prev" !in off) mid.add(Btn("Prev", "Prev", "Previous") { ctl = false; goPrev() })
        val on = player?.playWhenReady == true
        mid.add(Btn("Play", if (on) "Pause" else "Play", if (on) "Pause" else "Play") { toggle() })
        if (run && "Next" !in off) mid.add(Btn("Next", "Next", "Next") { ctl = false; goNext() })
        side.forEachIndexed { i, o -> o.x = Kit.M + 34 + i * 110f }
        mid.forEachIndexed { i, o -> o.x = Kit.W / 2 + (i - (mid.size - 1) / 2f) * 130f }
        return side + mid
    }

    private fun subsMenu(back: () -> Unit) {
        val su = part?.streams?.filter { it.type == 3 } ?: return
        val l = ArrayList<Pair<String, () -> Unit>>()
        l.add("Off" to { chooseSub(null); stay() })
        for (s in su) l.add(DetailScreen.subName(s) to { chooseSub(s); stay() })
        l.add("Find subtitles" to { findSubs() })
        l.add("Size and timing  ›" to { subSettings(back) })
        openMenu("Subtitles", l.map { it.first }, su.indexOfFirst { it.selected } + 1, back, su.indexOfFirst { it.selected } + 1) { l[it].second() }
    }

    private fun subSettings(back: () -> Unit) {
        val sizes = listOf("Small", "Medium", "Large"); val on = part?.streams?.any { it.type == 3 && it.selected } == true
        val l = ArrayList<Pair<String, () -> Unit>>()
        l.add("Size\t${sizes[Opt.subSize]}  ›" to { openMenu("Subtitle size", sizes, Opt.subSize, { subSettings(back) }, Opt.subSize) { P.edit().putInt("subSize", it).apply(); sizeSubs(); stay() } })
        if (!transcoding && on) l.add("Timing\t${Shift.label(subShift)}" to { ctl = false; adjust = 2 })
        openMenu("Size and timing", l.map { it.first }, 0, { subsMenu(back) }) { l[it].second() }
    }

    /** Night mode / Clearer voices: switching one on restarts at the same spot so Dolby sound is decoded and can be shaped. */
    private fun soundFx(key: String, on: Boolean) {
        val was = Night.wanted
        P.edit().putBoolean(key, on).apply()
        if (!was && Night.wanted && !transcoding && player != null) { val at = pos(); start(at) }
        Night.apply()
        say(when (key) { "night" -> if (on) "Night mode on" else "Night mode off"; else -> if (on) "Clearer voices on" else "Clearer voices off" })
    }

    private fun audioMenu(back: () -> Unit) {
        val au = part?.streams?.filter { it.type == 2 } ?: return
        val l = ArrayList<Pair<String, () -> Unit>>()
        for (s in au) l.add(s.display to { chooseAudio(s); stay() })
        if (!transcoding) l.add("Sound delay\t${Shift.label(Opt.soundDelay)}" to { ctl = false; adjust = 1 })
        fun onOff(b: Boolean) = if (b) "On" else "Off"
        l.add("Night mode\t${onOff(Opt.night)}" to { soundFx("night", !Opt.night); audioMenu(back) })
        l.add("Clearer voices\t${onOff(Opt.voices)}" to { soundFx("voices", !Opt.voices); audioMenu(back) })
        openMenu("Sound", l.map { it.first }, au.indexOfFirst { it.selected }, back, au.indexOfFirst { it.selected }) { l[it].second() }
    }

    /** Buttons come and go (Skip intro, say): stay on the one you were on. */
    private fun place(l: List<Btn>) {
        val k = l.indexOfFirst { it.id == ctlWas }
        ctlAt = if (k >= 0) k else ctlAt.coerceIn(0, l.size - 1)
        ctlWas = l[ctlAt].id
    }

    private fun ctlKey(code: Int, ev: KeyEvent): Boolean {
        val l = buttons(); place(l)
        when (code) {
            // Rows: 0 time bar, 1 buttons, 3 cast, 2 chapters (Down goes buttons → cast → chapters).
            // Cast and chapters share the space under the buttons.
            KeyEvent.KEYCODE_DPAD_UP -> if (ev.repeatCount == 0) { when (ctlRow) { 2 -> ctlRow = if (hasCast()) 3 else 1; 3 -> ctlRow = 1; 0 -> { ctl = false; showUntil = 0; return true }; else -> ctlRow-- } }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (ev.repeatCount == 0) when (ctlRow) {
                0 -> ctlRow = 1
                1 -> if (hasCast()) { loadCast(); ctlRow = 3 } else if (hasChapters()) { ctlRow = 2; chAt = chapterNow() }
                3 -> if (hasChapters()) { ctlRow = 2; chAt = chapterNow() }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (ctlRow == 0) { seekBy(-1, ev); peek(HOLD); return true } else if (ctlRow == 2) { if (chAt > 0) chAt-- } else if (ctlRow == 3) { if (castAt > 0) castAt-- } else if (ctlAt > 0) ctlAt--
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (ctlRow == 0) { seekBy(1, ev); peek(HOLD); return true } else if (ctlRow == 2) { if (chAt < item.chapters.size - 1) chAt++ } else if (ctlRow == 3) { if (castAt < people.items.size - 1) castAt++ } else if (ctlAt < l.size - 1) ctlAt++
            else -> {
                if (!isOk(code)) return false
                if (ev.repeatCount > 0) return true
                if (seekTo >= 0) { App.ui.removeCallbacks(commit); commit.run() }
                else if (ctlRow == 0) toggle() else if (ctlRow == 2) item.chapters.getOrNull(chAt)?.let { seek(it.start) } else if (ctlRow == 3) people.items.getOrNull(castAt)?.let { w -> also(w) } else { l[ctlAt].press(); if (!ctl) return true }
            }
        }
        ctlWas = l[ctlAt].id
        peek(HOLD)
        return true
    }

    private var chAt = 0; private val chX = Glide()
    private fun hasChapters() = item.chapters.size > 1 && !trailer
    private fun chapterNow(): Int { val t = pos(); return item.chapters.indexOfLast { it.start <= t }.coerceAtLeast(0) }

    private val chEdge = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = 2f }
    /** The chapters as a row of pictures under the icons. Chapters without a picture are see-through tiles. */
    private fun drawChapters(c: Canvas, top: Float, dt: Float): Boolean {
        val l = item.chapters; val on = ctlRow == 2; val now = chapterNow()
        val at = if (on) chAt else now
        chX.to = (at * CH_STEP - (Kit.W - 2 * Kit.M - CH_W) / 2).coerceIn(0f, (l.size * CH_STEP - 24 - (Kit.W - 2 * Kit.M)).coerceAtLeast(0f))
        val busy = chX.step(dt)
        c.save(); c.clipRect(0f, top - 20, Kit.W, Kit.H)
        for (i in l.indices) {
            val x = Kit.M + i * CH_STEP - chX.v
            if (x + CH_W < 0 || x > Kit.W) continue
            val ch = l[i]
            val p = if (ch.thumb.isEmpty()) null else Img.get(Img.key(ch.thumb, CH_W.toInt(), CH_H.toInt()))
            if (p != null) { c.save(); c.translate(x, top); Kit.pic.alpha = 255; Kit.pic.shader = p.shader; c.drawRoundRect(0f, 0f, CH_W, CH_H, 10f, 10f, Kit.pic); c.restore() }
            else { Kit.round(c, x, top, CH_W, CH_H, 10f, 0x0DFFFFFF); chEdge.color = 0x40FFFFFF; c.drawRoundRect(x + 1, top + 1, x + CH_W - 1, top + CH_H - 1, 10f, 10f, chEdge); val n = "${i + 1}"; c.drawText(n, x + CH_W / 2 - Kit.head.measureText(n) / 2, top + CH_H / 2 + 12, Kit.head) }
            CanvasScreen.hit(c, x, top, CH_W, CH_H) { ctlRow = 2; chAt = i; peek(HOLD) }
            if (i == now) Kit.round(c, x, top + CH_H - 6, CH_W, 6f, 3f, Kit.LIME)
            if (on && i == chAt) { Kit.ring.color = Kit.FOCUS; c.drawRoundRect(x - 5, top - 5, x + CH_W + 5, top + CH_H + 5, 14f, 14f, Kit.ring) }
            val t = Kit.clock(ch.start) + (if (ch.title.isEmpty() || ch.title.startsWith("Chapter")) "" else "  " + ch.title)
            c.drawText(Kit.cut(t, Kit.small, CH_W), x, top + CH_H + 32, if (on && i == chAt) Kit.label else Kit.small)
        }
        c.restore()
        return busy
    }

    /** 1 sound, 2 subtitles */
    private fun nudge(d: Int) {
        if (adjust == 1) {
            val v = (Opt.soundDelay + d * 25).coerceIn(-1000, 1000)
            P.edit().putInt("soundDelay", v).apply(); Shift.audio = v * 1000L
        } else { subShift = (subShift + d * 250).coerceIn(-60000, 60000); Shift.subs = subShift * 1000L }
        invalidate()
    }

    private fun sleepMenu() {
        val mins = listOf(30, 60, 90, 120)
        openMenu("Sleep timer\t${Sleep.label()}", listOf("Off") + mins.map { "$it minutes" } + listOf("When this ends"), 0, toMain("Sleep")) { x ->
            when (x) { 0 -> Sleep.off(); mins.size + 1 -> Sleep.atEnd(); else -> Sleep.set(mins[x - 1]) }
            say(if (Sleep.on) "Stopping " + (if (x > mins.size) "when this ends" else "in ${mins[x - 1]} minutes") else "Sleep timer off")
        }
    }

    private fun findSubs() = Subs.find(this, item.id, mediaIndex, { !dead }) { n, st ->
        val at = item.viewOffset; item = n; item.viewOffset = at
        part = n.media.getOrNull(mediaIndex)?.parts?.firstOrNull() ?: part
        chooseSub(st)
    }

    /** The closing credits' button: straight on to what follows, or Skip credits when nothing does. */
    private fun creditsLabel() = if (next == null) "Skip credits" else if (item.isEpisode) "Next episode" else "Play next"

    /** 0 none, 1 skip on, 2 the closing credits: on to the next one, or the main screen */
    private fun button(): Int {
        val m = marker ?: return 0
        return if (last(m)) 2 else 1
    }

    override val toastY get() = 700f

    override fun back(): Boolean {
        if (saving(SystemClock.uptimeMillis())) { lastKey = SystemClock.uptimeMillis(); invalidate(); return true }
        if (adjust != 0) { adjust = 0; invalidate(); return true }
        if (asking != null) return false
        if (castOn) { castOn = false; invalidate(); return true }
        if (countUntil > 0) { countUntil = 0; noCount = true; invalidate(); return true }
        if (ctl) { ctl = false; showUntil = 0; seekTo = -1; App.ui.removeCallbacks(commit); invalidate(); return true }
        if (seekTo >= 0) { seekTo = -1; App.ui.removeCallbacks(commit); invalidate(); return true }
        if (SystemClock.uptimeMillis() < showUntil && player?.isPlaying == true) { showUntil = 0; invalidate(); return true }
        return false
    }

    // ---- screensaver while paused ----
    private var lastKey = SystemClock.uptimeMillis()
    private val saverTick = Runnable { invalidate() }
    /** Paused a while: what this is about, faded in over a darkened picture (like the big streaming apps). */
    private var aboutAt = 0L; private var aboutText: android.text.StaticLayout? = null; private var aboutFor = ""
    private val aboutShade = android.graphics.Paint()
    private fun drawAbout(c: Canvas, now: Long): Boolean {
        if (aboutAt == 0L) aboutAt = now
        val a = ((now - aboutAt) / 400f).coerceIn(0f, 1f)
        val sw = minOf(1300f, Kit.W); val ty = 1080f - Kit.H + (if (Kit.portrait) 60f else 0f)
        if (aboutFor != item.id) { aboutFor = item.id; aboutText = Kit.para(item.summary, Kit.body, minOf(1000, (Kit.W - 2 * Kit.M).toInt()), 5) }
        aboutShade.shader = android.graphics.LinearGradient(0f, 0f, sw, 0f, (0xD8 * a).toInt() shl 24, if (Kit.portrait) (0xD8 * a).toInt() shl 24 else 0, android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 1080f - Kit.H, sw, 1080f, aboutShade)
        val alpha = (255 * a).toInt()
        val head = if (item.isEpisode) item.grandTitle else item.title
        val sub = if (item.isEpisode) "S${item.parentIndex} · E${item.index}   ${item.title}" else Kit.meta(item)
        Kit.title.alpha = alpha; Kit.meta.alpha = alpha; Kit.body.alpha = alpha
        val tw = minOf(1100f, Kit.W - 2 * Kit.M)
        c.drawText(Kit.cut(head, Kit.title, tw), Kit.M, ty + 300f, Kit.title)
        c.drawText(Kit.cut(sub, Kit.meta, tw), Kit.M, ty + 356f, Kit.meta)
        aboutText?.let { t -> c.save(); c.translate(Kit.M, ty + 390f); t.draw(c); c.restore() }
        Kit.title.alpha = 255; Kit.meta.alpha = 255; Kit.body.alpha = 255
        if (a < 1f) { postInvalidateDelayed(16); return true }
        return false
    }

    private val saverMs get() = Opt.saverMins * 60000L
    private fun saving(now: Long) = Opt.saver != 2 && player?.playWhenReady == false && firstFrame && !menuOpen && message.isEmpty() && asking == null && adjust == 0 && !castOn && now - lastKey > saverMs

    /** The backdrop drifting slowly, with the clock and title moving round the screen each minute, so nothing is burnt in. */
    private fun drawSaver(c: Canvas, now: Long) {
        c.drawColor(Color.BLACK)
        val path = item.art.ifEmpty { item.grandArt }
        val p = if (path.isEmpty() || Opt.saver == 1) null else Img.get(Img.key(path, 1920, 1080))
        if (p != null) {
            val a = (now % 90000) / 90000f * 6.2832f
            val sc = 1.08f + .04f * kotlin.math.sin(a)
            c.save(); c.translate(960f + 40 * kotlin.math.cos(a), 540f + 24 * kotlin.math.sin(a * 2)); c.scale(sc, sc); c.translate(-960f, -540f)
            Kit.pic.shader = p.shader; Kit.pic.alpha = 120; c.drawRect(0f, 0f, Kit.W, Kit.H, Kit.pic); Kit.pic.alpha = 255
            c.restore()
        }
        val cal = Calendar.getInstance()
        val clock = Kit.hm(cal)
        val spot = ((now - lastKey) / 60000 % 4).toInt()
        val x = if (spot % 2 == 0) Kit.M + 40 else Kit.W - Kit.M - 40 - 760f; val y = if (spot < 2) 200f else 760f
        c.drawText(clock, x, y, Kit.big)
        c.drawText(Kit.cut(titleText, Kit.head, 760f), x, y + 70, Kit.head)
        if (subText.isNotEmpty()) c.drawText(Kit.cut(subText, Kit.bodyDim, 760f), x, y + 114, Kit.bodyDim)
        c.drawText("Paused  ·  any button to carry on", x, y + 160, Kit.small)
        postInvalidateDelayed(80)
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        // A click on the picture brings up the controls; with them showing, it pauses or plays.
        CanvasScreen.hit(c, 0f, 0f, Kit.W, Kit.H, false) {
            // On a touch screen a tap on the picture shows or hides the controls (they have their own Play/Pause).
            if (App.touch && !trailer) { if (ctl || SystemClock.uptimeMillis() < showUntil) { ctl = false; showUntil = 0; invalidate() } else act.press(KeyEvent.KEYCODE_DPAD_DOWN) }
            else if (!ctl && !trailer) act.press(KeyEvent.KEYCODE_DPAD_DOWN) else toggle()
        }
        // Upright phones: the controls sit along the bottom, as on a TV.
        if (Kit.H > 1080f) c.translate(0f, Kit.H - 1080f)
        App.ui.removeCallbacks(saverTick)
        if (saving(now)) { if (subs.visibility != View.INVISIBLE) subs.visibility = View.INVISIBLE; drawSaver(c, now); return false }
        if (subs.visibility != View.VISIBLE) subs.visibility = View.VISIBLE
        if (player?.playWhenReady == false) App.ui.postDelayed(saverTick, (saverMs - (now - lastKey)).coerceAtLeast(0) + 100)
        if (message.isNotEmpty()) {
            val w = Kit.body.measureText(message) + 100
            Kit.round(c, (Kit.W - w) / 2, 480f, w, 100f, 24f, Kit.SURF); c.drawText(message, (Kit.W - w) / 2 + 50, 541f, Kit.body)
            return false
        }
        asking?.let { n ->
            Kit.fill.color = 0xE0000000.toInt(); c.drawRect(0f, 0f, Kit.W, Kit.H, Kit.fill)
            c.drawText("Still watching?", Kit.W / 2 - Kit.title.measureText("Still watching?") / 2, 440f, Kit.title)
            val t = Kit.cut("Next: " + (if (n.isEpisode) "${n.grandTitle}  S${n.parentIndex} · E${n.index}  ${n.title}" else n.title), Kit.body, 1500f)
            c.drawText(t, Kit.W / 2 - Kit.body.measureText(t) / 2, 510f, Kit.body)
            val w = Kit.btn.measureText("Keep watching") + 56; Kit.pill(c, "Keep watching", Kit.W / 2 - w / 2, 560f, true)
            c.drawText("Back to stop", Kit.W / 2 - Kit.small.measureText("Back to stop") / 2, 680f, Kit.small)
            return false
        }
        if (adjust != 0) {
            val t = if (adjust == 1) "Sound: ${Shift.label(Opt.soundDelay)}" else "Subtitles: ${Shift.label(subShift)}"
            Kit.round(c, 560f, 60f, 800f, 130f, 28f, 0xE6182226.toInt())
            c.drawText("◀   $t   ▶", Kit.W / 2 - Kit.head.measureText("◀   $t   ▶") / 2, 118f, Kit.head)
            c.drawText("Left for earlier, Right for later, OK when done", Kit.W / 2 - Kit.small.measureText("Left for earlier, Right for later, OK when done") / 2, 164f, Kit.small)
            return false
        }
        var busy = false
        if (castOn) {
            Kit.fill.color = 0xC8000000.toInt(); c.drawRect(0f, 500f, Kit.W, Kit.H, Kit.fill)
            if (subs.translationY != -height * .48f) subs.translationY = -height * .48f
            return people.draw(c, 545f, true, dt, now, true)
        }
        val show = now < showUntil || seekTo >= 0 || player?.playWhenReady == false
        if (ctl && !show && !menuOpen) ctl = false
        if (ctlRow == 2 && !hasChapters()) ctlRow = 1
        if (ctlRow == 3 && !hasCast()) ctlRow = 1
        val chs = ctl && ctlRow >= 2
        val up = if (chs) 330f else if (ctl) 110f else 0f
        // Keep subtitles clear of the bar.
        val lift = if (chs) -height * .38f else if (ctl) -height * .18f else if (show) -height * .08f else 0f
        if (subs.translationY != lift) subs.translationY = lift
        if ((buffering || !firstFrame) && now - born > 250) {
            // three pulsing dots
            for (i in 0..2) { val s = kotlin.math.sin((now % 900) / 900f * 6.283f - i * .9f); Kit.fill.color = Kit.LIME; c.drawCircle(Kit.W / 2 - 50 + i * 50, 540f, 11f + 6f * s, Kit.fill) }
            if (!firstFrame && now - born > 2500) { val t = if (got == 0L && !transcoding) "Waking the disk on the server" else "Getting it ready"; c.drawText(t, Kit.W / 2 - Kit.body.measureText(t) / 2, 630f, Kit.body) }
            busy = true
        }
        if (nerd && !trailer) { drawNerd(c, now); busy = true }
        val b = button()
        if (b > 0 && !ctl) {
            val secs = ((countUntil - now) / 1000 + 1).coerceAtLeast(1)
            val n = next
            val t = if (b == 2 && countUntil > 0) (if (n != null) "Next episode in $secs" else "Finishing in $secs") else if (b == 2) creditsLabel() else if (marker?.type == "credits") "Skip credits" else "Skip intro"
            val w = Kit.btn.measureText(t) + 56; val py = if (show) 850f else 930f
            Kit.pill(c, t, Kit.W - Kit.M - w, py, true)
            if (b == 2 && n != null) {
                val pic = Img.get(n.wideKey)
                val px = Kit.W - Kit.M - Kit.WW; val pt = py - 40 - Kit.WH
                if (pic != null) { c.save(); c.translate(px, pt); Kit.pic.alpha = 255; Kit.pic.shader = pic.shader; c.drawRoundRect(0f, 0f, Kit.WW.toFloat(), Kit.WH.toFloat(), 10f, 10f, Kit.pic); c.restore() }
                else Kit.round(c, px, pt, Kit.WW.toFloat(), Kit.WH.toFloat(), 10f, Kit.SURF)
                val up = Kit.cut(if (n.isEpisode) "S${n.parentIndex} · E${n.index}  ${n.title}" else n.title, Kit.label, 700f)
                c.drawText(up, Kit.W - Kit.M - Kit.label.measureText(up), py - 22, Kit.label)
                val hint = if (countUntil > 0) "OK to play now, Back to keep watching" else if (App.touch) "Tap to play it" else "OK to play it"
                c.drawText(hint, Kit.W - Kit.M - Kit.small.measureText(hint), py + 96, Kit.small)
            }
        }
        if (!show && !ctl) return busy
        if (App.touch && !trailer && firstFrame && !menuOpen) touchControls(c)
        val canAbout = player?.playWhenReady == false && !ctl && !menuOpen && !trailer && item.summary.isNotEmpty()
        if (canAbout && now - lastKey > 5000) busy = drawAbout(c, now) || busy
        else { aboutAt = 0L; if (canAbout) postInvalidateDelayed(5050 - (now - lastKey)) }
        Kit.fill.color = 0x99000000.toInt(); c.drawRect(0f, 930f - up, Kit.W, Kit.H, Kit.fill)
        if (player?.playWhenReady == false || ctl) {
            // The time of day in the top corner while paused or with the controls opened (Down), on a soft dark pill so it reads over any picture.
            val k = Calendar.getInstance()
            val tm = Kit.hm(k)
            val tw = Kit.tabOn.measureText(tm)
            val ty = 1080f - Kit.H   // the screen's top edge (the drawing is shifted down on upright phones)
            Kit.round(c, Kit.W - Kit.M - tw - 28, ty + 34f, tw + 56, 58f, 29f, 0x99000000.toInt())
            c.drawText(tm, Kit.W - Kit.M - tw, ty + 73f, Kit.tabOn)
            postInvalidateDelayed(60_000L - System.currentTimeMillis() % 60_000L + 50)
        }
        val d = dur().coerceAtLeast(1); val t = if (seekTo >= 0) seekTo else pos()
        val y = 1024f - up
        val name = Kit.cut(titleText + (if (subText.isEmpty()) "" else "    $subText"), Kit.body, 1100f)
        c.drawText(name, Kit.M, y - 40, Kit.body)
        val cal = Calendar.getInstance(); cal.timeInMillis += d - t
        val r = (if (player?.playWhenReady == false) "Paused    " else "") + (if (Sleep.on) "Sleep: ${Sleep.label()}    " else "") + ("Ends " + Kit.hm(cal))
        c.drawText(r, Kit.W - Kit.M - Kit.bodyDim.measureText(r), y - 40, Kit.bodyDim)
        val a = Kit.clock(t); val z = "-" + Kit.clock(d - t)
        val x0 = Kit.M + 130; val w = Kit.W - 2 * Kit.M - 270
        c.drawText(a, Kit.M, y + 13, Kit.label); c.drawText(z, Kit.W - Kit.M - Kit.label.measureText(z), y + 13, Kit.label)
        val f = (t.toFloat() / d).coerceIn(0f, 1f)
        Kit.round(c, x0, y, w, 6f, 3f, 0x44FFFFFF)
        Kit.round(c, x0, y, w * ((player?.bufferedPosition ?: 0).toFloat() / d).coerceIn(0f, 1f), 6f, 3f, 0x44FFFFFF)
        Kit.round(c, x0, y, w * f, 6f, 3f, Kit.LIME)
        Kit.fill.color = Kit.LIME; c.drawCircle(x0 + w * f, y + 3, if (seekTo >= 0 || ctl && ctlRow == 0) 15f else 8f, Kit.fill)
        // Clicking the time bar jumps to that point.
        CanvasScreen.hit(c, x0 - 10, y - 24, w + 20, 54f, false) { run { seek(((CanvasScreen.clickX - x0) / w).coerceIn(0f, 1f).let { (it * d).toLong() }.coerceAtMost((d - 2000).coerceAtLeast(0))); peek() } }
        if (ctl) {
            val l = buttons(); place(l)
            val by = y + 72
            l.forEachIndexed { i, o ->
                val on = ctlRow == 1 && i == ctlAt
                CanvasScreen.hit(c, o.x - 44, by - 44, 88f, 88f) { ctlRow = 1; ctlAt = i; ctlWas = o.id; peek(HOLD) }
                if (on) { Kit.fill.color = Kit.LIME; c.drawCircle(o.x, by, 34f, Kit.fill); c.drawText(o.name, o.x - Kit.small.measureText(o.name) / 2, by + 64, Kit.small) }
                Icons.draw(c, o.icon, o.x, by, if (on) Kit.INK else Kit.TEXT, if (o.id == "Play") 1.1f else .95f)
            }
            if (chs && (if (ctlRow == 3) drawCast(c, by + 92, dt) else drawChapters(c, by + 92, dt))) busy = true
        }
        return busy
    }

    /** Phones and tablets: big Play/Pause in the middle, jump back and forward either side, and a close button top left. */
    private fun touchControls(c: Canvas) {
        val cy = 1080f - Kit.H / 2; val cx = Kit.W / 2; val top = 1080f - Kit.H
        val playing = player?.playWhenReady == true
        Kit.fill.color = 0x88000000.toInt(); c.drawCircle(cx, cy, 78f, Kit.fill)
        Icons.draw(c, if (playing) "Pause" else "Play", cx, cy, Kit.TEXT, 1.6f)
        CanvasScreen.hit(c, cx - 90, cy - 90, 180f, 180f, false) { toggle(); peek() }
        val secs = Opt.jump
        for (k in listOf(-1, 1)) {
            val x = cx + k * 230f
            Kit.fill.color = 0x88000000.toInt(); c.drawCircle(x, cy, 58f, Kit.fill)
            val t = (if (k < 0) "−" else "+") + secs
            c.drawText(t, x - Kit.btn.measureText(t) / 2, cy + 10, Kit.btn)
            CanvasScreen.hit(c, x - 70, cy - 70, 140f, 140f, false) { jump(k * secs * 1000L) }
        }
        // Close: back to the page you came from.
        val bx = Kit.M + 10; val byy = top + 80
        Kit.fill.color = 0x88000000.toInt(); c.drawCircle(bx, byy, 40f, Kit.fill)
        Kit.ring.color = Kit.TEXT; Kit.ring.strokeWidth = 5f
        c.drawLine(bx - 14, byy - 14, bx + 14, byy + 14, Kit.ring); c.drawLine(bx + 14, byy - 14, bx - 14, byy + 14, Kit.ring)
        Kit.ring.color = Kit.FOCUS
        CanvasScreen.hit(c, bx - 50, byy - 50, 100f, 100f, false) { if (act.top === this) act.pop() }
    }

    private class Q(val name: String, val res: String, val rate: Int)
    companion object {
        const val HOLD = 8000L
        const val CH_W = 256f; const val CH_H = 144f; const val CH_STEP = 280f
        const val CAST_D = 140f; const val CAST_STEP = 210f
        private var lookFor = ""; private var shape = 0; private var quality = 0
        private val SHAPES = listOf("Normal", "Fill the screen", "Stretch", "Zoom in a bit", "Zoom in more")
        private val QUALITY = listOf(Q("Original", "1920x1080", 20000), Q("1080p, 12 Mbps", "1920x1080", 12000), Q("1080p, 8 Mbps", "1920x1080", 8000), Q("720p, 4 Mbps", "1280x720", 4000), Q("480p, 2 Mbps", "720x480", 2000))
    }
}
