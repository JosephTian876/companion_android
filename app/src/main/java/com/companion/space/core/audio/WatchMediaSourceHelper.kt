package com.companion.space.core.audio

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource

/**
 * Watch Together media resolution & Media3 DASH stream-merging helper.
 * Detects Bilibili links (`bilibili.com` / `b23.tv`) that require `resolve_media`,
 * classifies `player_state.source`, and builds a Media3 [MergingMediaSource] when
 * Bilibili DASH returns separate video and `audio_url` streams.
 */
object WatchMediaSourceHelper {

    private val BILIBILI_CDN_REGEX = Regex("""(?i)(?:bilivideo\.com|bilivideo\.cn|bilibili\.com|hdslb\.com|akamaized\.net)""")

    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    fun networkLink(rawUrl: String): String? {
        val value = rawUrl.trim()
        if (value.isBlank()) return null
        val link = if ("://" in value) value else "https://$value"
        val uri = runCatching { java.net.URI(link) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https") ||
            uri.host == null || uri.rawUserInfo != null
        ) return null
        return link.takeIf { "://" in value || isBilibiliHost(uri.host) }
    }

    private fun isBilibiliHost(host: String): Boolean =
        host.equals("bilibili.com", true) || host.endsWith(".bilibili.com", true) ||
            host.equals("b23.tv", true) || host.endsWith(".b23.tv", true)

    fun isBilibiliUrl(rawUrl: String): Boolean =
        networkLink(rawUrl)?.let { isBilibiliHost(java.net.URI(it).host) } ?: false

    fun classifySource(rawUrl: String, resolvedFromBilibili: Boolean = false): String {
        val lower = rawUrl.trim().lowercase()
        return when {
            resolvedFromBilibili || isBilibiliUrl(lower) || BILIBILI_CDN_REGEX.containsMatchIn(lower) -> "bilibili"
            lower.startsWith("content://") || lower.startsWith("file://") -> "local"
            else -> "url"
        }
    }

    fun shouldMergeAudioStream(videoUrl: String, audioUrl: String?): Boolean =
        videoUrl.isNotBlank() && !audioUrl.isNullOrBlank()

    fun buildHttpHeaders(videoUrl: String, source: String): Map<String, String> {
        val needsBiliReferer = source.equals("bilibili", ignoreCase = true) ||
            BILIBILI_CDN_REGEX.containsMatchIn(videoUrl)
        return if (needsBiliReferer) {
            mapOf(
                "Referer" to "https://www.bilibili.com/",
                "Origin" to "https://www.bilibili.com",
            )
        } else {
            emptyMap()
        }
    }

    @OptIn(UnstableApi::class)
    fun buildMediaSource(
        context: Context,
        videoUrl: String,
        audioUrl: String?,
        source: String,
    ): MediaSource {
        val lower = videoUrl.trim().lowercase()
        val isLocal = lower.startsWith("content://") || lower.startsWith("file://")

        val dataSourceFactory = if (isLocal) {
            DefaultDataSource.Factory(context)
        } else {
            val headers = buildHttpHeaders(videoUrl, source)
            val httpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(DEFAULT_USER_AGENT)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(25_000)
            if (headers.isNotEmpty()) {
                httpFactory.setDefaultRequestProperties(headers)
            }
            DefaultDataSource.Factory(context, httpFactory)
        }

        val videoSource = ProgressiveMediaSource.Factory(dataSourceFactory)
            .createMediaSource(MediaItem.fromUri(videoUrl))

        if (shouldMergeAudioStream(videoUrl, audioUrl)) {
            val audioHeaders = buildHttpHeaders(audioUrl!!, source)
            val audioHttpFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(DEFAULT_USER_AGENT)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(25_000)
            if (audioHeaders.isNotEmpty()) {
                audioHttpFactory.setDefaultRequestProperties(audioHeaders)
            }
            val audioSource = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(context, audioHttpFactory))
                .createMediaSource(MediaItem.fromUri(audioUrl))
            return MergingMediaSource(videoSource, audioSource)
        }

        return videoSource
    }
}
