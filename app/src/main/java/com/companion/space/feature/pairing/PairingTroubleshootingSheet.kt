package com.companion.space.feature.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme

/**
 * Plain-Chinese pre-pairing troubleshooting checklist sheet on [PairingScreen]
 * covering Wi-Fi / Tailscale reachability, firewall port 6322, loopback mistake,
 * and expired single-use QR codes.
 */
@Composable
fun PairingTroubleshootingSheet(
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val steps = listOf(
        "检查电脑端服务是否正在运行" to
            "确认电脑没有进入休眠，AstrBot 与陪伴插件已启动，且移动连接端口（默认 6322）处于开启状态。",
        "确认手机与电脑网络互通" to
            "同一局域网下请连接同一个 Wi-Fi（关闭路由器的「AP 隔离」）；外出使用 5G 时，请确认手机和电脑两端都已开启 Tailscale 并登录同一账号。",
        "检查电脑防火墙与连接地址" to
            "请确认电脑系统防火墙已放行 6322 端口。连接地址不要填写 127.0.0.1 或 localhost，应使用电脑的局域网地址（192.168.x.x）或 Tailscale 地址（100.x.x.x）。",
        "扫码提示过期或无效时重新生成" to
            "配对二维码为一次性临时凭证，有效期通常为 2 分钟。如已超时，在电脑端「手机端连接」页面重新生成一张新二维码再扫即可。",
        "公网访问推荐加密地址（可按需信任自建 HTTP）" to
            "家庭局域网与 Tailscale 私网可以直接使用 http:// 连接；公网地址默认推荐使用 https://，若为个人自建的 HTTP 服务可在提示卡片中手动确认信任后连接。",
        "锁屏后收不到提醒？给手机电池放个行" to
            "小米 / 华为 / OPPO / vivo 等手机默认会对后台应用省电限制：在系统电池设置中设为「无限制」并允许自启动，即可稳稳保持提醒。",
    )

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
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
                        imageVector = Icons.Rounded.HelpOutline,
                        contentDescription = null,
                        tint = colors.accentPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = "连不上？按这 6 步快速排查",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            steps.forEachIndexed { idx, (title, detail) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairlineRim, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(colors.accentSoft)
                            .border(1.dp, colors.accentBorder, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${idx + 1}",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.accentPrimary,
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                        )
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
