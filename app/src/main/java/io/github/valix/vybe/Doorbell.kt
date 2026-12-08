package io.github.valix.vybe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.view.KeyEvent
import java.security.SecureRandom

/**
 * The doorbell link: anything on the home network that knows this TV's secret code can pop up
 * "Someone's at the door" by calling http://<tv>:32500/doorbell?key=<code>[&pic=<picture address>].
 * Made for Home Assistant (any doorbell it supports: Ring, Eufy, Reolink, Nest...), but Node-RED,
 * Homey or a plain curl work too. Without the code the TV answers "not found".
 */
object DoorLink {
    val on get() = App.prefs.getBoolean("doorLink", false)
    fun set(v: Boolean) { App.prefs.edit().putBoolean("doorLink", v).apply() }

    /** The TV's own secret, made once (or again with "Make a new code"). */
    val key: String get() = App.prefs.getString("doorKey", "")!!.ifEmpty { fresh() }
    fun fresh(): String {
        val r = SecureRandom(); val abc = "abcdefghjkmnpqrstuvwxyz23456789"
        val k = (1..12).map { abc[r.nextInt(abc.length)] }.joinToString("")
        App.prefs.edit().putString("doorKey", k).apply(); return k
    }

    fun url(ip: String = Companion.localIp()) = "http://${ip.ifEmpty { "<this-tv>" }}:${Companion.PORT}/doorbell?key=$key"

    /** Called by the TV's little web server. [from] is the caller's address: a picture given as
     *  "/api/camera_proxy/..." (Home Assistant's own picture path) is fetched from there. */
    fun handle(q: Map<String, String>, from: String, ring: (String) -> Unit): Boolean {
        if (!on) return false
        val k = q["key"] ?: return false
        if (!java.security.MessageDigest.isEqual(k.toByteArray(), key.toByteArray())) return false
        var pic = q["pic"] ?: ""
        if (pic.startsWith("/")) pic = "http://$from:8123$pic"
        if (pic.isNotEmpty() && !pic.startsWith("http://") && !pic.startsWith("https://")) pic = ""
        ring(pic)
        return true
    }

    /** Home Assistant's two pieces, with this TV's link filled in. */
    fun yaml() = """# 1. Add to configuration.yaml, then restart Home Assistant
rest_command:
  vybe_doorbell:
    url: "${url()}&pic={{ pic | urlencode }}"

# 2. New automation (Edit in YAML). Change the two
#    names to your doorbell's (Settings > Entities).
alias: Doorbell on Vybe
triggers:
  - trigger: state
    entity_id: event.front_door_ding
actions:
  - action: rest_command.vybe_doorbell
    data:
      pic: "{{ state_attr('camera.front_door', 'entity_picture') }}"
"""
}

/** Settings, Playing, Doorbell link: what to paste into Home Assistant, as text and as a QR code. */
class DoorScreen(a: MainActivity) : CanvasScreen(a) {
    private var qr: Bitmap? = null; private var text = ""
    private val mono = TextPaint(Kit.small).apply { typeface = Typeface.MONOSPACE; textSize = 19f; color = Kit.TEXT }
    private val box = Paint().apply { color = Color.WHITE }
    private val dst = RectF()

    init { if (!DoorLink.on) DoorLink.set(true); io.github.valix.vybe.Companion.start(a); make() }

    private fun make() {
        text = DoorLink.yaml()
        qr = try { Report.qr(text, 900) } catch (e: Exception) { Logs.note("Doorbell QR: ${e.message}"); null }
    }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        val upright = App.phone && Kit.H > Kit.W
        c.drawText("Doorbell on the TV", Kit.M, 80f, Kit.title)
        val st = if (DoorLink.on) "On. OK for choices: ring it now to test, turn off, or make a new code" else "Off. OK to turn it on"
        c.drawText(st, Kit.M, 125f, Kit.bodyDim)
        var y = 175f
        val intro = listOf("Home Assistant can show who's at the door over whatever is playing,",
            "for any doorbell it knows (Ring, Eufy, Reolink, Nest, Aqara...).",
            "Scan the code with your phone and paste the two parts into Home Assistant.",
            "This TV's link (keep the code private):")
        for (l in intro) { c.drawText(l, Kit.M, y, Kit.body); y += 40f }
        c.drawText(DoorLink.url(), Kit.M, y + 6, Kit.head); y += 60f
        val lines = text.lines()
        if (!upright) for (l in lines) { if (y > Kit.H - 30) break; c.drawText(l, Kit.M, y, mono); y += 25f }
        if (!upright) {
            val side = (Kit.H - 330f).coerceAtMost(Kit.W * 0.34f)
            val x = Kit.W - Kit.M - side; val top = 150f
            qr?.let { dst.set(x, top, x + side, top + side); c.drawRect(dst, box); c.drawBitmap(it, null, dst, null) }
            val tips = listOf("Scan with your phone's camera, then copy the text.",
                "Give this TV a fixed address in your router,", "so the link keeps working.")
            tips.forEachIndexed { k, s -> c.drawText(s, x + side / 2 - Kit.small.measureText(s) / 2, top + side + 40f + k * 30f, Kit.small) }
        }
        return false
    }

    private fun choices() {
        if (!DoorLink.on) { DoorLink.set(true); io.github.valix.vybe.Companion.start(act); say("Doorbell link on"); invalidate(); return }
        openMenu("Doorbell link", listOf("Ring it now (test)", "Turn the link off", "Make a new code"), 0) { k ->
            when (k) {
                0 -> { if (!P.getBoolean("door", true)) say("Turn on Show the doorbell over films first (same Settings group)")
                       else { act.pop(); App.ui.postDelayed({ Door.ring("", any = true) { act.top?.invalidate() } }, 300) } }
                1 -> { DoorLink.set(false); say("Doorbell link off: the TV ignores it now") }
                2 -> { DoorLink.fresh(); make(); say("New code made. Paste the new link into Home Assistant") }
            }
            invalidate()
        }
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        if (CanvasScreen.isOk(code) || code == KeyEvent.KEYCODE_MENU) { if (ev.repeatCount == 0) choices(); return true }
        return false
    }
}
