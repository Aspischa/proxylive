package com.genzo.vpn.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A human-readable diagnostic report; [timestamp] is null for reports that are not from the system. */
data class ExitReport(val timestamp: Long?, val text: String)

/**
 * Reads the system's record of abnormal process exits (Java crash, native crash, ANR).
 * Available on Android 11+ (API 30). The native trace is cleaned of binary bytes and limited in size;
 * URIs and secrets are redacted before display.
 */
object ExitDiagnostics {
    private const val PREFS = "genzo_diagnostics"
    private const val KEY_LAST_SEEN = "last_seen_exit_ts"
    private const val MAX_TRACE_BYTES = 200_000
    private const val MAX_TRACE_CHARS = 60_000
    private const val SYMBOLS = ".,:;()[]{}<>_-+*/\\=#@!?'\"%&|~^$"

    /** Returns the newest abnormal exit that has not been dismissed yet, or null. */
    fun newestUnseenAbnormalExit(context: Context): ExitReport? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val lastSeen = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_SEEN, 0L)
        val manager = context.getSystemService(ActivityManager::class.java) ?: return null
        val newest = manager.getHistoricalProcessExitReasons(context.packageName, 0, 10)
            .filter { it.timestamp > lastSeen && isAbnormal(it.reason) }
            .maxByOrNull { it.timestamp } ?: return null
        return ExitReport(newest.timestamp, describe(context, newest))
    }

    /** Remembers that the report with [timestamp] has been shown, so it is not displayed again. */
    fun markSeen(context: Context, timestamp: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_SEEN, timestamp)
            .apply()
    }

    private fun isAbnormal(reason: Int): Boolean =
        reason == ApplicationExitInfo.REASON_CRASH ||
            reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
            reason == ApplicationExitInfo.REASON_ANR

    private fun reasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH (исключение Java)"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE (нативный сбой, libbox или система)"
        ApplicationExitInfo.REASON_ANR -> "ANR (приложение не отвечало)"
        else -> "код $reason"
    }

    private fun describe(context: Context, info: ApplicationExitInfo): String {
        val time = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.US).format(Date(info.timestamp))
        val description = redact(info.description.orEmpty()).take(300)
        val trace = readTrace(info)
        val steps = Breadcrumbs.previousSession(context)
        return buildString {
            appendLine("Причина: ${reasonName(info.reason)}")
            appendLine("Время: $time")
            if (description.isNotBlank()) appendLine("Описание: $description")
            if (steps.isNotBlank()) {
                appendLine("Последние шаги перед сбоем:")
                appendLine(steps)
            }
            if (trace.isNotBlank()) {
                appendLine("Трассировка:")
                append(trace)
            }
        }.trim()
    }

    private fun readTrace(info: ApplicationExitInfo): String = runCatching {
        info.traceInputStream?.use { stream ->
            val buffer = ByteArray(MAX_TRACE_BYTES)
            var total = 0
            while (total < buffer.size) {
                val read = stream.read(buffer, total, buffer.size - total)
                if (read < 0) break
                total += read
            }
            redact(printable(String(buffer, 0, total, Charsets.UTF_8))).take(MAX_TRACE_CHARS)
        }
    }.getOrNull().orEmpty()

    /** Drops binary tombstone bytes, keeping letters, digits, whitespace and common symbols. */
    private fun printable(text: String): String = buildString {
        for (ch in text) {
            if (ch == '\n' || ch.isLetterOrDigit() || ch.isWhitespace() || ch in SYMBOLS) append(ch)
        }
    }

    private fun redact(text: String): String =
        text.replace(Regex("[a-zA-Z][a-zA-Z0-9+.-]*://\\S+"), "[URL скрыт]")
            .replace(Regex("(?i)(password|uuid|token|secret|key)\\s*[:=]\\s*\\S+"), "$1=[скрыто]")
}
