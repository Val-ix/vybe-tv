package io.github.valix.vybe

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.hardware.display.DisplayManager
import android.view.Display
import kotlin.math.abs

/**
 * Frame-rate matching: switches the TV to a refresh rate that fits the film (23.976, 24, 25, 29.97…),
 * keeping the current resolution, and back again afterwards. Works from Android 6 (Fire OS 6+).
 */
object Rate {
    /** The display mode with today's size whose refresh rate fits [fps] (same, or double), or 0 if none or already in use. */
    fun pick(act: Activity, fps: Float): Int {
        if (fps < 10f) return 0
        val d = act.windowManager.defaultDisplay; val cur = d.mode
        val same = d.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
        fun fits(r: Float, k: Int) = abs(r - fps * k) < 0.015f * k
        val m = same.firstOrNull { fits(it.refreshRate, 1) } ?: same.firstOrNull { fits(it.refreshRate, 2) } ?: return 0
        return if (fits(cur.refreshRate, 1) || m.modeId == cur.modeId) 0 else m.modeId
    }

    /**
     * Asks for display mode [id], then runs [go] once the TV has switched and its sound link is back.
     * A mode change drops HDMI audio for ~1.5–2 s on the Fire stick; starting before it returns can
     * leave the film playing with no sound, so after the switch this waits for the HDMI audio
     * "plugged" broadcast (plus a short settle). Gives up waiting after 6 s in all.
     */
    fun switch(act: Activity, id: Int, go: () -> Unit) {
        val dm = act.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val asked = android.os.SystemClock.uptimeMillis()
        var done = false; var switched = 0L; var dropped = false; var back = false
        lateinit var l: DisplayManager.DisplayListener
        lateinit var r: BroadcastReceiver
        fun finish(settle: Long, why: String) {
            if (done) return; done = true
            dm.unregisterDisplayListener(l)
            try { act.unregisterReceiver(r) } catch (_: Exception) {}
            Logs.note("rate switch: $why after ${android.os.SystemClock.uptimeMillis() - asked} ms, start in $settle ms")
            App.ui.postDelayed({ go() }, settle)
        }
        // Once the mode has changed: start when sound is back, or after 2 s if it never dropped.
        fun check() {
            if (done || switched == 0L) return
            if (back) finish(600, "sound back")
            else if (!dropped && android.os.SystemClock.uptimeMillis() - switched >= 2000) finish(0, "sound never dropped")
        }
        r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (isInitialStickyBroadcast) return
                val on = i.getIntExtra(AudioManager.EXTRA_AUDIO_PLUG_STATE, 0) == 1
                if (!on) { dropped = true; back = false } else if (dropped || switched > 0) back = true
                check()
            }
        }
        l = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(d: Int) {}
            override fun onDisplayRemoved(d: Int) {}
            override fun onDisplayChanged(d: Int) {
                if (d == Display.DEFAULT_DISPLAY && switched == 0L && act.windowManager.defaultDisplay.mode.modeId == id) {
                    switched = android.os.SystemClock.uptimeMillis()
                    App.ui.postDelayed({ check() }, 2000)
                }
            }
        }
        act.registerReceiver(r, IntentFilter(AudioManager.ACTION_HDMI_AUDIO_PLUG))
        dm.registerDisplayListener(l, App.ui)
        act.window.attributes = act.window.attributes.apply { preferredDisplayModeId = id }
        App.ui.postDelayed({ finish(0, "timed out") }, 6000)
    }

    /**
     * Fire TV only lets apps see the film rates (23.976, 24, 25, 30 Hz) when its own
     * "Match Original Frame Rate" setting is on; until then only 50/60 Hz modes are listed.
     */
    fun hidden(act: Activity): Boolean {
        val d = act.windowManager.defaultDisplay; val cur = d.mode
        return d.supportedModes.none { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight && it.refreshRate < 49f }
    }

    /** Back to the TV's usual mode. */
    fun reset(act: Activity) {
        if (act.window.attributes.preferredDisplayModeId != 0) act.window.attributes = act.window.attributes.apply { preferredDisplayModeId = 0 }
    }
}
