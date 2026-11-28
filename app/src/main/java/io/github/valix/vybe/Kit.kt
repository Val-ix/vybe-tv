package io.github.valix.vybe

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

/** Colours, sizes and drawing helpers. All sizes are on a 1920x1080 canvas. */
object Kit {
    val BG = Color.parseColor("#0B1113"); val SURF = Color.parseColor("#182226"); val SURF2 = Color.parseColor("#243237")
    val TEXT = Color.parseColor("#F1F5F3"); val DIM = Color.parseColor("#93A3A5"); var LIME = Color.parseColor("#B8F04A"); private set; val INK = Color.parseColor("#10180A")
    const val PW = 230; const val PH = 345; const val WW = 416; const val WH = 234
    const val M = 72f

    private val med = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private fun tp(size: Float, color: Int, face: Typeface = Typeface.DEFAULT) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = face }
    // Sized to match the Plex app on the same TV.
    val title = tp(54f, TEXT, med); val titleDim = tp(54f, DIM, med); val head = tp(31f, TEXT, med); val headOn = tp(31f, INK, med); val body = tp(24f, TEXT); val bodyDim = tp(24f, DIM)
    val label = tp(23f, TEXT); val small = tp(20f, DIM); val tab = tp(26f, DIM, med); val tabOn = tp(26f, TEXT, med); val btn = tp(25f, TEXT, med); val btnOn = tp(25f, INK, med)
    val badge = tp(20f, INK, med); val big = tp(110f, LIME, med); val meta = tp(24f, LIME, med)

    val fill = Paint(Paint.ANTI_ALIAS_FLAG); val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; color = LIME }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f; color = INK; strokeCap = Paint.Cap.ROUND }
    val rf = RectF()

    /** The highlight colour, chosen in Settings. All of them are light, so dark text stays readable on them. */
    val ACCENTS = listOf("Lime" to "#B8F04A", "Sky blue" to "#7CCBFF", "Orange" to "#FFB65C", "Pink" to "#FF9CCB", "Lilac" to "#C9B2FF", "Mint" to "#6FE3C1", "Yellow" to "#FFE066", "White" to "#E9EEF0")
    fun accent(i: Int) {
        LIME = Color.parseColor(ACCENTS[i.coerceIn(0, ACCENTS.size - 1)].second)
        ring.color = LIME; meta.color = LIME; big.color = LIME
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
        if (p == null || now - p.at < 140) { fill.color = SURF; c.drawRoundRect(0f, 0f, fw, fh, 10f, 10f, fill) }
        if (p != null) {
            val a = ((now - p.at) * 255 / 140).coerceIn(0, 255).toInt()
            if (a < 255) busy = true
            pic.alpha = a; pic.shader = p.shader
            c.drawRoundRect(0f, 0f, fw, fh, 10f, 10f, pic)
        } else if (i.title.isNotEmpty()) c.drawText(cut(i.title, small, fw - 24), 12f, fh / 2, small)
        if (i.isFolder) {
            round(c, 10f, fh - 46, 46f, 36f, 8f, 0xC0000000.toInt())
            fill.color = LIME; c.drawRoundRect(19f, fh - 38, 33f, fh - 28, 3f, 3f, fill); c.drawRoundRect(19f, fh - 34, 47f, fh - 17, 3f, 3f, fill)
        } else if (i.isPhotoClip) { round(c, 10f, fh - 46, 46f, 36f, 8f, 0xC0000000.toInt()); c.drawText("▶", 22f, fh - 20, meta) }
        if (i.progress > 0f) {
            fill.color = 0xB0000000.toInt(); c.drawRoundRect(10f, fh - 18, fw - 10, fh - 10, 4f, 4f, fill)
            fill.color = LIME; c.drawRoundRect(10f, fh - 18, 10 + (fw - 20) * i.progress, fh - 10, 4f, 4f, fill)
        }
        if (i.watched) {
            fill.color = LIME; c.drawCircle(fw - 24, 24f, 15f, fill)
            c.drawLine(fw - 31, 24f, fw - 26, 30f, tick); c.drawLine(fw - 26, 30f, fw - 17, 18f, tick)
        } else if (i.unwatchedLeaves > 0) {
            val t = i.unwatchedLeaves.toString(); val tw = badge.measureText(t)
            fill.color = LIME; c.drawRoundRect(fw - tw - 28, 8f, fw - 8, 40f, 8f, 8f, fill); c.drawText(t, fw - tw - 18, 32f, badge)
        }
        if (f > 0f) { ring.alpha = (f * 255).toInt(); c.drawRoundRect(-5f, -5f, fw + 5, fh + 5, 14f, 14f, ring) }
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
        if (i.rating > 0f) p.add("★ " + String.format("%.1f", i.rating))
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

/** A row of cards with its own scroll and focus animation. */
class Strip(val title: String, val wide: Boolean, private val x0: Float = Kit.M) {
    var items: List<Item> = emptyList()
    var sel = 0; private var prev = -1; private var f = 1f
    private val sx = Glide()
    private val cw get() = if (wide) Kit.WW else Kit.PW
    private val ch get() = if (wide) Kit.WH else if (items.firstOrNull()?.square == true) Kit.PW else Kit.PH
    private val step get() = cw + 24f
    /** Lines of text under each card: 2, 1 or 0. */
    var lines = 2
    val height get() = 60f + ch + when (lines) { 0 -> 36f; 1 -> 70f; else -> 100f }
    val current get() = items.getOrNull(sel)

    /** Swap in new items, staying on the same title when it is still there. */
    fun update(n: List<Item>, keep: Boolean = true) {
        val id = if (keep) current?.id else null
        items = n
        sel = (if (id != null) n.indexOfFirst { it.id == id }.let { if (it >= 0) it else sel } else 0).coerceIn(0, (n.size - 1).coerceAtLeast(0))
        prev = -1; aim(); if (!keep) sx.jump(sx.to)
    }

    fun select(i: Int) { if (i != sel) { prev = sel; sel = i; f = 0f; aim() } }
    fun refocus() { prev = -1; f = 0f }
    private fun aim() {
        val max = (items.size * step - 24 - (1920 - x0 - Kit.M)).coerceAtLeast(0f)
        sx.to = (sel * step - step * (if (wide) 1 else 2)).coerceIn(0f, max)
    }
    fun move(d: Int): Boolean { val t = sel + d; if (t !in items.indices) return false; select(t); return true }

    fun draw(c: Canvas, y: Float, focused: Boolean, dt: Float, now: Long, load: Boolean): Boolean {
        var busy = sx.step(dt)
        if (f < 1f) { f = (f + dt * 8).coerceAtMost(1f); busy = true }
        if (title.isNotEmpty()) c.drawText(title, x0, y + 34, if (focused) Kit.head else Kit.tab)
        val top = y + 60
        val a = ((sx.v - x0) / step).toInt().coerceAtLeast(0)
        val b = ((sx.v + 1920 - x0) / step).toInt().coerceAtMost(items.size - 1)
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
    fun draw(c: Canvas, dt: Float): Boolean {
        val p = if (want.isEmpty()) null else Img.peek(want)
        if (p !== cur && (p != null || Img.failed(want))) { old = cur; cur = p; a = 0f }
        if (a < 1f) a = (a + dt * 4.5f).coerceAtMost(1f) else old = null
        val x = (1920 - Img.AW).toFloat()
        old?.let { Kit.pic.shader = null; Kit.pic.alpha = ((1 - a) * 255).toInt(); c.drawBitmap(it.bmp, x, 0f, Kit.pic) }
        cur?.let { Kit.pic.shader = null; Kit.pic.alpha = (a * 255).toInt(); c.drawBitmap(it.bmp, x, 0f, Kit.pic) }
        return a < 1f
    }
}
