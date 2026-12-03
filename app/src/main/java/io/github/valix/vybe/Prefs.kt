package io.github.valix.vybe

import android.content.SharedPreferences

/**
 * Settings, optionally kept separately for each person on the Plex Home (Settings → Customise →
 * Separate settings for each person). A person who hasn't changed a setting gets the shared one.
 * Sign-in, server, device and layout-plan keys are never per person.
 */
object P {
    private val PERSONAL = setOf(
        "accent", "cwLook", "cwText", "clock12", "iconButtons", "subSize", "subBox", "subColour", "subPos",
        "audioLang", "subLang", "autoSkip", "autoCredits", "autoNext", "nextWait", "stillThere",
        "night", "voices", "themeMusic", "lyrics", "slideSecs", "slideFx", "slideMove", "slideMusic", "slideMusicName", "slideVideos", "musicLevel", "musicFade", "background", "banner", "startPage",
        "bWatched", "bCount", "bProgress", "bNew", "scores", "hiddenBtns", "jump", "menuKey", "saver", "saverMins")
    val separate get() = App.prefs.getBoolean("perPerson", false)
    fun k(key: String): String = if (separate && key in PERSONAL && Profile.uuid.isNotEmpty()) "$key@${Profile.uuid}" else key

    fun getBoolean(key: String, d: Boolean): Boolean { val m = k(key); return if (m != key && App.prefs.contains(m)) App.prefs.getBoolean(m, d) else App.prefs.getBoolean(key, d) }
    fun getInt(key: String, d: Int): Int { val m = k(key); return if (m != key && App.prefs.contains(m)) App.prefs.getInt(m, d) else App.prefs.getInt(key, d) }
    fun getString(key: String, d: String): String { val m = k(key); return (if (m != key && App.prefs.contains(m)) App.prefs.getString(m, d) else App.prefs.getString(key, d)) ?: d }

    /** Writes go to the person's own copy when settings are kept per person. */
    fun edit(): SharedPreferences.Editor = Ed(App.prefs.edit())
    private class Ed(private val e: SharedPreferences.Editor) : SharedPreferences.Editor by e {
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor { e.putBoolean(k(key), value); return this }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor { e.putInt(k(key), value); return this }
        override fun putString(key: String, value: String?): SharedPreferences.Editor { e.putString(k(key), value); return this }
        override fun remove(key: String): SharedPreferences.Editor { e.remove(k(key)); return this }
    }
}
