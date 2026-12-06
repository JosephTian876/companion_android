package com.companion.space.core.network

import com.companion.space.core.security.MalformedIpAddressException
import com.companion.space.core.security.UntrustedCleartextPublicHostException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

data class FormattedNetworkError(
    val title: String,
    val message: String,
    val hint: String = "",
)

/**
 * Translates raw OkHttp / JVM / HTTP network failures into clear, beginner-friendly Chinese
 * diagnostics — ensuring ZERO raw English socket strings (`Failed to connect to /127.0.0.1:6185`,
 * `SocketTimeoutException`, `UnknownHostException`) ever leak into user-facing UI.
 */
object NetworkErrorFormatter {

    const val ROOM_SYNC_UNCERTAIN_MESSAGE = "房间状态暂未同步，点「重试」即可安全续接或重新开局"
    const val ROOM_REQUEST_CONFLICT_MESSAGE = "上次开局请求已过期，点「重试」即可重新创建房间"

    fun formatLoopbackQrWarning(): String =
        "二维码中的地址是电脑本机地址（127.0.0.1 / localhost / ::1），手机无法借此访问电脑上的陪伴小屋。请在电脑端「手机端连接」中改用局域网地址（如 192.168.x.x:6322）或 Tailscale 地址（100.x.x.x:6322）重新生成二维码。"

    fun formatThrowable(cause: Throwable, targetUrl: String = ""): FormattedNetworkError {
        val raw = cause.message.orEmpty()
        val combined = "$raw $targetUrl"
        val lower = combined.lowercase()

        return when {
            cause is MalformedIpAddressException || raw.contains("不是有效的 IP 地址") -> FormattedNetworkError(
                title = "地址格式有误",
                message = raw.ifBlank { "地址格式有误，请检查是否多输或漏输了数字。" },
                hint = "",
            )

            isLoopbackAddress(combined) -> FormattedNetworkError(
                title = "检测到本机回环地址",
                message = "连接地址是电脑本机地址（127.0.0.1 / localhost / ::1），手机无法借此访问电脑上的陪伴小屋。",
                hint = "请改用电脑的局域网地址（如 192.168.x.x:6322）或 Tailscale 虚拟网地址（100.x.x.x:6322）。",
            )

            cause is UntrustedCleartextPublicHostException ||
                cause is SecurityException ||
                raw.contains("公网", ignoreCase = true) ||
                raw.contains("明文", ignoreCase = true) ||
                raw.contains("HTTPS", ignoreCase = true) -> FormattedNetworkError(
                title = "连接安全提示",
                message = raw.ifBlank { "公网连接默认建议使用 HTTPS 加密地址，若这是你信任的自建服务也可选择仍用 HTTP 连接。" },
                hint = "如支持加密访问，建议改用 https:// 开头。",
            )

            cause is SocketTimeoutException || lower.contains("timeout") || lower.contains("timed out") ->
                FormattedNetworkError(
                    title = "连接响应超时",
                    message = "电脑端陪伴小屋长时间未回应，可能是服务正在冷启动、网络波动或端口被防火墙拦截。",
                    hint = "请稍等几秒重试；若持续超时，请检查电脑防火墙是否放行了 6322 端口。",
                )

            cause is UnknownHostException || lower.contains("unable to resolve host") ->
                FormattedNetworkError(
                    title = "找不到目标主机地址",
                    message = "无法解析电脑端地址，请检查域名拼写或网络状态。",
                    hint = "若使用 Tailscale 域名，请确认手机端 Tailscale 已开启；也可以直接改用 IP 地址连接。",
                )

            cause is NoRouteToHostException || lower.contains("no route to host") || lower.contains("network is unreachable") ->
                FormattedNetworkError(
                    title = "当前网络无法到达电脑",
                    message = "手机与电脑似乎不在同一个网络环境中。",
                    hint = "请确认手机与电脑连接同一个 Wi-Fi，或两端都已开启 Tailscale。",
                )

            cause is ConnectException || lower.contains("failed to connect") || lower.contains("connection refused") ->
                FormattedNetworkError(
                    title = "无法连上电脑端陪伴小屋",
                    message = "目标端口拒绝连接或未响应，请确认电脑端陪伴服务已启动且地址端口无误。",
                    hint = "检查电脑是否处于休眠、网关端口（默认 6322）是否开启，以及电脑防火墙是否已放行。",
                )

            cause is SSLException || lower.contains("ssl") || lower.contains("certificate") ->
                FormattedNetworkError(
                    title = "加密证书校验失败",
                    message = "安全连接握手失败，请检查服务端 HTTPS 证书是否有效。",
                    hint = "局域网或 Tailscale 私网可直接改用 http:// 地址连接。",
                )

            cause is IOException -> FormattedNetworkError(
                title = "网络连接中断",
                message = "与电脑端通信时连接意外断开，请检查 Wi-Fi 或移动网络状态后重试。",
                hint = "可尝试切换网络或在设置中运行「连接诊断」。",
            )

            else -> FormattedNetworkError(
                title = "连接未能完成",
                message = sanitizeRawMessage(raw).ifBlank { "暂时无法连接电脑端陪伴小屋，请稍后重试。" },
                hint = "请确认电脑端服务正在运行，或打开「排查步骤」逐项核对。",
            )
        }
    }

    fun formatHttpError(
        httpCode: Int,
        serverMessage: String? = null,
        errorCode: String? = null,
        contextHint: String = "",
        uncertain: Boolean = false,
    ): String {
        val rawServer = serverMessage.orEmpty().trim()
        val rawServerLower = rawServer.lowercase()
        val cleanServer = sanitizeRawMessage(rawServer)
        val errCodeLower = errorCode.orEmpty().lowercase()

        return when {
            errCodeLower.contains("request_conflict") ||
                rawServerLower.contains("参数已变化") ||
                rawServerLower.contains("already used with different") ->
                ROOM_REQUEST_CONFLICT_MESSAGE

            uncertain ||
                errCodeLower.contains("result_unknown") ||
                errCodeLower.contains("uncertain") ||
                rawServerLower.contains("request_id") ||
                rawServer.contains("暂不可确认") ->
                ROOM_SYNC_UNCERTAIN_MESSAGE

            errCodeLower.contains("expired") || errCodeLower.contains("qr") && httpCode in setOf(400, 404, 410) ->
                "配对二维码已过期或已使用，请在电脑端重新生成一张新的二维码后再扫。"

            httpCode == 401 ->
                "身份验证未通过或令牌已失效，请检查配对令牌或重新扫码配对。"

            httpCode == 403 ->
                "当前设备无权访问该接口，请确认配对状态是否有效。"

            httpCode == 404 ->
                cleanServer.ifBlank { "电脑端未开启对应功能接口，请确认服务端插件已安装并更新。" }

            httpCode == 409 ->
                cleanServer.ifBlank { "当前操作仍在处理中，请稍候片刻再试。" }

            httpCode in 500..599 ->
                cleanServer.ifBlank { "电脑端服务暂时繁忙或正在启动中（状态码 $httpCode），请稍后重试。" }

            cleanServer.isNotBlank() -> cleanServer
            contextHint.isNotBlank() -> contextHint
            else -> "请求暂时未成功（状态码 $httpCode），请稍后再试。"
        }
    }

    fun toUserMessage(cause: Throwable, targetUrl: String = ""): String {
        val formatted = formatThrowable(cause, targetUrl)
        return if (formatted.hint.isNotBlank()) {
            "${formatted.message} ${formatted.hint}"
        } else {
            formatted.message
        }
    }

    fun isLoopbackAddress(text: String): Boolean {
        return LOOPBACK_REGEX.containsMatchIn(text)
    }

    fun sanitizeRawMessage(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val lower = trimmed.lowercase()
        if (lower.contains("mobile_together_request_conflict") ||
            lower.contains("already used with different") ||
            trimmed.contains("参数已变化")
        ) {
            return ROOM_REQUEST_CONFLICT_MESSAGE
        }
        if (lower.contains("request_id") ||
            lower.contains("mobile_together_result_unknown") ||
            trimmed.contains("暂不可确认")
        ) {
            return ROOM_SYNC_UNCERTAIN_MESSAGE
        }
        val looksRawEnglishException = RAW_ENGLISH_ERROR_REGEX.containsMatchIn(trimmed)
        if (looksRawEnglishException) {
            return when {
                isLoopbackAddress(trimmed) ->
                    "连接地址指向本机回环地址，请改用电脑的局域网或 Tailscale 地址。"
                trimmed.contains("timeout", ignoreCase = true) || trimmed.contains("timed out", ignoreCase = true) ->
                    "连接电脑端超时，请检查服务是否启动或防火墙是否放行端口。"
                trimmed.contains("failed to connect", ignoreCase = true) ||
                    trimmed.contains("connection refused", ignoreCase = true) ->
                    "无法连接到电脑端陪伴小屋，请检查服务是否运行及网络是否互通。"
                trimmed.contains("unable to resolve", ignoreCase = true) ->
                    "找不到对应的主机地址，请检查网址或 Tailscale 连接状态。"
                else -> "网络请求未能完成，请检查网络连接后重试。"
            }
        }
        return trimmed
    }

    private val LOOPBACK_REGEX = Regex(
        """(?i)(?:(?:^|[^0-9.])127\.0\.0\.1(?:$|[^0-9.])|localhost|\[?::1\]?|(?:^|[^0-9.])0\.0\.0\.0(?:$|[^0-9.]))""",
    )
    private val RAW_ENGLISH_ERROR_REGEX = Regex(
        """(?i)(?:failed to connect|connection refused|sockettimeout|unknownhost|econnrefused|ehostunreach|enetunreach|sslhandshake|cleartext http traffic|java\.net\.|javax\.net\.|okhttp3\.)""",
    )
}
