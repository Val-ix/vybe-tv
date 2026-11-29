package io.github.valix.vybe

import android.app.Activity
import android.content.Context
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
     * Asks for display mode [id], then runs [go] once the TV has switched and had a moment to settle
     * (so the sound starts cleanly), or after a few seconds if it never reports back.
     */
    fun switch(act: Activity, id: Int, go: () -> Unit) {
        val dm = act.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        var done = false
        lateinit var l: DisplayManager.DisplayListener
        fun finish(settle: Long) {
            if (done) return; done = true
            dm.unregisterDisplayListener(l)
            App.ui.postDelayed({ go() }, settle)
        }
        l = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(d: Int) {}
            override fun onDisplayRemoved(d: Int) {}
            override fun onDisplayChanged(d: Int) { if (d == Display.DEFAULT_DISPLAY && act.windowManager.defaultDisplay.mode.modeId == id) finish(1500) }
        }
        dm.registerDisplayListener(l, App.ui)
        act.window.attributes = act.window.attributes.apply { preferredDisplayModeId = id }
        App.ui.postDelayed({ finish(0) }, 5000)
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
