package com.genzo.vpn

import android.app.Application
import com.genzo.vpn.core.sanitizeCoreError
import com.genzo.vpn.work.SourceUpdateWorker
import java.io.File

class GenzoApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        com.genzo.vpn.diagnostics.Breadcrumbs.init(this)
        com.genzo.vpn.diagnostics.Breadcrumbs.log(com.genzo.vpn.diagnostics.Breadcrumbs.SESSION_MARKER)
        installCrashRecorder()
        SourceUpdateWorker.schedule(this)
    }

    /**
     * Records the last uncaught JVM exception (class, sanitized message and top frames)
     * so it can be shown on the next launch. Secrets and URIs are removed by sanitizeCoreError.
     */
    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val frames = error.stackTrace.take(6).joinToString("\n") { "at $it" }
                val text = "${error.javaClass.simpleName}: ${sanitizeCoreError(error)}\n$frames"
                File(filesDir, CRASH_FILE).writeText(text.take(1200))
            }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        const val CRASH_FILE = "last_crash.txt"
    }
}
