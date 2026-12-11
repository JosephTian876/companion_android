package com.companion.space.core.security

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Thrown when a URL host looks like a numeric IPv4 literal (digits and dots)
 * that is syntactically invalid (e.g. != 4 octets like `100.0.9.80.4` or an octet > 255).
 */
class MalformedIpAddressException(
    val host: String,
) : IllegalArgumentException(
    "地址格式有误（$host 不是有效的 IP 地址），请检查是否多输或漏输了数字。"
)

/**
 * Thrown when a cleartext HTTP/WS URL points to a public host that has not been
 * explicitly trusted by the user. Callers can present an explicit opt-in action
 * ("这是我信任的自建服务，仍用 HTTP 连接") to trust [host] via [PrivateNetworkPolicy.trustCleartextHost].
 */
class UntrustedCleartextPublicHostException(
    val host: String,
    message: String = "安全提示：公网地址 $host 默认建议使用 HTTPS/WSS 加密连接；若这是你信任的自建服务，可点击下方按钮仍用 HTTP 连接。",
) : SecurityException(message)

/**
 * Enforces URL syntax and private-network cleartext policy with optional explicit user trust:
 * - Malformed numeric IPv4 typos (e.g., `100.0.9.80.4`, `192.168.1.999`) are ALWAYS rejected
 *   first with a clear format diagnostic rather than a misleading "public host" message.
 * - Cleartext HTTP/WS is allowed by default for:
 *   - Loopback (`127.0.0.0/8`, `localhost`, `::1`)
 *   - RFC 1918 LAN (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`)
 *   - RFC 6598 Tailscale / CGNAT (`100.64.0.0/10`, `100.64.0.0` - `100.127.255.255`)
 *   - IPv4 link-local (`169.254.0.0/16`)
 *   - Private IPv6 (`::1`, ULA `fc00::/7`, Link-Local `fe80::/10`)
 *   - Private / Tailnet hostnames: `*.ts.net`, `*.local`, `*.lan`, `*.home`, `*.home.arpa`,
 *     `*.internal`, and single-label LAN hostnames (no dots, e.g. `my-desktop`).
 * - Public internet hosts require HTTPS / WSS by default, unless the user explicitly opts in
 *   to trust a specific self-hosted HTTP host via [trustCleartextHost].
 */
object PrivateNetworkPolicy {

    private val ALLOWED_PRIVATE_SUFFIXES = listOf(
        ".ts.net",
        ".local",
        ".lan",
        ".home",
        ".home.arpa",
        ".internal",
    )

    private val userTrustedCleartextHosts = ConcurrentHashMap.newKeySet<String>()

    fun normalizeBaseUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.contains("://")) trimmed else "http://$trimmed"
    }

    /**
     * Explicitly trusts a specific non-private host for cleartext HTTP/WS in this session/config.
     * Refuses blank strings and malformed numeric IPv4 typos.
     */
    fun trustCleartextHost(rawHost: String): String? {
        val trimmed = rawHost.trim()
        if (trimmed.isEmpty() || isMalformedIpv4Literal(trimmed)) return null
        val normalized = normalizeHost(trimmed)
        if (normalized.isEmpty() || isMalformedIpv4Literal(normalized)) return null
        userTrustedCleartextHosts.add(normalized)
        return normalized
    }

    fun setTrustedCleartextHosts(hosts: Collection<String>) {
        userTrustedCleartextHosts.clear()
        hosts.forEach { trustCleartextHost(it) }
    }

    fun revokeTrustedCleartextHost(rawHost: String) {
        val normalized = normalizeHost(rawHost)
        if (normalized.isNotEmpty()) {
            userTrustedCleartextHosts.remove(normalized)
        }
    }

    fun clearTrustedCleartextHosts() {
        userTrustedCleartextHosts.clear()
    }

    fun getTrustedCleartextHosts(): Set<String> = userTrustedCleartextHosts.toSet()

    fun isUserTrustedCleartextHost(rawHost: String): Boolean {
        val trimmed = rawHost.trim()
        if (trimmed.isEmpty() || isMalformedIpv4Literal(trimmed)) return false
        val normalized = normalizeHost(trimmed)
        return normalized.isNotEmpty() && userTrustedCleartextHosts.contains(normalized)
    }

    private val HEX_INTEGER_HOST_REGEX = Regex("^0x[0-9a-f]+$", RegexOption.IGNORE_CASE)
    private val OCTAL_INTEGER_HOST_REGEX = Regex("^0[0-7]+$")
    private val NUMERIC_IPV4_LABEL_REGEX = Regex("^(?:0x[0-9a-f]+|[0-9]+)$", RegexOption.IGNORE_CASE)

    /**
     * Returns `true` when [rawHost] looks like a numeric IPv4 address typo OR an ambiguous
     * non-canonical IPv4 encoding (hex `0x08080808`, octal `01002004010`, decimal uint32
     * `134744072`, or dotted hex/octal like `0x08.0x08.0x08.0x08` / `010.8.8.8`) that is NOT
     * a valid canonical 4-octet decimal 0..255 IPv4 address.
     */
    fun isMalformedIpv4Literal(rawHost: String): Boolean {
        val trimmed = normalizeHost(rawHost)
        if (trimmed.isEmpty()) return false
        if (HEX_INTEGER_HOST_REGEX.matches(trimmed) || OCTAL_INTEGER_HOST_REGEX.matches(trimmed)) {
            return true
        }
        if (trimmed.contains('.')) {
            val parts = trimmed.split('.')
            if (parts.isNotEmpty() && parts.all { it.isNotEmpty() && NUMERIC_IPV4_LABEL_REGEX.matches(it) }) {
                return parseIpv4Bytes(trimmed) == null
            }
            if (trimmed.any { it.isDigit() } && trimmed.all { it.isDigit() || it == '.' }) {
                return parseIpv4Bytes(trimmed) == null
            }
            return false
        }
        if (trimmed.all { it.isDigit() }) {
            return true
        }
        return false
    }

    fun isLoopbackHost(rawHost: String): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "localhost.localdomain" ||
            host == "::1" || host == "0:0:0:0:0:0:0:1" || host == "0.0.0.0"
        ) {
            return true
        }
        parseIpv4Bytes(host)?.let { bytes ->
            return (bytes[0].toInt() and 0xFF) == 127
        }
        if (host.startsWith("::ffff:")) {
            parseIpv4Bytes(host.removePrefix("::ffff:"))?.let { bytes ->
                return (bytes[0].toInt() and 0xFF) == 127
            }
        }
        return false
    }

    fun isLoopbackUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(normalizeBaseUrl(rawUrl)) }.getOrNull() ?: return false
        val host = extractHost(uri) ?: return false
        return isLoopbackHost(host)
    }

    /**
     * Returns `true` when [rawUrl] targets a direct local-network / LAN endpoint (RFC 1918 IPv4,
     * link-local, `.local`/`.lan`/`.home`, single-label LAN hostname, or loopback) as opposed to
     * a Tailscale overlay (`100.64.0.0/10`, `*.ts.net`) or public WAN domain.
     * Used by hedged endpoint racing to give LAN a 150ms priority window before launching WAN/Tailscale.
     */
    fun isLanDirectUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(normalizeBaseUrl(rawUrl)) }.getOrNull() ?: return false
        val rawHost = extractHost(uri) ?: return false
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return false
        if (host.endsWith(".ts.net")) return false
        if (isLoopbackHost(host)) return true
        if (host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home") || host.endsWith(".home.arpa")) {
            return true
        }
        parseIpv4Bytes(host)?.let { bytes ->
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            return b0 == 10 ||
                (b0 == 172 && b1 in 16..31) ||
                (b0 == 192 && b1 == 168) ||
                (b0 == 169 && b1 == 254)
        }
        return isSingleLabelHostname(host)
    }

    fun isUrlAllowed(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        val host = extractHost(uri) ?: return false
        if (isMalformedIpv4Literal(host)) return false
        return when (scheme) {
            "https", "wss" -> host.isNotBlank()
            "http", "ws" -> isCleartextHostAllowed(host)
            else -> false
        }
    }

    fun validateUrlOrThrow(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "网关地址不能为空" }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: throw IllegalArgumentException("无法解析地址：$trimmed")
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
            ?: throw IllegalArgumentException("地址缺少协议头（http/https）：$trimmed")
        val host = extractHost(uri)
            ?: throw IllegalArgumentException("地址缺少有效主机名：$trimmed")
        if (isMalformedIpv4Literal(host)) {
            throw MalformedIpAddressException(host)
        }
        when (scheme) {
            "https", "wss" -> return trimmed
            "http", "ws" -> {
                if (!isCleartextHostAllowed(host)) {
                    throw UntrustedCleartextPublicHostException(normalizeHost(host))
                }
                return trimmed
            }
            else -> throw IllegalArgumentException("不支持的协议：$scheme")
        }
    }

    /**
     * Pure syntactic host check (ZERO DNS lookups, safe on any thread).
     * Allows private/LAN/Tailnet/loopback/single-label hosts AND explicitly user-trusted HTTP hosts.
     */
    fun isCleartextHostAllowed(rawHost: String): Boolean {
        if (isMalformedIpv4Literal(rawHost)) return false
        return isPrivateCleartextHost(rawHost) || isUserTrustedCleartextHost(rawHost)
    }

    /**
     * Pure syntactic check for inherently private / LAN / Tailnet / loopback / single-label hosts
     * (does NOT include user-trusted public hosts).
     */
    fun isPrivateCleartextHost(rawHost: String): Boolean {
        if (isMalformedIpv4Literal(rawHost)) return false
        val host = normalizeHost(rawHost)
        if (host.isEmpty()) return false

        if (host == "localhost" || host == "localhost.localdomain") return true

        // Suffix checks (.ts.net, .local, .lan, .home, .home.arpa, .internal) with a non-empty label before the dot.
        if (ALLOWED_PRIVATE_SUFFIXES.any { suffix -> host.length > suffix.length && host.endsWith(suffix) }) {
            return true
        }

        // Literal IPv4 check
        parseIpv4Bytes(host)?.let { ipv4 ->
            return isPrivateIpv4Bytes(ipv4)
        }

        // Literal IPv6 check
        if (host.contains(':')) {
            return isPrivateIpv6Literal(host)
        }

        // Single-label LAN / Tailnet MagicDNS short hostnames (no dots, contains at least one letter).
        if (isSingleLabelHostname(host)) {
            return true
        }

        return false
    }

    /**
     * Validates an already-resolved InetAddress (caller must resolve strictly on Dispatchers.IO).
     */
    fun isPrivateIpAddress(address: InetAddress): Boolean {
        if (address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress) {
            return true
        }
        return when (address) {
            is Inet4Address -> isPrivateIpv4Bytes(address.address)
            is Inet6Address -> isPrivateIpv6Bytes(address.address)
            else -> false
        }
    }

    fun isSingleLabelHostname(rawHost: String): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty() || host.contains('.') || host.contains(':')) return false
        if (HEX_INTEGER_HOST_REGEX.matches(host) || OCTAL_INTEGER_HOST_REGEX.matches(host)) return false
        if (!host.any { it.isLetter() }) return false
        return host.all { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' }
    }

    fun normalizeHost(rawHost: String): String {
        var host = rawHost.trim().lowercase(Locale.ROOT)
        if (host.startsWith("[") && host.endsWith("]") && host.length >= 2) {
            host = host.substring(1, host.length - 1)
        }
        // Strip IPv6 zone index if present (e.g., fe80::1%wlan0)
        val percentIndex = host.indexOf('%')
        if (percentIndex >= 0) {
            host = host.substring(0, percentIndex)
        }
        return host.trimEnd('.')
    }

    fun extractHost(uri: URI): String? {
        val direct = uri.host
        if (!direct.isNullOrBlank()) return direct
        // Handle hosts with underscores, malformed numeric literals, or bracketed IPv6 in rawAuthority
        val authority = uri.rawAuthority?.substringAfter('@') ?: return null
        return if (authority.startsWith("[")) {
            val end = authority.indexOf(']')
            if (end > 1) authority.substring(1, end) else null
        } else {
            authority.substringBefore(':').takeIf { it.isNotBlank() }
        }
    }

    /**
     * Extracts the explicit TCP port from [uri], falling back to parsing `rawAuthority` when
     * `java.net.URI` fails to parse server authority (e.g. underscore LAN hostnames like `my_pc:6322`).
     * Returns `-1` when no explicit port is specified.
     */
    fun extractPort(uri: URI): Int {
        if (uri.port > 0) return uri.port
        val authority = uri.rawAuthority?.substringAfter('@') ?: return -1
        val portCandidate = if (authority.startsWith("[")) {
            val closeBracket = authority.indexOf(']')
            if (closeBracket >= 0 && closeBracket + 1 < authority.length && authority[closeBracket + 1] == ':') {
                authority.substring(closeBracket + 2)
            } else {
                null
            }
        } else {
            val colonIdx = authority.lastIndexOf(':')
            if (colonIdx > 0) authority.substring(colonIdx + 1) else null
        }
        val parsed = portCandidate?.toIntOrNull() ?: return -1
        return if (parsed in 1..65535) parsed else -1
    }

    private fun parseIpv4Bytes(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it.isDigit() }) return null
            if (part.length > 1 && part[0] == '0') return null
            val num = part.toIntOrNull() ?: return null
            if (num !in 0..255) return null
            out[i] = num.toByte()
        }
        return out
    }

    internal fun isPrivateIpv4Bytes(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF

        // 127.0.0.0/8 (Loopback)
        if (b0 == 127) return true
        // 10.0.0.0/8 (RFC 1918)
        if (b0 == 10) return true
        // 172.16.0.0/12 (RFC 1918: 172.16.0.0 - 172.31.255.255)
        if (b0 == 172 && b1 in 16..31) return true
        // 192.168.0.0/16 (RFC 1918)
        if (b0 == 192 && b1 == 168) return true
        // 100.64.0.0/10 (RFC 6598 / Tailscale CGNAT: 100.64.0.0 - 100.127.255.255)
        if (b0 == 100 && b1 in 64..127) return true
        // 169.254.0.0/16 (IPv4 link-local)
        if (b0 == 169 && b1 == 254) return true

        return false
    }

    private fun isPrivateIpv6Literal(host: String): Boolean {
        if (host == "::1" || host == "0:0:0:0:0:0:0:1") return true
        // IPv4-mapped IPv6 (e.g. ::ffff:192.168.1.5 or ::ffff:100.64.1.2)
        if (host.startsWith("::ffff:")) {
            val mapped = host.removePrefix("::ffff:")
            parseIpv4Bytes(mapped)?.let { return isPrivateIpv4Bytes(it) }
        }
        val firstHextetStr = host.substringBefore(':').ifEmpty { "0" }
        val firstHextet = firstHextetStr.toIntOrNull(16) ?: return false
        // fc00::/7 (Unique Local Addresses, includes Tailscale fd7a:115c:a1e0::/48)
        if ((firstHextet and 0xFE00) == 0xFC00) return true
        // fe80::/10 (Link-Local)
        if ((firstHextet and 0xFFC0) == 0xFE80) return true
        return false
    }

    private fun isPrivateIpv6Bytes(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        // ::1 loopback
        val isLoopback = (0 until 15).all { bytes[it].toInt() == 0 } && bytes[15].toInt() == 1
        if (isLoopback) return true
        // ::ffff:0:0/96 IPv4-mapped
        val isV4Mapped = (0 until 10).all { bytes[it].toInt() == 0 } &&
            (bytes[10].toInt() and 0xFF) == 0xFF &&
            (bytes[11].toInt() and 0xFF) == 0xFF
        if (isV4Mapped) {
            return isPrivateIpv4Bytes(bytes.copyOfRange(12, 16))
        }
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        // fc00::/7
        if ((b0 and 0xFE) == 0xFC) return true
        // fe80::/10
        if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true
        return false
    }
}
