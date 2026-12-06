package com.companion.space.core.network

import com.companion.space.ui.components.SafeWebViewOriginGuard
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Gateway-scoped OkHttp interceptor for Coil `ImageLoader` and companion media fetches.
 *
 * SECURITY INVARIANT:
 * Attaches `Authorization: Bearer <token>` and `X-Companion-Mobile-Token` STRICTLY when
 * the outgoing request's scheme + host + effective port matches our trusted paired gateway origin.
 * NEVER leaks credentials to third-party image/CDN/map-tile hosts!
 */
class GatewayImageAuthInterceptor(
    private val gatewayBaseUrlProvider: () -> String,
    private val bearerTokenProvider: () -> String?,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        if (!original.header("Authorization").isNullOrBlank()) {
            return chain.proceed(original)
        }
        val baseUrl = gatewayBaseUrlProvider().trim()
        val gatewayOrigin = SafeWebViewOriginGuard.extractOrigin(baseUrl)
        if (gatewayOrigin == null || !SafeWebViewOriginGuard.isSameOrigin(gatewayOrigin, original.url.toString())) {
            return chain.proceed(original)
        }
        val token = bearerTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
            ?: return chain.proceed(original)

        val authenticated = original.newBuilder()
            .header("Authorization", "Bearer $token")
            .header("X-Companion-Mobile-Token", token)
            .build()
        return chain.proceed(authenticated)
    }
}
