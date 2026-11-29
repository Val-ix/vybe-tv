package io.github.valix.vybe

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.Process
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ctx = this
        prefs = getSharedPreferences("s", MODE_PRIVATE)
        Logs.install()
        Kit.accent(prefs.getInt("accent", 0))
        Plex.init()
        Img.init(filesDir)
    }

    companion object {
        lateinit var ctx: Context
        lateinit var prefs: SharedPreferences
        val ui = Handler(Looper.getMainLooper())

        private fun tf(prio: Int) = ThreadFactory { r -> Thread { Process.setThreadPriority(prio); r.run() } }
        /** API calls the screen is waiting for. */
        val io = Executors.newFixedThreadPool(4, tf(Process.THREAD_PRIORITY_DEFAULT))
        /** Playback reports, in order. */
        val report = Executors.newSingleThreadExecutor(tf(Process.THREAD_PRIORITY_BACKGROUND))
        /** Slow housekeeping that must never disturb the UI. */
        val slow = Executors.newSingleThreadExecutor(tf(Process.THREAD_PRIORITY_LOWEST))
    }
}
