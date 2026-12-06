package com.companion.space.core.network

import com.companion.space.core.security.MalformedIpAddressException
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.core.security.UntrustedCleartextPublicHostException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.URI
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Validates gateway, Together room, and Companion Map URLs strictly on Dispatchers.IO.
 * Eliminates Main-Thread DNS crashes (NetworkOnMainThreadException) when resolving
 * Tailscale MagicDNS or LAN short hostnames, catches malformed numeric IPv4 typos BEFORE
 * security-policy evaluation, and respects explicit user-trusted cleartext HTTP hosts.
 */
@Singleton
class IoHostValidator(
    private val ioDispatcher: CoroutineDispatcher,
) {

    @Inject
    constructor() : this(Dispatchers.IO)

    suspend fun validateUrl(rawUrl: String): Result<String> = withContext(ioDispatcher) {
        runCatching {
            val trimmed = rawUrl.trim()
            require(trimmed.isNotEmpty()) { "目标地址不能为空" }
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
                ?: throw IllegalArgumentException("地址缺少协议头：$trimmed")
            require(scheme in setOf("http", "https", "ws", "wss")) {
                "不支持的协议：$scheme"
            }

            val host = PrivateNetworkPolicy.extractHost(uri)
                ?: throw IllegalArgumentException("地址缺少有效主机名：$trimmed")

            // Detect malformed numeric IPv4 typos (e.g. 100.0.9.80.4, 192.168.1.256) BEFORE
            // public/private policy so the user gets a crystal-clear format diagnostic.
            if (PrivateNetworkPolicy.isMalformedIpv4Literal(host)) {
                throw MalformedIpAddressException(host)
            }

            if (scheme == "https" || scheme == "wss") {
                return@runCatching trimmed
            }

            if (PrivateNetworkPolicy.isCleartextHostAllowed(host)) {
                return@runCatching trimmed
            }

            throw UntrustedCleartextPublicHostException(
                host = PrivateNetworkPolicy.normalizeHost(host),
            )
        }
    }

    suspend fun resolveHostAddresses(host: String): Result<List<InetAddress>> = withContext(ioDispatcher) {
        runCatching {
            val normalized = PrivateNetworkPolicy.normalizeHost(host)
            require(normalized.isNotBlank()) { "主机名为空" }
            InetAddress.getAllByName(normalized).toList()
        }
    }
}
