package com.companion.space.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.companion.space.core.model.CallTalkMode
import com.companion.space.core.model.CallTtsLanguage
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.ReaderFontChoice
import com.companion.space.core.model.ReaderLineSpacing
import com.companion.space.core.model.ReaderPaperTheme
import com.companion.space.core.search.SettingAnchorKey
import com.companion.space.core.search.SettingsFocusCoordinator
import com.companion.space.core.search.settingAnchor
import com.companion.space.ui.theme.BotanicalTheme
import kotlin.math.roundToInt

/** Local preferences only. Viewing them never creates a room or starts recording. */
@Composable
internal fun InteractionPreferences(
    settings: PrivacySettings,
    focus: SettingsFocusCoordinator?,
    update: ((PrivacySettings) -> PrivacySettings) -> Unit,
) {
    val colors = BotanicalTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = colors.hairlineRim)
        Text("通话与一起看", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
        LocalChoices(
            "说话方式", CallTalkMode.entries, settings.callTalkMode,
            { if (it == CallTalkMode.CONTINUOUS_VAD) "持续聆听" else "按住说话" },
            Modifier.settingAnchor(SettingAnchorKey.APP_CALL_MODE, focus),
        ) { selected -> update { it.copy(callTalkMode = selected) } }
        LocalChoices(
            "伙伴播报语种", CallTtsLanguage.entries, CallTtsLanguage.fromWire(settings.callTtsLanguage),
            { it.shortLabel }, Modifier.settingAnchor(SettingAnchorKey.APP_CALL_LANGUAGE, focus),
        ) { selected -> update { it.copy(callTtsLanguage = selected.wireValue) } }
        SimpleToggleRow(
            title = "息屏语音通话保活服务",
            subtitle = "锁屏或切换应用时保持语音通话与听剧不断线，挂断立即关闭省电",
            checked = settings.backgroundVoiceFgsEnabled,
            onCheckedChange = { selected -> update { it.copy(backgroundVoiceFgsEnabled = selected) } },
            modifier = Modifier.settingAnchor(SettingAnchorKey.APP_CALL_BACKGROUND_SERVICE, focus),
        )
        SimpleToggleRow(
            title = "一起看时自动降音", subtitle = "伙伴点评时暂时调低影片音量",
            checked = settings.watchTogetherAutoDuckAudio,
            onCheckedChange = { selected -> update { it.copy(watchTogetherAutoDuckAudio = selected) } },
            modifier = Modifier.settingAnchor(SettingAnchorKey.APP_WATCH_DUCK, focus),
        )
        HorizontalDivider(Modifier.padding(vertical = 8.dp), color = colors.hairlineRim)
        Column(Modifier.settingAnchor(SettingAnchorKey.APP_READER_STYLE, focus)) {
            var size by remember(settings.readerFontSizeSp) { mutableFloatStateOf(settings.readerFontSizeSp) }
            Text("一起读 · 字号 " + size.roundToInt(), style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Slider(
                value = size, onValueChange = { size = it }, valueRange = 14f..24f, steps = 9,
                onValueChangeFinished = { update { it.copy(readerFontSizeSp = size) } },
            )
            LocalChoices("字体", ReaderFontChoice.entries, settings.readerFontChoice, { it.label }) { selected ->
                update { it.copy(readerFontChoice = selected) }
            }
            LocalChoices("行距", ReaderLineSpacing.entries, settings.readerLineSpacing, { it.label }) { selected ->
                update { it.copy(readerLineSpacing = selected) }
            }
        }
        LocalChoices(
            "纸张", ReaderPaperTheme.entries, settings.readerPaperTheme, { it.label },
            Modifier.settingAnchor(SettingAnchorKey.APP_READER_PAPER, focus),
        ) { selected -> update { it.copy(readerPaperTheme = selected) } }
        SimpleToggleRow(
            title = "护眼暖光", subtitle = "为阅读页面加一层暖色",
            checked = settings.readerEyeCareFilter,
            onCheckedChange = { selected -> update { it.copy(readerEyeCareFilter = selected) } },
            modifier = Modifier.settingAnchor(SettingAnchorKey.APP_READER_EYE, focus),
        )
        SimpleToggleRow(
            title = "自动滚动", subtitle = "阅读时自动向下滚动",
            checked = settings.readerAutoScroll,
            onCheckedChange = { selected -> update { it.copy(readerAutoScroll = selected) } },
            modifier = Modifier.settingAnchor(SettingAnchorKey.APP_READER_SCROLL, focus),
        )
        SimpleToggleRow(
            title = "音量键翻页", subtitle = "在阅读页用音量键切换页面",
            checked = settings.readerVolumeKeyPageTurn,
            onCheckedChange = { selected -> update { it.copy(readerVolumeKeyPageTurn = selected) } },
            modifier = Modifier.settingAnchor(SettingAnchorKey.APP_READER_VOLUME, focus),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> LocalChoices(
    title: String, values: List<T>, selected: T, label: (T) -> String,
    modifier: Modifier = Modifier, choose: (T) -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = BotanicalTheme.colors.textPrimary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            values.forEach { value ->
                FilterChip(selected = value == selected, onClick = { choose(value) }, label = { Text(label(value)) })
            }
        }
    }
}
