package com.companion.space.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhonelinkLock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SyncLock
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme

/**
 * Dedicated Privacy & Data Transparency Disclosure sheet clearly stating:
 * 1. What stays strictly on-device
 * 2. What is synced ONLY when explicitly toggled on by the user
 * 3. Direct-to-own-host retention & zero third-party telemetry guarantee
 */
@Composable
fun PrivacyDisclosureSheet(
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = "隐私与数据透明说明",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            Text(
                text = "「陪伴空间」坚持极简克制的自托管隐私原则：零第三方云端服务器、零广告追踪、所有敏感开关默认全部关闭。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )

            DisclosureSectionCard(
                icon = Icons.Rounded.PhonelinkLock,
                title = "严格仅保存在本机（绝不上传）",
                items = listOf(
                    "加密配对凭证库：使用系统硬件安全芯片加密保存，且禁止系统云备份导出。",
                    "常用地点清单与 7 天足迹轨迹、进出时间线、离线手记日记。",
                    "自选的本地伙伴头像、日夜背景壁纸、自定义桌面图标与本机电子书原文。",
                    "本机异常崩溃记录：已自动隐藏所有密钥、内网地址与经纬度。",
                ),
            )

            DisclosureSectionCard(
                icon = Icons.Rounded.SyncLock,
                title = "仅在你主动开启后，直连你自己的电脑",
                items = listOf(
                    "位置共享（默认关闭）：支持仅前台更新或后台省电更新，随时可隐身 1 小时或一键清空云端记录。",
                    "当前在忙什么（默认关闭）：只识别听歌、看视频、办公等大类，默认隐藏聊天、支付与银行类私密应用。",
                    "正在听的歌与播客（默认关闭）：读取系统媒体会话与小宇宙播客播放信息，遵循你设定的隐私保护开关。",
                    "生活小动态与系统情景感知（默认关闭）：采用 4 档自由共享精细度（全量原始 / 完整伴侣 / 平衡伴侣 / 极简状态），支持自定义任意已安装应用与取餐码/取件码自动过期淡出，数据仅直连你自己的电脑。",
                    "健康作息、运动与早晚安信号（默认关闭）：仅同步你勾选的步数、睡眠、心率、血压或运动记录摘要。",
                    "本地影片一起看：视频原文件仅在本机解码播放，不会上传到电脑。",
                ),
            )

            DisclosureSectionCard(
                icon = Icons.Rounded.Lock,
                title = "网络安全与随时撤回控制",
                items = listOf(
                    "明文 HTTP 默认仅允许家庭局域网与虚拟专用私网；公网地址默认推荐加密 HTTPS，仅在你主动确认信任后才允许连接自建 HTTP 服务。",
                    "服务端仅在内存中短期保留实时状态；点击「清空云端位置」或「退出配对」即可立刻擦除。",
                    "可在「设置」中随时查看并远程移除其他已配对设备，或清理临时缓存并恢复默认外观而不断开连接。",
                ),
            )

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun DisclosureSectionCard(
    icon: ImageVector,
    title: String,
    items: List<String>,
) {
    val colors = BotanicalTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineRim, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(19.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
            )
        }
        items.forEach { bullet ->
            Text(
                text = "• $bullet",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
    }
}
