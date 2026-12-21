package io.github.valix.vybe

import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

class Stream {
    var id = ""; var type = 0; var codec = ""; var display = ""; var title = ""; var key = ""; var lang = ""
    var selected = false; var forced = false
    /** Video only: frames a second, e.g. 23.976 (0 if the server didn't say). */
    var frameRate = 0f
    /** Music: Plex's loudness analysis, dB to bring the track (or its album) to a common level; NaN when not analysed. */
    var gain = Float.NaN; var albumGain = Float.NaN
    /** 0-based position among embedded streams of the same type. */
    var ordinal = 0
    val external get() = key.isNotEmpty()
}

class Part { var size = 0L; var id = ""; var key = ""; var container = ""; var orientation = 0; val streams = ArrayList<Stream>() }

class Media {
    var resolution = ""; var videoCodec = ""; var audioCodec = ""; var channels = 0; var bitrate = 0; var container = ""
    /** Pictures (and photo-library videos): size, and the camera's details when the file has them. */
    var width = 0; var height = 0; var make = ""; var model = ""; var lens = ""; var aperture = ""; var exposure = ""; var iso = ""
    val parts = ArrayList<Part>()
}

class Marker { var type = ""; var start = 0L; var end = 0L; var final = false }
class Chapter { var start = 0L; var title = ""; var thumb = "" }
class Role { var id = ""; var name = ""; var role = ""; var thumb = ""; /** Plex's own id for the person, for their life story (Bio). */ var key = "" }

class Item {
    var id = ""; var key = ""; var type = ""; var title = ""; var summary = ""; var thumb = ""; var art = ""; var theme = ""
    var year = 0; var duration = 0L; var viewOffset = 0L; var viewCount = 0; var rating = 0f; var contentRating = ""; var userRating = 0f
    var leafCount = 0; var viewedLeafCount = 0; var childCount = 0; var index = -1; var parentIndex = -1
    var parentId = ""; var grandId = ""; var grandTitle = ""; var parentTitle = ""; var grandThumb = ""; var parentThumb = ""; var grandArt = ""
    var agent = ""; var hidden = 0; var size = 0; var aired = ""; var sectionId = ""; var subtype = ""
    /** Critic and audience scores with where they come from (Plex's ratingImage, e.g. imdb://image.rating). */
    /** The title as artwork (Plex clearLogo), when the server has one. */
    var logo = ""
    /** Plex's four page colours for this title (top-left, top-right, bottom-left, bottom-right), for the Classic tint. */
    var blur: IntArray? = null
    /** Every score the server has (Plex's Rating list): image like imdb://image.rating, value, critic or audience. */
    val ratings = ArrayList<Triple<String, Float, Boolean>>()
    var critic = 0f; var criticImg = ""; var audience = 0f; var audienceImg = ""; var addedAt = 0L
    /** Libraries: Plex's counter that moves only when something in the library changes. */
    var changed = 0L
    /** Actor pages: the year under every title, shows too. */
    var yearLine = false
    /** The artist on the track itself, when not the album's. */
    var by = ""
    var onDeck: Item? = null
    /** Shown under its own show's heading, so the show name is not repeated. */
    var inShow = false
    val media = ArrayList<Media>(); val markers = ArrayList<Marker>(); val chapters = ArrayList<Chapter>()
    val roles = ArrayList<Role>(); val genres = ArrayList<String>(); val directors = ArrayList<String>()

    val isEpisode get() = type == "episode"
    val isShow get() = type == "show"
    val isFolder get() = type == "photo" && key.endsWith("/children")
    val isPhoto get() = type == "photo" && !isFolder
    val isPhotoClip get() = type == "clip" && subtype == "photo"
    val isMusic get() = type == "artist" || type == "album" || type == "track" || type == "playlist" && subtype == "audio"
    val square get() = isMusic || type == "photo" || isPhotoClip || type == "person"
    val artist get() = by.ifEmpty { if (type == "album") parentTitle else grandTitle }
    private val partKey get() = media.firstOrNull()?.parts?.firstOrNull()?.key ?: ""
    /** Plex has lost many picture thumbnails, so say where else to look: the picture itself, or the first one in the folder. */
    private fun withSpare(p: String) = if (isPhoto) "$p\u0001$partKey" else if (isFolder) "$p\u0001#$id" else p
    /** Width over height as it is seen (turned the right way up), for laying pictures out in their own shape. */
    val aspect: Float get() {
        if (isFolder || type != "photo" && !isPhotoClip) return 1f
        val m = media.firstOrNull() ?: return 1.5f
        if (m.width <= 0 || m.height <= 0) return 1.5f
        val o = m.parts.firstOrNull()?.orientation ?: 0
        return if (o in 5..8) m.height.toFloat() / m.width else m.width.toFloat() / m.height
    }
    /** A small copy of the picture in its own shape, [h] high (very tall or wide ones are trimmed). */
    fun tileKey(h: Int): String {
        val p = withSpare(thumb.ifEmpty { if (isPhoto) "" else parentThumb })
        if (p.isEmpty() && !isPhoto) return ""
        return Img.key(p, (h * aspect.coerceIn(.5f, 2.6f)).toInt(), h)
    }
    /** The same picture, big, for zooming in. */
    val bigKey: String get() = if (isPhoto && partKey.isNotEmpty()) "2880|1620|~$partKey" else fullKey
    val fullKey: String by lazy(LazyThreadSafetyMode.NONE) { if (isPhoto && partKey.isNotEmpty()) "1920|1080|~$partKey" else if (thumb.isNotEmpty()) "1920|1080|~$thumb" else "" }
    val playable get() = type == "movie" || type == "episode" || type == "clip"
    val watched get() = if (square || type == "playlist" || type == "collection") false else if (isShow || type == "season") leafCount > 0 && viewedLeafCount >= leafCount else viewCount > 0 && viewOffset == 0L
    val unwatchedLeaves get() = if (isShow || type == "season") leafCount - viewedLeafCount else 0
    val progress get() = if (duration > 0 && viewOffset > 0) (viewOffset.toFloat() / duration).coerceIn(0f, 1f) else 0f

    // Picture keys and labels are worked out once, so drawing a frame allocates nothing.
    val posterKey: String by lazy(LazyThreadSafetyMode.NONE) {
        val p = when (type) { "episode" -> if (bySeason) parentThumb.ifEmpty { grandThumb.ifEmpty { thumb } } else grandThumb.ifEmpty { parentThumb.ifEmpty { thumb } }; else -> thumb }
        val k = withSpare(p.ifEmpty { parentThumb.ifEmpty { if (isMusic) grandThumb else "" } })
        if (k.isEmpty()) "" else Img.key(k, Kit.PW, if (square) Kit.PW else Kit.PH)
    }
    val wideKey: String by lazy(LazyThreadSafetyMode.NONE) {
        val p = if (type == "episode") thumb.ifEmpty { grandArt } else art.ifEmpty { thumb }
        if (p.isEmpty()) "" else Img.key(p, Kit.WW, Kit.WH)
    }
    val artKey: String by lazy(LazyThreadSafetyMode.NONE) {
        val p = art.ifEmpty { grandArt }
        val k = withSpare(p)
        if (k.isEmpty()) "" else Img.artKey(k)
    }
    val line1: String by lazy(LazyThreadSafetyMode.NONE) { if (inShow) title else if (isEpisode && grandTitle.isNotEmpty()) grandTitle else title }
    /** Unwatched episode added in the last week. */
    val isNew get() = isEpisode && viewCount == 0 && viewOffset == 0L && addedAt > 0 && System.currentTimeMillis() / 1000 - addedAt < 7 * 86400
    val line2: String by lazy(LazyThreadSafetyMode.NONE) {
        if (yearLine && year > 0) return@lazy "$year"
        when (type) {
            "episode" -> if (inShow) "Episode $index" + (if (duration > 0) " · " + Kit.dur(duration) else "") + (if (aired.length == 10) " · " + aired.substring(8) + "/" + aired.substring(5, 7) + "/" + aired.substring(2, 4) else "") else if (App.phone) "S$parentIndex · E$index" else "S$parentIndex · E$index  $title"
            "person" -> contentRating
            "album" -> if (inShow) (if (year > 0) "$year" else "") else parentTitle
            "track" -> artist
            "artist" -> ""
            "photo", "clip" -> if (aired.length >= 10 && square) aired.substring(8, 10) + "/" + aired.substring(5, 7) + "/" + aired.substring(0, 4) else if (year > 0 && !square) "$year" else ""
            "playlist" -> if (subtype == "audio") (if (leafCount == 1) "1 track" else String.format("%,d tracks", leafCount)) else if (leafCount == 1) "1 title" else if (leafCount > 0) "$leafCount titles" else ""
            "collection" -> if (childCount > 0) "$childCount titles" else ""
            "show" -> if (childCount > 0) "$childCount season" + (if (childCount == 1) "" else "s") else if (year > 0) "$year" else ""
            else -> if (year > 0) "$year" else ""
        }
    }
    var cut1: String? = null; var cut2: String? = null; var cutW = 0
    /** Continue watching can show the season poster instead of the show poster. */
    var bySeason = false
    /** Lines of text under the card: 2 title and details, 1 title only, 0 none. */
    var lines = 2
}

class Page(val items: List<Item>, val total: Int)
/** One of Plex's ready-made rows (Recently played, More by…, mixes). */
class Hub(val title: String, val type: String, val key: String, val items: List<Item>)
class Unauthorized : IOException("Sign-in needed")

object Plex {
    const val LITE = "excludeElements=Media,Image,Guid,Rating,Director,Writer,Role,Producer,Country,Genre,Collection,Field,Label"
    const val LITER = "$LITE&excludeFields=summary,tagline,file"
    /** For music and pictures: keeps the file details, drops the rest. */
    const val MEDIA = "excludeElements=Image,Guid,Rating,Genre,Field,Label,Mood,Style,Director,Writer,Role,Producer,Country,Collection&excludeFields=summary,tagline,file"
    /** The music library's number. */
    var music = ""
    const val PLAYLISTS = "/playlists?playlistType=video&sort=titleSort"
    var base = ""; var token = ""; lateinit var clientId: String
    private lateinit var dir: File

    fun init() {
        base = App.prefs.getString("base", "")!!
        token = App.prefs.getString("token", "")!!
        clientId = App.prefs.getString("cid", null) ?: UUID.randomUUID().toString().also { P.edit().putString("cid", it).apply() }
        dir = File(App.ctx.filesDir, "api").apply { mkdirs() }
    }

    fun saveServer(b: String) { base = b.trim().trimEnd('/'); P.edit().putString("base", base).apply(); clearCache() }
    fun saveToken(t: String) { token = t; P.edit().putString("token", t).apply() }
    fun clearCache() { dir.listFiles()?.forEach { it.delete() } }

    val headers: Map<String, String> get() = HashMap<String, String>().apply {
        put("Accept", "application/json")
        put("X-Plex-Client-Identifier", clientId)
        put("X-Plex-Product", "Vybe")
        put("X-Plex-Version", BuildConfig.VERSION_NAME)
        put("X-Plex-Platform", "Android")
        put("X-Plex-Device", device)
        put("X-Plex-Device-Name", device)
        if (token.isNotEmpty()) put("X-Plex-Token", token)
    }

    /** What Plex (and Tautulli) call this device: "Fire TV" on a TV, the phone's own name (e.g. "POCO F6") on a phone or tablet. */
    val device: String by lazy {
        if (!App.touch) "Fire TV"
        else (try { android.provider.Settings.Global.getString(App.ctx.contentResolver, "device_name") } catch (_: Exception) { null })
            ?.takeIf { it.isNotBlank() } ?: (android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + android.os.Build.MODEL)
    }
    fun enc(s: String): String = Uri.encode(s)
    /** An actor's titles: newest first, by release date, then year. */
    fun newestFirst(l: List<Item>) = l.sortedByDescending { it.aired.ifEmpty { if (it.year > 0) "${it.year}" else "" } }

    private fun open(path: String, method: String): HttpURLConnection {
        val c = URL(if (path.startsWith("http")) path else base + path).openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 20000; c.requestMethod = method
        // The token only ever goes to the user's own server.
        for ((k, v) in headers) if (k != "X-Plex-Token" || !path.startsWith("http")) c.setRequestProperty(k, v)
        return c
    }

    fun bytes(path: String, method: String = "GET", extra: Map<String, String>? = null): ByteArray {
        val was = base
        return try { bytesOnce(path, method, extra) } catch (e: IOException) {
            if (path.startsWith("http") || was.isEmpty()) throw e
            Conn.recover(was, e) ?: throw e
            bytesOnce(path, method, extra)
        }
    }
    /** Switch to another of the server's addresses, keeping the saved pages and pictures. */
    fun useBase(b: String) { base = b.trim().trimEnd('/'); App.prefs.edit().putString("base", base).apply() }

    private fun bytesOnce(path: String, method: String, extra: Map<String, String>?): ByteArray {
        val c = open(path, method)
        extra?.forEach { (k, v) -> c.setRequestProperty(k, v) }
        val t0 = android.os.SystemClock.uptimeMillis()
        val code = c.responseCode
        if (Opt.debugLog) Logs.note("$method ${path.substringBefore('?').take(80)} → $code in ${android.os.SystemClock.uptimeMillis() - t0} ms")
        if (code >= 400) {
            c.errorStream?.use { it.readBytes() }
            if (code == 401) throw Unauthorized()
            throw IOException("HTTP $code")
        }
        return c.inputStream.use { it.readBytes() }
    }

    /** Where a trailer really lives. */
    fun redirect(path: String): String {
        val c = open(path, "GET"); c.instanceFollowRedirects = false
        return try { if (c.responseCode in 300..399) c.getHeaderField("Location") ?: "" else "" } finally { c.disconnect() }
    }

    fun page(path: String): Page = parse(bytes(path))
    fun fire(path: String, method: String = "GET") { App.report.execute { try { bytes(path, method) } catch (_: Exception) {} } }

    /** Loads off-thread; result arrives on the UI thread. */
    fun load(path: String, fail: ((Exception) -> Unit)? = null, ok: (Page) -> Unit) {
        App.io.execute {
            try { val p = page(path); App.ui.post { ok(p) } } catch (e: Exception) { App.ui.post { fail?.invoke(e) } }
        }
    }

    /** Last saved answer first (instant), then the live one if it differs. */
    fun cached(path: String, fail: ((Exception) -> Unit)? = null, ok: (Page) -> Unit) {
        App.io.execute {
            val f = File(dir, Img.hash(path))
            var old: ByteArray? = null
            try { if (f.exists()) { old = f.readBytes(); val p = parse(old); App.ui.post { ok(p) } } } catch (_: Exception) { old = null }
            try {
                val b = bytes(path)
                if (old == null || !b.contentEquals(old)) {
                    val p = parse(b)
                    val t = File(dir, f.name + "." + Thread.currentThread().id); t.writeBytes(b); t.renameTo(f)
                    App.ui.post { ok(p) }
                }
            } catch (e: Exception) { App.ui.post { fail?.invoke(e) } }
        }
    }

    fun full(id: String) = "/library/metadata/$id?includeMarkers=1&includeChapters=1&includeOnDeck=1"
    fun setWatched(id: String, w: Boolean) =
        fire("/:/${if (w) "scrobble" else "unscrobble"}?key=$id&identifier=com.plexapp.plugins.library")

    /** Your own rating, 0-5 stars (Plex keeps 0-10). 0 clears it. */
    fun rate(id: String, stars: Int) = fire("/:/rate?key=$id&identifier=com.plexapp.plugins.library&rating=${if (stars <= 0) -1 else stars * 2}", "PUT")
    fun dropContinue(id: String) = fire("/actions/removeFromContinueWatching?ratingKey=$id", "PUT")
    /** Something not seen yet, at random. */
    fun random(x: Item) = "/library/sections/${x.key}/all?type=${if (x.type == "show") "2&unwatchedLeaves=1" else "1&unwatched=1"}&sort=random&$LITE"

    /** Blocking. */
    fun streams(path: String): List<Stream> {
        val r = JsonReader(InputStreamReader(ByteArrayInputStream(bytes(path)), Charsets.UTF_8)); val out = ArrayList<Stream>()
        r.obj { n -> if (n == "MediaContainer") r.obj { m -> if (m == "Stream") r.arr { out.add(stream(r)) } else r.skipValue() } else r.skipValue() }
        return out
    }

    private val woken = HashMap<String, Long>()
    /** Reads a few bytes of the file so a sleeping server disk is already spinning when Play is pressed. */
    fun wake(i: Item) {
        val p = i.media.firstOrNull()?.parts?.firstOrNull() ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - (woken[p.id] ?: -600000L) < 600000) return
        woken[p.id] = now
        // Somewhere random, as the start of the file may be in the server's memory and not touch the disk.
        val at = if (p.size > 1000000) (p.size * (0.2 + Math.random() * 0.6)).toLong() else 0L
        App.io.execute { try { bytes(p.key, "GET", mapOf("Range" to "bytes=$at-${at + 65535}", "Accept" to "*/*")) } catch (_: Exception) {} }
    }
    fun wakeId(id: String) { load(full(id)) { it.items.firstOrNull()?.let { i -> wake(i) } } }

    /** The episode after [it], crossing into the next season. Blocking. */
    fun next(it: Item): Item? {
        if (!it.isEpisode) return null
        val eps = page("/library/metadata/${it.parentId}/children?$LITE").items
        eps.filter { e -> e.index > it.index }.minByOrNull { e -> e.index }?.let { e -> return e }
        val s = page("/library/metadata/${it.grandId}/children?excludeAllLeaves=1").items
            .filter { x -> x.type == "season" && x.index > it.parentIndex && it.parentIndex > 0 }.minByOrNull { x -> x.index } ?: return null
        return page("/library/metadata/${s.id}/children?$LITE").items.minByOrNull { e -> e.index }
    }

    /** The episode before [it], crossing into the season before. Blocking. */
    fun prev(it: Item): Item? {
        if (!it.isEpisode) return null
        page("/library/metadata/${it.parentId}/children?$LITE").items.filter { e -> e.index < it.index }.maxByOrNull { e -> e.index }?.let { e -> return e }
        val s = page("/library/metadata/${it.grandId}/children?excludeAllLeaves=1").items
            .filter { x -> x.type == "season" && x.index in 1 until it.parentIndex }.maxByOrNull { x -> x.index } ?: return null
        return page("/library/metadata/${s.id}/children?$LITE").items.maxByOrNull { e -> e.index }
    }

    // ---- streaming JSON: reads only what is used, skips the rest ----

    fun parse(b: ByteArray): Page {
        val r = JsonReader(InputStreamReader(ByteArrayInputStream(b), Charsets.UTF_8)); r.isLenient = true
        val out = ArrayList<Item>(); var total = -1
        r.obj { n ->
            if (n == "MediaContainer") r.obj { m ->
                when (m) {
                    "totalSize" -> total = r.int()
                    "Metadata", "Directory" -> r.arr { out.add(item(r)) }
                    "SearchResult" -> r.arr { r.obj { s -> if (s == "Metadata") out.add(item(r)) else r.skipValue() } }
                    else -> r.skipValue()
                }
            } else r.skipValue()
        }
        return Page(out, if (total < 0) out.size else total)
    }

    /** Plex's rows for a library page (/hubs/sections/N). Blocking. */
    fun hubs(path: String): List<Hub> {
        val r = JsonReader(InputStreamReader(ByteArrayInputStream(bytes(path)), Charsets.UTF_8)); r.isLenient = true
        val out = ArrayList<Hub>()
        r.obj { n ->
            if (n == "MediaContainer") r.obj { m ->
                if (m == "Hub") r.arr {
                    var t = ""; var ty = ""; var k = ""; val l = ArrayList<Item>()
                    r.obj { h -> when (h) { "title" -> t = r.str(); "type" -> ty = r.str(); "key" -> k = r.str(); "Metadata", "Directory" -> r.arr { l.add(item(r)) }; else -> r.skipValue() } }
                    out.add(Hub(t, ty, k, l))
                } else r.skipValue()
            } else r.skipValue()
        }
        return out
    }

    private fun item(r: JsonReader): Item {
        val i = Item()
        r.obj { n ->
            when (n) {
                "ratingKey" -> i.id = r.str(); "key" -> i.key = r.str(); "type" -> i.type = r.str(); "title" -> i.title = r.str()
                "summary" -> i.summary = r.str(); "theme" -> i.theme = r.str(); "thumb" -> i.thumb = r.str(); "art" -> i.art = r.str(); "year" -> i.year = r.int()
                "duration" -> i.duration = r.long(); "viewOffset" -> i.viewOffset = r.long(); "viewCount" -> i.viewCount = r.int()
                "audienceRating" -> { i.audience = r.str().toFloatOrNull() ?: 0f; i.rating = i.audience }
                "rating" -> { val v = r.str().toFloatOrNull() ?: 0f; i.critic = v; if (i.rating == 0f) i.rating = v }
                "userRating" -> i.userRating = r.str().toFloatOrNull() ?: 0f
                "ratingImage" -> i.criticImg = r.str(); "audienceRatingImage" -> i.audienceImg = r.str(); "addedAt" -> i.addedAt = r.long(); "contentChangedAt" -> i.changed = r.long()
                "contentRating" -> i.contentRating = r.str(); "leafCount" -> i.leafCount = r.int(); "viewedLeafCount" -> i.viewedLeafCount = r.int()
                "childCount" -> i.childCount = r.int(); "index" -> i.index = r.int(); "parentIndex" -> i.parentIndex = r.int()
                "parentRatingKey" -> i.parentId = r.str(); "grandparentRatingKey" -> i.grandId = r.str()
                "grandparentTitle" -> i.grandTitle = r.str(); "parentTitle" -> i.parentTitle = r.str()
                "grandparentThumb" -> i.grandThumb = r.str(); "parentThumb" -> i.parentThumb = r.str(); "grandparentArt" -> i.grandArt = r.str()
                "composite" -> { val v = r.str(); if (i.thumb.isEmpty()) i.thumb = v }
                "subtype" -> i.subtype = r.str(); "playlistType" -> i.subtype = r.str(); "originalTitle" -> i.by = r.str()
                "agent" -> i.agent = r.str(); "hidden" -> i.hidden = r.int(); "size" -> i.size = r.int()
                "originallyAvailableAt" -> i.aired = r.str(); "librarySectionID" -> i.sectionId = r.str()
                "OnDeck" -> r.obj { o ->
                    if (o == "Metadata") { if (r.peek() == JsonToken.BEGIN_ARRAY) r.arr { i.onDeck = item(r) } else i.onDeck = item(r) } else r.skipValue()
                }
                "Media" -> r.arr { i.media.add(media(r)) }
                "Marker" -> r.arr {
                    val m = Marker()
                    r.obj { k -> when (k) { "type" -> m.type = r.str(); "startTimeOffset" -> m.start = r.long(); "endTimeOffset" -> m.end = r.long(); "final" -> m.final = r.bool(); else -> r.skipValue() } }
                    i.markers.add(m)
                }
                "Chapter" -> r.arr { val c = Chapter(); r.obj { k -> when (k) { "startTimeOffset" -> c.start = r.long(); "tag" -> c.title = r.str(); "thumb" -> c.thumb = r.str(); else -> r.skipValue() } }; i.chapters.add(c) }
                "Role" -> r.arr {
                    val p = Role()
                    r.obj { k -> when (k) { "id" -> p.id = r.str(); "tag" -> p.name = r.str(); "role" -> p.role = r.str(); "thumb" -> p.thumb = r.str(); "tagKey" -> p.key = r.str(); else -> r.skipValue() } }
                    i.roles.add(p)
                }
                "Genre" -> r.arr { r.obj { k -> if (k == "tag") i.genres.add(r.str()) else r.skipValue() } }
                "UltraBlurColors" -> { val b = IntArray(4); var n = 0
                    r.obj { k -> val v = (r.str().toLongOrNull(16) ?: -1L); val at = when (k) { "topLeft" -> 0; "topRight" -> 1; "bottomLeft" -> 2; "bottomRight" -> 3; else -> -1 }
                        if (at >= 0 && v >= 0) { b[at] = (0xFF000000 or v).toInt(); n++ } }
                    if (n == 4) i.blur = b }
                "Rating" -> r.arr { var im = ""; var v = 0f; var au = true; r.obj { k -> when (k) { "image" -> im = r.str(); "value" -> v = r.str().toFloatOrNull() ?: 0f; "type" -> au = r.str() != "critic"; else -> r.skipValue() } }; if (v > 0f && im.contains("://")) i.ratings.add(Triple(im, v, au)) }
                "Image" -> r.arr { var t = ""; var u = ""; r.obj { k -> when (k) { "type" -> t = r.str(); "url" -> u = r.str(); else -> r.skipValue() } }; if (t == "clearLogo") i.logo = u }
                "Director" -> r.arr { r.obj { k -> if (k == "tag") i.directors.add(r.str()) else r.skipValue() } }
                else -> r.skipValue()
            }
        }
        // Plex names some shows "Acapulco (2021)"; the year is shown beside the title anyway, so drop it from the name.
        if (i.year > 0 && (i.type == "show" || i.type == "movie")) YEAR_TAIL.find(i.title)?.let { i.title = i.title.substring(0, it.range.first) }
        // ...and the same show's name on its episodes and seasons, so Home doesn't say "Dark Matter (2024)".
        if (i.type == "episode") YEAR_TAIL.find(i.grandTitle)?.let { i.grandTitle = i.grandTitle.substring(0, it.range.first) }
        if (i.type == "season") YEAR_TAIL.find(i.parentTitle)?.let { i.parentTitle = i.parentTitle.substring(0, it.range.first) }
        return i
    }
    private val YEAR_TAIL = Regex("""\s+\((19|20)\d\d\)$""")

    private fun media(r: JsonReader): Media {
        val m = Media()
        r.obj { n ->
            when (n) {
                "videoResolution" -> m.resolution = r.str(); "videoCodec" -> m.videoCodec = r.str(); "audioCodec" -> m.audioCodec = r.str()
                "audioChannels" -> m.channels = r.int(); "bitrate" -> m.bitrate = r.int(); "container" -> m.container = r.str()
                "width" -> m.width = r.int(); "height" -> m.height = r.int(); "make" -> m.make = r.str(); "model" -> m.model = r.str()
                "lens" -> m.lens = r.str(); "aperture" -> m.aperture = r.str(); "exposure" -> m.exposure = r.str(); "iso" -> m.iso = r.str()
                "Part" -> r.arr {
                    val p = Part()
                    r.obj { k ->
                        when (k) {
                            "id" -> p.id = r.str(); "key" -> p.key = r.str(); "container" -> p.container = r.str(); "size" -> p.size = r.long(); "orientation" -> p.orientation = r.int()
                            "Stream" -> r.arr { p.streams.add(stream(r)) }
                            else -> r.skipValue()
                        }
                    }
                    for (t in 1..3) p.streams.filter { it.type == t && !it.external }.forEachIndexed { x, s -> s.ordinal = x }
                    m.parts.add(p)
                }
                else -> r.skipValue()
            }
        }
        return m
    }

    private fun stream(r: JsonReader): Stream {
        val s = Stream()
        r.obj { k ->
            when (k) {
                "id" -> s.id = r.str(); "streamType" -> s.type = r.int(); "codec" -> s.codec = r.str(); "key" -> s.key = r.str()
                "extendedDisplayTitle" -> s.display = r.str(); "displayTitle" -> { val d = r.str(); if (s.display.isEmpty()) s.display = d }
                "title" -> s.title = r.str(); "languageTag" -> s.lang = r.str()
                "selected" -> s.selected = r.bool(); "forced" -> s.forced = r.bool(); "frameRate" -> s.frameRate = r.str().toFloatOrNull() ?: 0f
                "gain" -> s.gain = r.str().toFloatOrNull() ?: Float.NaN; "albumGain" -> s.albumGain = r.str().toFloatOrNull() ?: Float.NaN
                else -> r.skipValue()
            }
        }
        return s
    }

    private inline fun JsonReader.obj(f: (String) -> Unit) { if (peek() != JsonToken.BEGIN_OBJECT) { skipValue(); return }; beginObject(); while (hasNext()) f(nextName()); endObject() }
    private inline fun JsonReader.arr(f: () -> Unit) { if (peek() != JsonToken.BEGIN_ARRAY) { skipValue(); return }; beginArray(); while (hasNext()) f(); endArray() }
    private fun JsonReader.str(): String = when (peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> nextString()
        JsonToken.BOOLEAN -> nextBoolean().toString()
        else -> { skipValue(); "" }
    }
    private fun JsonReader.long(): Long { val s = str(); return s.toLongOrNull() ?: s.toDoubleOrNull()?.toLong() ?: 0L }
    private fun JsonReader.int() = long().toInt()
    private fun JsonReader.bool(): Boolean { val s = str(); return s == "true" || s == "1" }
}
