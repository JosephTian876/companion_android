package com.companion.space.core.security

import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.ui.components.WebOrigin
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Request tag capturing the initial trusted [WebOrigin] BEFORE OkHttp's `RetryAndFollowUpInterceptor`
 * follows any 3xx redirect. Preserved across redirects so [CrossOriginAuthHeaderStripInterceptor]
 * can strip custom session headers on cross-origin hops before bytes hit the wire.
 */
data class TrustedAuthOriginTag(
    val origin: WebOrigin,
)

/**
 * Application interceptor that records the initial trusted origin on any outgoing request
 * carrying gateway credentials (`X-Companion-Mobile-Token` or `Authorization`).
 */
@Singleton
class AuthOriginCaptureInterceptor @Inject constructor() : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val hasAuth = !req.header(HEADER_MOBILE_TOKEN).isNullOrBlank() ||
            !req.header(HEADER_AUTHORIZATION).isNullOrBlank()
        if (!hasAuth || req.tag(TrustedAuthOriginTag::class.java) != null) {
            return chain.proceed(req)
        }
        val initialOrigin = SafeWebViewOriginGuard.extractOrigin(req.url.toString())
            ?: return chain.proceed(req)
        val tagged = req.newBuilder()
            .tag(TrustedAuthOriginTag::class.java, TrustedAuthOriginTag(initialOrigin))
            .build()
        return chain.proceed(tagged)
    }

    companion object {
        const val HEADER_MOBILE_TOKEN = "X-Companion-Mobile-Token"
        const val HEADER_AUTHORIZATION = "Authorization"
    }
}

/**
 * Network interceptor executing on EVERY wire hop (including 301/302/303/307/308 redirects).
 *
 * OkHttp's built-in `RetryAndFollowUpInterceptor` strips standard `Authorization` on cross-origin
 * redirects, but does NOT strip custom headers like `X-Companion-Mobile-Token` or `Cookie`.
 * This network interceptor compares the current hop's origin against [TrustedAuthOriginTag] and
 * strips all sensitive session headers whenever a redirect crosses an origin boundary.
 */
@Singleton
class CrossOriginAuthHeaderStripInterceptor @Inject constructor() : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val trustedTag = req.tag(TrustedAuthOriginTag::class.java) ?: return chain.proceed(req)
        val sameOrigin = SafeWebViewOriginGuard.isSameOrigin(trustedTag.origin, req.url.toString())
        if (sameOrigin) {
            return chain.proceed(req)
        }
        val stripped = stripSensitiveAuthHeaders(req)
        return chain.proceed(stripped)
    }

    companion object {
        fun stripSensitiveAuthHeaders(request: Request): Request = request.newBuilder()
            .removeHeader(AuthOriginCaptureInterceptor.HEADER_MOBILE_TOKEN)
            .removeHeader(AuthOriginCaptureInterceptor.HEADER_AUTHORIZATION)
            .removeHeader("Cookie")
            .build()

        /**
         * Ensures any [OkHttpClient] (including raw clients created in unit tests) has both
         * [AuthOriginCaptureInterceptor] and [CrossOriginAuthHeaderStripInterceptor] installed.
         */
        fun ensureInstalled(client: OkHttpClient): OkHttpClient {
            val hasAppCapture = client.interceptors.any { it is AuthOriginCaptureInterceptor }
            val hasNetStrip = client.networkInterceptors.any { it is CrossOriginAuthHeaderStripInterceptor }
            if (hasAppCapture && hasNetStrip) return client
            return client.newBuilder().apply {
                if (!hasAppCapture) addInterceptor(AuthOriginCaptureInterceptor())
                if (!hasNetStrip) addNetworkInterceptor(CrossOriginAuthHeaderStripInterceptor())
            }.build()
        }
    }
}
