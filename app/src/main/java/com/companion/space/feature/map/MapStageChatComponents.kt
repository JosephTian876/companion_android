package com.companion.space.feature.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.companion.space.ui.components.GlassCard
import com.companion.space.ui.theme.BotanicalTheme

@Composable
internal fun MapStageSceneChatHistoryCard(
    roleName: String,
    messages: List<SceneChatMessage>,
) {
    val colors = BotanicalTheme.colors
    GlassCard {
        Text(
            text = "室内轻聊记录",
            style = MaterialTheme.typography.titleSmall,
            color = colors.textSecondary,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            messages.forEach { msg ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.medium)
                            .background(
                                if (msg.isUser) colors.accentSoft else colors.surfaceElevated,
                            )
                            .border(
                                1.dp,
                                if (msg.isUser) colors.accentBorder else colors.hairlineRim,
                                MaterialTheme.shapes.medium,
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = if (msg.isUser) msg.text else "$roleName：${msg.text}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SceneLightChatBar(
    roleName: String,
    chatInput: String,
    isSending: Boolean,
    onChatInputChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = MaterialTheme.shapes.large,
        color = colors.frostedCardStrong,
        border = BorderStroke(1.dp, colors.hairlineRim),
        shadowElevation = if (colors.isDark) 3.dp else 1.5.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = chatInput,
                onValueChange = onChatInputChange,
                placeholder = { Text("在房间里轻声对${roleName}说…") },
                singleLine = true,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onSend,
                enabled = !isSending && chatInput.isNotBlank(),
            ) {
                if (isSending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.accentPrimary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "发送轻聊",
                        tint = colors.accentPrimary,
                    )
                }
            }
        }
    }
}
