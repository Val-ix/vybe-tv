package io.github.valix.vybe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Process
import android.os.SystemClock
import android.util.LruCache
import java.io.File
import java.util.concurrent.LinkedBlockingDeque

/** A decoded picture already in GPU memory, with a shader that centre-crops it to its card. */
class Pic(val bmp: Bitmap, w: Int, h: Int) {
    val at = SystemClock.uptimeMillis()
    val shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        val s = maxOf(w / bmp.width.toFloat(), h / bmp.height.toFloat())
        setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate((w - bmp.width * s) / 2, (h - bmp.height * s) / 2) })
    }
}

object Img {
    const val AW = 1152; const val AH = 648
    private class Job(val key: String)

    private val mem = object : LruCache<String, Pic>(56 * 1024) { override fun sizeOf(k: String, v: Pic) = v.bmp.allocationByteCount / 1024 + 1 }
    private val queue = LinkedBlockingDeque<Job>()
    private val pending = HashSet<String>()          // UI thread only
    private val failed = HashMap<String, Long>()     // UI thread only
    private lateinit var dir: File
    /** Called on the UI thread whenever a picture lands. */
    var onReady: (() -> Unit)? = null

    fun init(files: File) {
        dir = File(files, "img").apply { mkdirs() }
        repeat(3) { Thread { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 9); while (true) work(queue.takeFirst()) }.start() }
        App.ui.postDelayed({ App.slow.execute { trim() } }, 60000)
    }

    fun key(path: String, w: Int, h: Int) = "$w|$h|$path"
    fun artKey(path: String) = "$AW|$AH|$path"

    fun hash(s: String): String { var h = -0x340d631b7bdddcdbL; for (c in s) { h = h xor c.code.toLong(); h *= 0x100000001b3L }; return java.lang.Long.toHexString(h) }

    fun peek(key: String): Pic? = mem.get(key)

    /** Returns the picture if ready; otherwise queues it ahead of older requests. */
    fun get(key: String): Pic? {
        if (key.isEmpty()) return null
        mem.get(key)?.let { return it }
        want(key, true)
        return null
    }

    fun prefetch(key: String) { if (key.isNotEmpty() && mem.get(key) == null) want(key, false) }

    private fun want(key: String, now: Boolean) {
        if (!pending.add(key)) return
        failed[key]?.let { if (SystemClock.uptimeMillis() - it < 30000) { pending.remove(key); return } }
        val j = Job(key)
        if (now) queue.addFirst(j) else queue.addLast(j)
        while (queue.size > 90) queue.pollLast()?.let { pending.remove(it.key) } ?: break
    }

    private fun work(j: Job) {
        var pic: Pic? = null
        try {
            val a = j.key.indexOf('|'); val b = j.key.indexOf('|', a + 1)
            val w = j.key.substring(0, a).toInt(); val h = j.key.substring(a + 1, b).toInt(); val path = j.key.substring(b + 1)
            val f = File(dir, hash(Plex.base + j.key))
            val data = if (path.startsWith("~")) fetch(path.substring(1), w, h, true) else if (f.exists()) f.readBytes() else {
                val cut = path.indexOf('\u0001')
                (if (cut < 0) fetch(path, w, h, false) else try { if (cut == 0) throw java.io.IOException(); fetch(path.substring(0, cut), w, h, false) } catch (e: java.io.IOException) { fetch(spare(path.substring(cut + 1)), w, h, false) }).also {
                    val t = File(dir, f.name + ".t" + Thread.currentThread().id); t.writeBytes(it); t.renameTo(f)
                }
            }
            val bmp = if (w == AW) bakeArt(data) else decode(data)
            if (bmp == null) f.delete() else pic = Pic(bmp, w, h)
        } catch (_: Exception) { } catch (_: OutOfMemoryError) { App.ui.post { mem.evictAll() } }
        App.ui.post {
            pending.remove(j.key)
            if (pic != null) { failed.remove(j.key); mem.put(j.key, pic); onReady?.invoke() } else { failed[j.key] = SystemClock.uptimeMillis(); onReady?.invoke() }
        }
    }

    /** [whole]: shrink to fit and keep the shape; otherwise fill the card. */
    private fun fetch(path: String, w: Int, h: Int, whole: Boolean): ByteArray {
        if (path.isEmpty()) throw java.io.IOException("no picture")
        return Plex.bytes("/photo/:/transcode?width=$w&height=$h&minSize=${if (whole) 0 else 1}&upscale=${if (whole) 0 else 1}&url=" + Plex.enc(path))
    }

    private fun spare(s: String): String {
        if (!s.startsWith("#")) return s
        return Plex.page("/library/metadata/${s.substring(1)}/allLeaves?${Plex.MEDIA}&X-Plex-Container-Start=0&X-Plex-Container-Size=20").items.firstOrNull { it.isPhoto && it.media.isNotEmpty() }?.media?.get(0)?.parts?.firstOrNull()?.key ?: ""
    }

    fun failed(key: String) = key.isEmpty() || failed.containsKey(key)

    private fun decode(d: ByteArray): Bitmap? {
        val o = BitmapFactory.Options(); o.inPreferredConfig = Bitmap.Config.HARDWARE
        return BitmapFactory.decodeByteArray(d, 0, d.size, o)
            ?: BitmapFactory.decodeByteArray(d, 0, d.size) // a few odd formats cannot decode straight to the GPU
    }

    /** Backdrop with the fade into the background painted once, so no gradients are blended per frame. */
    private fun bakeArt(d: ByteArray): Bitmap? {
        val o = BitmapFactory.Options(); o.inMutable = true
        val src = BitmapFactory.decodeByteArray(d, 0, d.size, o) ?: return null
        val out = Bitmap.createBitmap(AW, AH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); val p = Paint(Paint.FILTER_BITMAP_FLAG)
        val s = maxOf(AW / src.width.toFloat(), AH / src.height.toFloat())
        c.drawBitmap(src, Matrix().apply { setScale(s, s); postTranslate((AW - src.width * s) / 2, (AH - src.height * s) / 2) }, p)
        src.recycle()
        val bg = Kit.BG; val clear = bg and 0x00FFFFFF
        c.drawColor((0x30 shl 24) or clear)
        p.shader = LinearGradient(0f, 0f, AW * .62f, 0f, intArrayOf(bg, (0xB0 shl 24) or clear, clear), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, AW.toFloat(), AH.toFloat(), p)
        p.shader = LinearGradient(0f, AH * .38f, 0f, AH.toFloat(), clear, bg, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, AW.toFloat(), AH.toFloat(), p)
        p.shader = LinearGradient(0f, 0f, 0f, 190f, (0xD8 shl 24) or clear, clear, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, AW.toFloat(), 190f, p)
        return out.copy(Bitmap.Config.HARDWARE, false).also { out.recycle() }
    }

    private fun trim() {
        val fs = dir.listFiles() ?: return
        var sum = fs.sumOf { it.length() }
        if (sum < 180L shl 20) return
        for (f in fs.sortedBy { it.lastModified() }) { sum -= f.length(); f.delete(); if (sum < 130L shl 20) break }
    }

    fun clearMemory() = mem.evictAll()
    fun clearDisk() { App.slow.execute { dir.listFiles()?.forEach { it.delete() } }; mem.evictAll() }
}
