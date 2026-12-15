package com.companion.space.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.companion.space.core.model.AnniversaryItem
import com.companion.space.ui.LocalDay
import com.companion.space.ui.components.CompactActionPill
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.theme.BotanicalTheme
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnniversaryManagerSheet(
    roleName: String,
    anniversaries: List<AnniversaryItem>,
    editor: AnniversaryEditor,
) {
    val draft by editor.draft.collectAsStateWithLifecycle()
    val form = draft ?: return
    val colors = BotanicalTheme.colors
    val today by LocalDay.today.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    var previousId by rememberSaveable { mutableLongStateOf(form.item.id) }
    // Back may already have hidden the modal. Recreate it on return, retaining the list and draft.
    form.pending?.let { change ->
        AlertDialog(
            onDismissRequest = { editor.resolveChange(discard = false) },
            title = { Text("放弃未保存的修改？") },
            text = { Text(if (change.next == null) "关闭后，本次修改会丢失。" else "切换后，本次修改会丢失。") },
            confirmButton = {
                TextButton(onClick = { editor.resolveChange(discard = true) }) {
                    Text("放弃修改", color = colors.coralAlert)
                }
            },
            dismissButton = {
                TextButton(onClick = { editor.resolveChange(discard = false) }) { Text("继续编辑") }
            },
        )
        return
    }

    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || editor.mayHide() },
    )
    LaunchedEffect(today) { editor.updateToday(today) }

    CompanionBottomSheet(onDismissRequest = editor::close, sheetState = sheetState) {
        val focus = LocalFocusManager.current
        LaunchedEffect(form.item.id, previousId) {
            if (previousId != form.item.id) {
                focus.clearFocus()
                list.scrollToItem(0)
                previousId = form.item.id
            }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "header") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.Cake, null, tint = colors.warmLamp)
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (form.item.id == 0L) "添加纪念日" else "编辑纪念日",
                            modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                        )
                        Text(
                            "记下和${roleName}的特别日子，首页与桌面同步倒数",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    IconButton(onClick = editor::close, enabled = !form.saving) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                    }
                }
            }
            item(key = "editor") { AnniversaryFields(form, today, editor) }
            if (anniversaries.isNotEmpty()) {
                item(key = "divider") {
                    HorizontalDivider(color = colors.hairlineRim)
                    Text(
                        "已记录的纪念日（${anniversaries.size}）",
                        modifier = Modifier.padding(top = 14.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                }
                items(anniversaries, key = { it.id }) { item ->
                    AnniversaryRow(item, today, selected = item.id == form.item.id, enabled = !form.saving) {
                        if (item.id == form.item.id) previousId = -1
                        editor.open(item)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnniversaryFields(form: AnniversaryDraft, today: LocalDate, editor: AnniversaryEditor) {
    val colors = BotanicalTheme.colors
    val item = form.item
    val enabled = !form.saving
    val shape = MaterialTheme.shapes.small
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnniversaryCountdownMath.EMOJI_CHOICES.forEach { candidate ->
                val active = candidate == item.emoji.ifBlank { "✨" }
                Box(
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(shape)
                        .background(if (active) colors.accentSoft else colors.surfaceElevated)
                        .border(1.dp, if (active) colors.accentPrimary else colors.hairlineRim, shape)
                        .selectable(active, enabled, Role.RadioButton) { editor.update(item.copy(emoji = candidate)) }
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(candidate, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        OutlinedTextField(
            value = item.title,
            onValueChange = { editor.update(item.copy(title = it)) },
            enabled = enabled,
            label = { Text("纪念日名称") },
            singleLine = true,
            shape = shape,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = item.targetDateIso,
            onValueChange = { editor.update(item.copy(targetDateIso = it)) },
            enabled = enabled,
            label = { Text("日期（年-月-日）") },
            placeholder = { Text(today.toString()) },
            supportingText = { Text("从这一天开始，每年纪念一次") },
            singleLine = true,
            shape = shape,
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                today to "今天",
                today.plusDays(30) to "30 天后",
                today.plusDays(100) to "100 天后",
                today.plusYears(1) to "明年今日",
            ).forEach { (date, label) ->
                val active = item.targetDateIso.trim() == date.toString()
                CompactActionPill(
                    text = label,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { if (active) stateDescription = "已选" },
                    onClick = { editor.update(item.copy(targetDateIso = date.toString())) },
                    containerColor = if (active) colors.accentSoft else colors.surfaceElevated,
                    borderColor = if (active) colors.accentPrimary else colors.hairlineRim,
                    contentColor = if (active) colors.accentPrimary else colors.textSecondary,
                )
            }
        }
        OutlinedTextField(
            value = item.note,
            onValueChange = { editor.update(item.copy(note = it)) },
            enabled = enabled,
            label = { Text("温柔寄语（可选）") },
            maxLines = 3,
            shape = shape,
            modifier = Modifier.fillMaxWidth(),
        )
        form.error?.let {
            Text(
                it,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.coralAlert,
            )
        }
        Button(
            onClick = if (form.conflict) editor::keepAsNew else editor::save,
            enabled = enabled,
            shape = shape,
            colors = ButtonDefaults.buttonColors(containerColor = colors.accentPrimary, contentColor = colors.accentOnPrimary),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(when {
                form.saving -> "正在保存…"
                form.conflict -> "保留输入并改为新建"
                item.id != 0L -> "保存修改"
                else -> "保存纪念日"
            })
        }
        if (item.id != 0L && !form.conflict) {
            OutlinedButton(
                onClick = { editor.open() },
                enabled = enabled,
                shape = shape,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("改为新建")
            }
        }
    }
}

@Composable
private fun AnniversaryRow(
    item: AnniversaryItem,
    today: LocalDate,
    selected: Boolean,
    enabled: Boolean,
    onEdit: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val shape = MaterialTheme.shapes.medium
    val countdown = AnniversaryCountdownMath.toCountdown(item, today)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.surfaceElevated)
            .border(1.dp, if (selected) colors.accentPrimary else colors.hairlineRim, shape)
            .clickable(enabled, onClickLabel = "编辑纪念日", role = Role.Button, onClick = onEdit)
            .semantics { if (selected) stateDescription = "正在编辑" }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(item.emoji.ifBlank { "✨" }, style = MaterialTheme.typography.titleLarge)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                item.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(item.targetDateIso, countdown?.formattedBadgeText ?: "请检查日期").joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            if (item.note.isNotBlank()) {
                Text(
                    item.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(Icons.Rounded.Edit, contentDescription = null, tint = colors.accentPrimary, modifier = Modifier.size(20.dp))
    }
}
