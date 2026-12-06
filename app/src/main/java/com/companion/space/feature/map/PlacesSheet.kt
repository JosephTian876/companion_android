package com.companion.space.feature.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLocationAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.companion.space.core.location.CoordinateSystemDetector
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.SavedPlace
import com.companion.space.ui.components.CompanionBottomSheet
import com.companion.space.ui.components.CompanionSegmentedBar
import com.companion.space.ui.components.SegmentedTabItem
import com.companion.space.ui.theme.BotanicalTheme
import java.util.Locale

@Composable
fun PlacesSheet(
    places: List<SavedPlace>,
    currentSnapshot: LocationSnapshot?,
    onSavePlace: (SavedPlace) -> Unit,
    onDeletePlace: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = BotanicalTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val curWgs = currentSnapshot?.takeIf { it.available }?.let { snap ->
        val rawLat = snap.exactLatitude ?: snap.latitude
        val rawLon = snap.exactLongitude ?: snap.longitude
        CoordinateSystemDetector.toCanonicalWgs84(rawLat, rawLon, snap.coordSystem)
    }
    val curLat = curWgs?.first
    val curLon = curWgs?.second

    var editingPlaceId by remember { mutableStateOf<Long?>(null) }
    var name by remember { mutableStateOf("") }
    var parentName by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("home") }
    var latText by remember {
        mutableStateOf(curLat?.let { String.format(Locale.US, "%.6f", it) }.orEmpty())
    }
    var lonText by remember {
        mutableStateOf(curLon?.let { String.format(Locale.US, "%.6f", it) }.orEmpty())
    }
    var radiusMeters by remember { mutableFloatStateOf(150f) }
    var aliasesText by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }

    fun resetFormToNew() {
        editingPlaceId = null
        name = ""
        parentName = ""
        kind = "home"
        latText = curLat?.let { String.format(Locale.US, "%.6f", it) }.orEmpty()
        lonText = curLon?.let { String.format(Locale.US, "%.6f", it) }.orEmpty()
        radiusMeters = 150f
        aliasesText = ""
        validationError = null
    }

    CompanionBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "常用地点管理",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "仅保存在本机，到达后自动省电并显示温馨地点称呼",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = colors.textSecondary)
                }
            }

            if (places.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    places.forEach { place ->
                        val (placeWgsLat, placeWgsLon) = CoordinateSystemDetector.toCanonicalWgs84(
                            place.latitude,
                            place.longitude,
                            place.coordSystem,
                        )
                        val distanceM = if (curLat != null && curLon != null) {
                            CoordinateSystemDetector.distanceMeters(curLat, curLon, placeWgsLat, placeWgsLon)
                        } else {
                            null
                        }
                        val isInside = distanceM != null && distanceM <= place.radiusMeters.toDouble()
                        val isBeingEdited = editingPlaceId == place.id

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (isBeingEdited) colors.accentSoft else colors.surfaceElevated)
                                .border(
                                    width = if (isBeingEdited) 1.5.dp else 1.dp,
                                    color = if (isBeingEdited) colors.accentPrimary else colors.hairlineRim,
                                    shape = RoundedCornerShape(16.dp),
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = when (place.kind) {
                                    "home" -> Icons.Rounded.Home
                                    "work" -> Icons.Rounded.Work
                                    "airport" -> Icons.Rounded.FlightTakeoff
                                    else -> Icons.Rounded.Place
                                },
                                contentDescription = null,
                                tint = colors.accentPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = place.name,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (place.parentName.isNotBlank()) {
                                        Text(
                                            text = "· ${place.parentName}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.textTertiary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (distanceM != null) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = if (isInside) colors.accentSoft else colors.surface,
                                            border = BorderStroke(
                                                1.dp,
                                                if (isInside) colors.accentBorder else colors.hairlineRim,
                                            ),
                                        ) {
                                            Text(
                                                text = if (isInside) {
                                                    "范围内 · ${LocationStatsAndRadarMath.formatDistanceCompact(distanceM)}"
                                                } else {
                                                    "距离 ${LocationStatsAndRadarMath.formatDistanceCompact(distanceM)}"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isInside) colors.accentPrimary else colors.textSecondary,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                        Text(
                                            text = "半径 ${place.radiusMeters.toInt()}m",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textTertiary,
                                        )
                                    }
                                } else {
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "%.6f, %.6f · 范围 %dm",
                                            place.latitude,
                                            place.longitude,
                                            place.radiusMeters.toInt(),
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    editingPlaceId = place.id
                                    name = place.name
                                    parentName = place.parentName
                                    kind = place.kind
                                    latText = String.format(Locale.US, "%.6f", place.latitude)
                                    lonText = String.format(Locale.US, "%.6f", place.longitude)
                                    radiusMeters = place.radiusMeters.coerceIn(50f, 500f)
                                    aliasesText = place.aliases.joinToString(", ")
                                    validationError = null
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "编辑地点",
                                    tint = colors.accentPrimary,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    if (editingPlaceId == place.id) resetFormToNew()
                                    onDeletePlace(place.id)
                                },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "删除地点",
                                    tint = colors.coralAlert,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = colors.hairlineRim)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (editingPlaceId != null) "编辑常用地点" else "添加新常用地点",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                )
                if (editingPlaceId != null) {
                    OutlinedButton(
                        onClick = ::resetFormToNew,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text("取消编辑", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                    }
                }
            }

            CompanionSegmentedBar(
                items = listOf(
                    SegmentedTabItem("home", "家", Icons.Rounded.Home),
                    SegmentedTabItem("work", "公司学校", Icons.Rounded.Work),
                    SegmentedTabItem("airport", "机场车站", Icons.Rounded.FlightTakeoff),
                    SegmentedTabItem("custom", "常去", Icons.Rounded.Place),
                ),
                selectedValue = kind,
                onSelect = { kind = it },
            )

            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    validationError = null
                },
                label = { Text("地点名称（如：家里 / 工作室 / 咖啡馆）") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = parentName,
                onValueChange = { parentName = it },
                label = { Text("所属片区 / 建筑（可选，如：大学城 / 科技园）") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = latText,
                    onValueChange = {
                        latText = it
                        validationError = null
                    },
                    label = { Text("纬度") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = lonText,
                    onValueChange = {
                        lonText = it
                        validationError = null
                    },
                    label = { Text("经度") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f),
                )
            }

            Column {
                Text(
                    text = "识别范围：${radiusMeters.toInt()} 米",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Slider(
                    value = radiusMeters,
                    onValueChange = { radiusMeters = it },
                    valueRange = 50f..500f,
                    steps = 8,
                )
            }

            OutlinedTextField(
                value = aliasesText,
                onValueChange = { aliasesText = it },
                label = { Text("别名（逗号分隔，最多 8 个，可选）") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            validationError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.coralAlert,
                )
            }

            Button(
                onClick = {
                    val cleanName = name.trim()
                    val lat = latText.trim().toDoubleOrNull()
                    val lon = lonText.trim().toDoubleOrNull()
                    if (cleanName.isBlank()) {
                        validationError = "请填写地点名称"
                        return@Button
                    }
                    if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                        validationError = "请输入有效的经纬度坐标（开启定位后会自动填入当前位置）"
                        return@Button
                    }
                    val aliases = aliasesText.split(',', '，')
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .take(8)
                    onSavePlace(
                        SavedPlace(
                            id = editingPlaceId ?: 0L,
                            name = cleanName,
                            kind = kind,
                            latitude = lat,
                            longitude = lon,
                            radiusMeters = radiusMeters,
                            aliases = aliases,
                            parentName = parentName.trim(),
                            coordSystem = "wgs84",
                        ),
                    )
                    resetFormToNew()
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentPrimary,
                    contentColor = colors.accentOnPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Icon(
                    imageVector = if (editingPlaceId != null) Icons.Rounded.Save else Icons.Rounded.AddLocationAlt,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (editingPlaceId != null) "保存地点修改" else "保存常用地点",
                    maxLines = 1,
                    softWrap = false,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
