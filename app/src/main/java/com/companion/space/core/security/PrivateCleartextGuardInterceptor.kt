package com.companion.space.core.security

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * OkHttp interceptor enforcing [PrivateNetworkPolicy] on EVERY outgoing HTTP request.
 * Blocks cleartext HTTP to untrusted public hosts while permitting:
 * - RFC 1918 LAN, Tailscale CGNAT (`100.64.0.0/10`), IPv6 ULA/Link-Local, loopback
 * - Private suffixes (`.ts.net`, `.local`, `.lan`, `.home`, `.home.arpa`, `.internal`)
 *   and single-label LAN hostnames
 * - Public hosts explicitly opted-in by the user via [PrivateNetworkPolicy.trustCleartextHost]
 */
@Singleton
class PrivateCleartextGuardInterceptor @Inject constructor() : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        val host = url.host

        if (PrivateNetworkPolicy.isMalformedIpv4Literal(host)) {
            throw IOException(MalformedIpAddressException(host).message)
        }

        if (url.isHttps) {
            return chain.proceed(request)
        }

        if (PrivateNetworkPolicy.isCleartextHostAllowed(host)) {
            return chain.proceed(request)
        }

        throw IOException(
            UntrustedCleartextPublicHostException(PrivateNetworkPolicy.normalizeHost(host)).message
        )
    }
}
