package com.companion.space.core.network

import android.webkit.WebResourceResponse
import com.companion.space.core.security.CrossOriginAuthHeaderStripInterceptor
import com.companion.space.core.security.TrustedAuthOriginTag
import com.companion.space.ui.components.SafeWebViewOriginGuard
import com.companion.space.ui.components.WebOrigin
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.util.Locale

data class ResolvedMimeType(
    val mimeType: String,
    val encoding: String?,
)

data class InterceptedWebResource(
    val statusCode: Int,
    val reasonPhrase: String,
    val mimeType: String,
    val encoding: String?,
    val headers: Map<String, String>,
    val bodyBytes: ByteArray,
    val isCriticalAsset: Boolean,
    val isError: Boolean,
)

/**
 * Pure JVM-testable helpers for `/map/` proxy URL normalization, MIME resolution,
 * critical-asset classification, and post-load stylesheet sanity checks.
 */
object SafeWebViewProxyHelper {

    /**
     * Ensures `/map` proxy entry URLs always include a trailing slash (`/map/`) so relative
     * `<link href="styles/...">` and `<script src="js/...">` resolve under `/map/styles/...`
     * instead of `/` (which would 404 and produce unstyled raw HTML!).
     */
    fun normalizeMapProxyUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return trimmed
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
        val path = uri.rawPath.orEmpty()
        if (!path.equals("/map", ignoreCase = true)) {
            return trimmed
        }
        val rebuilt = StringBuilder()
        uri.scheme?.let { rebuilt.append(it).append("://") }
        uri.rawAuthority?.let { rebuilt.append(it) }
        rebuilt.append("/map/")
        uri.rawQuery?.takeIf { it.isNotEmpty() }?.let { rebuilt.append('?').append(it) }
        uri.rawFragment?.takeIf { it.isNotEmpty() }?.let { rebuilt.append('#').append(it) }
        return rebuilt.toString()
    }

    /**
     * Returns `true` for heavy 3D scene models, texture packs, WASM modules, PMTiles archives,
     * and video/media assets that must NEVER be buffered wholesale into JVM heap inside
     * `shouldInterceptRequest` (avoids OOM and lets Chromium stream natively over HTTP/2).
     */
    fun isHeavyStaticOr3dAsset(url: String): Boolean {
        val path = extractNormalizedPath(url)
        if (path.isEmpty()) return false
        return path.endsWith(".glb") ||
            path.endsWith(".gltf") ||
            path.endsWith(".vox") ||
            path.endsWith(".ktx2") ||
            path.endsWith(".wasm") ||
            path.endsWith(".pmtiles") ||
            path.endsWith(".mp4") ||
            path.endsWith(".webm") ||
            path.endsWith(".hdr") ||
            path.endsWith(".exr") ||
            path.endsWith(".bin") ||
            path.contains("/models/") ||
            path.contains("/packs/")
    }

    fun isCriticalAssetUrl(url: String, isForMainFrame: Boolean = false): Boolean {
        if (isForMainFrame) return true
        val path = extractNormalizedPath(url)
        return path.endsWith(".css") ||
            path.endsWith(".js") ||
            path.endsWith(".mjs") ||
            path.endsWith(".html") ||
            path.endsWith(".htm") ||
            path == "/map" ||
            path == "/map/"
    }

    /**
     * Returns `true` strictly for hashed frontend bundle chunks (`/dist/chunks/...`) or the
     * bundle entrypoint (`/dist/boot.js`) whose HTTP >= 400 failure indicates stale WebView cache
     * split-brain after a frontend rebuild.
     */
    fun isBundleChunkOrBootUrl(url: String): Boolean {
        val path = extractNormalizedPath(url)
        if (path.isEmpty()) return false
        return path.contains("/dist/chunks/") || path.endsWith("/dist/boot.js")
    }

    /**
     * Returns `true` strictly for static game bundle assets (`/game-assets/...`, `/game-proxy/assets/...`,
     * or `/assets/...` JS/CSS/font/image files) eligible for disk-cached interception inside
     * `GameRoomScreen` without ever intercepting live `/api/room/...` REST polling or room HTML.
     */
    fun isStaticGameAssetUrl(url: String): Boolean {
        val path = extractNormalizedPath(url)
        if (path.isEmpty()) return false
        if (path.contains("/api/") || path.startsWith("/room/") || path.contains("/room/")) return false
        val inGameAssetDir = path.startsWith("/game-assets/") ||
            path.contains("/game-assets/") ||
            path.startsWith("/game-proxy/assets/") ||
            path.startsWith("/game-proxy/s/assets/") ||
            path.startsWith("/assets/")
        if (!inGameAssetDir) return false
        return path.endsWith(".js") ||
            path.endsWith(".mjs") ||
            path.endsWith(".css") ||
            path.endsWith(".svg") ||
            path.endsWith(".woff2") ||
            path.endsWith(".woff") ||
            path.endsWith(".ttf") ||
            path.endsWith(".png") ||
            path.endsWith(".jpg") ||
            path.endsWith(".jpeg") ||
            path.endsWith(".webp") ||
            path.endsWith(".gif") ||
            path.endsWith(".ico")
    }

    /**
     * Returns `true` when [url] refers to a non-sensitive static asset, stylesheet, script, font,
     * image, or map tile that is safe to cache in the bounded OkHttp disk cache and serve via
     * `CacheControl.FORCE_CACHE` when offline instead of returning a synthetic HTTP 503.
     * Strictly excludes mutable/private API JSON endpoints (`/api/bootstrap`, `/api/state`,
     * `/api/scene`, `/api/room/...`, `/auth/...`, `/status`, `/companion/...`, `/location...`, etc.).
     */
    fun isOfflineCacheableAsset(url: String, isForMainFrame: Boolean = false): Boolean {
        val path = extractNormalizedPath(url)
        if (path.isEmpty()) return false
        val isStaticMediaApi = path.contains("/map/api/scene/art/") ||
            path.contains("/map/api/media/") ||
            path.contains("/map/api/photos/") ||
            path.contains("/api/scene/art/") ||
            path.contains("/tiles/") ||
            path.contains("/tile/")
        if (!isStaticMediaApi) {
            val isPrivateDynamicApi = path.contains("/api/") ||
                path.startsWith("/auth/") ||
                path == "/status" ||
                path == "/health" ||
                path == "/extensions" ||
                path.startsWith("/companion/") ||
                path.startsWith("/location") ||
                path.startsWith("/device/") ||
                path.startsWith("/telemetry") ||
                path.startsWith("/moment") ||
                path.startsWith("/ext/") ||
                path.startsWith("/game/room/")
            if (isPrivateDynamicApi) return false
        }
        if (isForMainFrame) {
            return isMapMainDocumentRequest(url, isForMainFrame = true)
        }
        if (isStaticMediaApi || isStaticGameAssetUrl(url)) return true
        return path.endsWith(".js") ||
            path.endsWith(".mjs") ||
            path.endsWith(".css") ||
            path.endsWith(".svg") ||
            path.endsWith(".woff2") ||
            path.endsWith(".woff") ||
            path.endsWith(".ttf") ||
            path.endsWith(".png") ||
            path.endsWith(".jpg") ||
            path.endsWith(".jpeg") ||
            path.endsWith(".webp") ||
            path.endsWith(".gif") ||
            path.endsWith(".ico") ||
            path.endsWith(".pbf") ||
            path.endsWith(".mvt") ||
            path.contains("/dist/") ||
            path.contains("/styles/") ||
            path.contains("/fonts/") ||
            path.contains("/icons/")
    }

    /**
     * Returns `true` strictly for `/map/` main-frame HTML document requests (`/map`, `/map/`,
     * `/map/index.html`, `/map/index.htm`). Versioned JS/CSS (`?v=...`), fonts, API JSON, and
     * vector/raster tiles always return `false` so their caches remain hot.
     */
    fun isMapMainDocumentRequest(url: String, isForMainFrame: Boolean): Boolean {
        if (!isForMainFrame) return false
        val path = extractNormalizedPath(url)
        return path == "/map" ||
            path == "/map/" ||
            (path.startsWith("/map/") && (path.endsWith(".html") || path.endsWith(".htm")))
    }

    /**
     * Extra HTTP headers passed to `WebView.loadUrl(url, headers)` for `/map/` HTML entries so
     * WebView revalidates with the server after a map frontend update instead of reusing stale HTML.
     * Optionally attaches same-origin session headers so auth NEVER leaks into URL query strings.
     */
    fun buildMainDocumentLoadHeaders(
        url: String,
        sessionToken: String? = null,
    ): Map<String, String> =
        if (isMapMainDocumentRequest(url, isForMainFrame = true)) {
            buildMap {
                put("Cache-Control", "no-cache")
                val cleanToken = sessionToken?.trim()?.takeIf { it.isNotEmpty() }
                if (cleanToken != null) {
                    put("Authorization", "Bearer $cleanToken")
                    put("X-Companion-Mobile-Token", cleanToken)
                }
            }
        } else {
            emptyMap()
        }

    /**
     * Removes any sensitive `token=` query parameter from a `/map/` URL while preserving all
     * non-sensitive query params (`embed`, `theme`, etc.) and `#fragment`.
     */
    fun stripTokenQueryParam(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return trimmed
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
        val rawQuery = uri.rawQuery ?: return trimmed
        val keptParams = rawQuery.split('&').filter { segment ->
            val key = segment.substringBefore('=').trim().lowercase(Locale.ROOT)
            key.isNotEmpty() && key != "token"
        }
        val rebuilt = StringBuilder()
        uri.scheme?.let { rebuilt.append(it).append("://") }
        uri.rawAuthority?.let { rebuilt.append(it) }
        rebuilt.append(uri.rawPath.orEmpty())
        if (keptParams.isNotEmpty()) {
            rebuilt.append('?').append(keptParams.joinToString("&"))
        }
        uri.rawFragment?.takeIf { it.isNotEmpty() }?.let { rebuilt.append('#').append(it) }
        return normalizeMapProxyUrl(rebuilt.toString())
    }

    /**
     * Returns `true` when [cacheControlHeader] declares the `immutable` directive (e.g.
     * version-pinned `?v=4.2.0` JS/CSS), meaning conditional validator forwarding is unnecessary.
     */
    fun isImmutableCacheControl(cacheControlHeader: String?): Boolean {
        val raw = cacheControlHeader?.trim().orEmpty()
        if (raw.isEmpty()) return false
        return raw.split(',').any { directive ->
            directive.trim().equals("immutable", ignoreCase = true)
        }
    }

    /**
     * Copies conditional cache validator headers (`ETag`, `Last-Modified`, `Vary`) onto
     * [targetHeaders] for non-error, non-`immutable` resources (including `/map/` main documents
     * paired with `Cache-Control: no-cache, must-revalidate` and non-immutable static/tile assets).
     * Never attaches validators to error (`>= 400`) or `bypassCache` responses.
     */
    fun appendConditionalCacheHeaders(
        targetHeaders: MutableMap<String, String>,
        isError: Boolean,
        bypassCache: Boolean,
        effectiveCacheControl: String?,
        etag: String?,
        lastModified: String?,
        vary: String?,
    ) {
        if (isError || bypassCache) return
        if (isImmutableCacheControl(effectiveCacheControl)) return
        etag?.trim()?.takeIf { it.isNotEmpty() }?.let { targetHeaders["ETag"] = it }
        lastModified?.trim()?.takeIf { it.isNotEmpty() }?.let { targetHeaders["Last-Modified"] = it }
        vary?.trim()?.takeIf { it.isNotEmpty() }?.let { targetHeaders["Vary"] = it }
    }

    private fun extractNormalizedPath(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        val uriPath = runCatching { URI(trimmed).rawPath }.getOrNull()
        if (!uriPath.isNullOrEmpty()) return uriPath.lowercase(Locale.ROOT)
        val withoutQuery = trimmed.substringBefore('?').substringBefore('#')
        val schemeIdx = withoutQuery.indexOf("://")
        val pathOnly = if (schemeIdx >= 0) {
            val slashIdx = withoutQuery.indexOf('/', schemeIdx + 3)
            if (slashIdx >= 0) withoutQuery.substring(slashIdx) else ""
        } else {
            withoutQuery
        }
        return pathOnly.lowercase(Locale.ROOT)
    }

    fun resolveMimeAndEncoding(url: String, contentTypeHeader: String?): ResolvedMimeType {
        val rawCt = contentTypeHeader?.trim().orEmpty()
        val parsedMime = rawCt.substringBefore(';').trim().lowercase(Locale.ROOT)
        val parsedCharset = rawCt.split(';')
            .drop(1)
            .map { it.trim() }
            .firstOrNull { it.startsWith("charset=", ignoreCase = true) }
            ?.substringAfter('=')
            ?.trim()
            ?.trim('"')
            ?.takeIf { it.isNotBlank() }

        val path = runCatching { URI(url).rawPath.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")
        val inferred = when {
            path.endsWith(".css") -> ResolvedMimeType("text/css", "utf-8")
            path.endsWith(".js") || path.endsWith(".mjs") -> ResolvedMimeType("application/javascript", "utf-8")
            path.endsWith(".html") || path.endsWith(".htm") || path == "/map" || path == "/map/" ->
                ResolvedMimeType("text/html", "utf-8")
            path.endsWith(".json") || path.endsWith(".geojson") || path.endsWith(".topojson") ->
                ResolvedMimeType("application/json", "utf-8")
            path.endsWith(".svg") -> ResolvedMimeType("image/svg+xml", "utf-8")
            path.endsWith(".png") -> ResolvedMimeType("image/png", null)
            path.endsWith(".jpg") || path.endsWith(".jpeg") -> ResolvedMimeType("image/jpeg", null)
            path.endsWith(".webp") -> ResolvedMimeType("image/webp", null)
            path.endsWith(".gif") -> ResolvedMimeType("image/gif", null)
            path.endsWith(".ico") -> ResolvedMimeType("image/x-icon", null)
            path.endsWith(".woff2") -> ResolvedMimeType("font/woff2", null)
            path.endsWith(".woff") -> ResolvedMimeType("font/woff", null)
            path.endsWith(".ttf") -> ResolvedMimeType("font/ttf", null)
            path.endsWith(".wasm") -> ResolvedMimeType("application/wasm", null)
            path.endsWith(".glb") -> ResolvedMimeType("model/gltf-binary", null)
            path.endsWith(".gltf") -> ResolvedMimeType("model/gltf+json", "utf-8")
            path.endsWith(".vox") -> ResolvedMimeType("application/octet-stream", null)
            path.endsWith(".ktx2") -> ResolvedMimeType("image/ktx2", null)
            path.endsWith(".mp3") -> ResolvedMimeType("audio/mpeg", null)
            path.endsWith(".ogg") -> ResolvedMimeType("audio/ogg", null)
            path.endsWith(".wav") -> ResolvedMimeType("audio/wav", null)
            path.endsWith(".pbf") || path.endsWith(".mvt") -> ResolvedMimeType("application/x-protobuf", null)
            else -> null
        }

        if (parsedMime.isBlank() || parsedMime == "application/octet-stream") {
            return inferred ?: ResolvedMimeType("application/octet-stream", null)
        }
        // Prefer exact JS/CSS MIME when upstream sends text/plain for scripts/stylesheets
        if (parsedMime == "text/plain" && inferred != null &&
            (inferred.mimeType == "text/css" || inferred.mimeType == "application/javascript")
        ) {
            return inferred
        }
        val encoding = parsedCharset ?: when {
            parsedMime.startsWith("text/") ||
                parsedMime == "application/javascript" ||
                parsedMime == "application/json" ||
                parsedMime == "image/svg+xml" -> "utf-8"
            else -> null
        }
        return ResolvedMimeType(mimeType = parsedMime, encoding = encoding)
    }

    /**
     * Parses the JS probe result `"<stylesheetLinkCount>,<loadedStyleSheetsCount>,<bodyTextLength>"`
     * returned by [STYLESHEET_SANITY_PROBE_JS].
     *
     * Returns `true` if critical assets failed OR the HTML declared `<link rel="stylesheet">`
     * tags yet `document.styleSheets.length == 0` (unstyled raw HTML) OR the page rendered empty.
     */
    fun isPageUnstyledOrBroken(
        jsProbeResult: String?,
        criticalAssetFailed: Boolean,
    ): Boolean {
        if (criticalAssetFailed) return true
        val cleaned = jsProbeResult?.trim()?.trim('"').orEmpty()
        if (cleaned.isEmpty() || cleaned == "null") return false
        val parts = cleaned.split(',')
        if (parts.size < 3) return false
        val linkCount = parts[0].trim().toIntOrNull() ?: return false
        val loadedSheets = parts[1].trim().toIntOrNull() ?: return false
        val bodyLen = parts[2].trim().toIntOrNull() ?: return false
        if (linkCount > 0 && loadedSheets == 0) return true
        if (loadedSheets == 0 && bodyLen == 0) return true
        return false
    }

    /**
     * Strips any `#fragment` portion (such as MapLibre's live `#lat=...&lng=...&z=...` hash)
     * and normalizes `/map` -> `/map/` so logical URL comparisons never trigger reload loops.
     */
    fun stripUrlFragment(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val withoutHash = trimmed.substringBefore('#')
        return normalizeMapProxyUrl(withoutHash)
    }

    /**
     * Determines whether a WebView actually needs `loadUrl(targetUrl)`.
     * Returns `false` if the target matches the last loaded logical URL OR the WebView's
     * current URL modulo `#fragment` changes — preventing infinite `#lat=` reload loops.
     */
    fun shouldReloadWebView(
        lastLoadedUrl: String?,
        currentWebViewUrl: String?,
        targetUrl: String,
    ): Boolean {
        val targetLogical = stripUrlFragment(targetUrl)
        if (targetLogical.isEmpty()) return false
        val lastLogical = stripUrlFragment(lastLoadedUrl)
        if (lastLogical.isNotEmpty() && lastLogical == targetLogical) return false
        val currentLogical = stripUrlFragment(currentWebViewUrl)
        if (currentLogical.isNotEmpty() && currentLogical == targetLogical) return false
        return true
    }

    /**
     * Builds the embedded Android `/map/` URL with theme & embed hints.
     *
     * SECURITY INVARIANT:
     * NEVER places session tokens in URL query strings (`?token=...`), preventing token leakage
     * into reverse-proxy access logs, WebView history, and `Referer` headers. Authentication is
     * delivered strictly via primed HttpOnly `mc_map_sid` cookies and same-origin request headers.
     */
    private val CANONICAL_EMBED_THEMES = setOf(
        "dawn",
        "courtyard",
        "dusk",
        "night",
        "walnut",
        "contrast",
        "botanical",
        "botanical_dark",
    )

    fun buildEmbeddedMapUrl(
        baseUrl: String,
        @Suppress("UNUSED_PARAMETER") encodedToken: String = "",
        isDarkTheme: Boolean,
        canonicalTheme: String? = null,
    ): String {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val theme = canonicalTheme?.trim()?.lowercase()?.takeIf { it in CANONICAL_EMBED_THEMES }
            ?: if (isDarkTheme) "night" else "courtyard"
        return normalizeMapProxyUrl("$cleanBase/map/?embed=android&theme=$theme")
    }

    fun withEmbedTheme(rawUrl: String, canonicalTheme: String): String {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) return clean
        val theme = canonicalTheme.trim().lowercase().takeIf { it in CANONICAL_EMBED_THEMES } ?: "courtyard"
        val replaced = Regex("([?&])theme=[^&#]*").replace(clean, "$1theme=$theme")
        return if (replaced != clean) {
            replaced
        } else {
            val sep = if ('?' in clean) '&' else '?'
            "$clean${sep}theme=$theme"
        }
    }

    fun hasExpectedEmbedTheme(rawUrl: String?, canonicalTheme: String): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val theme = canonicalTheme.trim().lowercase().takeIf { it in CANONICAL_EMBED_THEMES } ?: return false
        return Regex("(?:[?&])theme=([^&#]*)").find(rawUrl)?.groupValues?.getOrNull(1)
            ?.equals(theme, ignoreCase = true) == true
    }

    const val STYLESHEET_SANITY_PROBE_JS =
        "(function(){try{if(document.contentType && !/html/i.test(document.contentType))return '0,0,0';" +
            "var l=document.querySelectorAll('link[rel=\"stylesheet\"]').length;" +
            "var s=document.styleSheets?document.styleSheets.length:0;" +
            "var b=(document.body&&document.body.innerText)?document.body.innerText.trim().length:0;" +
            "return l+','+s+','+b;}catch(e){return '0,1,1';}})();"

    const val WEBGL_CAPABILITY_PROBE_JS =
        "(function(){var c=null,gl=null,res='none';try{" +
            "c=document.createElement('canvas');c.width=1;c.height=1;" +
            "gl=c.getContext('webgl2');" +
            "if(gl){res='webgl2';}else{" +
            "gl=c.getContext('webgl')||c.getContext('experimental-webgl');" +
            "if(gl){res='webgl1';}}" +
            "}catch(e){res='none';}finally{" +
            "try{if(gl){var ext=gl.getExtension('WEBGL_lose_context');" +
            "if(ext&&typeof ext.loseContext==='function'){ext.loseContext();}}}catch(_){}" +
            "try{if(c){c.width=c.height=0;}}catch(_){}" +
            "gl=null;c=null;}" +
            "return res;})();"
}

/**
 * Proxies trusted same-origin gateway `GET` requests (main HTML + CSS/JS/images/fonts/icons)
 * through our authenticated OkHttp client with `Authorization: Bearer <token>` so WebView
 * sub-resources NEVER fail with HTTP 401 when map subpaths require Bearer auth, and NEVER
 * leaks credentials to third-party origins.
 */
class SafeWebViewResourceInterceptor(
    okHttpClient: OkHttpClient,
    private val bearerTokenProvider: () -> String?,
    private val cookieHeaderProvider: ((String) -> String?)? = null,
    private val onSetCookieHeader: ((String, String) -> Unit)? = null,
    private val onUnauthorized: ((isForMainFrame: Boolean) -> Unit)? = null,
    private val staticAssetsOnly: Boolean = false,
) {
    private val safeClient: OkHttpClient = CrossOriginAuthHeaderStripInterceptor.ensureInstalled(okHttpClient)

    fun fetchSameOriginGet(
        trustedOrigin: WebOrigin?,
        requestUrl: String,
        method: String,
        requestHeaders: Map<String, String> = emptyMap(),
        isForMainFrame: Boolean = false,
        bypassCache: Boolean = false,
    ): InterceptedWebResource? {
        if (!method.equals("GET", ignoreCase = true)) return null
        if (!SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, requestUrl)) return null
        if (staticAssetsOnly && (isForMainFrame || !SafeWebViewProxyHelper.isStaticGameAssetUrl(requestUrl))) {
            return null
        }
        // Bypass heavy 3D models, texture packs, WASM, and media so Chromium streams them natively
        // without synchronously buffering multi-MB payloads onto the JVM heap (OOM protection).
        if (!isForMainFrame && SafeWebViewProxyHelper.isHeavyStaticOr3dAsset(requestUrl)) {
            return null
        }
        // Skip WebSocket upgrades, SSE streams, and byte-range (PMTiles 206) requests so
        // Chromium handles native streaming & partial-content caching without memory buffering.
        val pathLower = runCatching { URI(requestUrl).rawPath.orEmpty().lowercase(Locale.ROOT) }.getOrDefault("")
        if (pathLower.endsWith("/ws") ||
            pathLower.endsWith("/events") ||
            pathLower.endsWith("/sse") ||
            pathLower.endsWith("/stream")
        ) {
            return null
        }
        if (requestHeaders.entries.any { (k, v) ->
                (k.equals("Upgrade", ignoreCase = true) && v.equals("websocket", ignoreCase = true)) ||
                    (k.equals("Accept", ignoreCase = true) && v.contains("text/event-stream", ignoreCase = true)) ||
                    (k.equals("Range", ignoreCase = true) && v.isNotBlank())
            }
        ) {
            return null
        }

        val normalizedUrl = SafeWebViewProxyHelper.normalizeMapProxyUrl(requestUrl)
        val critical = SafeWebViewProxyHelper.isCriticalAssetUrl(normalizedUrl, isForMainFrame)
        val revalidateMainMapHtml = SafeWebViewProxyHelper.isMapMainDocumentRequest(
            url = normalizedUrl,
            isForMainFrame = isForMainFrame,
        )

        val reqBuilder = Request.Builder()
            .url(normalizedUrl)
            .get()
        if (trustedOrigin != null) {
            reqBuilder.tag(TrustedAuthOriginTag::class.java, TrustedAuthOriginTag(trustedOrigin))
        }

        val token = bearerTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
        if (token != null) {
            reqBuilder.header("Authorization", "Bearer $token")
            reqBuilder.header("X-Companion-Mobile-Token", token)
        }
        val cookieFromReq = requestHeaders.entries
            .firstOrNull { it.key.equals("Cookie", ignoreCase = true) }
            ?.value
            ?.takeIf { it.isNotBlank() }
        val cookieHeader = cookieFromReq ?: runCatching { cookieHeaderProvider?.invoke(normalizedUrl) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
        if (cookieHeader != null) {
            reqBuilder.header("Cookie", cookieHeader)
        }
        val accept = requestHeaders.entries.firstOrNull { it.key.equals("Accept", ignoreCase = true) }?.value
            ?.takeIf { it.isNotBlank() } ?: "*/*"
        reqBuilder.header("Accept", accept)
        val cacheableAsset = SafeWebViewProxyHelper.isOfflineCacheableAsset(
            url = normalizedUrl,
            isForMainFrame = isForMainFrame,
        )
        // Intentionally omit raw If-None-Match / If-Modified-Since on outbound OkHttp requests so
        // shouldInterceptRequest never returns a bodyless 304 to WebView, while OkHttp's internal
        // disk Cache transparently handles ETag/304 revalidation and returns full 200 bodies.
        if (!cacheableAsset) {
            reqBuilder.cacheControl(CacheControl.Builder().noStore().build())
        } else if (bypassCache || revalidateMainMapHtml) {
            reqBuilder.header("Cache-Control", "no-cache")
        }

        val networkRequest = reqBuilder.build()
        return try {
            safeClient.newCall(networkRequest).execute().use { response ->
                buildInterceptedResource(
                    response = response,
                    normalizedUrl = normalizedUrl,
                    critical = critical,
                    isForMainFrame = isForMainFrame,
                    bypassCache = bypassCache,
                    revalidateMainMapHtml = revalidateMainMapHtml,
                    fromOfflineFallback = false,
                )
            }
        } catch (_: Throwable) {
            // Offline / unreachable fallback: serve cached static assets & map tiles cleanly from
            // the bounded OkHttp disk cache instead of returning a synthetic HTTP 503 white-screen!
            if (!bypassCache && cacheableAsset && safeClient.cache != null) {
                val offlineCached = tryReadOfflineDiskCache(
                    baseRequest = networkRequest,
                    normalizedUrl = normalizedUrl,
                    critical = critical,
                    isForMainFrame = isForMainFrame,
                    revalidateMainMapHtml = revalidateMainMapHtml,
                )
                if (offlineCached != null) {
                    return offlineCached
                }
            }
            InterceptedWebResource(
                statusCode = 503,
                reasonPhrase = "Service Unavailable",
                mimeType = "text/plain",
                encoding = "utf-8",
                headers = mapOf("Cache-Control" to "no-store"),
                bodyBytes = ByteArray(0),
                isCriticalAsset = critical,
                isError = true,
            )
        }
    }

    private fun tryReadOfflineDiskCache(
        baseRequest: Request,
        normalizedUrl: String,
        critical: Boolean,
        isForMainFrame: Boolean,
        revalidateMainMapHtml: Boolean,
    ): InterceptedWebResource? {
        val cacheOnlyReq = baseRequest.newBuilder()
            .removeHeader("Cache-Control")
            .cacheControl(CacheControl.FORCE_CACHE)
            .build()
        return runCatching {
            safeClient.newCall(cacheOnlyReq).execute().use { cachedResp ->
                if (cachedResp.code !in 200..299) return@use null
                buildInterceptedResource(
                    response = cachedResp,
                    normalizedUrl = normalizedUrl,
                    critical = critical,
                    isForMainFrame = isForMainFrame,
                    bypassCache = false,
                    revalidateMainMapHtml = revalidateMainMapHtml,
                    fromOfflineFallback = true,
                )
            }
        }.getOrNull()
    }

    private fun buildInterceptedResource(
        response: Response,
        normalizedUrl: String,
        critical: Boolean,
        isForMainFrame: Boolean,
        bypassCache: Boolean,
        revalidateMainMapHtml: Boolean,
        fromOfflineFallback: Boolean,
    ): InterceptedWebResource? {
        val statusCode = response.code
        val reason = response.message.ifBlank { if (statusCode in 200..299) "OK" else "Error" }
        val setCookies = response.headers("Set-Cookie")
        if (!fromOfflineFallback && setCookies.isNotEmpty() && onSetCookieHeader != null) {
            setCookies.forEach { sc ->
                if (sc.isNotBlank()) {
                    runCatching { onSetCookieHeader?.invoke(normalizedUrl, sc) }
                }
            }
        }
        if (statusCode == 401) {
            runCatching { onUnauthorized?.invoke(isForMainFrame) }
        }
        val resolvedMime = SafeWebViewProxyHelper.resolveMimeAndEncoding(
            url = normalizedUrl,
            contentTypeHeader = response.header("Content-Type"),
        )
        val body = response.body
        val declaredLen = body?.contentLength() ?: -1L
        if (!isForMainFrame && declaredLen > MAX_INTERCEPTED_BODY_BYTES) {
            return null
        }
        val bodyBytes = if (body == null) {
            ByteArray(0)
        } else {
            readBoundedBytes(body.byteStream(), MAX_INTERCEPTED_BODY_BYTES)
                ?: return null
        }
        val isError = statusCode >= 400
        val responseHeaders = linkedMapOf<String, String>()
        response.header("Access-Control-Allow-Origin")?.let {
            responseHeaders["Access-Control-Allow-Origin"] = it
        }
        if (fromOfflineFallback) {
            responseHeaders["X-Companion-Offline-Cache"] = "hit"
        }
        if (isError || bypassCache) {
            // NEVER allow WebView HTTP disk cache to cache broken 401/404/503 stylesheets!
            responseHeaders["Cache-Control"] = "no-store, no-cache, must-revalidate"
            responseHeaders["Pragma"] = "no-cache"
        } else if (revalidateMainMapHtml) {
            // Prevent stale `/map/` HTML shell caching across server updates while keeping
            // versioned JS/CSS (`?v=...`) and vector/raster tile caches completely intact.
            responseHeaders["Cache-Control"] = "no-cache, must-revalidate"
            responseHeaders["Pragma"] = "no-cache"
        } else {
            response.header("Cache-Control")?.let { responseHeaders["Cache-Control"] = it }
        }
        val combinedVary = response.headers("Vary")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(", ")
            .takeIf { it.isNotEmpty() }
        SafeWebViewProxyHelper.appendConditionalCacheHeaders(
            targetHeaders = responseHeaders,
            isError = isError,
            bypassCache = bypassCache,
            effectiveCacheControl = responseHeaders["Cache-Control"],
            etag = response.header("ETag"),
            lastModified = response.header("Last-Modified"),
            vary = combinedVary,
        )
        return InterceptedWebResource(
            statusCode = statusCode,
            reasonPhrase = reason,
            mimeType = resolvedMime.mimeType,
            encoding = resolvedMime.encoding,
            headers = responseHeaders,
            bodyBytes = bodyBytes,
            isCriticalAsset = critical,
            isError = isError,
        )
    }

    fun toWebResourceResponse(intercepted: InterceptedWebResource): WebResourceResponse =
        WebResourceResponse(
            intercepted.mimeType,
            intercepted.encoding,
            intercepted.statusCode,
            intercepted.reasonPhrase,
            intercepted.headers,
            ByteArrayInputStream(intercepted.bodyBytes),
        )

    private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val chunk = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val n = stream.read(chunk)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(chunk, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        const val MAX_INTERCEPTED_BODY_BYTES = 4 * 1024 * 1024 // 4 MiB safety ceiling
    }
}
