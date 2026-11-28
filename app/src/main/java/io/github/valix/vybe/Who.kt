package io.github.valix.vybe

import android.graphics.Canvas
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Remembered Plex Home PINs, encrypted with a key that never leaves this device's keystore. */
object Pins {
    private const val ALIAS = "vybe-pins"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return g.generateKey()
    }
    fun has(uuid: String) = App.prefs.contains("pin_$uuid")
    fun count() = App.prefs.all.keys.count { it.startsWith("pin_") }
    fun save(uuid: String, pin: String) {
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key())
            App.prefs.edit().putString("pin_$uuid", Base64.encodeToString(c.iv + c.doFinal(pin.toByteArray()), Base64.NO_WRAP)).apply()
        } catch (_: Exception) {}
    }
    fun get(uuid: String): String = try {
        val b = Base64.decode(App.prefs.getString("pin_$uuid", "")!!, Base64.NO_WRAP)
        if (b.size <= 12) "" else Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)); String(doFinal(b, 12, b.size - 12)) }
    } catch (_: Exception) { "" }
    fun forget(uuid: String) = App.prefs.edit().remove("pin_$uuid").apply()
    fun forgetAll() = App.prefs.edit().apply { App.prefs.all.keys.filter { it.startsWith("pin_") }.forEach { remove(it) } }.apply()
}

/** Plex Home users: switching between them, PINs, and who the app opens as. */
object Who {
    class User(val uuid: String, val id: String, val name: String, val locked: Boolean, val admin: Boolean)

    /** The people on the signed-in Plex Home, as last fetched. */
    fun users(j: String = App.prefs.getString("homeUsers", "")!!): List<User> = try {
        val arr = if (j.trimStart().startsWith("[")) JSONArray(j) else JSONObject(j).getJSONArray("users")
        (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            User(it.getString("uuid"), it.get("id").toString(), it.optString("title").ifEmpty { it.optString("friendlyName").ifEmpty { it.optString("username") } },
                it.optBoolean("protected") || it.optBoolean("hasPassword") && it.optBoolean("restricted"), it.optBoolean("admin"))
        }
    } catch (_: Exception) { emptyList() }

    /** "" carries on as the last person, "ask" shows Who's watching, otherwise a user's uuid. */
    var startAs: String
        get() = App.prefs.getString("startAs", null) ?: if (App.prefs.getBoolean("askWho", false)) "ask" else ""
        set(v) { App.prefs.edit().putString("startAs", v).apply() }
    fun startLabel(): String = when (val s = startAs) {
        "" -> "Carry on as the last person"; "ask" -> "Ask who's watching"
        else -> "Sign in as " + (users().firstOrNull { it.uuid == s }?.name ?: "someone")
    }

    /** Switches on a background thread; [done] gets "" or what went wrong, on the main thread. */
    fun switch(u: User, pin: String, done: (String) -> Unit) {
        App.io.execute {
            var err = ""
            try {
                val q = if (pin.isEmpty()) "" else "?pin=" + Plex.enc(pin)
                val acct = JSONObject(Tv.call("home/users/${u.uuid}/switch$q", "POST", Profile.home)).getString("authToken")
                val st = Tv.serverToken(acct)
                if (st.isEmpty()) err = "${u.name} has no access to this server" else Profile.use(if (u.admin) "" else u.id, u.name, acct, st, u.uuid)
            } catch (e: Unauthorized) { err = if (u.locked) "That PIN isn't right" else "Plex wouldn't switch to ${u.name}" }
            catch (e: Exception) { err = "Can't reach plex.tv" }
            App.ui.post { done(err) }
        }
    }

    /** Back on Home as [u], with any Who's watching or PIN screens closed. */
    fun arrived(act: MainActivity, u: User) {
        while (act.top is PinScreen || act.top is ProfilesScreen) act.pop()
        act.main.restart(); act.main.say("Watching as ${u.name}")
    }

    /** Picked from the list: a saved PIN is used straight away, otherwise the PIN pad asks. */
    fun pick(act: MainActivity, u: User, busy: (Boolean) -> Unit, failed: (String) -> Unit) {
        val saved = if (u.locked) Pins.get(u.uuid) else ""
        if (u.locked && saved.isEmpty()) { act.push(PinScreen(act, u)); return }
        busy(true)
        switch(u, saved) { err ->
            busy(false)
            when {
                err.isEmpty() -> arrived(act, u)
                u.locked && err == "That PIN isn't right" -> { Pins.forget(u.uuid); act.push(PinScreen(act, u, "The saved PIN didn't work. Enter it again.")) }
                else -> failed(err)
            }
        }
    }

    /** When the app opens (or comes back after a long break). */
    fun atOpen(act: MainActivity) {
        if (Profile.home.isEmpty() || act.top is ProfilesScreen || act.top is PinScreen) return
        val s = startAs
        if (s == "ask") { act.push(ProfilesScreen(act)); return }
        if (s.isEmpty() || s == Profile.uuid) return
        val u = users().firstOrNull { it.uuid == s } ?: return
        pick(act, u, {}) { err -> act.main.say(err) }
    }
}

/** A PIN pad for the remote: arrows and OK, or the number keys if it has them. */
class PinScreen(a: MainActivity, private val u: Who.User, private var note: String = "") : CanvasScreen(a) {
    private var digits = ""; private var sel = 4; private var busy = false
    private var remember = Pins.has(u.uuid)
    private val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK")
    private companion object { const val KW = 150f; const val KH = 96f; const val GAP = 16f }
    private val x0 = 960f - (3 * KW + 2 * GAP) / 2; private val y0 = 400f

    private fun type(d: String) { if (busy || digits.length >= 4) return; digits += d; note = ""; if (digits.length == 4) send() }
    private fun send() {
        if (digits.isEmpty()) return
        busy = true; note = "Checking…"; invalidate()
        Who.switch(u, digits) { err ->
            busy = false
            if (err.isEmpty()) { if (remember) Pins.save(u.uuid, digits) else Pins.forget(u.uuid); Who.arrived(act, u) }
            else { note = err; digits = ""; invalidate() }
        }
    }

    override fun back(): Boolean { if (digits.isEmpty()) return false; digits = digits.dropLast(1); invalidate(); return true }

    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        fun centre(t: String, y: Float, p: android.graphics.Paint) = c.drawText(t, 960f - p.measureText(t) / 2, y, p)
        centre("Enter the PIN for ${u.name}", 190f, Kit.title)
        centre(note.ifEmpty { "Use the arrows and OK, or the number keys" }, 250f, if (note.isEmpty()) Kit.bodyDim else Kit.body)
        for (i in 0 until 4) {
            val x = 960f - 3 * 30f + i * 60f
            Kit.fill.color = if (i < digits.length) Kit.TEXT else Kit.SURF2; c.drawCircle(x, 320f, 14f, Kit.fill)
        }
        keys.forEachIndexed { i, k ->
            val x = x0 + (i % 3) * (KW + GAP); val y = y0 + (i / 3) * (KH + GAP); val on = i == sel && !busy
            Kit.round(c, x, y, KW, KH, 18f, if (on) Kit.LIME else Kit.SURF)
            val p = if (on) Kit.btnOn else Kit.btn
            c.drawText(k, x + KW / 2 - p.measureText(k) / 2, y + KH / 2 + 10, p)
        }
        val ry = y0 + 4 * (KH + GAP) + 8; val rw = 3 * KW + 2 * GAP; val on = sel == 12 && !busy
        Kit.round(c, x0, ry, rw, 76f, 18f, if (on) Kit.LIME else Kit.SURF)
        val box = if (on) Kit.INK else Kit.TEXT
        Kit.fill.color = box; c.drawRoundRect(x0 + 28, ry + 22, x0 + 60, ry + 54, 6f, 6f, Kit.fill)
        Kit.fill.color = if (on) Kit.LIME else Kit.SURF; c.drawRoundRect(x0 + 31, ry + 25, x0 + 57, ry + 51, 4f, 4f, Kit.fill)
        if (remember) { Kit.fill.color = box; c.drawRoundRect(x0 + 35, ry + 29, x0 + 53, ry + 47, 3f, 3f, Kit.fill) }
        c.drawText("Remember PIN on this TV", x0 + 80, ry + 47, if (on) Kit.btnOn else Kit.btn)
        centre(if (remember) "Next time ${u.name} won't need to type it" else "", ry + 130, Kit.small)
        return false
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) { if (ev.repeatCount == 0) type((code - KeyEvent.KEYCODE_0).toString()); invalidate(); return true }
        if (code in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9) { if (ev.repeatCount == 0) type((code - KeyEvent.KEYCODE_NUMPAD_0).toString()); invalidate(); return true }
        when (code) {
            KeyEvent.KEYCODE_DEL -> { digits = digits.dropLast(1) }
            KeyEvent.KEYCODE_DPAD_UP -> sel = if (sel == 12) 10 else if (sel >= 3) sel - 3 else sel
            KeyEvent.KEYCODE_DPAD_DOWN -> sel = if (sel >= 9) 12 else sel + 3
            KeyEvent.KEYCODE_DPAD_LEFT -> if (sel < 12 && sel % 3 > 0) sel--
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (sel < 12 && sel % 3 < 2) sel++
            else -> {
                if (!isOk(code)) return false
                if (ev.repeatCount == 0 && !busy) when (val k = if (sel == 12) "" else keys[sel]) {
                    "" -> remember = !remember
                    "⌫" -> digits = digits.dropLast(1)
                    "OK" -> send()
                    else -> type(k)
                }
            }
        }
        invalidate(); return true
    }
}
