package com.companion.space.core.media

import android.graphics.Bitmap
import java.io.File
import java.util.Base64

sealed interface CompanionAvatarSource {
    data class LocalFile(val path: String) : CompanionAvatarSource
    data class ContentUri(val uriString: String) : CompanionAvatarSource
    data class RemoteUrl(val url: String) : CompanionAvatarSource
    data class InlineDataUrl(val rawDataUrl: String) : CompanionAvatarSource
    data object Fallback : CompanionAvatarSource
}

/**
 * Classifies any raw [avatarUrl] into a strongly typed [CompanionAvatarSource] without touching
 * the filesystem or blocking the UI thread.
 */
fun resolveCompanionAvatarSource(
    avatarUrl: String,
    isPaired: Boolean,
): CompanionAvatarSource {
    val trimmed = avatarUrl.trim()
    if (trimmed.isBlank()) return CompanionAvatarSource.Fallback

    return when {
        trimmed.startsWith("data:image", ignoreCase = true) ->
            CompanionAvatarSource.InlineDataUrl(trimmed)

        trimmed.startsWith("file://", ignoreCase = true) -> {
            val path = trimmed.drop("file://".length).trim()
            if (path.isNotBlank()) CompanionAvatarSource.LocalFile(path) else CompanionAvatarSource.Fallback
        }

        trimmed.startsWith("/") || File(trimmed).isAbsolute ->
            CompanionAvatarSource.LocalFile(trimmed)

        trimmed.startsWith("content://", ignoreCase = true) ->
            CompanionAvatarSource.ContentUri(trimmed)

        isPaired && (
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) -> CompanionAvatarSource.RemoteUrl(trimmed)

        else -> CompanionAvatarSource.Fallback
    }
}

internal fun decodeAvatarThumbnail(source: String, maxEdge: Int): Bitmap? =
    when (val avatar = resolveCompanionAvatarSource(source, isPaired = false)) {
        is CompanionAvatarSource.LocalFile -> AppearanceImage.read(File(avatar.path), maxEdge)
        is CompanionAvatarSource.InlineDataUrl -> decodeAvatarDataUrl(avatar.rawDataUrl)?.let {
            AppearanceImage.decode(it, maxEdge)
        }
        else -> null
    }

internal fun decodeAvatarDataUrl(dataUrl: String): ByteArray? {
    val trimmed = dataUrl.trim()
    if (trimmed.length > AppearanceImage.MAX_AVATAR_BYTES * 2 || !trimmed.startsWith("data:image", ignoreCase = true)) return null
    val commaIdx = trimmed.indexOf(',')
    if (commaIdx <= 0 || commaIdx >= trimmed.lastIndex) return null
    val payload = trimmed.substring(commaIdx + 1).replace("\\s+".toRegex(), "")
    if (payload.isEmpty() || payload.length > (AppearanceImage.MAX_AVATAR_BYTES + 2) / 3 * 4) return null
    return runCatching { Base64.getDecoder().decode(payload) }
        .getOrNull()
        ?.takeIf { it.size in 1..AppearanceImage.MAX_AVATAR_BYTES }
}
