package io.github.valix.vybe

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Fire TV's home-screen picture for a sideloaded app is made by the Amazon Appstore only when the app is
 * first installed; an update over the top leaves it blank. The Appstore also listens for Amazon's own
 * "package added" message, so after every update Vybe sends that and the picture comes back.
 */
object Tile {
    fun redo(c: Context) {
        if (!c.packageManager.hasSystemFeature("amazon.hardware.fire_tv")) return
        try {
            c.sendBroadcast(Intent("com.amazon.tv.action.PACKAGE_ADDED", Uri.parse("package:" + c.packageName))
                .setComponent(ComponentName("com.amazon.venezia", "com.amazon.mas.client.apps.AppManagerBroadcastReceiver")))
        } catch (_: Exception) {}
    }

    /** Once per version, at start: covers updates whose "replaced" message didn't reach us. */
    fun check(c: Context) {
        val v = BuildConfig.VERSION_CODE
        if (App.prefs.getInt("tileFor", 0) == v) return
        redo(c); App.prefs.edit().putInt("tileFor", v).apply()
    }
}

/** Android tells Vybe when it has just been updated. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) Tile.redo(c) }
}
