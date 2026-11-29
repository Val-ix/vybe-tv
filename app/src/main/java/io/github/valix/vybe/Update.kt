package io.github.valix.vybe

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.util.JsonReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * New versions come from the app's GitHub releases (the latest release's .apk).
 * Asks GitHub only: no account details or anything about what you watch are sent.
 */
object Update {
    private const val LATEST = "https://api.github.com/repos/Val-ix/vybe-tv/releases/latest"
    class Release(val version: String, val apk: String, val notes: String)

    /** Blocking. null = could not ask. */
    fun latest(): Release? = try {
        val c = URL(LATEST).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 10000
        c.setRequestProperty("Accept", "application/vnd.github+json"); c.setRequestProperty("User-Agent", "Vybe")
        if (c.responseCode != 200) null else {
            var tag = ""; var apk = ""; var notes = ""
            JsonReader(InputStreamReader(c.inputStream)).use { r ->
                r.beginObject()
                while (r.hasNext()) when (r.nextName()) {
                    "tag_name" -> tag = r.nextString()
                    "body" -> notes = try { r.nextString() } catch (_: Exception) { r.skipValue(); "" }
                    "assets" -> { r.beginArray(); while (r.hasNext()) { r.beginObject(); while (r.hasNext()) { if (r.nextName() == "browser_download_url") { val u = r.nextString(); if (u.endsWith(".apk")) apk = u } else r.skipValue() }; r.endObject() }; r.endArray() }
                    else -> r.skipValue()
                }
            }
            Release(tag.trimStart('v', 'V'), apk, notes)
        }
    } catch (_: Exception) { null }

    /** "2.10" is newer than "2.9". */
    fun newer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }; val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) { val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }; if (p != q) return p > q }
        return false
    }

    /** Settings, Check for updates (and once a day on its own, when that's on). */
    fun check(s: CanvasScreen, quiet: Boolean) {
        if (!quiet) s.say("Checking for updates…")
        App.io.execute {
            val r = latest()
            App.prefs.edit().putLong("updChecked", System.currentTimeMillis()).apply()
            App.ui.post {
                when {
                    r == null -> if (!quiet) s.say("Can't reach the update page right now")
                    !newer(r.version, BuildConfig.VERSION_NAME) || r.apk.isEmpty() -> { App.prefs.edit().putString("updSeen", "").apply(); if (!quiet) s.say("Vybe ${BuildConfig.VERSION_NAME} is the latest") }
                    quiet -> { if (App.prefs.getString("updSeen", "") != r.version) { App.prefs.edit().putString("updSeen", r.version).apply(); s.say("Vybe ${r.version} is out: Settings, Check for updates") } }
                    else -> s.openMenu("Vybe ${r.version} is out\tYou have ${BuildConfig.VERSION_NAME}", listOf("Install it now", "Not now"), 0) { k -> if (k == 0) install(s, r) }
                }
            }
        }
    }

    /** Once a day at most, when the app opens. */
    fun daily(s: CanvasScreen) {
        if (!Opt.autoUpdate) return
        if (System.currentTimeMillis() - App.prefs.getLong("updChecked", 0) < 20 * 3600_000L) return
        check(s, true)
    }

    /** Downloads straight into Android's installer; Android then asks to confirm. */
    private fun install(s: CanvasScreen, r: Release) {
        s.say("Downloading Vybe ${r.version}…")
        App.io.execute {
            try {
                val pi = App.ctx.packageManager.packageInstaller
                val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
                pi.openSession(id).use { session ->
                    val c = URL(r.apk).openConnection() as HttpURLConnection
                    c.instanceFollowRedirects = true; c.setRequestProperty("User-Agent", "Vybe")
                    c.inputStream.use { input -> session.openWrite("vybe.apk", 0, -1).use { out -> input.copyTo(out, 64 * 1024); session.fsync(out) } }
                    val action = "io.github.valix.vybe.UPDATE"
                    App.ctx.registerReceiver(object : BroadcastReceiver() {
                        override fun onReceive(ctx: Context, i: Intent) {
                            when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -99)) {
                                PackageInstaller.STATUS_PENDING_USER_ACTION -> (i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))?.let { ask -> ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); ctx.startActivity(ask) }
                                PackageInstaller.STATUS_SUCCESS -> {}
                                else -> { App.ui.post { s.say("Update didn't install: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "cancelled")) }; try { ctx.unregisterReceiver(this) } catch (_: Exception) {} }
                            }
                        }
                    }, IntentFilter(action))
                    val p = PendingIntent.getBroadcast(App.ctx, id, Intent(action).setPackage(App.ctx.packageName), PendingIntent.FLAG_UPDATE_CURRENT)
                    session.commit(p.intentSender)
                }
                Logs.note("update ${r.version} downloaded, asking Android to install")
            } catch (e: Exception) {
                Logs.note("update failed: $e")
                App.ui.post { s.say("Couldn't download the update") }
            }
        }
    }
}
