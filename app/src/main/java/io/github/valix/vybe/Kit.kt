package io.github.valix.vybe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.abs
import kotlin.math.exp

/** Colours, sizes and drawing helpers. Sizes are on a canvas 1080 high (1080 wide when upright): Kit.W x Kit.H. */
object Kit {
    /** Style (Settings → Look): 0 Vybe (blue-black), 1 Classic (neutral charcoal greys). Needs a restart to change. */
    val STYLE = App.prefs.getInt("style", 0).coerceIn(0, 1)
    private fun tone(vybe: String, classic: String) = Color.parseColor(if (STYLE == 1) classic else vybe)
    val BG = tone("#0B1113", "#1F1F1F"); val SURF = tone("#182226", "#303030"); val SURF2 = tone("#243237", "#414141")
    val TEXT = tone("#F1F5F3", "#EEEEEE"); val DIM = tone("#93A3A5", "#A6A6A6"); var LIME = Color.parseColor("#B8F04A"); private set; val INK = Color.parseColor("#10180A")
    /** Poster size (Settings → Customise): small fits 8 across, normal 7, large 6. Needs a restart to change. */
    private val PS = App.prefs.getInt("posterSize", 1).coerceIn(0, 2)
    val PW = intArrayOf(196, 230, 270)[PS]; val PH = intArrayOf(294, 345, 405)[PS]; val WW = intArrayOf(354, 416, 488)[PS]; val WH = intArrayOf(199, 234, 275)[PS]
    /** Posters across a library page. */
    val COLS get() = ((W - 2 * M + 24) / (PW + 24)).toInt().coerceIn(2, intArrayOf(8, 7, 6)[PS] + 3)
    /** The drawing area: 1920x1080 on a TV; on phones and tablets it follows the screen's shape (880 wide when upright on a phone, 1080 on a tablet). */
    var W = 1920f; var H = 1080f
    val portrait get() = H > W
    /** Width for a paragraph of writing. */
    val TW get() = minOf(1080f, W - 2 * M)
    /** Side margin: narrower on an upright phone. */
    val M get() = if (App.phone && H > W) 44f else 72f

    private val med = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    /** Text size (Settings → Customise): smaller, normal or larger. Needs a restart to change. */
    private val TS = floatArrayOf(0.9f, 1f, 1.12f)[App.prefs.getInt("textSize", 1).coerceIn(0, 2)] * (if (App.phone) 1.18f else 1f)
    private fun tp(size: Float, color: Int, face: Typeface = Typeface.DEFAULT) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size * TS; this.color = color; typeface = face }
    // Sized for reading from the sofa on a 1080p/4K TV.
    val title = tp(54f, TEXT, med); val titleDim = tp(54f, DIM, med); val head = tp(31f, TEXT, med); val headOn = tp(31f, INK, med); val body = tp(24f, TEXT); val bodyDim = tp(24f, DIM)
    /** Row headings on touch screens: bold, a little bigger. */
    val headBold = tp(33f, TEXT, Typeface.DEFAULT_BOLD)
    val label = tp(23f, TEXT); val small = tp(20f, DIM); val tab = tp(26f, DIM, med); val tabOn = tp(26f, TEXT, med); val btn = tp(25f, TEXT, med); val btnOn = tp(25f, INK, med)
    val badge = tp(20f, INK, med); val big = tp(110f, LIME, med); val meta = tp(24f, LIME, med)

    val fill = Paint(Paint.ANTI_ALIAS_FLAG); val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; color = LIME }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = INK; strokeCap = Paint.Cap.ROUND }
    val rf = RectF()

    /** The highlight colour, chosen in Settings. All of them are light, so dark text stays readable on them. */
    val ACCENTS = listOf("Lime" to "#B8F04A", "Sky blue" to "#7CCBFF", "Orange" to "#FFB65C", "Pink" to "#FF9CCB", "Lilac" to "#C9B2FF", "Mint" to "#6FE3C1", "Yellow" to "#FFE066", "White" to "#E9EEF0", "Gold" to "#E5A00D")
    /** The focus outline: the highlight colour, or white in the Classic style. */
    val FOCUS get() = if (STYLE == 1) Color.WHITE else LIME
    fun accent(i: Int) {
        LIME = Color.parseColor(ACCENTS[i.coerceIn(0, ACCENTS.size - 1)].second)
        // Classic outlines the focused card in white, as most TV apps do; the colour stays on buttons and bars.
        ring.color = FOCUS; meta.color = if (STYLE == 1) TEXT else LIME; big.color = LIME
    }

    fun round(c: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, color: Int) { fill.color = color; c.drawRoundRect(x, y, x + w, y + h, r, r, fill) }

    fun cut(s: String, p: TextPaint, w: Float): String = if (p.measureText(s) <= w) s else TextUtils.ellipsize(s, p, w, TextUtils.TruncateAt.END).toString()

    fun para(s: String, p: TextPaint, w: Int, lines: Int): StaticLayout =
        StaticLayout.Builder.obtain(s, 0, s.length, p, w).setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(6f, 1f).setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()

    /** One poster/still card. [f] is how focused it is, 0..1. Returns true if it still needs redrawing (fade-in). */
    fun card(c: Canvas, i: Item, x: Float, y: Float, wide: Boolean, f: Float, load: Boolean, now: Long): Boolean {
        val w = if (wide) WW else PW; val h = if (wide) WH else if (i.square) PW else PH
        var busy = false
        c.save()
        c.translate(x, y)
        if (f > 0f) { val s = 1f + .07f * f; c.scale(s, s, w / 2f, h / 2f) }
        val key = if (wide) i.wideKey else i.posterKey
        val p = if (load) Img.get(key) else Img.peek(key)
        val fw = w.toFloat(); val fh = h.toFloat()
        // People are round, as in the cast row while playing.
        val r = if (i.type == "person") fw / 2 else 10f
        if (p == null || now - p.at < 140) { fill.color = SURF; c.drawRoundRect(0f, 0f, fw, fh, r, r, fill) }
        if (p != null) {
            val a = ((now - p.at) * 255 / 140).coerceIn(0, 255).toInt()
            if (a < 255) busy = true
            pic.alpha = a; pic.shader = p.shader
            c.drawRoundRect(0f, 0f, fw, fh, r, r, pic)
        } else if (i.type == "person" && i.title.isNotEmpty()) { val n = i.title.take(1); c.drawText(n, fw / 2 - head.measureText(n) / 2, fh / 2 + 12, head) }
        else if (i.title.isNotEmpty()) c.drawText(cut(i.title, small, fw - 24), 12f, fh / 2, small)
        if (i.isFolder) {
            round(c, 10f, fh - 46, 46f, 36f, 8f, 0xC0000000.toInt())
            fill.color = LIME; c.drawRoundRect(19f, fh - 38, 33f, fh - 28, 3f, 3f, fill); c.drawRoundRect(19f, fh - 34, 47f, fh - 17, 3f, 3f, fill)
        } else if (i.isPhotoClip) { round(c, 10f, fh - 46, 46f, 36f, 8f, 0xC0000000.toInt()); c.drawText("▶", 22f, fh - 20, meta) }
        if (i.progress > 0f && Opt.bProgress) {
            fill.color = 0xB0000000.toInt(); c.drawRoundRect(10f, fh - 18, fw - 10, fh - 10, 4f, 4f, fill)
            fill.color = LIME; c.drawRoundRect(10f, fh - 18, 10 + (fw - 20) * i.progress, fh - 10, 4f, 4f, fill)
        }
        if (i.watched && Opt.bWatched) {
            fill.color = LIME; c.drawCircle(fw - 24, 24f, 15f, fill)
            c.drawLine(fw - 31, 24f, fw - 26, 30f, tick); c.drawLine(fw - 26, 30f, fw - 17, 18f, tick)
        } else if (i.unwatchedLeaves > 0 && Opt.bCount) {
            val t = i.unwatchedLeaves.toString(); val tw = badge.measureText(t)
            fill.color = LIME; c.drawRoundRect(fw - tw - 28, 8f, fw - 8, 40f, 8f, 8f, fill); c.drawText(t, fw - tw - 18, 32f, badge)
        }
        if (i.isNew && Opt.bNew) { val t = "NEW"; val tw = badge.measureText(t); fill.color = LIME; c.drawRoundRect(8f, 8f, tw + 28, 40f, 8f, 8f, fill); c.drawText(t, 18f, 32f, badge) }
        if (f > 0f) { ring.alpha = (f * 255).toInt(); c.drawRoundRect(-5f, -5f, fw + 5, fh + 5, r + 4, r + 4, ring) }
        c.restore()
        // labels
        if (i.cutW != w) { i.cut1 = cut(i.line1, label, fw); i.cut2 = cut(i.line2, small, fw); i.cutW = w }
        val ly = y + h + 38 + 10 * f
        label.alpha = (190 + 65 * f).toInt()
        if (i.lines >= 1) c.drawText(i.cut1!!, x, ly, label)
        if (i.lines >= 2 && i.cut2!!.isNotEmpty()) c.drawText(i.cut2!!, x, ly + 30, small)
        return busy
    }

    fun pill(c: Canvas, s: String, x: Float, y: Float, focused: Boolean, on: Boolean = false, h: Float = 64f): Float {
        val w = btn.measureText(s) + 56
        round(c, x, y, w, h, h / 2, if (focused) LIME else if (on) SURF2 else SURF)
        c.drawText(s, x + 28, y + h / 2 + 10, if (focused) btnOn else btn)
        return w
    }

    /** Time of day, 24-hour or 12-hour as set. */
    fun hm(cal: java.util.Calendar): String {
        val h = cal.get(java.util.Calendar.HOUR_OF_DAY); val m = cal.get(java.util.Calendar.MINUTE)
        return if (Opt.clock12) String.format("%d:%02d%s", if (h % 12 == 0) 12 else h % 12, m, if (h < 12) "am" else "pm") else String.format("%02d:%02d", h, m)
    }
    fun hmIn(ms: Long): String { val c = java.util.Calendar.getInstance(); c.timeInMillis += ms; return hm(c) }
    fun hasScores(i: Item) = Opt.scores && (i.ratings.isNotEmpty() || i.critic > 0f && i.criticImg.contains("://") || i.audience > 0f && i.audienceImg.contains("://"))
    private val badgeTxt = tp(21f, INK, Typeface.create("sans-serif-black", Typeface.BOLD))
    private val scoreTxt = tp(24f, TEXT, med)
    /** IMDb, Rotten Tomatoes (critics and audience) and TMDB as small badges with their scores, left to right from x. Returns the width used. */
    fun scoreRow(c: Canvas, i: Item, x0: Float, top: Float): Float {
        var x = x0; val h = 34f; val cy = top + h / 2
        fun value(t: String) { c.drawText(t, x, top + 26, scoreTxt); x += scoreTxt.measureText(t) + 30 }
        fun one(v: Float, img: String, audience: Boolean) {
            if (v <= 0f || !img.contains("://")) return
            when {
                img.startsWith("imdb") -> {
                    val w = badgeTxt.measureText("IMDb") + 16
                    fill.color = Color.parseColor("#F5C518"); c.drawRoundRect(x, top + 2, x + w, top + h - 2, 6f, 6f, fill)
                    badgeTxt.color = Color.BLACK; c.drawText("IMDb", x + 8, top + 25, badgeTxt); x += w + 10
                    value(String.format("%.1f", v))
                }
                img.startsWith("rottentomatoes") -> {
                    val good = img.endsWith("ripe") || img.endsWith("upright")
                    if (!audience) {
                        // a tomato, or a green splat when rotten
                        fill.color = if (good) Color.parseColor("#FA320A") else Color.parseColor("#0AC855")
                        if (good) { c.drawCircle(x + 16, cy + 2, 15f, fill); fill.color = Color.parseColor("#00912D"); c.drawOval(x + 9, cy - 16, x + 23, cy - 8, fill) }
                        else { c.drawCircle(x + 16, cy, 12f, fill); c.drawCircle(x + 5, cy - 9, 5f, fill); c.drawCircle(x + 28, cy + 8, 5f, fill); c.drawCircle(x + 27, cy - 10, 4f, fill) }
                    } else {
                        // a popcorn bucket, tipped over when most didn't like it
                        c.save(); if (!good) c.rotate(-35f, x + 16, cy)
                        fill.color = Color.parseColor(if (good) "#FFE07A" else "#C9D86A"); c.drawCircle(x + 9, cy - 8, 6f, fill); c.drawCircle(x + 16, cy - 11, 6f, fill); c.drawCircle(x + 23, cy - 8, 6f, fill)
                        val bucket = android.graphics.Path().apply { moveTo(x + 3, cy - 6); lineTo(x + 29, cy - 6); lineTo(x + 25, cy + 16); lineTo(x + 7, cy + 16); close() }
                        fill.color = if (good) Color.parseColor("#FA320A") else Color.parseColor("#0AC855"); c.drawPath(bucket, fill)
                        fill.color = Color.WHITE; c.drawRect(x + 12, cy - 6, x + 15, cy + 16, fill); c.drawRect(x + 18, cy - 6, x + 21, cy + 16, fill)
                        c.restore()
                    }
                    x += 42; value("${(v * 10).toInt()}%")
                }
                img.startsWith("themoviedb") -> {
                    val w = badgeTxt.measureText("TMDB") + 16
                    fill.shader = android.graphics.LinearGradient(x, 0f, x + w, 0f, Color.parseColor("#90CEA1"), Color.parseColor("#01B4E4"), android.graphics.Shader.TileMode.CLAMP)
                    c.drawRoundRect(x, top + 2, x + w, top + h - 2, 6f, 6f, fill); fill.shader = null
                    badgeTxt.color = Color.parseColor("#0D253F"); c.drawText("TMDB", x + 8, top + 25, badgeTxt); x += w + 10
                    value("${(v * 10).toInt()}%")
                }
            }
        }
        if (i.ratings.isNotEmpty()) {
            // All the scores the server has, in a fixed order: IMDb, Rotten Tomatoes critics then audience, TMDB.
            fun rank(t: Triple<String, Float, Boolean>) = when { t.first.startsWith("imdb") -> 0; t.first.startsWith("rotten") -> if (t.third) 2 else 1; t.first.startsWith("themoviedb") -> 3; else -> 4 }
            for (t in i.ratings.sortedBy { rank(it) }) one(t.second, t.first, t.third)
        } else {
            one(i.critic, i.criticImg, false)
            if (i.audienceImg != i.criticImg || i.audience != i.critic) one(i.audience, i.audienceImg, true)
        }
        return x - x0
    }
    /** Upright: darkens a full-width picture behind text (0..[h]) and fades its foot into the page, so the words stay readable. */
    private val scrimPaint = Paint()
    private var scrimH = -1f
    fun scrim(c: Canvas, h: Float) {
        if (scrimH != h) {
            scrimH = h
            val b = BG and 0xFFFFFF
            scrimPaint.shader = android.graphics.LinearGradient(0f, 0f, 0f, h, intArrayOf(0x66000000 or b, 0x99000000.toInt() or b, BG),
                floatArrayOf(0f, .55f, 1f), android.graphics.Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, W, h, scrimPaint)
        fill.color = BG; c.drawRect(0f, h, W, h + 4000f, fill)
    }
    fun dur(ms: Long): String { val m = (ms / 60000).toInt(); return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min" }
    fun clock(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); val h = s / 3600; return if (h > 0) String.format("%d:%02d:%02d", h, s / 60 % 60, s % 60) else String.format("%d:%02d", s / 60, s % 60) }

    fun meta(i: Item): String {
        val p = ArrayList<String>()
        if (i.type == "album") p.add(i.parentTitle)
        if (i.isEpisode) p.add("S${i.parentIndex} · E${i.index}  ${i.title}")
        else if (i.year > 0) p.add("${i.year}")
        if (i.isShow && i.childCount > 0) p.add(if (i.childCount == 1) "1 season" else "${i.childCount} seasons")
        if (i.duration > 0 && !i.isShow) p.add(if (i.viewOffset > 0) "${dur(i.duration - i.viewOffset)} left" else dur(i.duration))
        if (i.contentRating.isNotEmpty()) p.add(i.contentRating.removePrefix("gb/"))
        // Scores from a known source get their own row of badges under this line (scoreRow).
        if (!hasScores(i) && i.rating > 0f) p.add("★ " + String.format("%.1f", i.rating))
        return p.joinToString("   ")
    }
}

/** A value that glides to its target at the same speed whatever the frame rate. */
class Glide(var v: Float = 0f) {
    var to = v
    fun jump(x: Float) { v = x; to = x }
    fun step(dt: Float, speed: Float = 16f): Boolean {
        if (v == to) return false
        v += (to - v) * (1f - exp(-dt * speed))
        if (abs(to - v) < .4f) v = to
        return v != to
    }
}

/** Touch: keeps a scroll moving after the finger lets go, slowing down like a phone list. */
class Coast {
    var v = 0f
    /** Moves [g] on by this frame's share and slows; false once stopped or at an end. */
    fun step(g: Glide, dt: Float, max: Float): Boolean {
        if (v == 0f) return false
        val n = (g.v + v * dt).coerceIn(0f, max.coerceAtLeast(0f))
        if (n == g.v) { v = 0f; return false }
        g.jump(n); v *= exp(-dt * 3.2f)
        if (abs(v) < 40f) v = 0f
        return true
    }
}

/** A row of cards with its own scroll and focus animation. */
class Strip(val title: String, var wide: Boolean, private val x0Fixed: Float? = null) {
    private val x0 get() = x0Fixed ?: Kit.M
    var items: List<Item> = emptyList()
    var sel = 0; private var prev = -1; private var f = 1f
    private val sx = Glide(); private val coast = Coast()
    /** Scrolled by a finger: the row stays where it was left instead of following the highlight. */
    private var free = false
    private val maxX get() = (items.size * step - 24 - (Kit.W - x0 - Kit.M)).coerceAtLeast(0f)
    fun drag(dx: Float): Boolean { if (items.isEmpty()) return false; free = true; coast.v = 0f; sx.jump((sx.v - dx).coerceIn(0f, maxX)); return true }
    fun fling(vx: Float) { free = true; coast.v = -vx }
    private val cw get() = if (wide) Kit.WW else Kit.PW
    private val ch get() = if (wide) Kit.WH else if (items.firstOrNull()?.square == true) Kit.PW else Kit.PH
    private val step get() = cw + 24f
    /** Lines of text under each card: 2, 1 or 0. */
    var lines = 2
    /** Set by the page that owns this row: called with a card's number when it's clicked (focus the row and that card). */
    var onPick: ((Int) -> Unit)? = null
    val height get() = 60f + ch + when (lines) { 0 -> 36f; 1 -> 70f; else -> 100f } + (if (App.phone) 56f else 0f)   // phones: more room between rows
    val current get() = items.getOrNull(sel)

    /** Swap in new items, staying on the same title when it is still there. */
    fun update(n: List<Item>, keep: Boolean = true) {
        val id = if (keep) current?.id else null
        items = n
        sel = (if (id != null) n.indexOfFirst { it.id == id }.let { if (it >= 0) it else sel } else 0).coerceIn(0, (n.size - 1).coerceAtLeast(0))
        if (!keep) { free = false; coast.v = 0f }
        prev = -1; aim(); if (!keep) sx.jump(sx.to)
    }

    fun select(i: Int) { if (i != sel) { prev = sel; sel = i; f = 0f; aim() } }
    fun refocus() { prev = -1; f = 0f }
    private fun aim() {
        if (free) return
        sx.to = (sel * step - step * (if (wide) 1 else 2)).coerceIn(0f, maxX)
    }
    fun move(d: Int): Boolean { val t = sel + d; if (t !in items.indices) return false; free = false; select(t); return true }

    fun draw(c: Canvas, y: Float, focusedIn: Boolean, dt: Float, now: Long, load: Boolean): Boolean {
        // Touch screens have no highlight to follow, so no focus box or zoom on the cards.
        val focused = focusedIn && !App.touch
        var busy = sx.step(dt) or coast.step(sx, dt, maxX)
        if (f < 1f) { f = (f + dt * 8).coerceAtMost(1f); busy = true }
        if (title.isNotEmpty()) c.drawText(title, x0, y + 34, if (App.touch) Kit.headBold else if (focused) Kit.head else Kit.tab)
        val top = y + 60
        val a = ((sx.v - x0) / step).toInt().coerceAtLeast(0)
        val b = ((sx.v + Kit.W - x0) / step).toInt().coerceAtMost(items.size - 1)
        onPick?.let { p -> for (i in a..b) CanvasScreen.hit(c, x0 + i * step - sx.v, top, cw.toFloat(), ch.toFloat()) { p(i) } }
        for (i in a..b) if (!(focused && i == sel)) {
            if (Kit.card(c, items[i], x0 + i * step - sx.v, top, wide, if (focused && i == prev) 1 - f else 0f, load, now)) busy = true
        }
        if (focused && sel in a..b) if (Kit.card(c, items[sel], x0 + sel * step - sx.v, top, wide, f, load, now)) busy = true
        if (load && focused) for (i in b + 1..minOf(b + 5, items.size - 1)) Img.prefetch(if (wide) items[i].wideKey else items[i].posterKey)
        return busy
    }
}

/** Picks the backdrop for the focused title once the remote has stopped moving, and cross-fades it. */
class Backdrop(private val screen: CanvasScreen) {
    private var want = ""; private var cur: Pic? = null; private var old: Pic? = null; private var a = 1f
    private val load = Runnable { Img.get(want); screen.invalidate() }
    fun aim(key: String, wait: Long = 220) {
        if (key == want) return
        want = key
        App.ui.removeCallbacks(load)
        if (key.isNotEmpty() && Img.peek(key) == null) App.ui.postDelayed(load, wait)
    }

    // Classic: one full-screen layer of four blended colours (Plex's own for the title, else the picture's corners).
    // It only changes once the remote has rested, and fades by mixing the colours, never by stacking layers.
    private var tFrom = IntArray(4) { Kit.BG }; private var tTo = IntArray(4) { Kit.BG }; private var ta = 1f
    private var given = false; private var tNext: IntArray? = null
    private val mix = IntArray(4); private val shown = IntArray(4); private var mixBmp: Bitmap? = null
    private val tSettle = Runnable { tNext?.let { setTint(it) }; screen.invalidate() }
    private fun setTint(t: IntArray) { if (t.contentEquals(tTo)) return; for (k in 0..3) tFrom[k] = if (shown[k] != 0) shown[k] else tTo[k]; tTo = t.copyOf(); ta = 0f }
    /** Plex's colours for the title on screen; [wait] lets the remote settle first. */
    fun tint(t: IntArray?, wait: Long = 220) {
        if (Kit.STYLE != 1 || t == null) return
        given = true
        // Plex's colours are made for its own darker overlay: dim them a little so white writing stays crisp.
        val d = IntArray(4) { k -> val v = t[k]; Color.rgb(((v shr 16) and 255) * 4 / 5, ((v shr 8) and 255) * 4 / 5, (v and 255) * 4 / 5) }
        tNext = d; App.ui.removeCallbacks(tSettle)
        if (wait <= 0) { setTint(d); screen.invalidate() } else App.ui.postDelayed(tSettle, wait)
    }
    private fun lerp(x: Int, y: Int, f: Float): Int {
        fun ch(s: Int) = ((((x shr s) and 255) * (1 - f) + ((y shr s) and 255) * f).toInt() shl s)
        return -0x1000000 or ch(16) or ch(8) or ch(0)
    }

    /** [artToo] false: Classic's tint only, for Home without its banner. */
    fun draw(c: Canvas, dt: Float, artToo: Boolean = true): Boolean {
        if (Opt.background != 0) return false
        val p = if (want.isEmpty()) null else Img.peek(want)
        if (p !== cur && (p != null || Img.failed(want))) { old = cur; cur = p; a = 0f }
        if (a < 1f) a = (a + dt * 4.5f).coerceAtMost(1f) else old = null
        var busy = a < 1f
        if (Kit.STYLE == 1) {
            if (!given) cur?.blur?.let { setTint(it) }
            if (ta < 1f) { ta = (ta + dt * 4.5f).coerceAtMost(1f); busy = true }
            for (k in 0..3) mix[k] = lerp(tFrom[k], tTo[k], ta)
            val b = mixBmp ?: Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).also { mixBmp = it }
            if (!mix.contentEquals(shown)) { b.setPixels(mix, 0, 2, 0, 0, 2, 2); mix.copyInto(shown) }
            Kit.rf.set(0f, 0f, Kit.W, Kit.H); Kit.pic.shader = null; Kit.pic.alpha = 255; c.drawBitmap(b, null, Kit.rf, Kit.pic)
        }
        if (!artToo) return busy
        val x = (Kit.W - Img.AW).toFloat()
        old?.let { Kit.pic.shader = null; Kit.pic.alpha = ((1 - a) * 255).toInt(); c.drawBitmap(it.bmp, x, 0f, Kit.pic) }
        cur?.let { Kit.pic.shader = null; Kit.pic.alpha = (a * 255).toInt(); c.drawBitmap(it.bmp, x, 0f, Kit.pic) }
        return busy
    }
}
