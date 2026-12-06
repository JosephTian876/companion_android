package com.companion.space.ui.components

import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

/**
 * Pure JVM-testable normalized source descriptor for [CompanionAvatar] asynchronous Coil loading.
 */
@Immutable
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
            val path = trimmed.removePrefix("file://").removePrefix("FILE://").trim()
            if (path.isNotBlank()) CompanionAvatarSource.LocalFile(path) else CompanionAvatarSource.Fallback
        }

        trimmed.startsWith("/") ->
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

/**
 * Decodes an inline `data:image/...;base64,...` URI into raw image bytes for off-thread Coil decoding.
 */
internal fun decodeInlineAvatarDataUrlBytes(dataUrl: String): ByteArray? {
    val commaIdx = dataUrl.indexOf(',')
    if (commaIdx <= 0 || commaIdx >= dataUrl.lastIndex) return null
    val base64Part = dataUrl.substring(commaIdx + 1).trim()
    if (base64Part.isBlank()) return null
    return runCatching {
        Base64.decode(base64Part, Base64.DEFAULT).takeIf { it.isNotEmpty() }
    }.getOrNull()
}

/**
 * Renders the companion's portrait 100% asynchronously via Coil (`SubcomposeAsyncImage`) with
 * zero main-thread disk I/O or bitmap decoding, automatic target-size downsampling, LRU memory
 * caching, and soft crossfade transitions:
 * 1. Local custom/cached files (`/...` or `file://...`) via Coil off-thread IO decoder
 * 2. Photo picker `content://` URIs via Coil
 * 3. Inline base64 `data:image/...;base64,...` URIs decoded off-thread into Coil [ByteBuffer]
 * 4. Remote `http(s)://...` URLs via authenticated Coil loader (when paired)
 * 5. Serene botanical emblem / initial fallback while loading, on error, or when unavailable
 */
@Composable
fun CompanionAvatar(
    avatarUrl: String,
    roleName: String,
    isPaired: Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    borderWidth: Dp = 2.dp,
    fallbackIconSize: Dp = 30.dp,
    initialStyle: TextStyle = MaterialTheme.typography.headlineMedium,
) {
    val colors = BotanicalTheme.colors
    val context = LocalContext.current
    val source = remember(avatarUrl, isPaired) {
        resolveCompanionAvatarSource(avatarUrl = avatarUrl, isPaired = isPaired)
    }

    val inlineBytes by produceState<ByteArray?>(
        initialValue = null,
        key1 = source,
    ) {
        value = if (source is CompanionAvatarSource.InlineDataUrl) {
            withContext(Dispatchers.Default) {
                decodeInlineAvatarDataUrlBytes(source.rawDataUrl)
            }
        } else {
            null
        }
    }

    val imageRequest: ImageRequest? = remember(context, source, inlineBytes) {
        when (source) {
            is CompanionAvatarSource.LocalFile -> ImageRequest.Builder(context)
                .data(File(source.path))
                .crossfade(220)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()

            is CompanionAvatarSource.ContentUri -> ImageRequest.Builder(context)
                .data(Uri.parse(source.uriString))
                .crossfade(220)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                .build()

            is CompanionAvatarSource.RemoteUrl -> ImageRequest.Builder(context)
                .data(source.url)
                .crossfade(220)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .build()

            is CompanionAvatarSource.InlineDataUrl -> {
                val bytes = inlineBytes ?: return@remember null
                ImageRequest.Builder(context)
                    .data(ByteBuffer.wrap(bytes))
                    .memoryCacheKey("companion_avatar_inline_${source.rawDataUrl.hashCode()}_${bytes.size}")
                    .crossfade(220)
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .build()
            }

            CompanionAvatarSource.Fallback -> null
        }
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(colors.accentSoft, colors.warmLampSoft),
                ),
            )
            .border(
                width = borderWidth,
                color = if (isPaired) colors.accentPrimary.copy(alpha = 0.55f) else colors.accentBorder,
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (imageRequest != null) {
            SubcomposeAsyncImage(
                model = imageRequest,
                contentDescription = "$roleName 头像",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = {
                    AvatarFallbackGraphic(
                        roleName = roleName,
                        isPaired = isPaired,
                        iconSize = fallbackIconSize,
                        initialStyle = initialStyle,
                    )
                },
                error = {
                    AvatarFallbackGraphic(
                        roleName = roleName,
                        isPaired = isPaired,
                        iconSize = fallbackIconSize,
                        initialStyle = initialStyle,
                    )
                },
            )
        } else {
            AvatarFallbackGraphic(
                roleName = roleName,
                isPaired = isPaired,
                iconSize = fallbackIconSize,
                initialStyle = initialStyle,
            )
        }
    }
}

@Composable
private fun AvatarFallbackGraphic(
    roleName: String,
    isPaired: Boolean,
    iconSize: Dp,
    initialStyle: TextStyle,
) {
    val colors = BotanicalTheme.colors
    val cleanName = roleName.trim()
    if (!isPaired || cleanName.isBlank() || cleanName == "伙伴" || cleanName == "你的伙伴") {
        Icon(
            imageVector = Icons.Rounded.Spa,
            contentDescription = "伙伴头像",
            tint = colors.accentPrimary,
            modifier = Modifier.size(iconSize),
        )
    } else {
        Text(
            text = cleanName.take(1),
            style = initialStyle,
            color = colors.accentPrimary,
        )
    }
}
