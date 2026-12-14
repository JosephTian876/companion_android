package com.companion.space.ui.components

import android.net.Uri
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
import com.companion.space.core.media.CompanionAvatarSource
import com.companion.space.core.media.decodeAvatarThumbnail
import com.companion.space.core.media.resolveCompanionAvatarSource
import com.companion.space.ui.theme.BotanicalTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Network images are normalized to a verified local thumbnail by the paired gateway syncer. */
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

    val inline by produceState<Pair<String, android.graphics.Bitmap>?>(initialValue = null, key1 = source) {
        value = if (source is CompanionAvatarSource.InlineDataUrl) {
            withContext(Dispatchers.Default) {
                decodeAvatarThumbnail(source.rawDataUrl, 512)?.let { source.rawDataUrl to it }
            }
        } else null
    }
    val imageRequest: ImageRequest? = remember(context, source, inline) {
        val data: Any = when (source) {
            is CompanionAvatarSource.LocalFile -> File(source.path)
            is CompanionAvatarSource.ContentUri -> Uri.parse(source.uriString)
            is CompanionAvatarSource.InlineDataUrl -> inline?.takeIf { it.first == source.rawDataUrl }?.second
                ?: return@remember null
            is CompanionAvatarSource.RemoteUrl, CompanionAvatarSource.Fallback -> return@remember null
        }
        ImageRequest.Builder(context)
            .data(data)
            .crossfade(220)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .build()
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
