package com.genzo.vpn.diagnostics

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small step journal in app storage. A line is written before each risky step, so after a native
 * crash the last lines show where the process died. Only step names are stored, never profile data.
 */
object Breadcrumbs {
    private const val FILE = "breadcrumbs.txt"
    private const val MAX_LINES = 400
    const val SESSION_MARKER = "=== запуск приложения"
    private val lock = Any()

    @Volatile
    private var filesDirPath: String? = null

    fun init(context: Context) {
        filesDirPath = context.applicationContext.filesDir.absolutePath
    }

    fun log(step: String) {
        val dir = filesDirPath ?: return
        val line = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date()) + " " + step
        synchronized(lock) {
            runCatching {
                val file = File(dir, FILE)
                val lines = (if (file.isFile) file.readLines() else emptyList()) + line
                file.writeText(lines.takeLast(MAX_LINES).joinToString("\n", postfix = "\n"))
            }
        }
    }

    /** Steps of the session that ended before the current launch. Empty if there is no such session. */
    fun previousSession(context: Context): String = synchronized(lock) {
        runCatching {
            val lines = File(context.applicationContext.filesDir, FILE).readLines()
            val markers = lines.indices.filter { lines[it].contains(SESSION_MARKER) }
            if (markers.size < 2) return@runCatching ""
            lines.subList(markers[markers.size - 2], markers[markers.size - 1]).takeLast(80).joinToString("\n")
        }.getOrDefault("")
    }
}
