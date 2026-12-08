package io.github.valix.vybe

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.StaticLayout
import android.text.TextPaint
import android.view.KeyEvent
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File
import java.net.URLEncoder

/**
 * Report a problem: a QR code that opens a new GitHub issue with the crash already filled in.
 * Nothing is sent by the app. The person scans it, reads the issue on their phone and chooses to send it.
 * Before it goes in the link, the report is cut down to the error itself and anything that could
 * identify them is taken out: server addresses, IPs, sign-in tokens, file paths, email addresses.
 * The "last things the app did" part of a crash file is never included (it names what was playing).
 */
object Report {
    private const val NEW_ISSUE = "https://github.com/Val-ix/vybe-tv/issues/new"
    private const val MAX_URL = 1500           // keeps the QR code easy to scan off a TV

    private val scrubs = listOf(
        Regex("(?i)\\b[a-z][a-z0-9+.-]*://\\S+") to "<address>",
        Regex("(?i)(x-plex-token|token|auth|key|password|pin)([\"']?\\s*[=:]\\s*)[^\\s&,;\"')]+") to "$1$2<hidden>",
        Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d+)?\\b") to "<ip>",
        Regex("(?i)\\b[0-9a-f]{1,4}(?::[0-9a-f]{0,4}){3,7}\\b") to "<ip>",
        Regex("[\\w.+-]+@[\\w-]+\\.[\\w.-]+") to "<email>",
        Regex("(?i)[\\w'()\\[\\]&,!.\\- ]*\\.(mkv|mp4|m4v|avi|mov|ts|m2ts|webm|wmv|mpg|mp3|m4a|flac|ogg|opus|wav|aac|jpg|jpeg|png|heic|webp|gif|srt|ass|vtt)\\b") to " <file>",
        Regex("(?<![\\w.$])/[^\\s)'\",]+") to "<path>",
        Regex("\\b[A-Za-z0-9_-]{24,}\\b") to "<hidden>")

    fun scrub(s: String): String = scrubs.fold(s) { t, (re, to) -> re.replace(t, to) }

    private fun device() = "Vybe ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}"

    /** The error lines worth sending, from a crash file: the exception, each "Caused by", and the first frames under them. */
    private fun trace(f: File, frames: Int): List<String> {
        val all = try { f.readText() } catch (_: Exception) { return emptyList() }
        val st = all.substringAfter("\n\n", "").substringBefore("\nLast things the app did:").lines()
        val out = ArrayList<String>(); var n = 0
        for (raw in st) {
            val l = raw.trim()
            if (l.isEmpty()) continue
            if (l.startsWith("at ")) {
                if (n++ < frames) out += "  " + l
            } else if (l.startsWith("...")) continue
            else { out += scrub(l).take(220); n = 0 }
        }
        return out
    }

    /** Title and body for a crash file (or a plain report when [f] is null), short enough for a QR code. */
    fun issue(f: File?): Pair<String, String> {
        val when_ = f?.name?.removePrefix("crash-")?.removeSuffix(".txt")?.let {
            if (it.length == 15) "${it.take(4)}-${it.substring(4, 6)}-${it.substring(6, 8)} ${it.substring(9, 11)}:${it.substring(11, 13)}" else it } ?: ""
        var frames = 12
        while (true) {
            val tr = if (f != null) trace(f, frames) else emptyList()
            val first = tr.firstOrNull()?.substringBefore(':')?.substringAfterLast('.') ?: ""
            val title = if (f != null) "Crash: $first in ${BuildConfig.VERSION_NAME}" else "Problem in Vybe ${BuildConfig.VERSION_NAME}"
            val body = "**What were you doing when it happened?**\n\n\n\n" +
                "**Details**\n${device()}" + (if (when_.isNotEmpty()) "\nCrashed $when_" else "") +
                (if (tr.isNotEmpty()) "\n```\n" + tr.joinToString("\n") + "\n```" else "") +
                "\n\n_Sent from Vybe's Report a problem screen. Server addresses, sign-in details and file names were removed._"
            if (url(title, body).length <= MAX_URL || frames == 0) return title to body
            frames = if (frames > 4) frames - 2 else frames - 1
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    fun url(title: String, body: String) = "$NEW_ISSUE?title=${enc(title)}&body=${enc(body)}"

    fun qr(text: String, px: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 2, EncodeHintType.CHARACTER_SET to "UTF-8"))
        val cell = (px / m.width).coerceAtLeast(1); val size = m.width * cell
        val pix = IntArray(size * size)
        for (y in 0 until size) for (x in 0 until size) pix[y * size + x] = if (m.get(x / cell, y / cell)) Color.BLACK else Color.WHITE
        return Bitmap.createBitmap(pix, size, size, Bitmap.Config.RGB_565)
    }
}

/** Settings, Report a problem (also ☰ in View logs): the report on the left, its QR code on the right.
 *  Left and Right pick another crash; on a phone, OK or a tap opens the issue in the browser instead. */
class ReportScreen(a: MainActivity) : CanvasScreen(a) {
    private val crashes: List<File?> = Logs.crashes().ifEmpty { listOf(null) }
    private var i = 0
    private var url = ""; private var qr: Bitmap? = null; private var page: StaticLayout? = null
    private val mono = TextPaint(Kit.small).apply { typeface = Typeface.MONOSPACE; textSize = 17f; color = Kit.TEXT }
    private val box = Paint().apply { color = Color.WHITE }
    private val dst = RectF()

    init { make() }

    private fun make() {
        val (t, b) = Report.issue(crashes[i])
        url = Report.url(t, b)
        qr = try { Report.qr(url, 900) } catch (e: Exception) { Logs.note("Report QR: ${e.message}"); null }
        val text = "Title: $t\n\n$b"
        val w = (if (App.phone && Kit.H > Kit.W) Kit.W - 2 * Kit.M else Kit.W * 0.52f).toInt()
        page = StaticLayout.Builder.obtain(text, 0, text.length, mono, w).build()
    }

    private fun open() {
        try { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { say("No web browser on this device. Scan the code with your phone instead.") }
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        val upright = App.phone && Kit.H > Kit.W
        c.drawText("Report a problem", Kit.M, 80f, Kit.title)
        val which = crashes[i]?.let { "Crash ${i + 1} of ${crashes.size}" + (if (crashes.size > 1) "  ·  Left and Right for another" else "") } ?: "No crash saved; this reports a problem in general"
        c.drawText(which, Kit.M, 125f, Kit.bodyDim)
        if (upright) {
            c.drawText("Tap here to open it in your browser", Kit.M, 175f, Kit.head)
            CanvasScreen.hit(c, Kit.M, 140f, Kit.W - 2 * Kit.M, 50f) {}
            c.save(); c.translate(Kit.M, 210f); page?.draw(c); c.restore()
            return false
        }
        c.save(); c.translate(Kit.M, 170f); page?.draw(c); c.restore()
        val side = (Kit.H - 330f).coerceAtMost(Kit.W * 0.38f)
        val x = Kit.W - Kit.M - side; val y = 150f
        qr?.let { dst.set(x, y, x + side, y + side); c.drawRect(dst, box); c.drawBitmap(it, null, dst, null) }
        val lines = listOf("Scan with your phone's camera to open a new issue on Vybe's GitHub page.",
            "You'll see exactly what is sent and can change it first. Nothing is sent from this TV.",
            "Needs a free GitHub account." + if (App.phone) "  OK opens it here instead." else "")
        lines.forEachIndexed { k, s -> c.drawText(s, x + side / 2 - Kit.small.measureText(s) / 2, y + side + 40f + k * 30f, Kit.small) }
        if (App.phone) CanvasScreen.hit(c, x, y, side, side) {}
        return false
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        when {
            code == KeyEvent.KEYCODE_DPAD_LEFT && i > 0 -> { i--; make() }
            code == KeyEvent.KEYCODE_DPAD_RIGHT && i < crashes.size - 1 -> { i++; make() }
            CanvasScreen.isOk(code) && App.phone -> open()
            else -> return false
        }
        invalidate(); return true
    }
}
