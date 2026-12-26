package com.companion.space.ui.components

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.companion.space.core.network.SafeWebViewProxyHelper
import com.companion.space.core.network.SafeWebViewResourceInterceptor
import com.companion.space.core.security.PrivateNetworkPolicy
import com.companion.space.ui.theme.BotanicalTheme
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.Collections

private sealed interface SafeWebViewPhase {
    data object Validating : SafeWebViewPhase
    data class Ready(val validatedUrl: String, val trustedOrigin: WebOrigin?) : SafeWebViewPhase
    data class BlockedOrError(val reason: String) : SafeWebViewPhase
}

data class WebOrigin(
    val scheme: String,
    val host: String,
    val port: Int,
)

/**
 * Pure helper verifying strict same-origin containment (scheme + host + effective port).
 */
internal object SafeWebViewOriginGuard {
    fun extractOrigin(rawUrl: String?): WebOrigin? {
        if (rawUrl.isNullOrBlank()) return null
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: return null
        val rawHost = PrivateNetworkPolicy.extractHost(uri) ?: return null
        val host = PrivateNetworkPolicy.normalizeHost(rawHost).takeIf { it.isNotBlank() } ?: return null
        val explicitPort = PrivateNetworkPolicy.extractPort(uri)
        val port = when {
            explicitPort > 0 -> explicitPort
            scheme == "https" -> 443
            else -> 80
        }
        return WebOrigin(scheme = scheme, host = host, port = port)
    }

    fun isSameOrigin(trustedOrigin: WebOrigin?, candidateUrl: String?): Boolean {
        if (trustedOrigin == null) return false
        val target = extractOrigin(candidateUrl) ?: return false
        return trustedOrigin == target
    }

    fun formatOriginRule(origin: WebOrigin): String {
        val isDefaultPort = (origin.scheme == "https" && origin.port == 443) ||
            (origin.scheme == "http" && origin.port == 80)
        val formattedHost = if (origin.host.contains(':') && !origin.host.startsWith("[")) {
            "[${origin.host}]"
        } else {
            origin.host
        }
        return if (isDefaultPort) {
            "${origin.scheme}://$formattedHost"
        } else {
            "${origin.scheme}://$formattedHost:${origin.port}"
        }
    }
}

private const val SAFE_WEBVIEW_DESTROYED_TAG = "companion_safe_webview_destroyed"

/**
 * Idempotent, leak-proof teardown for any [WebView] instance hosted inside [SafeWebView].
 * Guarantees JS interfaces, origin-scoped WebMessageListeners, and document-start scripts are
 * removed, timers/loading halted, view detached, and `destroy()` called exactly once on Rematch,
 * retry, render-process crash, or screen exit.
 */
internal fun teardownSafeWebView(
    webView: WebView,
    jsBridgeName: String?,
    webMessageChannelName: String? = null,
    documentStartScriptHandler: ScriptHandler? = null,
) {
    if (webView.tag === SAFE_WEBVIEW_DESTROYED_TAG) return
    webView.tag = SAFE_WEBVIEW_DESTROYED_TAG
    runCatching {
        if (documentStartScriptHandler != null &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            runCatching { documentStartScriptHandler.remove() }
        }
        if (!webMessageChannelName.isNullOrBlank() &&
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        ) {
            runCatching { WebViewCompat.removeWebMessageListener(webView, webMessageChannelName) }
        }
        if (!jsBridgeName.isNullOrBlank()) {
            webView.removeJavascriptInterface(jsBridgeName)
        }
        webView.setDownloadListener(null)
        webView.webChromeClient = null
        webView.webViewClient = WebViewClient()
        webView.stopLoading()
        webView.onPause()
        webView.loadUrl("about:blank")
        webView.clearHistory()
        webView.removeAllViews()
        (webView.parent as? android.view.ViewGroup)?.removeView(webView)
        webView.destroy()
    }
}

internal fun isLikelyImageDownload(url: String, mimeType: String?): Boolean {
    val cleanMime = mimeType?.trim()?.lowercase().orEmpty()
    if (cleanMime.startsWith("image/")) return true
    val cleanUrl = url.trim().lowercase()
    if (cleanUrl.startsWith("data:image/")) return true
    val pathOnly = cleanUrl.substringBefore('?').substringBefore('#')
    if (pathOnly.contains("/map/api/scene/art/") ||
        pathOnly.contains("/api/scene/art/") ||
        pathOnly.contains("/postcard")
    ) {
        return true
    }
    return pathOnly.endsWith(".png") ||
        pathOnly.endsWith(".jpg") ||
        pathOnly.endsWith(".jpeg") ||
        pathOnly.endsWith(".webp") ||
        pathOnly.endsWith(".gif")
}

/**
 * Reusable Compose WebView wrapper that:
 * 1. Validates every URL asynchronously on Dispatchers.IO BEFORE loading.
 * 2. Enforces strict same-origin navigation containment for Work/Game/Map rooms.
 * 3. Supports `WebChromeClient.onPermissionRequest` (audio/video ONLY on trusted room origin)
 *    with Android runtime permission prompting.
 * 4. Supports `WebChromeClient.onShowFileChooser` via ActivityResult picker without ever freezing.
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun SafeWebView(
    url: String,
    validateUrlOnIo: suspend (String) -> Result<String>,
    modifier: Modifier = Modifier,
    enforceSameOrigin: Boolean = true,
    refreshKey: Int = 0,
    resourceInterceptor: SafeWebViewResourceInterceptor? = null,
    onFatalAssetLoadFailure: (() -> Unit)? = null,
    jsBridge: Pair<String, Any>? = null,
    webMessageChannelName: String? = null,
    onWebMessage: ((rawJson: String) -> Unit)? = null,
    documentStartScript: String? = null,
    onLifecyclePauseScript: String? = null,
    onLifecycleResumeScript: String? = null,
    onPageFinishedScript: String? = null,
    visibleDocumentScript: String? = null,
    onWebViewReady: ((WebView) -> Unit)? = null,
    onSameOriginImageDownload: ((url: String, filename: String?) -> Unit)? = null,
    webViewFactory: ((android.content.Context) -> WebView)? = null,
    onWebViewReleased: ((WebView) -> Unit)? = null,
) {
    val colors = BotanicalTheme.colors
    val registry = checkNotNull(LocalActivityResultRegistryOwner.current).activityResultRegistry
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val normalizedInputUrl = remember(url) { SafeWebViewProxyHelper.normalizeMapProxyUrl(url) }
    val logicalInputUrl = remember(normalizedInputUrl) { SafeWebViewProxyHelper.stripUrlFragment(normalizedInputUrl) }
    var retryCounter by remember { mutableIntStateOf(0) }
    val effectiveAttempt = refreshKey + retryCounter
    var phase by remember(logicalInputUrl, effectiveAttempt) { mutableStateOf<SafeWebViewPhase>(SafeWebViewPhase.Validating) }
    var isPageLoading by remember { mutableStateOf(true) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var pageErrorMessage by remember(logicalInputUrl, effectiveAttempt) { mutableStateOf<String?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var docStartScriptHandler by remember { mutableStateOf<ScriptHandler?>(null) }
    var installedWebMessageChannel by remember { mutableStateOf<String?>(null) }
    var lastLoadedUrl by remember { mutableStateOf<String?>(null) }
    var lastLoadedAttempt by remember { mutableIntStateOf(-1) }
    val preApprovedUrls = remember(logicalInputUrl) { Collections.synchronizedSet(mutableSetOf<String>()) }
    val criticalAssetFailed = remember(logicalInputUrl, effectiveAttempt) { AtomicBoolean(false) }
    val latestOnFatalAssetFailure by rememberUpdatedState(onFatalAssetLoadFailure)
    val latestInterceptor by rememberUpdatedState(resourceInterceptor)
    val latestPageFinishedScript by rememberUpdatedState(onPageFinishedScript)
    val latestOnWebMessage by rememberUpdatedState(onWebMessage)
    val latestLifecyclePauseScript by rememberUpdatedState(onLifecyclePauseScript)
    val latestLifecycleResumeScript by rememberUpdatedState(onLifecycleResumeScript)
    val latestOnImageDownload by rememberUpdatedState(onSameOriginImageDownload)
    val latestJsBridgeName by rememberUpdatedState(jsBridge?.first)
    val latestOnWebViewReleased by rememberUpdatedState(onWebViewReleased)

    val permissions = remember(registry) {
        WebDocumentRequest(registry, ActivityResultContracts.RequestMultiplePermissions())
    }
    val files = remember(registry) {
        WebDocumentRequest(registry, ActivityResultContracts.StartActivityForResult())
    }
    var document by remember { mutableStateOf<Any?>(null) }
    var finishedDocument by remember { mutableStateOf<Any?>(null) }

    fun invalidateDocument() {
        document = null
        finishedDocument = null
        permissions.cancel()
        files.cancel()
    }

    fun release(view: WebView) {
        if (view.tag === SAFE_WEBVIEW_DESTROYED_TAG) return
        val handlerToRemove = if (webViewRef === view) docStartScriptHandler else null
        val channelToRemove = if (webViewRef === view) installedWebMessageChannel else null
        if (webViewRef === view) {
            webViewRef = null
            docStartScriptHandler = null
            installedWebMessageChannel = null
            invalidateDocument()
        }
        teardownSafeWebView(
            webView = view,
            jsBridgeName = latestJsBridgeName,
            webMessageChannelName = channelToRemove,
            documentStartScriptHandler = handlerToRemove,
        )
        latestOnWebViewReleased?.invoke(view)
    }

    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()
    LaunchedEffect(finishedDocument, visibleDocumentScript, lifecycleState, phase) {
        val view = webViewRef ?: return@LaunchedEffect
        val ready = phase as? SafeWebViewPhase.Ready ?: return@LaunchedEffect
        val script = visibleDocumentScript ?: return@LaunchedEffect
        if (finishedDocument != null && document === finishedDocument &&
            lifecycleState == Lifecycle.State.RESUMED && pageErrorMessage == null &&
            SafeWebViewOriginGuard.isSameOrigin(ready.trustedOrigin, view.url)
        ) {
            view.evaluateJavascript(script, null)
        }
    }

    LaunchedEffect(logicalInputUrl, effectiveAttempt) {
        phase = SafeWebViewPhase.Validating
        pageErrorMessage = null
        criticalAssetFailed.set(false)
        val validationResult = withContext(Dispatchers.IO) {
            validateUrlOnIo(normalizedInputUrl)
        }
        validationResult.fold(
            onSuccess = { safeUrl ->
                val finalUrl = SafeWebViewProxyHelper.normalizeMapProxyUrl(safeUrl)
                preApprovedUrls.add(finalUrl)
                preApprovedUrls.add(SafeWebViewProxyHelper.stripUrlFragment(finalUrl))
                phase = SafeWebViewPhase.Ready(
                    validatedUrl = finalUrl,
                    trustedOrigin = SafeWebViewOriginGuard.extractOrigin(finalUrl),
                )
            },
            onFailure = { error ->
                phase = SafeWebViewPhase.BlockedOrError(
                    error.message?.ifBlank { null } ?: "该地址未通过私网或加密连接校验，已拦截加载",
                )
            },
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            val wv = webViewRef ?: return@LifecycleEventObserver
            val readyOrigin = (phase as? SafeWebViewPhase.Ready)?.trustedOrigin
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    val pauseJs = latestLifecyclePauseScript
                    if (!pauseJs.isNullOrBlank() && SafeWebViewOriginGuard.isSameOrigin(readyOrigin, wv.url)) {
                        runCatching { wv.evaluateJavascript(pauseJs, null) }
                    }
                    runCatching { wv.onPause() }
                }
                Lifecycle.Event.ON_RESUME -> {
                    runCatching { wv.onResume() }
                    val resumeJs = latestLifecycleResumeScript
                    if (!resumeJs.isNullOrBlank() && SafeWebViewOriginGuard.isSameOrigin(readyOrigin, wv.url)) {
                        runCatching { wv.evaluateJavascript(resumeJs, null) }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let(::release)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        when (val current = phase) {
            is SafeWebViewPhase.Validating -> {
                SafeWebViewSkeleton(message = "正在安全校验连接地址…")
            }

            is SafeWebViewPhase.BlockedOrError -> {
                SafeWebViewErrorCard(
                    reason = current.reason,
                    onRetry = { retryCounter++ },
                )
            }

            is SafeWebViewPhase.Ready -> {
                val trustedOrigin = current.trustedOrigin
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val created = webViewFactory?.invoke(ctx) ?: WebView(ctx)
                        fun currentDocument() = webViewRef === created && document != null &&
                            SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, created.url)
                        created.apply {
                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.cacheMode = WebSettings.LOAD_DEFAULT
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.allowFileAccess = false
                            settings.allowContentAccess = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            runCatching {
                                val cm = CookieManager.getInstance()
                                cm.setAcceptCookie(true)
                                cm.setAcceptThirdPartyCookies(this, false)
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    if (view !== webViewRef) return
                                    loadProgress = newProgress
                                    if (newProgress >= 100) {
                                        isPageLoading = false
                                    }
                                }

                                override fun onPermissionRequest(request: PermissionRequest?) {
                                    if (request == null) return
                                    val reqOrigin = request.origin?.toString()
                                    if (!currentDocument() || !SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, reqOrigin)) {
                                        runCatching { request.deny() }
                                        return
                                    }

                                    val desiredResources = request.resources.filter { res ->
                                        res == PermissionRequest.RESOURCE_AUDIO_CAPTURE ||
                                            res == PermissionRequest.RESOURCE_VIDEO_CAPTURE
                                    }
                                    if (desiredResources.isEmpty()) {
                                        runCatching { request.deny() }
                                        return
                                    }

                                    val missingAndroidPerms = mutableListOf<String>()
                                    if (desiredResources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) &&
                                        ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                                    ) {
                                        missingAndroidPerms += Manifest.permission.RECORD_AUDIO
                                    }
                                    if (desiredResources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE) &&
                                        ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                                    ) {
                                        missingAndroidPerms += Manifest.permission.CAMERA
                                    }

                                    if (missingAndroidPerms.isEmpty()) {
                                        runCatching { request.grant(desiredResources.toTypedArray()) }
                                    } else {
                                        permissions.launch(request, missingAndroidPerms.toTypedArray()) { result ->
                                            val permitted = desiredResources.filter {
                                                val permission = if (it == PermissionRequest.RESOURCE_AUDIO_CAPTURE) {
                                                    Manifest.permission.RECORD_AUDIO
                                                } else Manifest.permission.CAMERA
                                                result != null && (result[permission] == true ||
                                                    ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED)
                                            }
                                            runCatching {
                                                if (currentDocument() && permitted.isNotEmpty()) {
                                                    request.grant(permitted.toTypedArray())
                                                } else request.deny()
                                            }
                                        }
                                    }
                                }

                                override fun onPermissionRequestCanceled(request: PermissionRequest?) {
                                    permissions.forget(request)
                                }

                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    filePathCallback: ValueCallback<Array<Uri>>?,
                                    fileChooserParams: FileChooserParams?,
                                ): Boolean {
                                    if (filePathCallback == null || webView !== created || !currentDocument()) return false
                                    val intent = runCatching { fileChooserParams?.createIntent() }.getOrNull() ?: return false
                                    files.launch(filePathCallback, intent) { result ->
                                        val values = if (result != null && currentDocument()) {
                                            runCatching {
                                                FileChooserParams.parseResult(result.resultCode, result.data)
                                            }.getOrNull()
                                        } else null
                                        runCatching { filePathCallback.onReceiveValue(values) }
                                    }
                                    return true
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): WebResourceResponse? {
                                    val interceptor = latestInterceptor ?: return null
                                    val reqUrl = request?.url?.toString().orEmpty()
                                    if (reqUrl.isBlank()) return null
                                    val intercepted = interceptor.fetchSameOriginGet(
                                        trustedOrigin = trustedOrigin,
                                        requestUrl = reqUrl,
                                        method = request?.method ?: "GET",
                                        requestHeaders = request?.requestHeaders.orEmpty(),
                                        isForMainFrame = request?.isForMainFrame == true,
                                        bypassCache = effectiveAttempt > 0 && request?.isForMainFrame == true,
                                    ) ?: return null
                                    if (intercepted.isError && intercepted.isCriticalAsset) {
                                        criticalAssetFailed.set(true)
                                    }
                                    return interceptor.toWebResourceResponse(intercepted)
                                }

                                override fun onPageStarted(view: WebView?, startedUrl: String?, favicon: Bitmap?) {
                                    if (view !== webViewRef || view !== created) return
                                    invalidateDocument()
                                    document = Any()
                                    isPageLoading = true
                                    pageErrorMessage = null
                                }

                                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                                    if (view !== created || view !== webViewRef || finishedUrl == "about:blank" ||
                                        SafeWebViewProxyHelper.stripUrlFragment(finishedUrl) !=
                                        SafeWebViewProxyHelper.stripUrlFragment(view.url)
                                    ) return
                                    val loaded = document ?: return
                                    isPageLoading = false
                                    finishedDocument = loaded
                                    // Inject optional trusted same-origin polish/bridge script (e.g. Game Room theme & auto-score)
                                    val injectJs = latestPageFinishedScript
                                    if (!injectJs.isNullOrBlank() &&
                                        SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, finishedUrl)
                                    ) {
                                        runCatching { view.evaluateJavascript(injectJs, null) }
                                    }
                                    // Verify CSS stylesheets actually loaded so unstyled raw HTML never gets stuck!
                                    runCatching {
                                        view.evaluateJavascript(SafeWebViewProxyHelper.STYLESHEET_SANITY_PROBE_JS) { probe ->
                                            if (view !== webViewRef || loaded !== document) return@evaluateJavascript
                                            val broken = SafeWebViewProxyHelper.isPageUnstyledOrBroken(
                                                jsProbeResult = probe,
                                                criticalAssetFailed = criticalAssetFailed.get(),
                                            )
                                            if (broken) {
                                                val fallback = latestOnFatalAssetFailure
                                                if (fallback != null) {
                                                    fallback()
                                                } else {
                                                    pageErrorMessage = "实景页面样式未能完整加载，请点击重新加载"
                                                }
                                            }
                                        }
                                    }
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val target = request?.url?.toString().orEmpty()
                                    if (target.isBlank()) return true
                                    val scheme = Uri.parse(target).scheme?.lowercase().orEmpty()
                                    if (scheme != "http" && scheme != "https") {
                                        return true
                                    }
                                    if (enforceSameOrigin && !SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, target)) {
                                        return true
                                    }
                                    val normalizedTarget = SafeWebViewProxyHelper.normalizeMapProxyUrl(target)
                                    if (preApprovedUrls.contains(normalizedTarget)) {
                                        return false
                                    }
                                    // Always validate asynchronously on Dispatchers.IO so DNS never runs on Main Thread
                                    val navigating = document
                                    scope.launch {
                                        val check = withContext(Dispatchers.IO) {
                                            validateUrlOnIo(normalizedTarget)
                                        }
                                        if (view !== webViewRef || navigating !== document) return@launch
                                        check.fold(
                                            onSuccess = { approved ->
                                                preApprovedUrls.add(approved)
                                                view?.loadUrl(approved)
                                            },
                                            onFailure = { err ->
                                                pageErrorMessage = err.message ?: "已拦截不安全的跳转地址"
                                            },
                                        )
                                    }
                                    return true
                                }

                                override fun onReceivedHttpError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    errorResponse: WebResourceResponse?,
                                ) {
                                    if (view !== webViewRef) return
                                    val status = errorResponse?.statusCode ?: 0
                                    val reqUrl = request?.url?.toString().orEmpty()
                                    if (status >= 400 && SafeWebViewProxyHelper.isCriticalAssetUrl(
                                            url = reqUrl,
                                            isForMainFrame = request?.isForMainFrame == true,
                                        )
                                    ) {
                                        criticalAssetFailed.set(true)
                                    }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    if (view !== webViewRef) return
                                    val reqUrl = request?.url?.toString().orEmpty()
                                    if (request?.isForMainFrame == true) {
                                        isPageLoading = false
                                        criticalAssetFailed.set(true)
                                        val fallback = latestOnFatalAssetFailure
                                        if (fallback != null) {
                                            fallback()
                                        } else {
                                            pageErrorMessage = "页面暂时无法打开，请检查网络或电脑端房间服务状态"
                                        }
                                    } else if (SafeWebViewProxyHelper.isCriticalAssetUrl(reqUrl, false)) {
                                        criticalAssetFailed.set(true)
                                    }
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?,
                                ): Boolean {
                                    if (view == null || view !== webViewRef) return true
                                    isPageLoading = false
                                    release(view)
                                    pageErrorMessage = if (detail?.didCrash() == true) {
                                        "页面渲染进程意外中断，点击下方按钮即可恢复"
                                    } else {
                                        "系统为节省内存暂停了页面渲染，点击下方按钮即可恢复"
                                    }
                                    return true
                                }
                            }

                            setDownloadListener { downloadUrl, _, contentDisposition, mimetype, _ ->
                                if (!currentDocument()) return@setDownloadListener
                                val handler = latestOnImageDownload ?: return@setDownloadListener
                                val rawDl = downloadUrl?.trim().orEmpty()
                                if (rawDl.isBlank() || !isLikelyImageDownload(rawDl, mimetype)) {
                                    return@setDownloadListener
                                }
                                val allowed = rawDl.startsWith("data:image/", ignoreCase = true) ||
                                    SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, rawDl)
                                if (allowed) {
                                    val guessed = runCatching {
                                        URLUtil.guessFileName(rawDl, contentDisposition, mimetype)
                                    }.getOrNull()
                                    handler(rawDl, guessed)
                                }
                            }

                            val originRule = trustedOrigin?.let(SafeWebViewOriginGuard::formatOriginRule)
                            val webMessageInstalled = if (
                                !webMessageChannelName.isNullOrBlank() &&
                                latestOnWebMessage != null &&
                                originRule != null &&
                                WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
                            ) {
                                runCatching {
                                    WebViewCompat.addWebMessageListener(
                                        this,
                                        webMessageChannelName,
                                        setOf(originRule),
                                    ) { source, message, sourceOrigin, isMainFrame, _ ->
                                        if (!isMainFrame || source !== created || webViewRef !== created) {
                                            return@addWebMessageListener
                                        }
                                        if (!SafeWebViewOriginGuard.isSameOrigin(trustedOrigin, sourceOrigin.toString())) {
                                            return@addWebMessageListener
                                        }
                                        val data = message.data ?: return@addWebMessageListener
                                        latestOnWebMessage?.invoke(data)
                                    }
                                    installedWebMessageChannel = webMessageChannelName
                                    true
                                }.getOrDefault(false)
                            } else {
                                false
                            }

                            if (!documentStartScript.isNullOrBlank() &&
                                originRule != null &&
                                WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
                            ) {
                                docStartScriptHandler = runCatching {
                                    WebViewCompat.addDocumentStartJavaScript(
                                        this,
                                        documentStartScript,
                                        setOf(originRule),
                                    )
                                }.getOrNull()
                            }

                            // Keep legacy @JavascriptInterface strictly as fallback when origin-scoped
                            // WebMessageListener is not configured or unavailable on older OS WebViews.
                            if (jsBridge != null && (!webMessageInstalled || webMessageChannelName.isNullOrBlank())) {
                                addJavascriptInterface(jsBridge.second, jsBridge.first)
                            }
                            webViewRef = this
                            onWebViewReady?.invoke(this)
                            lastLoadedUrl = current.validatedUrl
                            lastLoadedAttempt = effectiveAttempt
                            tag = current.validatedUrl
                            loadUrl(current.validatedUrl)
                        }
                    },
                    onRelease = ::release,
                    update = { webView ->
                        val taggedLastUrl = (webView.tag as? String) ?: lastLoadedUrl
                        val needsReload = effectiveAttempt != lastLoadedAttempt ||
                            SafeWebViewProxyHelper.shouldReloadWebView(
                                lastLoadedUrl = taggedLastUrl,
                                currentWebViewUrl = webView.url,
                                targetUrl = current.validatedUrl,
                            )
                        if (needsReload && pageErrorMessage == null) {
                            val logical = SafeWebViewProxyHelper.stripUrlFragment(current.validatedUrl)
                            if (preApprovedUrls.contains(current.validatedUrl) || preApprovedUrls.contains(logical)) {
                                invalidateDocument()
                                lastLoadedUrl = current.validatedUrl
                                lastLoadedAttempt = effectiveAttempt
                                webView.tag = current.validatedUrl
                                webView.loadUrl(current.validatedUrl)
                            }
                        }
                    },
                )

                if (isPageLoading && pageErrorMessage == null) {
                    LinearProgressIndicator(
                        progress = { (loadProgress / 100f).coerceIn(0.08f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .align(Alignment.TopCenter),
                        color = colors.accentPrimary,
                        trackColor = colors.surface,
                    )
                }

                pageErrorMessage?.let { err ->
                    SafeWebViewErrorCard(
                        reason = err,
                        onRetry = {
                            pageErrorMessage = null
                            retryCounter++
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SafeWebViewSkeleton(message: String) {
    val colors = BotanicalTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(
            color = colors.accentPrimary,
            strokeWidth = 2.5.dp,
            modifier = Modifier.size(32.dp),
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        Spacer(modifier = Modifier.height(20.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.75f)
                .height(14.dp)
                .clip(MaterialTheme.shapes.extraSmall)
                .background(colors.surfaceElevated),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.55f)
                .height(14.dp)
                .clip(MaterialTheme.shapes.extraSmall)
                .background(colors.surfaceElevated),
        )
    }
}

@Composable
private fun SafeWebViewErrorCard(
    reason: String,
    onRetry: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background.copy(alpha = 0.94f))
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.WifiOff,
                    contentDescription = null,
                    tint = colors.coralAlert,
                    modifier = Modifier.size(34.dp),
                )
                Text(
                    text = "暂时无法打开页面",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentPrimary,
                        contentColor = colors.accentOnPrimary,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(text = "重新加载", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}
