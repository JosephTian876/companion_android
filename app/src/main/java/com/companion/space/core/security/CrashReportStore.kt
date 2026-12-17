package com.companion.space.core.security

import android.content.Context
import android.os.Build
import com.companion.space.BuildConfig
import java.io.File
import java.time.OffsetDateTime

/**
 * Captures uncaught crashes locally into `filesDir/last_crash_report.txt` with app version,
 * Android SDK metadata, and a sanitized `throwable.cause` chain suitable for R8 retrace while
 * strictly redacting tokens, URLs, file paths, emails, IPs, coordinates, and payload dumps.
 */
object CrashReportStore {

    private const val CRASH_FILE_NAME = "last_crash_report.txt"
    private const val MAX_STACK_CHARS = 6000
    private const val MAX_CAUSE_DEPTH = 6
    private const val MAX_MESSAGE_CHARS = 160
    private const val TOP_LEAD_FRAMES = 16
    private const val TOP_APP_FRAMES = 32
    private const val CAUSE_LEAD_FRAMES = 10
    private const val CAUSE_APP_FRAMES = 16

    private val FRAMEWORK_PACKAGE_PREFIXES = listOf(
        "android.",
        "androidx.",
        "com.android.",
        "com.google.android.",
        "java.",
        "javax.",
        "sun.",
        "dalvik.",
        "libcore.",
        "kotlin.",
        "kotlinx.",
        "org.jetbrains.",
        "okhttp3.",
        "okio.",
        "coil.",
    )

    internal fun isAppOrRetraceableFrame(className: String): Boolean {
        if (className.startsWith("com.companion.space.")) return true
        return FRAMEWORK_PACKAGE_PREFIXES.none { className.startsWith(it) }
    }

    private val URL_REGEX = Regex("""(?:https?|wss?|content|file|companion)://[^\s"'<>)\]]+""", RegexOption.IGNORE_CASE)
    private val SECRET_KV_REGEX = Regex(
        """\b(?:token|secret|password|passwd|api[_-]?key|session|cookie|auth|code)\s*[=:]\s*[^\s&;,"')]+""",
        RegexOption.IGNORE_CASE,
    )
    private val TOKEN_REGEX = Regex("""((?:Bearer|Basic)\s+\S+|[A-Za-z0-9_\-]{32,})""", RegexOption.IGNORE_CASE)
    private val EMAIL_REGEX = Regex("""\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}\b""")
    private val UNIX_PATH_REGEX = Regex("""/(?:data|storage|sdcard|Users|home|tmp|var|mnt|proc)/[^\s"'<>)\]]+""")
    private val WIN_PATH_REGEX = Regex("""[A-Za-z]:\\[^\s"'<>)\]]+""")
    private val IPV4_REGEX = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}\b""")
    private val IPV6_REGEX = Regex("""\b(?:[0-9a-fA-F]{1,4}:){2,}[0-9a-fA-F:]*\b""")
    private val COORD_REGEX = Regex("""-?\d{1,3}\.\d{4,}""")
    private val PAYLOAD_DUMP_REGEX = Regex("""(?:JSON\s+input|input)\s*:\s*.*$""", RegexOption.IGNORE_CASE)
    private val LONG_QUOTED_REGEX = Regex(""""[^"]{24,}"""")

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
        val report = formatCrashReport(threadName = threadName, throwable = throwable)
        File(context.filesDir, CRASH_FILE_NAME).writeText(report.take(MAX_STACK_CHARS), Charsets.UTF_8)
    }

    internal fun formatCrashReport(
        threadName: String,
        throwable: Throwable,
        now: OffsetDateTime = OffsetDateTime.now(),
    ): String = buildString {
        appendLine(HEADER)
        appendLine(now.toString())
        appendLine("App ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        val release = runCatching { Build.VERSION.RELEASE }.getOrNull()?.trim().orEmpty()
        val sdkInfo = if (release.isNotEmpty()) {
            "Android $release (API ${Build.VERSION.SDK_INT})"
        } else {
            "Android API ${Build.VERSION.SDK_INT}"
        }
        val threadLabel = if (threadName == "main") "主线程" else "后台线程"
        appendLine("$sdkInfo · $threadLabel")

        val visited = ArrayList<Throwable>(MAX_CAUSE_DEPTH)
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH && visited.none { it === current }) {
            visited += current
            val prefix = if (depth == 0) "" else "Caused by: "
            val safeMessage = sanitizeExceptionMessage(current.message)
            if (safeMessage.isNotEmpty()) {
                appendLine("$prefix${current.javaClass.name}: $safeMessage")
            } else {
                appendLine("$prefix${current.javaClass.name}")
            }
            appendStackFrames(
                frames = current.stackTrace,
                leadLimit = if (depth == 0) TOP_LEAD_FRAMES else CAUSE_LEAD_FRAMES,
                appLimit = if (depth == 0) TOP_APP_FRAMES else CAUSE_APP_FRAMES,
            )
            current = current.cause
            depth++
        }
    }.take(MAX_STACK_CHARS)

    private fun StringBuilder.appendStackFrames(
        frames: Array<StackTraceElement>?,
        leadLimit: Int,
        appLimit: Int,
    ) {
        if (frames.isNullOrEmpty()) return
        var appAdded = 0
        for (index in frames.indices) {
            val frame = frames[index]
            val isLead = index < leadLimit
            val isApp = isAppOrRetraceableFrame(frame.className)
            if (isLead || (isApp && appAdded < appLimit)) {
                val file = frame.fileName?.takeIf { it.isNotBlank() } ?: "UnknownSource"
                appendLine("    at ${frame.className}.${frame.methodName}($file:${frame.lineNumber})")
                if (isApp) appAdded++
            }
        }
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

    internal fun sanitizeExceptionMessage(raw: String?): String {
        val singleLine = raw
            ?.replace('\r', ' ')
            ?.replace('\n', ' ')
            ?.replace('\t', ' ')
            ?.trim()
            .orEmpty()
        if (singleLine.isEmpty()) return ""
        val withoutPayload = singleLine
            .replace(PAYLOAD_DUMP_REGEX, "[已脱敏载荷]")
            .replace(LONG_QUOTED_REGEX, "\"[已脱敏文本]\"")
        return sanitize(withoutPayload)
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
            .take(MAX_MESSAGE_CHARS)
    }

    fun sanitize(raw: String): String = raw
        .replace(URL_REGEX, "[已脱敏URL]")
        .replace(SECRET_KV_REGEX, "[已脱敏凭证]")
        .replace(TOKEN_REGEX, "[已脱敏凭证]")
        .replace(EMAIL_REGEX, "[已脱敏邮箱]")
        .replace(UNIX_PATH_REGEX, "[已脱敏路径]")
        .replace(WIN_PATH_REGEX, "[已脱敏路径]")
        .replace(IPV4_REGEX, "[已脱敏IP]")
        .replace(IPV6_REGEX, "[已脱敏IP]")
        .replace(COORD_REGEX, "[已脱敏坐标]")
}
