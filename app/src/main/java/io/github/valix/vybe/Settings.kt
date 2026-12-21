package io.github.valix.vybe

import android.app.AlertDialog
import android.graphics.Canvas
import android.text.InputType
import android.view.KeyEvent
import android.widget.EditText

object Opt {
    private fun b(k: String, d: Boolean) = P.getBoolean(k, d)
    fun perShowSkip(show: String): Int = P.getInt("skip@$show", 0)   // 0 follow the setting, 1 always, 2 never
    val autoSkip get() = b("autoSkip", false)
    val autoCredits get() = b("autoCredits", false)
    val autoNext get() = b("autoNext", true)
    val nerdStats get() = b("nerdStats", false)
    /** Seconds counted down at the closing credits before the next episode starts. */
    val nextWait get() = P.getInt("nextWait", 5)
    val stillThere get() = b("stillThere", true)
    val askWho get() = b("askWho", false)
    val matchRate get() = b("matchRate", false)
    val night get() = b("night", false)
    val voices get() = b("voices", false)
    val themeMusic get() = b("themeMusic", true)
    val lyrics get() = b("lyrics", true)
    /** Answer as a Plex player on the home network, so a phone can send titles and control playback. */
    val phoneControl get() = App.prefs.getBoolean("phoneControl", true)
    /** Dolby and DTS: false = sent to the TV or soundbar as they are, true = decoded on the stick */
    val decodeAudio get() = App.prefs.getBoolean("decodeAudio", false)
    val slideSecs get() = P.getInt("slideSecs", 6)
    /** Music: even out the volume (Plex loudness), and seconds of fade between songs (0 = off) */
    val musicLevel get() = b("musicLevel", true)
    val musicFade get() = P.getInt("musicFade", 0)
    /** Slideshows: 0 fade, 1 slide, 2 zoom, 3 straight cut; slow pan and zoom; music ("" off, "all", or a playlist number); videos played or skipped */
    val slideFx get() = P.getInt("slideFx", 0).coerceIn(0, 3)
    val slideMove get() = b("slideMove", true)
    val slideMusic get() = P.getString("slideMusic", "")
    val slideVideos get() = b("slideVideos", true)
    /** The Vybe screensaver's pictures: "fav" favourites, "lib:<key>" a library, "otd" On this day */
    val dreamSrc get() = App.prefs.getString("dreamSrc", "fav") ?: "fav"
    val subSize get() = P.getInt("subSize", 1)
    val subBox get() = b("subBox", false)
    val clock12 get() = b("clock12", false)
    val crashReports get() = b("crashReports", true)
    val debugLog get() = b("debugLog", false)
    val autoUpdate get() = b("autoUpdate", true)
    /** Film and show pages: the button row as round icons. */
    val iconButtons get() = b("iconButtons", false)
    /** Milliseconds; positive means the sound is heard later. */
    val soundDelay get() = P.getInt("soundDelay", 0)
    /** Continue watching: 0 episode pictures, 1 season posters, 2 show posters */
    val cwLook get() = P.getInt("cwLook", 0)
    // --- Customise
    /** 0 smaller, 1 normal, 2 larger (whole device, needs a restart) */
    val textSize get() = App.prefs.getInt("textSize", 1)
    /** 0 small (8 across), 1 normal (7), 2 large (6) (whole device, needs a restart) */
    val posterSize get() = App.prefs.getInt("posterSize", 1)
    /** Behind the pages: 0 the title's artwork, 1 plain dark, 2 black */
    val background get() = P.getInt("background", 0)
    /** The big title area at the top of Home: 0 large, 1 small, 2 off */
    val banner get() = P.getInt("banner", 0)
    /** Where the app opens: "home", "last", or a library key */
    val startPage get() = P.getString("startPage", "home")
    val bWatched get() = b("bWatched", true)
    val bCount get() = b("bCount", true)
    val bProgress get() = b("bProgress", true)
    val bNew get() = b("bNew", true)
    val scores get() = b("scores", true)
    /** 0 white, 1 yellow */
    val subColour get() = P.getInt("subColour", 0)
    /** 0 normal, 1 a little higher, 2 higher */
    val subPos get() = P.getInt("subPos", 0)
    /** Preferred languages for each person, as ISO codes ("" = follow the server); subtitles "off" = none */
    val audioLang get() = P.getString("audioLang", "")
    val subLang get() = P.getString("subLang", "")
    /** Player bar buttons switched off, comma separated: Subs, Audio, Prev, Next */
    val hiddenBtns get() = P.getString("hiddenBtns", "").split(',').filter { it.isNotEmpty() }.toSet()
    /** Seconds Left/Right jump on a single press while playing */
    val jump get() = P.getInt("jump", 10)
    /** What ☰ opens while playing: 0 More, 1 Subtitles, 2 Sound */
    val menuKey get() = P.getInt("menuKey", 0)
    /** Paused: 0 drifting artwork, 1 clock only, 2 off */
    val saver get() = P.getInt("saver", 0)
    val saverMins get() = P.getInt("saverMins", 5)
    /** Continue watching titles: 0 show and episode, 1 show only, 2 none */
    val cwText get() = P.getInt("cwText", 0)
    /** A Christmas, Halloween or Valentine's row on Home while one is on (off until switched on) */
    val seasonal get() = b("seasonal", false)
}

private val SIZES = listOf("Smaller", "Normal", "Larger")
private val STYLES = listOf("Vybe", "Classic")
private val POSTERS = listOf("Small (8 across)", "Normal (7 across)", "Large (6 across)")
private val BACKS = listOf("Title artwork", "Plain dark", "Black")
private val BANNERS = listOf("Large", "Small", "Off")
private val SUBCOL = listOf("White", "Yellow")
private val SUBPOS = listOf("Normal", "A little higher", "Higher")
private val MENUKEY = listOf("More", "Subtitles", "Sound")
private val SAVERS = listOf("Drifting artwork", "Clock only", "Off")
private val LANGS = listOf("English" to "en", "French" to "fr", "German" to "de", "Spanish" to "es", "Italian" to "it", "Portuguese" to "pt", "Dutch" to "nl", "Polish" to "pl", "Swedish" to "sv", "Japanese" to "ja", "Korean" to "ko", "Chinese" to "zh", "Hindi" to "hi", "Arabic" to "ar")
private val CW_LOOKS = listOf("Episode pictures", "Season posters", "Show posters")
private val CW_TEXT = listOf("Show and episode", "Show only", "No titles")

class SettingsBody(s: CanvasScreen) : Body(s) {
    private class Opt2(val name: String, val value: () -> String, val press: () -> Unit)
    private var sel = 0
    private val sy = Glide()
    private val m get() = s as MainScreen
    private fun flip(name: String, key: String, d: Boolean) = Opt2(name, { if (P.getBoolean(key, d)) "On" else "Off" }) { P.edit().putBoolean(key, !P.getBoolean(key, d)).apply() }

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
        // ---- Customise
        Opt2("Style", { STYLES[Kit.STYLE] }) { pick("Style", STYLES, Kit.STYLE) { k -> if (k != Kit.STYLE) setStyle(k) } },
        Opt2("Text size", { SIZES[Opt.textSize] }) { pick("Text size", SIZES, Opt.textSize) { k -> App.prefs.edit().putInt("textSize", k).commit(); restartSoon() } },
        Opt2("Poster size", { POSTERS[Opt.posterSize] }) { pick("Poster size", POSTERS, Opt.posterSize) { k -> App.prefs.edit().putInt("posterSize", k).commit(); restartSoon() } },
        Opt2("On posters", { listOf(Opt.bWatched, Opt.bCount, Opt.bProgress, Opt.bNew).count { it }.let { if (it == 4) "Everything" else "$it of 4" } }) { marks() },
        Opt2("Scores (IMDb, Rotten Tomatoes)", { onOff(Opt.scores) }) { P.edit().putBoolean("scores", !Opt.scores).apply() },
        Opt2("Background", { BACKS[Opt.background] }) { pick("Background", BACKS, Opt.background) { k -> P.edit().putInt("background", k).apply(); act.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(if (k == 2) android.graphics.Color.BLACK else Kit.BG)) } },
        Opt2("Home banner", { BANNERS[Opt.banner] }) { pick("Home banner", BANNERS, Opt.banner) { k -> P.edit().putInt("banner", k).apply() } },
        Opt2("Seasonal films on Home", { onOff(Opt.seasonal) }) { P.edit().putBoolean("seasonal", !Opt.seasonal).apply(); m.restart(); s.say(if (Opt.seasonal) "On: Christmas, Halloween and Valentine's films on Home at their time of year" else "Seasonal films off") },
        Opt2("Start page", { startName() }) { startMenu() },
        Opt2("Subtitle look", { "${SUBCOL[Opt.subColour]}, ${SUBPOS[Opt.subPos].lowercase()}" }) { subLook() },
        Opt2("Languages", { if (Opt.audioLang.isEmpty() && Opt.subLang.isEmpty()) "Plex's choice" else "Sound: " + (LANGS.firstOrNull { it.second == Opt.audioLang }?.first ?: "Plex's choice") + " · Subtitles: " + (if (Opt.subLang == "off") "Off" else LANGS.firstOrNull { it.second == Opt.subLang }?.first ?: "Plex's choice") }) { languages() },
        Opt2("Player buttons", { Opt.hiddenBtns.let { if (it.isEmpty()) "All" else "${4 - it.size} of 4 extra" } }) { playerBtns() },
        Opt2("Left and Right jump", { "${Opt.jump} seconds" }) { val o = listOf(10, 15, 30, 60); pick("Left and Right jump", o.map { "$it seconds" }, o.indexOf(Opt.jump).coerceAtLeast(0)) { k -> P.edit().putInt("jump", o[k]).apply() } },
        Opt2("☰ while playing opens", { MENUKEY[Opt.menuKey] }) { pick("☰ while playing opens", MENUKEY, Opt.menuKey) { k -> P.edit().putInt("menuKey", k).apply() } },
        Opt2("Screensaver", { SAVERS[Opt.saver] + if (Opt.saver != 2) ", after ${Opt.saverMins} min" else "" }) { saverMenu() },
        Opt2("Separate settings for each person", { onOff(P.separate) }) { App.prefs.edit().putBoolean("perPerson", !P.separate).apply(); s.say(if (P.separate) "Each person's changes are now their own" else "Everyone shares the same settings again") },
        Opt2("Send settings to another TV", { "" }) { act.push(ShareScreen(act)) },
        Opt2("Get settings from another TV", { "" }) { askCode() },
        Opt2("Highlight colour", { Kit.ACCENTS.getOrElse(P.getInt("accent", 0)) { Kit.ACCENTS[0] }.first }) {
            s.openMenu("Highlight colour", Kit.ACCENTS.map { it.first }, P.getInt("accent", 0), null, P.getInt("accent", 0), Kit.ACCENTS.map { android.graphics.Color.parseColor(it.second) }) { k -> P.edit().putInt("accent", k).apply(); Kit.accent(k); act.top?.invalidate() }
        },
        Opt2("Continue watching shows", { CW_LOOKS[Opt.cwLook] }) {
            s.openMenu("Continue watching shows", CW_LOOKS, Opt.cwLook, null, Opt.cwLook) { k -> P.edit().putInt("cwLook", k).apply(); m.restart(); s.say("Continue watching: ${CW_LOOKS[k]}") }
        },
        Opt2("Continue watching titles", { CW_TEXT[Opt.cwText] }) {
            s.openMenu("Continue watching titles", CW_TEXT, Opt.cwText, null, Opt.cwText) { k -> P.edit().putInt("cwText", k).apply(); m.restart(); s.say("Continue watching: ${CW_TEXT[k]}") }
        },
        Opt2("Match the TV to each film's frame rate", { if (!Opt.matchRate) "Off" else if (Rate.hidden(act)) "On  (needs a Fire TV setting)" else "On" }) {
            val on = !Opt.matchRate; P.edit().putBoolean("matchRate", on).apply()
            if (on && Rate.hidden(act)) s.say("Also turn on Match Original Frame Rate: Fire TV Settings, Display & Sounds, Display")
        },
        flip("Play next episode automatically", "autoNext", true),
        Opt2("Countdown before the next episode", { "${Opt.nextWait} seconds" }) { P.edit().putInt("nextWait", Opt.nextWait % 30 + 5).apply() },
        flip("Ask if you're still watching after 3 episodes", "stillThere", true),
        flip("Skip intros automatically", "autoSkip", false),
        flip("Skip credits automatically", "autoCredits", false),
        flip("Subtitles on a dark box", "subBox", false),
        Opt2("24-hour clock", { if (Opt.clock12) "Off" else "On" }) { P.edit().putBoolean("clock12", !Opt.clock12).apply() },
        Opt2("Buttons on film and show pages", { if (Opt.iconButtons) "Icons" else "Words" }) { P.edit().putBoolean("iconButtons", !Opt.iconButtons).apply() },
        Opt2("Subtitle size", { listOf("Small", "Medium", "Large")[Opt.subSize] }) { P.edit().putInt("subSize", (Opt.subSize + 1) % 3).apply() },
        Opt2("Sound delay", { if (Opt.soundDelay == 0) "Set it while playing" else Shift.label(Opt.soundDelay) + "  (press to clear)" }) { P.edit().putInt("soundDelay", 0).apply() },
        Opt2("Slideshows", { "${Opt.slideSecs} s · ${PhotoScreen.FX[Opt.slideFx].lowercase()}" + (if (Opt.slideMusic.isNotEmpty()) " · music" else "") }) { PhotoScreen.slideMenu(s) },
        Opt2("Screensaver for the whole TV", { Dream.name() }) { Dream.menu(s) },
        Opt2("Picture libraries that need the PIN", { val n = Locks.ids().size; if (n == 0) "None" else if (!Lock.on) "$n (set a PIN to use)" else "$n" }) { lockLibs() },
        Opt2("Dolby and DTS sound", { if (Opt.decodeAudio) "Decoded on the stick" else "Sent to the TV or soundbar" }) { App.prefs.edit().putBoolean("decodeAudio", !Opt.decodeAudio).apply() },
        Opt2("Control from your phone", { if (Opt.phoneControl) "On" else "Off" }) { App.prefs.edit().putBoolean("phoneControl", !Opt.phoneControl).apply(); s.say(if (Opt.phoneControl) "On. Vybe shows in the Plex app's list of players." else "Off from the next time Vybe starts") ; if (Opt.phoneControl) io.github.valix.vybe.Companion.start(act) },
        flip("Night mode", "night", false),
        flip("Clearer voices", "voices", false),
        flip("Theme music on show pages", "themeMusic", true),
        flip("Song words in Now Playing", "lyrics", true),
        flip("Even out the volume", "musicLevel", true),
        Opt2("Fade between songs", { if (Opt.musicFade == 0) "Off" else "${Opt.musicFade} seconds" }) { val o = listOf(0, 2, 4, 6, 8); pick("Fade between songs", o.map { if (it == 0) "Off" else "$it seconds" }, o.indexOf(Opt.musicFade).coerceAtLeast(0)) { k -> P.edit().putInt("musicFade", o[k]).apply() } },
        flip("Show the doorbell over films", "door", true),
        Opt2("Doorbell link", { if (DoorLink.on) "On" else "Off" }) { act.push(DoorScreen(act)) },
        Opt2("Libraries", { m.libState }) { m.libSettings() },
        Opt2("Home rows", { "Press to put back the usual rows" }) { RowPlan.reset(); m.restart(); s.say("Home rows reset") },
        Opt2("Plex server", { Conn.name.ifEmpty { "This one" } }) { pickServer() },
        Opt2("Lock Settings with a PIN", { if (!Lock.on) "Off" else if (Lock.switchToo) "On, and Switch user" else "On" }) {
            if (!Lock.on) Lock.set(act) { s.say("Settings locked. The PIN is asked once each time Vybe is opened.") }
            else { val l = listOf("Change the PIN", "Also lock Switch user\t${onOff(Lock.switchToo)}", "Remove the PIN")
                s.openMenu("Settings PIN", l, 0) { k -> when (k) { 0 -> Lock.set(act) { s.say("PIN changed") }; 1 -> App.prefs.edit().putBoolean("lockSwitch", !Lock.switchToo).apply(); else -> { Lock.clear(); s.say("Settings unlocked") } } } }
        },
        Opt2("Plex server address", { Plex.base }) { ask("Plex server address", Plex.base) { t ->
            var u = t; if (!u.startsWith("http")) u = "http://$u"
            if (u.indexOf(':', 7) < 0) u += ":32400"
            Plex.saveServer(u); m.restart()
        } },
        Opt2("Seerr address", { Seerr.label }) {
            // Nothing typed: look for it first (Plex machine, then this network); typing stays for Seerr outside the house.
            s.openMenu("Seerr address", listOf("Search for Seerr", "Type the address"), 0) { k ->
                if (k == 1) ask("Seerr address", App.prefs.getString("seerr", "")!!) { t ->
                    P.edit().putString("seerr", (if (t.isEmpty() || t.startsWith("http")) t else "http://$t").trimEnd('/')).apply(); Seerr.forget()
                } else {
                    s.say("Looking for Seerr…")
                    App.io.execute { val u = Seerr.search(); App.ui.post { s.say(if (u != null) "Found Seerr at $u" else "No Seerr on this network. Type its address instead"); s.invalidate() } }
                }
            }
        },
        Opt2("Plex sign-in", { if (Plex.token.isNotEmpty() || Profile.home.isNotEmpty()) "Signed in  (press to sign out)" else "Not needed at home" }) {
            if (Plex.token.isNotEmpty() || Profile.home.isNotEmpty()) { Profile.signOut(); m.restart() } else act.push(SignInScreen(act, true))
        },
        Opt2("Rebuild search list", { "${Index.size} titles" }) { Index.rebuild(m.sections); s.say("Rebuilding in the background") },
        Opt2("Clear saved pictures", { "" }) { Img.clearDisk(); s.say("Saved pictures cleared") },
        Opt2("Check for updates", { "You have ${BuildConfig.VERSION_NAME}" }) { Update.check(s, false) },
        flip("Check for updates automatically", "autoUpdate", true),
        flip("Save crash reports", "crashReports", true),
        flip("Debug logging", "debugLog", false),
        flip("Stats for nerds", "nerdStats", false),
        Opt2("Report a problem", { val n = Logs.crashes().size; if (n == 0) "" else "Includes the last crash" }) { act.push(ReportScreen(act)) },
        Opt2("View logs", { val n = Logs.crashes().size; if (n == 0) "No crashes" else if (n == 1) "1 crash report" else "$n crash reports" }) { act.push(LogScreen(act)) },
        Opt2("About", { "Vybe ${BuildConfig.VERSION_NAME}" }) { act.push(AboutScreen(act)) },
        Opt2("Guide", { "How to use Vybe" }) { act.startActivity(android.content.Intent(act, GuideActivity::class.java)) })

    // ---- Customise helpers
    private fun onOff(b: Boolean) = if (b) "On" else "Off"
    /** Picks the picture libraries the Settings PIN guards; a PIN is set first if there isn't one. */
    private fun lockLibs(at: Int = 0) {
        val libs = m.sections.filter { it.type == "photo" }
        if (libs.isEmpty()) { s.say("There are no picture libraries"); return }
        if (!Lock.on) { Lock.set(act) { lockLibs(at) }; return }
        Lock.check(act) {
            val ids = Locks.ids()
            s.openMenu("Picture libraries that need the PIN", libs.map { it.title + "	" + if (it.key in ids) "Locked" else "Open" }, at) { k ->
                val x = libs[k].key; val n = ids.toMutableSet(); if (x in n) n.remove(x) else n.add(x); Locks.set(n)
                m.relayLibs(); lockLibs(k)
            }
        }
    }
    private fun pick(title: String, l: List<String>, now: Int, ok: (Int) -> Unit) = s.openMenu(title, l, now, null, now) { k -> ok(k); s.invalidate() }
    /** The account's servers, its own and shared ones: pick which one Vybe uses. */
    private fun pickServer() {
        val acct = Profile.home
        if (acct.isEmpty()) { s.say("Sign in to Plex first (People, Plex sign-in)"); return }
        s.say("Looking for your servers…")
        App.io.execute {
            val l = try { Find.servers(acct) } catch (_: Exception) { emptyList() }
            App.ui.post {
                if (l.isEmpty()) { s.say("No servers found for this account"); return@post }
                val now = l.indexOfFirst { r -> r.uris.any { it.trimEnd('/') == Plex.base } }.coerceAtLeast(0)
                s.openMenu("Plex server", l.map { it.name + if (it.owned) "" else "\tshared" }, now, null, now) { k ->
                    s.say("Connecting to ${l[k].name}…")
                    App.io.execute { val ok = Find.connect(l[k], acct); App.ui.post { if (ok) { act.main.restart(); s.say("Now using ${l[k].name}") } else s.say("Can't reach ${l[k].name} just now") } }
                }
            }
        }
    }
    private fun restartSoon(what: String = "size") { s.say("Restarting Vybe to use the new $what…"); App.ui.postDelayed({ Share.restart(act) }, 1200) }

    /** Classic sets several Look settings at once and keeps the old ones, so going back to Vybe puts them back. */
    private fun setStyle(k: Int) {
        val e = P.edit()
        if (k == 1) {
            App.prefs.edit().putString("styleSaved", listOf(P.getInt("accent", 0), Opt.background, Opt.banner, if (Opt.iconButtons) 1 else 0, Opt.cwLook).joinToString(",")).apply()
            e.putInt("accent", Kit.ACCENTS.indexOfFirst { it.first == "Gold" }.coerceAtLeast(0)).putInt("background", 0).putInt("banner", 2).putBoolean("iconButtons", true).putInt("cwLook", 0)
        } else {
            val v = (App.prefs.getString("styleSaved", "") ?: "").split(",").mapNotNull { it.toIntOrNull() }
            if (v.size == 5) e.putInt("accent", v[0]).putInt("background", v[1]).putInt("banner", v[2]).putBoolean("iconButtons", v[3] == 1).putInt("cwLook", v[4])
        }
        e.commit()
        App.prefs.edit().putInt("style", k).commit()
        restartSoon("style")
    }
    private fun marks() {
        val keys = listOf("bWatched" to "Watched ticks", "bCount" to "Unwatched episode counts", "bProgress" to "Progress bars", "bNew" to "NEW on fresh episodes")
        val vals = listOf(Opt.bWatched, Opt.bCount, Opt.bProgress, Opt.bNew)
        s.openMenu("On posters\tOK switches each one", keys.mapIndexed { i, k -> "${k.second}\t${onOff(vals[i])}" }, 0) { k -> P.edit().putBoolean(keys[k].first, !vals[k]).apply(); marks() }
    }
    private fun startName(): String = when (val v = Opt.startPage) { "home" -> "Home"; "last" -> "Where I left off"; else -> m.sections.firstOrNull { it.key == v }?.title ?: "Home" }
    private fun startMenu() {
        val libs = m.sections.filter { it.type == "movie" || it.type == "show" || it.type == "artist" }
        val l = listOf("Home", "Where I left off") + libs.map { it.title }
        val v = listOf("home", "last") + libs.map { it.key }
        val now = v.indexOf(Opt.startPage).coerceAtLeast(0)
        pick("Start page", l, now) { k -> P.edit().putString("startPage", v[k]).apply() }
    }
    private fun subLook() {
        val l = listOf("Colour\t${SUBCOL[Opt.subColour]}  ›", "Height\t${SUBPOS[Opt.subPos]}  ›", "Size\t${listOf("Small", "Medium", "Large")[Opt.subSize]}  ›", "Dark box behind\t${onOff(Opt.subBox)}")
        s.openMenu("Subtitle look", l, 0) { k -> when (k) {
            0 -> s.openMenu("Subtitle colour", SUBCOL, Opt.subColour, { subLook() }, Opt.subColour) { P.edit().putInt("subColour", it).apply(); subLook() }
            1 -> s.openMenu("Subtitle height", SUBPOS, Opt.subPos, { subLook() }, Opt.subPos) { P.edit().putInt("subPos", it).apply(); subLook() }
            2 -> s.openMenu("Subtitle size", listOf("Small", "Medium", "Large"), Opt.subSize, { subLook() }, Opt.subSize) { P.edit().putInt("subSize", it).apply(); subLook() }
            else -> { P.edit().putBoolean("subBox", !Opt.subBox).apply(); subLook() }
        } }
    }
    private fun languages() {
        val l = listOf("Sound\t${LANGS.firstOrNull { it.second == Opt.audioLang }?.first ?: "Plex's choice"}  ›", "Subtitles\t${if (Opt.subLang == "off") "Off" else LANGS.firstOrNull { it.second == Opt.subLang }?.first ?: "Plex's choice"}  ›")
        s.openMenu("Languages\tUsed unless a show has its own remembered choice", l, 0) { k ->
            if (k == 0) { val o = listOf("Plex's choice" to "") + LANGS; val now = o.indexOfFirst { it.second == Opt.audioLang }.coerceAtLeast(0)
                s.openMenu("Sound language", o.map { it.first }, now, { languages() }, now) { P.edit().putString("audioLang", o[it].second).apply(); languages() } }
            else { val o = listOf("Plex's choice" to "", "Off" to "off") + LANGS; val now = o.indexOfFirst { it.second == Opt.subLang }.coerceAtLeast(0)
                s.openMenu("Subtitle language", o.map { it.first }, now, { languages() }, now) { P.edit().putString("subLang", o[it].second).apply(); languages() } }
        }
    }
    private fun playerBtns() {
        val ids = listOf("Subs" to "Subtitles", "Audio" to "Sound", "Prev" to "Previous", "Next" to "Next")
        val off = Opt.hiddenBtns
        s.openMenu("Player buttons\tPlay and More are always there", ids.map { "${it.second}\t${if (it.first in off) "Hidden" else "Shown"}" }, 0) { k ->
            val n = if (ids[k].first in off) off - ids[k].first else off + ids[k].first
            P.edit().putString("hiddenBtns", n.joinToString(",")).apply(); playerBtns()
        }
    }
    private fun saverMenu() {
        val l = listOf("Style\t${SAVERS[Opt.saver]}  ›", "Starts after\t${Opt.saverMins} minutes  ›")
        s.openMenu("Screensaver\tWhile a film is paused", l, 0) { k ->
            if (k == 0) s.openMenu("Screensaver", SAVERS, Opt.saver, { saverMenu() }, Opt.saver) { P.edit().putInt("saver", it).apply(); saverMenu() }
            else { val o = listOf(2, 5, 10, 20); val now = o.indexOf(Opt.saverMins).coerceAtLeast(0)
                s.openMenu("Screensaver starts after", o.map { "$it minutes" }, now, { saverMenu() }, now) { P.edit().putInt("saverMins", o[it]).apply(); saverMenu() } }
        }
    }
    private fun askCode() {
        val t = EditText(act).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "4-digit code" }
        AlertDialog.Builder(act).setTitle("Code shown on the other TV").setView(t).setPositiveButton("Get settings") { _, _ ->
            val code = t.text.toString().trim()
            s.say("Looking for the other TV…")
            Share.fetch(code) { n, err -> if (n < 0) s.say(err) else { s.say("Copied $n settings. Restarting…"); App.ui.postDelayed({ Share.restart(act) }, 1500) } }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun ask(title: String, now: String, ok: (String) -> Unit) {
        val t = EditText(act).apply { setText(now); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        AlertDialog.Builder(act).setTitle(title).setView(t).setPositiveButton("Save") { _, _ -> ok(t.text.toString().trim()) }.setNegativeButton("Cancel", null).show()
    }

    /** What each setting does, shown beside the list for the one highlighted. */
    private val about = mapOf(
        "Control from your phone" to "Vybe shows up as a player in the Plex app on your phone (the cast button). Pick a film on the phone to play it here, then pause, skip and move about from the phone. Only works on your home network.",
        "Plex server" to "Which server Vybe uses: your own, or one someone has shared with your Plex account. Vybe also keeps the server's other addresses and switches to one by itself if the usual one stops answering.",
        "Lock Settings with a PIN" to "Asks for a PIN before Settings opens (and, if you choose, before switching user), so children can't change things. Asked once each time Vybe is opened.",
        "Dolby and DTS sound" to "Normally Dolby and DTS go to your TV or soundbar untouched. If yours struggles with some of them (no sound, crackles, drop-outs), decode them on the stick instead. Night mode and Clearer voices do this anyway while they're on.",
        "Style" to "Vybe is the usual look. Classic uses lighter grey with gold highlights, a white outline on the chosen poster, artwork behind pages, Home without the big banner, and icon buttons. Going back to Vybe puts your own choices back. Vybe restarts to change it.",
        "Text size" to "Makes all the writing smaller or larger, for reading from further away. Vybe restarts to change it.",
        "Poster size" to "How big posters are: small fits 8 across a library, normal 7, large 6. Vybe restarts to change it.",
        "On posters" to "Choose which marks appear on posters: watched ticks, how many episodes are left, progress bars and NEW labels.",
        "Scores (IMDb, Rotten Tomatoes)" to "Show or hide the IMDb, Rotten Tomatoes and TMDB scores on film pages and Home.",
        "Background" to "What's behind the pages: the title's artwork, a plain dark colour, or pure black (best for OLED TVs).",
        "Home banner" to "The big area at the top of Home with the highlighted title's name and story. Small shows just the name; Off gives more room for rows.",
        "Seasonal films on Home" to "A row of Christmas films from 1 to 26 December, Halloween films in October and Valentine's films from 1 to 14 February. Vybe uses a collection named after the holiday if your server has one, plus films with the holiday in their title (Valentine's adds the best-rated romance films). Off to begin with.",
        "Start page" to "Where Vybe opens: Home, the page you were last on, or a library of your choice.",
        "Subtitle look" to "Subtitle colour, how high they sit on the screen, their size, and a dark box behind them.",
        "Languages" to "The sound and subtitle language you prefer. Used unless a show already has a language you picked while watching it.",
        "Player buttons" to "Choose which buttons appear on the bar while playing. Play and More are always there.",
        "Left and Right jump" to "How far one press of Left or Right moves while playing. Holding it still speeds up.",
        "☰ while playing opens" to "What the ☰ button on the remote opens during a film: the More menu, subtitles, or sound.",
        "Screensaver" to "What shows when a film has been paused a while, and after how long: drifting artwork, just the clock, or nothing.",
        "Separate settings for each person" to "Lets each person on your Plex Home keep their own colours, subtitles, languages and other choices. Anyone who hasn't changed something gets the shared setting.",
        "Send settings to another TV" to "Shows a code so another TV with Vybe on the same network can copy these settings. Sign-in and saved PINs are never sent.",
        "Get settings from another TV" to "Copies the settings from another TV with Vybe on the same network. Choose Send on that TV first and enter its code here.",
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
        "Skip credits automatically" to "Jumps over credits by itself where Plex has marked them, and at the end of a film or a show's last episode closes the player after a countdown. The countdown to the next episode runs whenever 'Play next episode automatically' is on.",
        "Subtitle size" to "Small, medium or large subtitles.",
        "Subtitles on a dark box" to "Puts subtitles on a soft dark background, easier to read over bright scenes. Off gives white text with a black outline.",
        "Night mode" to "Evens out the sound so loud bangs don't wake the house and quiet talk is easier to hear. Also in the Sound button while playing.",
        "Clearer voices" to "Lifts the range where speech sits, so dialogue stands out from music and effects. Also in the Sound button while playing.",
        "Theme music on show pages" to "Plays a show's theme tune quietly on its page, when the server has one. Stops as soon as you play something or leave.",
        "Even out the volume" to "Plays every song at about the same loudness, using Plex's analysis of each track, so a quiet old recording and a loud new one sit together. Overall it plays a little quieter, to leave room to lift the quiet ones.",
        "Fade between songs" to "The end of each song fades out and the next fades in, instead of a hard stop between them.",
        "Song words in Now Playing" to "Shows a song's words beside the queue while music plays, in time with the song when the server has timed words.",
        "Sound delay" to "Moves the sound earlier or later if it doesn't match lips. Set it while playing from the Sound button; press here to clear it.",
        "Show the doorbell over films" to "When the doorbell rings, show who's there over whatever is playing.",
        "Doorbell link" to "Lets Home Assistant (or another home hub) ring the doorbell on this TV, for any doorbell it knows: Ring, Eufy, Reolink, Nest and more. Shows a QR code with what to paste into Home Assistant.",
        "Slideshows" to "How long each picture stays, how one changes to the next, a slow pan and zoom, music to play along, and whether videos play.",
        "Screensaver for the whole TV" to "Your pictures as the TV's screensaver, when nothing has happened for a while: favourites, On this day, or a library.",
        "Picture libraries that need the PIN" to "These picture libraries ask for the Settings PIN before they open, and their rows stay off Home until it's given. Asked once each time Vybe is opened.",
        "Libraries" to "Choose which libraries appear in the side menu and on Home, and their order.",
        "Home rows" to "Put the rows on Home back to the usual set and order.",
        "Rebuild search list" to "Search uses a list of your titles kept on the stick so it's instant. Rebuild it if something new doesn't show up.",
        "Clear saved pictures" to "Deletes the posters and pictures kept on the stick. They load again as you browse.",
        "Switch user" to "Change who's watching, so progress and Continue watching are theirs. People with a Plex PIN are asked for it.",
        "When the app opens" to "Carry on as the last person, ask who's watching each time, or always open as one person.",
        "Saved PINs" to "PINs remembered on this TV, so those people aren't asked again. Press to forget them all.",
        "Plex sign-in" to "Your Plex account, used to reach your server and switch between people. Press to sign out.",
        "Plex server address" to "The address of your Plex server. Set by itself when you sign in; change it only if it moves.",
        "Seerr address" to "Where your Seerr or Overseerr is, for requesting films and shows you don't have yet. Vybe looks for it by itself on your network; type it only if your Seerr is somewhere else, such as a web address for use away from home. You sign in to it with your Plex account, nothing extra.",
        "About" to "Version, what's new and the remote's buttons.",
        "Guide" to "The full guide to Vybe: signing in, the remote's buttons, every setting, the doorbell, and fixes for common problems. Up and Down scroll, Back closes.",
        "Check for updates" to "Looks for a newer Vybe on its GitHub page and offers to install it. Android asks you to confirm.",
        "Check for updates automatically" to "Looks once a day when the app opens and tells you if there's a newer version. Nothing else is sent.",
        "Save crash reports" to "If Vybe ever closes by itself, keep a note of what went wrong. Kept on this TV only; see View logs.",
        "Stats for nerds" to "While playing, shows the technical details in the top corner: direct play or converted, codecs, resolution, frame rate, HDR, decoders, dropped frames, buffer and download speed. Also in the player's More menu.",
        "Debug logging" to "Keep a detailed record of what the app does, to help track down a problem. Leave off normally.",
        "View logs" to "Read the crash reports and the log on screen. Press ☰ there to delete them.",
        "Report a problem" to "Shows a QR code. Scan it with your phone to open a new issue on Vybe's GitHub page, with any crash already filled in. You see everything before it's sent, and server addresses, sign-in details and file names are taken out.")

    /** Categories down the left; the chosen one's settings in the middle; the highlighted setting explained on the right. */
    private val groups = listOf(
        "Look" to listOf("Style", "Text size", "Poster size", "On posters", "Scores (IMDb, Rotten Tomatoes)", "Highlight colour", "Background", "Buttons on film and show pages", "24-hour clock", "Screensaver"),
        "Home & libraries" to listOf("Start page", "Home banner", "Seasonal films on Home", "Continue watching shows", "Continue watching titles", "Libraries", "Home rows", "Rebuild search list", "Clear saved pictures"),
        "Playing" to listOf("Match the TV to each film's frame rate", "Play next episode automatically", "Countdown before the next episode", "Ask if you're still watching after 3 episodes", "Skip intros automatically", "Skip credits automatically", "Theme music on show pages"),
        "Player controls" to listOf("Player buttons", "Left and Right jump", "☰ while playing opens", "Stats for nerds"),
        "Subtitles & sound" to listOf("Subtitle look", "Languages", "Subtitle size", "Subtitles on a dark box", "Sound delay", "Dolby and DTS sound", "Night mode", "Clearer voices"),
        "Music" to listOf("Even out the volume", "Fade between songs", "Song words in Now Playing"),
        "Pictures" to listOf("Slideshows", "Screensaver for the whole TV", "Picture libraries that need the PIN"),
        "People" to listOf("Switch user", "When the app opens", "Saved PINs", "Separate settings for each person", "Lock Settings with a PIN", "Plex sign-in"),
        "Phone, doorbell & other TVs" to listOf("Control from your phone", "Show the doorbell over films", "Doorbell link", "Send settings to another TV", "Get settings from another TV"),
        "Server" to listOf("Plex server", "Plex server address", "Seerr address"),
        "Updates & help" to listOf("About", "Guide", "Check for updates", "Check for updates automatically", "Save crash reports", "Debug logging", "View logs", "Report a problem"))
    private val blurb = mapOf(
        "Look" to "Sizes, posters, colours, the background and the clock: how Vybe looks.",
        "Home & libraries" to "Where Vybe opens, the Home banner and rows, Continue watching, and which libraries you see.",
        "Playing" to "What happens while a film or episode plays.",
        "Player controls" to "The buttons and keys while something plays, and the technical details for the curious.",
        "Subtitles & sound" to "How subtitles look, which languages you prefer, keeping the sound in step, and evening out loud and quiet parts.",
        "Music" to "How music sounds from one song to the next, and the song words.",
        "Pictures" to "Slideshows, your pictures as the TV's screensaver, and locking private picture libraries.",
        "People" to "Who's watching, their PINs and own settings, and signing in to Plex.",
        "Phone, doorbell & other TVs" to "Control Vybe from the Plex app on your phone, the doorbell from Home Assistant, and copying settings between TVs.",
        "Server" to "Where your Plex and Seerr servers are.",
        "Updates & help" to "The version you have and what's new, the guide, new versions of Vybe, crash reports and logs.")
    private val cats: List<Pair<String, List<Opt2>>>
    init {
        val used = HashSet<String>()
        val l = groups.map { (h, names) -> h to names.mapNotNull { n -> opts.firstOrNull { it.name == n } }.also { g -> g.forEach { used.add(it.name) } } }.filter { it.second.isNotEmpty() }.toMutableList()
        val rest = opts.filter { it.name !in used }
        if (rest.isNotEmpty()) l.add(l.size - 1, "More" to rest)   // anything not grouped still shows
        cats = l
    }
    private var zone = 0; private var cat = 0
    private val selIn = HashMap<Int, Int>()
    private val rowsNow get() = cats[cat].second
    private var descFor = ""; private var desc: android.text.StaticLayout? = null; private var descHead: android.text.StaticLayout? = null
    private companion object { const val CX = 72f; const val CW = 380f; const val RX = 492f; const val RW = 900f; const val DX = 1432f; const val RH = 88f; const val TOP = 150f }

    private fun aim() {
        if (narrow) { val n = if (zone == 0) cats.size else rowsNow.size + 4; val at = if (zone == 0) cat else sel
            sy.to = (at * RH - Kit.H / 2 + 300).coerceIn(0f, (n * RH + 250 - Kit.H).coerceAtLeast(0f)); return }
        val n = rowsNow.size
        sy.to = (sel * RH - 420f).coerceIn(0f, (n * RH + TOP + 40 - Kit.H).coerceAtLeast(0f))
    }

    /** Upright phones: one pane at a time, the categories, then the chosen category full width with its explanation below. */
    private val narrow get() = Kit.W < 1600f

    private fun drawNarrow(c: Canvas, focused: Boolean) {
        val x = Kit.M; val w = Kit.W - 2 * Kit.M
        if (zone == 0) {
            cats.forEachIndexed { i, (h, _) ->
                val y = 140f + i * RH - sy.v; val on = focused && i == cat
                CanvasScreen.hit(c, x, y, w, 76f) { if (cat != i) { selIn[cat] = sel; cat = i; sel = selIn[i] ?: 0 }; s.act.press(KeyEvent.KEYCODE_DPAD_CENTER) }
                Kit.round(c, x, y, w, 76f, 16f, if (on) Kit.LIME else Kit.SURF)
                c.drawText(h, x + 34, y + 48, if (on) Kit.btnOn else Kit.btn)
                c.drawText("›", x + w - 50, y + 50, if (on) Kit.btnOn else Kit.bodyDim)
            }
            return
        }
        CanvasScreen.hit(c, x - 20, 100f - sy.v, w, 70f) { zone = 0; sy.jump(0f) }
        c.drawText("‹  " + cats[cat].first, x, 150f - sy.v, Kit.head)
        var bottom = 0f
        rowsNow.forEachIndexed { i, o ->
            val y = 190f + i * RH - sy.v; val on = focused && i == sel; bottom = y + RH
            if (y < -RH || y > Kit.H) return@forEachIndexed
            CanvasScreen.hit(c, x, y, w, 76f) { sel = i }
            Kit.round(c, x, y, w, 76f, 16f, if (on) Kit.LIME else Kit.SURF)
            val v = Kit.cut(o.value(), Kit.btn, w * 0.42f)
            val vw = (if (on) Kit.btnOn else Kit.bodyDim).measureText(v)
            c.drawText(Kit.cut(o.name, Kit.btn, w - 68 - vw - 24), x + 34, y + 48, if (on) Kit.btnOn else Kit.btn)
            c.drawText(v, x + w - 34 - vw, y + 48, if (on) Kit.btnOn else Kit.bodyDim)
        }
        val d = about[rowsNow.getOrNull(sel)?.name ?: ""] ?: ""
        if (focused && d.isNotEmpty()) {
            if (descFor != "n" + sel + cat) { descFor = "n" + sel + cat; desc = Kit.para(d, Kit.bodyDim, w.toInt(), 8); descHead = null }
            var y = bottom + 30f
            Kit.fill.color = Kit.LIME; c.drawRoundRect(x, y, x + 40, y + 5, 3f, 3f, Kit.fill); y += 30
            desc?.let { c.save(); c.translate(x, y); it.draw(c); c.restore() }
        }
    }

    override fun draw(c: Canvas, dt: Float, now: Long, focused: Boolean): Boolean {
        val busy = sy.step(dt)
        if (narrow) { c.save(); c.clipRect(0f, 110f, Kit.W, Kit.H); drawNarrow(c, focused); c.restore(); return busy }
        // Categories
        cats.forEachIndexed { i, (h, _) ->
            val y = 140f + i * 72f; val on = focused && zone == 0 && i == cat; val here = i == cat
            CanvasScreen.hit(c, CX - 12, y, CW, 60f) { zone = 0; if (cat != i) { selIn[cat] = sel; cat = i; sel = selIn[i] ?: 0; sy.jump(0f); aim() } }
            if (on) Kit.round(c, CX - 12, y, CW, 60f, 30f, Kit.LIME) else if (here) Kit.round(c, CX - 12, y, CW, 60f, 30f, 0x1FFFFFFF)
            c.drawText(h, CX + 20, y + 40, if (on) Kit.btnOn else if (here) Kit.tabOn else Kit.tab)
        }
        // That category's settings
        c.save(); c.clipRect(RX - 20, 110f, DX - 20, Kit.H)
        c.drawText(cats[cat].first.uppercase(), RX + 4, TOP - 14 - sy.v, Kit.small)
        rowsNow.forEachIndexed { i, o ->
            val y = TOP + i * RH - sy.v; val on = focused && zone == 1 && i == sel
            if (y < 30 || y > Kit.H) return@forEachIndexed
            CanvasScreen.hit(c, RX, y, RW, 76f) { zone = 1; sel = i }
            Kit.round(c, RX, y, RW, 76f, 16f, if (on) Kit.LIME else Kit.SURF)
            val v = Kit.cut(o.value(), Kit.btn, 360f)
            val vw = (if (on) Kit.btnOn else Kit.bodyDim).measureText(v)
            c.drawText(Kit.cut(o.name, Kit.btn, RW - 68 - vw - 24), RX + 34, y + 48, if (on) Kit.btnOn else Kit.btn)
            c.drawText(v, RX + RW - 34 - vw, y + 48, if (on) Kit.btnOn else Kit.bodyDim)
        }
        c.restore()
        // Explanation on the right: the setting when in the list, the category's summary when choosing a category.
        if (focused) {
            val name = if (zone == 1) rowsNow.getOrNull(sel)?.name ?: "" else cats[cat].first
            val d = (if (zone == 1) about[name] else blurb[name]) ?: ""
            if (d.isNotEmpty()) {
                if (descFor != name + zone) { descFor = name + zone; desc = Kit.para(d, Kit.bodyDim, 400, 14); descHead = Kit.para(name, Kit.head, 400, 3) }
                var y = 184f
                Kit.fill.color = Kit.LIME; c.drawRoundRect(DX, y, DX + 40, y + 5, 3f, 3f, Kit.fill); y += 30
                descHead?.let { c.save(); c.translate(DX, y); it.draw(c); c.restore(); y += it.height + 16 }
                desc?.let { c.save(); c.translate(DX, y); it.draw(c); c.restore() }
            }
        }
        return busy
    }

    override fun back(): Boolean { if (zone == 1) { zone = 0; if (narrow) { sy.jump(0f); aim() }; s.invalidate(); return true }; return false }

    override fun key(code: Int, ev: KeyEvent): Boolean {
        if (zone == 0) when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (cat > 0) { selIn[cat] = sel; cat--; sel = selIn[cat] ?: 0; sy.jump(0f); aim() } else return false
            KeyEvent.KEYCODE_DPAD_DOWN -> if (cat < cats.size - 1) { selIn[cat] = sel; cat++; sel = selIn[cat] ?: 0; sy.jump(0f); aim() }
            KeyEvent.KEYCODE_DPAD_LEFT -> return false
            KeyEvent.KEYCODE_DPAD_RIGHT -> { zone = 1; if (narrow) { sy.jump(0f); aim() } }
            else -> { if (!CanvasScreen.isOk(code)) return false; if (ev.repeatCount == 0) { if (rowsNow.size == 1 && cats[cat].first == "About") rowsNow[0].press() else { zone = 1; if (narrow) { sy.jump(0f); aim() } } } }
        } else when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (sel > 0) sel-- else return false
            KeyEvent.KEYCODE_DPAD_DOWN -> if (sel < rowsNow.size - 1) sel++
            KeyEvent.KEYCODE_DPAD_LEFT -> { zone = 0; if (narrow) { sy.jump(0f); aim() } }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {}
            else -> { if (!CanvasScreen.isOk(code)) return false; if (ev.repeatCount == 0) rowsNow[sel].press() }
        }
        aim()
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
        "Pictures: OK zooms, Up for details, Down for the pictures either side, Play/Pause for a slideshow, ☰ for favourites and turning.",
        "While playing: Left/Right seek, Down for the control bar, Down again for the cast, Down again for chapters, ☰ for everything else.")
    /** Only what is new in this version. */
    private val news = listOf(
        "Beta: this is a test version that sits next to the normal Vybe. It has its own sign-in and settings.",
        "Actor pages show who they are: a big photo, born, age and birthplace, and the start of their life story (Up then OK to read it all). It comes from Plex's online catalogue only when you open an actor (a few KB).",
        "Cast is no longer in the player's ☰ menu: press Down while playing to reach it.",
        "Tidier look: Playlists sits with the libraries in the side menu (with its own icon), the page behind the menu is dimmed more, pages opened from the menu don't repeat their name, Search explains itself before you type, and show names on episodes drop a trailing year like \"(2024)\".",
        "My list pinned to the side menu now always matches your list (it used to keep the titles it had when you pinned it). Titles only go on when you choose Add to My list and only come off when you choose Take off My list.",
        "New playback engine (Media3 1.11). Jumps in MKV files use the video's own index points, and playback is scheduled more efficiently, which should use a little less power.",
        "Also has everything in 2.6.5: films wait for the TV's sound after a frame-rate switch (and go back to the usual rate if it never comes), and on a show's page the Cast row shows who is in the highlighted episode.")
    private val texts = news.map { Kit.para(it, Kit.body, minOf(1640, (Kit.W - 2 * Kit.M).toInt()), 4) }
    private val sy = Glide()
    private val tall: Float
    init { var y = 230f + help.size * 50f + 70; for (t in texts) y += t.height + 24; tall = y + 40 }
    override fun paint(c: Canvas, dt: Float, now: Long): Boolean {
        val busy = sy.step(dt)
        // Name and version stay put; everything under them scrolls.
        val lw = Logo.full(c, Kit.M, 98f, 54f)
        c.drawText(BuildConfig.VERSION_NAME, Kit.M + lw + 26, 152f, Kit.titleDim)
        if (sy.v > 4f) { Kit.fill.color = 0x22FFFFFF; c.drawRect(Kit.M, 186f, Kit.W - Kit.M, 188f, Kit.fill) }
        c.save(); c.clipRect(0f, 190f, Kit.W, Kit.H); c.translate(0f, -sy.v)
        help.forEachIndexed { i, l -> c.drawText(Kit.cut(l, Kit.body, Kit.W - 2 * Kit.M), Kit.M, 230f + i * 50, if (l == "Remote") Kit.head else Kit.body) }
        var y = 230f + help.size * 50f + 20
        c.drawText("What's new in ${BuildConfig.VERSION_NAME}", Kit.M, y, Kit.head); y += 50
        texts.forEach { t ->
            Kit.fill.color = Kit.LIME; c.drawCircle(Kit.M + 8, y - 9, 6f, Kit.fill)
            c.save(); c.translate(Kit.M + 36, y - 26); t.draw(c); c.restore()
            y += t.height + 24
        }
        c.restore()
        if (sy.to < tall - Kit.H) c.drawText("▼", Kit.W - Kit.M - 20, Kit.H - 40f, Kit.meta)
        return busy
    }
    override fun key(code: Int, ev: KeyEvent): Boolean {
        val max = (tall - Kit.H).coerceAtLeast(0f)
        when (code) {
            KeyEvent.KEYCODE_DPAD_DOWN -> sy.to = (sy.to + 240).coerceAtMost(max)
            KeyEvent.KEYCODE_DPAD_UP -> sy.to = (sy.to - 240).coerceAtLeast(0f)
            else -> return false
        }
        return true
    }
}
