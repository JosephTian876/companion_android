package com.companion.space.core.security

import android.content.Context
import android.os.Build
import java.io.File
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

    private const val HEADER = "陪伴空间 · 异常摘要"

    fun writeCrashReport(context: Context, threadName: String, throwable: Throwable) {
        // Exception messages, full thread names, file paths and URLs can contain private content.
        val report = buildString {
            appendLine(HEADER)
            appendLine(OffsetDateTime.now().toString())
            appendLine("Android API " + Build.VERSION.SDK_INT)
            appendLine(if (threadName == "main") "主线程" else "后台线程")
            appendLine(throwable.javaClass.name)
            throwable.stackTrace.asSequence()
                .filter { it.className.startsWith("com.companion.space.") }
                .take(40)
                .forEach { appendLine(it.className + "." + it.methodName + " · " + it.lineNumber) }
        }
        File(context.filesDir, CRASH_FILE_NAME).writeText(report.take(MAX_STACK_CHARS), Charsets.UTF_8)
    }

    fun readLastCrashReport(context: Context): String? = runCatching {
        val file = File(context.filesDir, CRASH_FILE_NAME)
        if (!file.isFile) return null
        file.bufferedReader().use { reader ->
            val text = buildString {
                repeat(MAX_STACK_CHARS) {
                    val ch = reader.read()
                    if (ch < 0) return@buildString
                    append(ch.toChar())
                }
            }
            if (!text.startsWith(HEADER + "\n")) return "旧版异常记录可能包含个人数据，已隐藏详情。"
            text.trim().takeIf(String::isNotBlank)
        }
    }.getOrNull()

    fun clearLastCrashReport(context: Context, expected: String): Boolean = runCatching {
        val file = File(context.filesDir, CRASH_FILE_NAME)
        !file.exists() || (readLastCrashReport(context) == expected && file.delete())
    }.getOrDefault(false)

    fun sanitize(raw: String): String = raw
        .replace(TOKEN_REGEX, "[已脱敏凭证]")
        .replace(IPV4_REGEX, "[已脱敏IP]")
        .replace(COORD_REGEX, "[已脱敏坐标]")
}
