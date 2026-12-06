package com.companion.space.core.security

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.OffsetDateTime

/**
 * Captures uncaught crashes locally into `filesDir/last_crash_report.txt` while strictly
 * redacting any tokens, bearer headers, private IPs, or exact coordinates.
 */
object CrashReportStore {

    private const val CRASH_FILE_NAME = "last_crash_report.txt"
    private const val MAX_STACK_CHARS = 6000

    private val TOKEN_REGEX = Regex("""(Bearer\s+\S+|token=[^&\s]+|[A-Za-z0-9_\-]{32,})""", RegexOption.IGNORE_CASE)
    private val IPV4_REGEX = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}\b""")
    private val COORD_REGEX = Regex("""-?\d{1,3}\.\d{4,}""")

    fun installUncaughtHandler(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                writeCrashReport(appContext, thread.name, throwable)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun writeCrashReport(context: Context, threadName: String, throwable: Throwable) {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val rawStack = sw.toString().take(MAX_STACK_CHARS)
        val sanitizedStack = sanitize(rawStack)
        val report = buildString {
            appendLine("=== 陪伴空间 · 本地异常记录（已自动脱敏）===")
            appendLine("时间：${OffsetDateTime.now()}")
            appendLine("线程：$threadName")
            appendLine("系统：Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("异常：${throwable.javaClass.name}: ${sanitize(throwable.message.orEmpty())}")
            appendLine()
            append(sanitizedStack)
        }
        File(context.filesDir, CRASH_FILE_NAME).writeText(report, Charsets.UTF_8)
    }

    fun readLastCrashReport(context: Context): String? {
        val file = File(context.filesDir, CRASH_FILE_NAME)
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching { file.readText(Charsets.UTF_8).trim().takeIf { it.isNotBlank() } }.getOrNull()
    }

    fun clearLastCrashReport(context: Context) {
        runCatching { File(context.filesDir, CRASH_FILE_NAME).delete() }
    }

    fun sanitize(raw: String): String = raw
        .replace(TOKEN_REGEX, "[已脱敏凭证]")
        .replace(IPV4_REGEX, "[已脱敏IP]")
        .replace(COORD_REGEX, "[已脱敏坐标]")
}
