package io.github.valix.vybe

import android.graphics.Canvas
import android.os.Build
import android.text.StaticLayout
import android.text.TextPaint
import android.graphics.Typeface
import android.view.KeyEvent
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Crash reports and an optional debug log, kept on the stick only (nothing is sent anywhere).
 * Files live in the app's external files folder so they can also be read over adb:
 * /sdcard/Android/data/io.github.valix.vybe/files/logs
 */
object Logs {
    private val lines = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("dd/MM HH:mm:ss", Locale.UK)
    val dir: File by lazy { File(App.ctx.getExternalFilesDir(null) ?: App.ctx.filesDir, "logs").apply { mkdirs() } }
    private val debugFile get() = File(dir, "debug.log")

    /** Notes something; always kept in memory (last 400 lines), and in debug.log when debug logging is on. */
    fun note(s: String) {
        val l = stamp.format(Date()) + "  " + s
        android.util.Log.i("Vybe", s)
        synchronized(lines) { lines.addLast(l); while (lines.size > 400) lines.removeFirst() }
        if (Opt.debugLog) App.slow.execute {
            try {
                val f = debugFile
                if (f.length() > 512 * 1024) { f.copyTo(File(dir, "debug.old.log"), true); f.writeText("") }
                f.appendText(l + "\n")
            } catch (_: Exception) {}
        }
    }

    fun recent(n: Int): List<String> = synchronized(lines) { lines.toList().takeLast(n) }

    /** Saves a report when the app crashes, then lets Android close it as usual. */
    fun install() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (Opt.crashReports) try {
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                val name = "crash-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.UK).format(Date()) + ".txt"
                File(dir, name).writeText(
                    "Vybe ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n" +
                    "Thread: ${t.name}\n\n$sw\nLast things the app did:\n" + recent(60).joinToString("\n"))
                crashes().drop(10).forEach { it.delete() }
            } catch (_: Exception) {}
            before?.uncaughtException(t, e)
        }
    }

    fun crashes(): List<File> = (dir.listFiles { f -> f.name.startsWith("crash-") } ?: emptyArray()).sortedByDescending { it.name }

    /** A crash since the last time anyone looked? Shown once on Home. */
    fun newCrash(): Boolean {
        val c = crashes().firstOrNull() ?: return false
        if (App.prefs.getString("crashSeen", "") == c.name) return false
        P.edit().putString("crashSeen", c.name).apply()
        return true
    }

    fun clear() { dir.listFiles()?.forEach { it.delete() }; synchronized(lines) { lines.clear() } }

    /** Everything worth reading, newest first. */
    fun text(): String {
        val sb = StringBuilder()
        val cs = crashes()
        sb.append(if (cs.isEmpty()) "No crash reports.\n\n" else "CRASH REPORTS\n\n")
        for (f in cs) sb.append("── ").append(f.name.removePrefix("crash-").removeSuffix(".txt")).append(" ──\n").append(try { f.readText() } catch (_: Exception) { "" }).append("\n\n")
        sb.append(if (Opt.debugLog) "DEBUG LOG (newest last)\n\n" else "RECENT ACTIVITY (turn on Debug logging to keep more)\n\n")
        val dl = if (Opt.debugLog && debugFile.exists()) try { debugFile.readLines().takeLast(400) } catch (_: Exception) { recent(400) } else recent(400)
        dl.forEach { sb.append(it).append('\n') }
        return sb.toString()
    }
}

/** Settings, View logs: crash reports and the log, scrolled with Up and Down; ☰ to delete them. */
class LogScreen(a: MainActivity) : CanvasScreen(a) {
    private val mono = TextPaint(Kit.small).apply { typeface = Typeface.MONOSPACE; textSize = 19f; color = Kit.TEXT }
    private var page: StaticLayout = make()
    private val sy = Glide()
    private fun make(): StaticLayout { val t = Logs.text().let { if (it.length > 120000) it.takeLast(120000) else it }; return StaticLayout.Builder.obtain(t, 0, t.length, mono, (Kit.W - 2 * Kit.M).toInt()).build() }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        val busy = sy.step(dt)
        c.drawText("Logs", Kit.M, 80f, Kit.title)
        c.drawText("Up and Down to scroll  ·  ☰ to report or delete them  ·  also in Android/data/io.github.valix.vybe/files/logs", Kit.M + Kit.title.measureText("Logs") + 30, 78f, Kit.small)
        c.save(); c.clipRect(0f, 120f, Kit.W, Kit.H); c.translate(Kit.M, 130f - sy.v); page.draw(c); c.restore()
        return busy
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        val max = (page.height - 900f).coerceAtLeast(0f)
        when (code) {
            KeyEvent.KEYCODE_DPAD_DOWN -> sy.to = (sy.to + 420f).coerceAtMost(max)
            KeyEvent.KEYCODE_DPAD_UP -> sy.to = (sy.to - 420f).coerceAtLeast(0f)
            KeyEvent.KEYCODE_DPAD_RIGHT -> sy.to = max
            KeyEvent.KEYCODE_DPAD_LEFT -> sy.to = 0f
            KeyEvent.KEYCODE_MENU -> openMenu("Logs", listOf("Report a problem on GitHub", "Delete all logs and crash reports"), 0) { k ->
                if (k == 0) act.push(ReportScreen(act)) else { Logs.clear(); page = make(); sy.jump(0f); say("Logs deleted") } }
            else -> return false
        }
        invalidate(); return true
    }
}
