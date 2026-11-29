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
    /** Seconds counted down at the closing credits before the next episode starts. */
    val nextWait get() = App.prefs.getInt("nextWait", 5)
    val stillThere get() = b("stillThere", true)
    val askWho get() = b("askWho", false)
    val matchRate get() = b("matchRate", false)
    val slideSecs get() = App.prefs.getInt("slideSecs", 6)
    val subSize get() = App.prefs.getInt("subSize", 1)
    val subBox get() = b("subBox", false)
    val clock12 get() = b("clock12", false)
    val crashReports get() = b("crashReports", true)
    val debugLog get() = b("debugLog", false)
    val autoUpdate get() = b("autoUpdate", true)
    /** Film and show pages: the button row as round icons. */
    val iconButtons get() = b("iconButtons", false)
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
        Opt2("Match the TV to each film's frame rate", { if (!Opt.matchRate) "Off" else if (Rate.hidden(act)) "On  (needs a Fire TV setting)" else "On" }) {
            val on = !Opt.matchRate; App.prefs.edit().putBoolean("matchRate", on).apply()
            if (on && Rate.hidden(act)) s.say("Also turn on Match Original Frame Rate: Fire TV Settings, Display & Sounds, Display")
        },
        flip("Play next episode automatically", "autoNext", true),
        Opt2("Countdown before the next episode", { "${Opt.nextWait} seconds" }) { App.prefs.edit().putInt("nextWait", Opt.nextWait % 30 + 5).apply() },
        flip("Ask if you're still watching after 3 episodes", "stillThere", true),
        flip("Skip intros automatically", "autoSkip", false),
        flip("Skip credits automatically", "autoCredits", false),
        flip("Subtitles on a dark box", "subBox", false),
        Opt2("24-hour clock", { if (Opt.clock12) "Off" else "On" }) { App.prefs.edit().putBoolean("clock12", !Opt.clock12).apply() },
        Opt2("Buttons on film and show pages", { if (Opt.iconButtons) "Icons" else "Words" }) { App.prefs.edit().putBoolean("iconButtons", !Opt.iconButtons).apply() },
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
        Opt2("Check for updates", { "You have ${BuildConfig.VERSION_NAME}" }) { Update.check(s, false) },
        flip("Check for updates automatically", "autoUpdate", true),
        flip("Save crash reports", "crashReports", true),
        flip("Debug logging", "debugLog", false),
        Opt2("View logs", { val n = Logs.crashes().size; if (n == 0) "No crashes" else if (n == 1) "1 crash report" else "$n crash reports" }) { act.push(LogScreen(act)) },
        Opt2("About", { "Vybe ${BuildConfig.VERSION_NAME}" }) { act.push(AboutScreen(act)) })

    private fun ask(title: String, now: String, ok: (String) -> Unit) {
        val t = EditText(act).apply { setText(now); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        AlertDialog.Builder(act).setTitle(title).setView(t).setPositiveButton("Save") { _, _ -> ok(t.text.toString().trim()) }.setNegativeButton("Cancel", null).show()
    }

    /** What each setting does, shown beside the list for the one highlighted. */
    private val about = mapOf(
        "Highlight colour" to "The colour of the highlight, buttons and progress bars throughout the app.",
        "24-hour clock" to "Shows times as 21:47. Turn it off for 9:47pm. Changes the clock, Ends times and the paused clock.",
        "Buttons on film and show pages" to "Words shows each button's name. Icons shows round icons, with the name under the one highlighted.",
        "Continue watching shows" to "The picture used for shows in Continue watching: the episode itself, its season poster, or the show poster.",
        "Continue watching titles" to "How much text sits under each Continue watching picture: show and episode, show only, or none.",
        "Match the TV to each film's frame rate" to "Switches the TV to the film's own frame rate before it starts, for smoother motion. Needs Fire TV's Match Original Frame Rate turned on too.",
        "Play next episode automatically" to "When an episode finishes, the next one starts by itself.",
        "Countdown before the next episode" to "How long the countdown runs at the closing credits before the next episode starts. Press OK to change: 5 to 30 seconds.",
        "Ask if you're still watching after 3 episodes" to "After three episodes in a row with no buttons pressed, stop and ask, so it doesn't play all night.",
        "Skip intros automatically" to "Jumps over opening titles by itself, where Plex has marked them.",
        "Skip credits automatically" to "Jumps over the closing credits by itself, where Plex has marked them, and counts down to the next episode.",
        "Subtitle size" to "Small, medium or large subtitles.",
        "Subtitles on a dark box" to "Puts subtitles on a soft dark background, easier to read over bright scenes. Off gives white text with a black outline.",
        "Sound delay" to "Moves the sound earlier or later if it doesn't match lips. Set it while playing from the Sound button; press here to clear it.",
        "Show the doorbell over films" to "When the doorbell rings, show who's there over whatever is playing.",
        "Slideshow: seconds for each picture" to "How long each picture stays on screen in a slideshow.",
        "Libraries" to "Choose which libraries appear in the side menu and on Home, and their order.",
        "Home rows" to "Put the rows on Home back to the usual set and order.",
        "Rebuild search list" to "Search uses a list of your titles kept on the stick so it's instant. Rebuild it if something new doesn't show up.",
        "Clear saved pictures" to "Deletes the posters and pictures kept on the stick. They load again as you browse.",
        "Switch user" to "Change who's watching, so progress and Continue watching are theirs. People with a Plex PIN are asked for it.",
        "When the app opens" to "Carry on as the last person, ask who's watching each time, or always open as one person.",
        "Saved PINs" to "PINs remembered on this TV, so those people aren't asked again. Press to forget them all.",
        "Plex sign-in" to "Your Plex account, used to reach your server and switch between people. Press to sign out.",
        "Plex server address" to "The address of your Plex server. Set by itself when you sign in; change it only if it moves.",
        "Seerr address" to "Where your Seerr or Overseerr is, for requesting films and shows you don't have yet.",
        "About" to "Version, what's new and the remote's buttons.",
        "Check for updates" to "Looks for a newer Vybe on its GitHub page and offers to install it. Android asks you to confirm.",
        "Check for updates automatically" to "Looks once a day when the app opens and tells you if there's a newer version. Nothing else is sent.",
        "Save crash reports" to "If Vybe ever closes by itself, keep a note of what went wrong. Kept on this TV only; see View logs.",
        "Debug logging" to "Keep a detailed record of what the app does, to help track down a problem. Leave off normally.",
        "View logs" to "Read the crash reports and the log on screen. Press ☰ there to delete them.")

    /** The same settings, under headings, most used first. */
    private val groups = listOf(
        "LOOK" to listOf("Highlight colour", "24-hour clock", "Buttons on film and show pages", "Continue watching shows", "Continue watching titles"),
        "PLAYING" to listOf("Match the TV to each film's frame rate", "Play next episode automatically", "Countdown before the next episode", "Ask if you're still watching after 3 episodes", "Skip intros automatically", "Skip credits automatically", "Subtitle size", "Subtitles on a dark box", "Sound delay", "Show the doorbell over films"),
        "PICTURES" to listOf("Slideshow: seconds for each picture"),
        "HOME AND LIBRARIES" to listOf("Libraries", "Home rows", "Rebuild search list", "Clear saved pictures"),
        "PROFILES" to listOf("Switch user", "When the app opens", "Saved PINs", "Plex sign-in"),
        "SERVER" to listOf("Plex server address", "Seerr address"),
        "UPDATES AND HELP" to listOf("Check for updates", "Check for updates automatically", "Save crash reports", "Debug logging", "View logs"),
        "" to listOf("About"))
    private var descFor = ""; private var desc: android.text.StaticLayout? = null; private var descHead: android.text.StaticLayout? = null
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
            CanvasScreen.hit(c, Kit.M, y, 1400f, 76f) { sel = i }
            Kit.round(c, Kit.M, y, 1400f, 76f, 16f, if (on) Kit.LIME else Kit.SURF)
            c.drawText(o.name, Kit.M + 34, y + 48, if (on) Kit.btnOn else Kit.btn)
            val v = Kit.cut(o.value(), Kit.btn, 600f)
            c.drawText(v, Kit.M + 1366 - (if (on) Kit.btnOn else Kit.bodyDim).measureText(v), y + 48, if (on) Kit.btnOn else Kit.bodyDim)
        }
        c.restore()
        // The highlighted setting explained, in the space on the right.
        if (focused) rows.getOrNull(sel)?.let { o ->
            val d = about[o.name] ?: return@let
            if (descFor != o.name) { descFor = o.name; desc = Kit.para(d, Kit.bodyDim, 300, 14); descHead = Kit.para(o.name, Kit.head, 300, 3) }
            val x = Kit.M + 1440f; var y = 184f
            Kit.fill.color = Kit.LIME; c.drawRoundRect(x, y, x + 40, y + 5, 3f, 3f, Kit.fill); y += 30
            descHead?.let { c.save(); c.translate(x, y); it.draw(c); c.restore(); y += it.height + 16 }
            desc?.let { c.save(); c.translate(x, y); it.draw(c); c.restore() }
        }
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
        "While playing: Left/Right seek, Down for the control bar, Down again for chapters, Down again for the cast, ☰ for everything else.")
    /** Only what is new in this version. */
    private val news = listOf(
        "Who's watching: after signing in, pick who's watching from large profile pictures, with a PIN pad for anyone who has a PIN.",
        "The side menu shows who's watching at the top, with their Plex picture. Press it to switch.",
        "Match the TV to each film's frame rate: Settings, Playing. Off unless you turn it on, and it needs Fire TV's Match Original Frame Rate setting.",
        "While a film is paused the time shows in the top right corner.",
        "Something half watched asks whether to resume or start from the beginning.",
        "Sound and subtitle choices are remembered for each show, so the next episode uses the same languages.",
        "While playing, Down shows the time bar and buttons, Down again the chapters, and Down again the cast with their pictures.",
        "Skip credits at the end of an episode counts down before the next one starts: 5 seconds, or up to 30 in Settings, Playing.",
        "An actor's page shows their picture, how many of their titles you have, and the year under each one, newest first.",
        "Paused for a few seconds: the title and what it's about fade in.",
        "The next-episode countdown shows the next episode's picture.",
        "Film and episode pages say when it would end if you start now. Seasons show how many you've watched.",
        "Episodes show their air date, and NEW on unwatched ones added this week.",
        "IMDb, Rotten Tomatoes and TMDB scores with their badges, under the date, when Plex has them.",
        "Settings: a 24-hour clock you can turn off for 12-hour times, and subtitles on a dark box.",
        "OK on a show in Continue watching opens its season with that episode highlighted. Play on the remote still starts it straight away.",
        "Show pages have the seasons as tabs along the top.",
        "Settings, Look: buttons on film and show pages as round icons, and a gold highlight colour.",
        "Settings explains the highlighted setting on the right.",
        "Settings, Updates and help: check for updates, crash reports, debug logging and a log viewer.",
        "A mouse or touch works too: click a poster, button, setting or menu item to pick it, and the scroll wheel moves like the arrow keys. While playing, click the picture for the controls, and the time bar to jump.")
    private val texts = news.map { Kit.para(it, Kit.body, 1640, 4) }
    private val sy = Glide()
    private val tall: Float
    init { var y = 230f + help.size * 50f + 70; for (t in texts) y += t.height + 24; tall = y + 40 }
    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        val busy = sy.step(dt)
        // Name and version stay put; everything under them scrolls.
        val lw = Logo.full(c, Kit.M, 98f, 54f)
        c.drawText(BuildConfig.VERSION_NAME, Kit.M + lw + 26, 152f, Kit.titleDim)
        if (sy.v > 4f) { Kit.fill.color = 0x22FFFFFF; c.drawRect(Kit.M, 186f, 1920 - Kit.M, 188f, Kit.fill) }
        c.save(); c.clipRect(0f, 190f, 1920f, 1080f); c.translate(0f, -sy.v)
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
