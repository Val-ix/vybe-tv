package io.github.valix.vybe

import android.app.AlertDialog
import android.graphics.Canvas
import android.text.InputType
import android.view.KeyEvent
import android.widget.EditText

object Opt {
    private fun b(k: String, d: Boolean) = App.prefs.getBoolean(k, d)
    val autoSkip get() = b("autoSkip", false)
    val autoCredits get() = b("autoCredits", false)
    val autoNext get() = b("autoNext", true)
    val stillThere get() = b("stillThere", true)
    val askWho get() = b("askWho", false)
    val slideSecs get() = App.prefs.getInt("slideSecs", 6)
    val subSize get() = App.prefs.getInt("subSize", 1)
    /** Milliseconds; positive means the sound is heard later. */
    val soundDelay get() = App.prefs.getInt("soundDelay", 0)
    /** Continue watching: 0 episode pictures, 1 season posters, 2 show posters */
    val cwLook get() = App.prefs.getInt("cwLook", 0)
    /** Continue watching titles: 0 show and episode, 1 show only, 2 none */
    val cwText get() = App.prefs.getInt("cwText", 0)
}

private val CW_LOOKS = listOf("Episode pictures", "Season posters", "Show posters")
private val CW_TEXT = listOf("Show and episode", "Show only", "No titles")

class SettingsBody(s: CanvasScreen) : Body(s) {
    private class Opt2(val name: String, val value: () -> String, val press: () -> Unit)
    private var sel = 0
    private val sy = Glide()
    private val m get() = s as MainScreen
    private fun flip(name: String, key: String, d: Boolean) = Opt2(name, { if (App.prefs.getBoolean(key, d)) "On" else "Off" }) { App.prefs.edit().putBoolean(key, !App.prefs.getBoolean(key, d)).apply() }

    private val opts = listOf(
        Opt2("Switch user", { if (Profile.home.isEmpty()) "Sign in to use" else Profile.name.ifEmpty { "Choose" } }) {
            if (Profile.home.isEmpty()) act.push(SignInScreen(act, true) { act.push(ProfilesScreen(act)) }) else act.push(ProfilesScreen(act))
        },
        Opt2("When the app opens", { if (Profile.home.isEmpty()) "Sign in to use" else Who.startLabel() }) {
            if (Profile.home.isEmpty()) { act.push(SignInScreen(act, true)); return@Opt2 }
            val us = Who.users()
            val labels = listOf("Carry on as the last person", "Ask who's watching") + us.map { "Sign in as ${it.name}" + if (it.locked && !Pins.has(it.uuid)) "\tasks for PIN" else "" }
            val cur = when (val v = Who.startAs) { "" -> 0; "ask" -> 1; else -> 2 + us.indexOfFirst { it.uuid == v } }
            s.openMenu("When the app opens", labels, cur, null, cur) { k ->
                Who.startAs = when (k) { 0 -> ""; 1 -> "ask"; else -> us[k - 2].uuid }
                s.say(Who.startLabel())
            }
        },
        Opt2("Saved PINs", { val n = Pins.count(); if (n == 0) "None" else "$n saved  (press to forget)" }) { Pins.forgetAll(); s.say("Saved PINs forgotten") },
        Opt2("Highlight colour", { Kit.ACCENTS.getOrElse(App.prefs.getInt("accent", 0)) { Kit.ACCENTS[0] }.first }) {
            s.openMenu("Highlight colour", Kit.ACCENTS.map { it.first }, App.prefs.getInt("accent", 0), null, App.prefs.getInt("accent", 0), Kit.ACCENTS.map { android.graphics.Color.parseColor(it.second) }) { k -> App.prefs.edit().putInt("accent", k).apply(); Kit.accent(k); act.top?.invalidate() }
        },
        Opt2("Continue watching shows", { CW_LOOKS[Opt.cwLook] }) {
            s.openMenu("Continue watching shows", CW_LOOKS, Opt.cwLook, null, Opt.cwLook) { k -> App.prefs.edit().putInt("cwLook", k).apply(); m.restart(); s.say("Continue watching: ${CW_LOOKS[k]}") }
        },
        Opt2("Continue watching titles", { CW_TEXT[Opt.cwText] }) {
            s.openMenu("Continue watching titles", CW_TEXT, Opt.cwText, null, Opt.cwText) { k -> App.prefs.edit().putInt("cwText", k).apply(); m.restart(); s.say("Continue watching: ${CW_TEXT[k]}") }
        },
        flip("Play next episode automatically", "autoNext", true),
        flip("Ask if you're still watching after 3 episodes", "stillThere", true),
        flip("Skip intros automatically", "autoSkip", false),
        flip("Skip credits automatically", "autoCredits", false),
        Opt2("Subtitle size", { listOf("Small", "Medium", "Large")[Opt.subSize] }) { App.prefs.edit().putInt("subSize", (Opt.subSize + 1) % 3).apply() },
        Opt2("Sound delay", { if (Opt.soundDelay == 0) "Set it while playing" else Shift.label(Opt.soundDelay) + "  (press to clear)" }) { App.prefs.edit().putInt("soundDelay", 0).apply() },
        Opt2("Slideshow: seconds for each picture", { "${Opt.slideSecs}" }) { val o = listOf(4, 6, 10, 15, 30); App.prefs.edit().putInt("slideSecs", o[(o.indexOf(Opt.slideSecs) + 1) % o.size]).apply() },
        flip("Show the doorbell over films", "door", true),
        Opt2("Libraries", { m.libState }) { m.libSettings() },
        Opt2("Home rows", { "Press to put back the usual rows" }) { RowPlan.reset(); m.restart(); s.say("Home rows reset") },
        Opt2("Plex server address", { Plex.base }) { ask("Plex server address", Plex.base) { t ->
            var u = t; if (!u.startsWith("http")) u = "http://$u"
            if (u.indexOf(':', 7) < 0) u += ":32400"
            Plex.saveServer(u); m.restart()
        } },
        Opt2("Seerr address", { Seerr.base }) { ask("Seerr address", Seerr.base) { t ->
            App.prefs.edit().putString("seerr", (if (t.isEmpty() || t.startsWith("http")) t else "http://$t").trimEnd('/')).apply(); Seerr.forget()
        } },
        Opt2("Plex sign-in", { if (Plex.token.isNotEmpty() || Profile.home.isNotEmpty()) "Signed in  (press to sign out)" else "Not needed at home" }) {
            if (Plex.token.isNotEmpty() || Profile.home.isNotEmpty()) { Profile.signOut(); m.restart() } else act.push(SignInScreen(act, true))
        },
        Opt2("Rebuild search list", { "${Index.size} titles" }) { Index.rebuild(m.sections); s.say("Rebuilding in the background") },
        Opt2("Clear saved pictures", { "" }) { Img.clearDisk(); s.say("Saved pictures cleared") },
        Opt2("About", { "Vybe ${BuildConfig.VERSION_NAME}" }) { act.push(AboutScreen(act)) })

    private fun ask(title: String, now: String, ok: (String) -> Unit) {
        val t = EditText(act).apply { setText(now); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        AlertDialog.Builder(act).setTitle(title).setView(t).setPositiveButton("Save") { _, _ -> ok(t.text.toString().trim()) }.setNegativeButton("Cancel", null).show()
    }

    /** The same settings, under headings, most used first. */
    private val groups = listOf(
        "LOOK" to listOf("Highlight colour", "Continue watching shows", "Continue watching titles"),
        "PLAYING" to listOf("Play next episode automatically", "Ask if you're still watching after 3 episodes", "Skip intros automatically", "Skip credits automatically", "Subtitle size", "Sound delay", "Show the doorbell over films"),
        "PICTURES" to listOf("Slideshow: seconds for each picture"),
        "HOME AND LIBRARIES" to listOf("Libraries", "Home rows", "Rebuild search list", "Clear saved pictures"),
        "PROFILES" to listOf("Switch user", "When the app opens", "Saved PINs", "Plex sign-in"),
        "SERVER" to listOf("Plex server address", "Seerr address"),
        "" to listOf("About"))
    private val rows: List<Opt2>; private val heads = ArrayList<Pair<String, Float>>(); private val ys: FloatArray; private val tall: Float
    init {
        val l = ArrayList<Opt2>(); val y = ArrayList<Float>(); var at = 130f
        for ((h, names) in groups) {
            val g = names.mapNotNull { n -> opts.firstOrNull { it.name == n } }
            if (g.isEmpty()) continue
            if (h.isNotEmpty()) { heads.add(h to at + 34); at += 54 } else at += 24
            for (o in g) { l.add(o); y.add(at); at += 88 }
            at += 14
        }
        for (o in opts) if (o !in l) { l.add(o); y.add(at); at += 88 }   // anything not grouped still shows
        rows = l; ys = y.toFloatArray(); tall = at
    }

    override fun draw(c: Canvas, dt: Float, now: Long, focused: Boolean): Boolean {
        val busy = sy.step(dt)
        c.save(); c.clipRect(0f, 110f, 1920f, 1080f)
        for ((h, y) in heads) { val yy = y - sy.v; if (yy > 90 && yy < 1100) c.drawText(h, Kit.M + 4, yy, Kit.small) }
        rows.forEachIndexed { i, o ->
            val y = ys[i] - sy.v; val on = focused && i == sel
            if (y < 30 || y > 1080) return@forEachIndexed
            Kit.round(c, Kit.M, y, 1400f, 76f, 16f, if (on) Kit.LIME else Kit.SURF)
            c.drawText(o.name, Kit.M + 34, y + 48, if (on) Kit.btnOn else Kit.btn)
            val v = Kit.cut(o.value(), Kit.btn, 600f)
            c.drawText(v, Kit.M + 1366 - (if (on) Kit.btnOn else Kit.bodyDim).measureText(v), y + 48, if (on) Kit.btnOn else Kit.bodyDim)
        }
        c.restore()
        return busy
    }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (sel > 0) sel-- else return false
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel < rows.size - 1) sel++
            else -> { if (!CanvasScreen.isOk(code)) return false; if (ev.repeatCount == 0) rows[sel].press() }
        }
        sy.to = (ys[sel] - 480f).coerceIn(0f, (tall + 40 - 1080f).coerceAtLeast(0f))
        return true
    }
}

class AboutScreen(a: MainActivity) : CanvasScreen(a) {
    private val help = listOf(
        "Plays films, shows, music and pictures from your own Plex server.",
        "", "Remote", "OK opens or plays. Play starts any title straight away. ☰ on any title shows more choices.",
        "Left from the edge (or Back) opens the menu of libraries. On Home, ☰ on a title can also move or hide its row.",
        "In that menu, ☰ on a library moves or hides it.",
        "Up from the top of a page reaches Refresh and Settings, beside the clock. Hold OK on a title to mark it seen or not seen.",
        "In a library, Right from the last column opens the A to Z strip.",
        "Music carries on while you look round. It stops when a film starts or you leave the app.",
        "While playing: Left/Right seek, Down for the control bar (Down again for chapters), ☰ for everything else.")
    /** Only what is new in this version. */
    private val news = listOf(
        "Switch user from the side menu, like the Plex app.",
        "People with a Plex Home PIN get a PIN pad you can use with the remote's arrows or number keys.",
        "Tick Remember PIN on this TV and that person won't be asked again. The PIN is stored encrypted, and Settings, Saved PINs forgets them all.",
        "The app can sign in as a chosen person every time it opens: Settings, When the app opens. Or press ☰ on a person in Switch user.",
        "Signing in to Plex now also connects to your server with your account, over Plex's secure address, so the server can require a login for everything.")
    private val texts = news.map { Kit.para(it, Kit.body, 1640, 4) }
    private val sy = Glide()
    private val tall: Float
    init { var y = 230f + help.size * 50f + 70; for (t in texts) y += t.height + 24; tall = y + 40 }
    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        val busy = sy.step(dt)
        c.save(); c.translate(0f, -sy.v)
        val lw = Logo.full(c, Kit.M, 98f, 54f)
        c.drawText(BuildConfig.VERSION_NAME, Kit.M + lw + 26, 152f, Kit.titleDim)
        help.forEachIndexed { i, l -> c.drawText(Kit.cut(l, Kit.body, 1920 - 2 * Kit.M), Kit.M, 230f + i * 50, if (l == "Remote") Kit.head else Kit.body) }
        var y = 230f + help.size * 50f + 20
        c.drawText("What's new in ${BuildConfig.VERSION_NAME}", Kit.M, y, Kit.head); y += 50
        texts.forEach { t ->
            Kit.fill.color = Kit.LIME; c.drawCircle(Kit.M + 8, y - 9, 6f, Kit.fill)
            c.save(); c.translate(Kit.M + 36, y - 26); t.draw(c); c.restore()
            y += t.height + 24
        }
        c.restore()
        if (sy.to < tall - 1080) c.drawText("▼", 1920 - Kit.M - 20, 1040f, Kit.meta)
        return busy
    }
    override fun key(code: Int, ev: KeyEvent): Boolean {
        val max = (tall - 1080).coerceAtLeast(0f)
        when (code) {
            KeyEvent.KEYCODE_DPAD_DOWN -> sy.to = (sy.to + 240).coerceAtMost(max)
            KeyEvent.KEYCODE_DPAD_UP -> sy.to = (sy.to - 240).coerceAtLeast(0f)
            else -> return false
        }
        return true
    }
}
