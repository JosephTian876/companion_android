package com.companion.space.core.network

import com.companion.space.core.security.CrossOriginAuthHeaderStripInterceptor
import com.companion.space.core.security.TrustedAuthOriginTag
import com.companion.space.ui.components.SafeWebViewOriginGuard
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

/**
 * Non-blocking gateway-scoped OkHttp interceptor for Coil `ImageLoader` and companion media fetches.
 *
 * SECURITY & CONCURRENCY INVARIANTS:
 * - Reads strictly from non-blocking memory snapshot providers (ZERO `runBlocking` inside OkHttp threads!).
 * - Attaches `Authorization: Bearer <token>` and `X-Companion-Mobile-Token` STRICTLY when
 *   the outgoing hop's scheme + host + effective port matches our trusted paired gateway origin.
 * - Actively strips `X-Companion-Mobile-Token` / `Authorization` / `Cookie` on any cross-origin
 *   hop (such as a 302 redirect from the gateway to an external CDN) so tokens NEVER leak!
 */
class GatewayImageAuthInterceptor(
    private val gatewayBaseUrlProvider: () -> String,
    private val bearerTokenProvider: () -> String?,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val baseUrl = gatewayBaseUrlProvider().trim()
        val gatewayOrigin = SafeWebViewOriginGuard.extractOrigin(baseUrl)
        if (gatewayOrigin == null || !SafeWebViewOriginGuard.isSameOrigin(gatewayOrigin, original.url.toString())) {
            val sanitized = if (!original.header("X-Companion-Mobile-Token").isNullOrBlank()) {
                CrossOriginAuthHeaderStripInterceptor.stripSensitiveAuthHeaders(original)
            } else {
                original
            }
            return chain.proceed(sanitized)
        }
        if (!original.header("Authorization").isNullOrBlank()) {
            val tagged = if (original.tag(TrustedAuthOriginTag::class.java) == null) {
                original.newBuilder()
                    .tag(TrustedAuthOriginTag::class.java, TrustedAuthOriginTag(gatewayOrigin))
                    .build()
            } else {
                original
            }
            return chain.proceed(tagged)
        }
        val token = bearerTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
            ?: return chain.proceed(original)

        val authenticated = original.newBuilder()
            .header("Authorization", "Bearer $token")
            .header("X-Companion-Mobile-Token", token)
            .tag(TrustedAuthOriginTag::class.java, TrustedAuthOriginTag(gatewayOrigin))
            .build()
        return chain.proceed(authenticated)
    }
}

/**
 * Single-retry same-origin OkHttp [Authenticator] for Coil image loads hitting HTTP 401:
 * - Immediately retries with the latest cached token if another caller already rotated it;
 * - Otherwise triggers a bounded single-flight refresh via [refreshSessionToken] on a dedicated
 *   image dispatcher (never starving the main API OkHttp pool!) and retries at most once.
 */
class GatewayImageTokenAuthenticator(
    private val gatewayBaseUrlProvider: () -> String,
    private val cachedTokenProvider: () -> String?,
    private val refreshSessionToken: (failedToken: String?) -> String?,
) : Authenticator {

    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.priorResponse != null) return null
        val req = response.request
        val baseUrl = gatewayBaseUrlProvider().trim()
        val gatewayOrigin = SafeWebViewOriginGuard.extractOrigin(baseUrl) ?: return null
        if (!SafeWebViewOriginGuard.isSameOrigin(gatewayOrigin, req.url.toString())) {
            return null
        }

        val sentRequest = response.networkResponse?.request ?: req
        val failedToken = sentRequest.header("X-Companion-Mobile-Token")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: sentRequest.header("Authorization")
                ?.removePrefix("Bearer ")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            ?: req.header("X-Companion-Mobile-Token")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            ?: req.header("Authorization")
                ?.removePrefix("Bearer ")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

        val currentCached = cachedTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
        val nextToken = if (currentCached != null && currentCached != failedToken) {
            currentCached
        } else {
            runCatching { refreshSessionToken(failedToken) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        } ?: return null

        if (nextToken == failedToken) return null

        return req.newBuilder()
            .header("Authorization", "Bearer $nextToken")
            .header("X-Companion-Mobile-Token", nextToken)
            .tag(TrustedAuthOriginTag::class.java, TrustedAuthOriginTag(gatewayOrigin))
            .build()
    }
}
