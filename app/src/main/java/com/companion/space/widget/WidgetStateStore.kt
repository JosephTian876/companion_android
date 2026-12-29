package com.companion.space.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import androidx.glance.appwidget.updateAll
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.companion.space.core.media.AppearanceImage
import com.companion.space.core.network.CompanionAvatarSyncer
import com.companion.space.ui.theme.CottageScheduleCapsuleResolver
import com.companion.space.ui.theme.CottageScheduleCapsuleState
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.min

@Serializable
data class WidgetDisplaySnapshot(
    val roleName: String = "伙伴",
    val moodEmoji: String = "🌿",
    val moodLabel: String = "安静陪伴中",
    val shortQuote: String = "愿你今天也过得温和而舒展。",
    val companionCity: String = "",
    val companionLocalTime: String = "",
    val companionWeatherLabel: String = "",
    val companionWeatherCondition: String = "",
    val companionWeatherCode: Int? = null,
    // Older caches always wrote false, including when no weather had been received.
    @SerialName("observedCompanionIsNight") val companionIsNight: Boolean? = null,
    val companionTempC: Double? = null,
    val roomAndActivity: String = "正在等你来聊聊",
    val userCity: String = "当前位置",
    val userWeatherLabel: String = "",
    val userWeatherCondition: String = "",
    val userWeatherCode: Int? = null,
    val userTempC: Double? = null,
    val userIsNight: Boolean = false,
    val distanceKm: Double? = null,
    val todaySteps: Int? = null,
    val stepsDateIso: String = "",
    @kotlinx.serialization.Transient val nextAnniversaryTitle: String = "",
    @kotlinx.serialization.Transient val nextAnniversaryDays: Long? = null,
    val updatedAtMs: Long = 0L,
    val lastAttemptMs: Long = 0L,
    val pairingId: String? = null,
    val customAvatar: Boolean = false,
    // Persisted Botanical theme palette, dynamic avatar seed, 144x144 avatar cache, & map gate
    val accentPaletteName: String = AccentPalettePreset.BOTANICAL_JADE.name,
    val themeModeName: String = ThemeMode.SYSTEM.name,
    val dynamicSeedArgb: Long? = null,
    val cachedAvatarLocalPath: String = "",
    val avatarVersion: String = "",
    val mapEnabled: Boolean = false,
    val todayLifeMoment: String = "",
    val showCottageScheduleCapsule: Boolean = true,
    val cottageScheduleTitle: String = "",
    val cottageScheduleTimeRange: String = "",
    val cottageScheduleProgress: String = "",
    val cottageCanonicalTheme: String = "",
    val cottageScheduleDateIso: String = "",
    val cottageScheduleEndEpochMs: Long? = null,
    val cottageScheduleIsExplicit: Boolean = false,
    val cottageScheduleStatus: String = "",
    // Decision 4 #4: Latest Polaroid postcard snapshot for the 4th 4x2 Glance widget
    val latestPostcardCaption: String = "",
    val latestPostcardCity: String = "",
    val latestPostcardWeather: String = "",
    val latestPostcardPinId: String = "",
    val latestPostcardPlace: String = "",
    val latestPostcardPorchLightOn: Boolean = false,
    val latestPostcardImageLocalPath: String = "",
    val latestPostcardImageUrl: String = "",
    val latestPostcardUpdatedMs: Long = 0L,
) {
    data class EffectiveScheduleCapsule(
        val title: String,
        val timeRange: String,
        val progress: String,
        val badgeLabel: String,
    )
    fun formattedUserTime(): String =
        LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))

    fun formattedUpdatedTime(): String {
        if (updatedAtMs <= 0L) return ""
        return runCatching {
            java.time.Instant.ofEpochMilli(updatedAtMs)
                .atZone(java.time.ZoneId.systemDefault())
                .toLocalTime()
                .format(DateTimeFormatter.ofPattern("HH:mm"))
        }.getOrDefault("")
    }

    fun syncLabel(): String {
        val time = formattedUpdatedTime()
        return when {
            lastAttemptMs <= updatedAtMs -> if (time.isBlank()) "" else "$time 已同步"
            time.isBlank() -> "离线，暂未同步"
            else -> "离线，上次同步 $time"
        }
    }

    fun formattedCompanionTemp(): String =
        companionTempC?.let { "${it.toInt()}°C" } ?: ""

    fun formattedUserTemp(): String =
        userTempC?.let { "${it.toInt()}°C" } ?: ""

    fun formattedDistanceKm(): String? = distanceKm?.let { km ->
        if (km >= 100.0 || kotlin.math.abs(km - kotlin.math.round(km)) < 0.05) {
            "${kotlin.math.round(km).toLong()} km"
        } else {
            String.format(java.util.Locale.US, "%.1f km", km)
        }
    }

    fun formattedDistanceBadge(): String? = distanceKm?.let { km ->
        if (km < 35.0) "同城共处" else "相距 ${formattedDistanceKm()}"
    }

    fun formattedTempDeltaBadge(): String? {
        val cTemp = companionTempC ?: return null
        val uTemp = userTempC ?: return null
        val diff = kotlin.math.abs(cTemp - uTemp).toInt()
        return if (diff >= 3) "温差 ${diff}°C" else null
    }

    /** Decision 4 #3: Co-Rain / Co-Snow objective resonance badge for Dual-City Glance widget. */
    fun formattedWeatherResonanceBadge(): String? {
        val res = com.companion.space.core.model.DualCityResonanceResolver.resolveWeatherResonance(
            userWeatherCode = userWeatherCode,
            userWeatherCondition = userWeatherCondition,
            userTempC = userTempC,
            companionWeather = com.companion.space.core.model.CompanionWeather(
                condition = companionWeatherCondition,
                label = companionWeatherLabel,
                temperatureC = companionTempC,
                isNight = companionIsNight,
                weatherCode = companionWeatherCode,
            ),
        )
        return res?.compactText
    }

    fun formattedAnniversaryBadge(): String? {
        val days = nextAnniversaryDays ?: return null
        val title = nextAnniversaryTitle.trim()
        return when {
            days == 0L && title.isNotBlank() -> "✨ 今天是$title"
            days == 0L -> "✨ 纪念日就在今天"
            title.isNotBlank() -> "✨ $title · ${days}天"
            else -> "✨ 纪念日 · 还有${days}天"
        }
    }

    /**
     * Returns today's valid step count, automatically expiring yesterday's cached count
     * after midnight rollover.
     */
    fun effectiveTodaySteps(todayIso: String = LocalDate.now().toString()): Int? {
        if (todaySteps == null) return null
        if (stepsDateIso.isNotBlank() && stepsDateIso != todayIso) return null
        return todaySteps
    }

    /**
     * Returns an active, non-expired explicit Cottage schedule for the 4x4 desktop widget.
     * Automatically hides non-explicit activity fallbacks (avoiding header duplication / fake
     * "进行中" badges), completed/cancelled entries, and schedules expired past midnight or end time.
     */
    fun effectiveCottageSchedule(
        todayIso: String = LocalDate.now().toString(),
        nowMs: Long = System.currentTimeMillis(),
    ): EffectiveScheduleCapsule? {
        if (!showCottageScheduleCapsule) return null
        val title = cottageScheduleTitle.trim()
        if (title.isBlank()) return null
        if (!cottageScheduleIsExplicit) return null

        val status = cottageScheduleStatus.trim().lowercase()
        if (status in CottageScheduleCapsuleResolver.TERMINAL_SCHEDULE_STATUSES) return null

        val endMs = cottageScheduleEndEpochMs
        if (endMs != null && nowMs >= endMs) return null
        if (cottageScheduleDateIso.isNotBlank() && cottageScheduleDateIso != todayIso) {
            if (endMs == null || nowMs >= endMs) return null
        }
        val isOffline = lastAttemptMs > updatedAtMs
        if (isOffline && endMs == null && updatedAtMs > 0L &&
            (nowMs - updatedAtMs) > CottageScheduleCapsuleResolver.OFFLINE_OPEN_SCHEDULE_MAX_AGE_MS
        ) {
            return null
        }

        val badge = CottageScheduleCapsuleState.resolveBadgeLabel(
            isExplicitSchedule = true,
            status = status,
        )
        return EffectiveScheduleCapsule(
            title = title,
            timeRange = cottageScheduleTimeRange.trim(),
            progress = cottageScheduleProgress.trim(),
            badgeLabel = badge,
        )
    }
}

/**
 * Shared snapshot store feeding all 3 Jetpack Glance desktop widgets (`2x2`, `4x2`, `4x4`).
 */
object WidgetStateStore {

    private const val PREFS_NAME = "companion_widget_snapshot_v1"
    private const val KEY_SNAPSHOT = "snapshot_json"
    const val WIDGET_AVATAR_FILENAME = "widget_avatar_144.png"
    const val WIDGET_AVATAR_SIZE_PX = 144
    const val WIDGET_POSTCARD_FILENAME = "widget_postcard_thumb.jpg"
    const val WIDGET_POSTCARD_MAX_DIM_PX = 320

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    /**
     * Pure JVM-testable step merger enforcing:
     * 1. Same-day `null` steps NEVER clobber a valid positive/zero step count already persisted today.
     * 2. Midnight rollover (`current.stepsDateIso != todayIso`) resets stale yesterday steps cleanly.
     */
    fun mergeHealthSteps(
        current: WidgetDisplaySnapshot,
        incomingSteps: Int?,
        todayDateIso: String = LocalDate.now().toString(),
        nowMs: Long = System.currentTimeMillis(),
    ): WidgetDisplaySnapshot {
        val isNewDay = current.stepsDateIso.isNotBlank() && current.stepsDateIso != todayDateIso
        val resolvedSteps = when {
            isNewDay -> incomingSteps
            incomingSteps != null -> {
                val prev = current.todaySteps
                if (prev != null && current.stepsDateIso == todayDateIso) {
                    maxOf(prev, incomingSteps)
                } else {
                    incomingSteps
                }
            }
            else -> current.todaySteps // Guard: NEVER clobber valid same-day steps with null!
        }
        val resolvedDate = when {
            isNewDay -> todayDateIso
            resolvedSteps != null -> todayDateIso
            else -> current.stepsDateIso
        }
        return current.copy(
            todaySteps = resolvedSteps,
            stepsDateIso = resolvedDate,
            updatedAtMs = nowMs,
        )
    }

    /**
     * Pure JVM-testable merger for theme palette, theme mode, dynamic avatar seed,
     * cached 144x144 avatar path, and map mode toggle.
     */
    fun mergeAppearance(
        current: WidgetDisplaySnapshot,
        accentPalette: AccentPalettePreset? = null,
        themeMode: ThemeMode? = null,
        dynamicSeedArgb: Long? = current.dynamicSeedArgb,
        cachedAvatarLocalPath: String? = null,
        mapEnabled: Boolean? = null,
        showCottageScheduleCapsule: Boolean? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): WidgetDisplaySnapshot = current.copy(
        accentPaletteName = accentPalette?.name ?: current.accentPaletteName,
        themeModeName = themeMode?.name ?: current.themeModeName,
        dynamicSeedArgb = dynamicSeedArgb,
        cachedAvatarLocalPath = cachedAvatarLocalPath ?: current.cachedAvatarLocalPath,
        mapEnabled = mapEnabled ?: current.mapEnabled,
        showCottageScheduleCapsule = showCottageScheduleCapsule ?: current.showCottageScheduleCapsule,
        updatedAtMs = nowMs,
    )

    private val writes = Mutex()

    private suspend fun updateWidget(action: suspend () -> Unit) = withContext(Dispatchers.IO) {
        writes.withLock { action() }
    }

    suspend fun bindPairing(context: Context, pairing: String?) = updateWidget {
        val previous = readSnapshot(context)
        if (pairing != null && previous.pairingId == pairing) return@updateWidget
        if (!previous.customAvatar) clearWidgetAvatarCache(context)
        clearWidgetPostcardCache(context)
        persistAndRefresh(
            context,
            WidgetDisplaySnapshot(
                pairingId = pairing,
                customAvatar = previous.customAvatar,
                cachedAvatarLocalPath = previous.cachedAvatarLocalPath.takeIf { previous.customAvatar }.orEmpty(),
                avatarVersion = previous.avatarVersion.takeIf { previous.customAvatar }.orEmpty(),
                dynamicSeedArgb = previous.dynamicSeedArgb.takeIf { previous.customAvatar },
                accentPaletteName = previous.accentPaletteName,
                themeModeName = previous.themeModeName,
                showCottageScheduleCapsule = previous.showCottageScheduleCapsule,
            ),
        )
    }

    fun readSnapshot(context: Context): WidgetDisplaySnapshot {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SNAPSHOT, null) ?: return backfillAvatarIfCached(context, WidgetDisplaySnapshot())
        val parsed = runCatching { json.decodeFromString<WidgetDisplaySnapshot>(raw) }
            .getOrDefault(WidgetDisplaySnapshot())
        val todayIso = LocalDate.now().toString()
        val nowMs = System.currentTimeMillis()
        val withSteps = if (parsed.stepsDateIso.isNotBlank() && parsed.stepsDateIso != todayIso) {
            parsed.copy(todaySteps = null, stepsDateIso = todayIso)
        } else {
            parsed
        }
        val withFreshSchedule = if (
            withSteps.cottageScheduleTitle.isNotBlank() &&
            withSteps.showCottageScheduleCapsule &&
            withSteps.effectiveCottageSchedule(todayIso = todayIso, nowMs = nowMs) == null
        ) {
            withSteps.copy(
                cottageScheduleTitle = "",
                cottageScheduleTimeRange = "",
                cottageScheduleProgress = "",
                cottageScheduleDateIso = "",
                cottageScheduleEndEpochMs = null,
                cottageScheduleIsExplicit = false,
                cottageScheduleStatus = "",
            )
        } else {
            withSteps
        }
        return backfillAvatarIfCached(context, withFreshSchedule)
    }

    private fun backfillAvatarIfCached(
        context: Context,
        snapshot: WidgetDisplaySnapshot,
    ): WidgetDisplaySnapshot {
        val existingPath = snapshot.cachedAvatarLocalPath.trim()
        if (existingPath.isNotBlank() && File(existingPath).let { it.exists() && it.length() > 64L }) {
            return snapshot
        }
        if (!snapshot.customAvatar && snapshot.avatarVersion.isBlank()) return snapshot
        val widgetFile = File(context.filesDir, WIDGET_AVATAR_FILENAME)
        if (widgetFile.exists() && widgetFile.length() > 64L) {
            return snapshot.copy(cachedAvatarLocalPath = widgetFile.absolutePath)
        }
        return snapshot
    }

    /**
     * Downsamples and center-crops [sourcePath] (or the synced companion portrait fallback) into a
     * lightweight 144x144 circular ARGB_8888 PNG suitable for RemoteViews binder transactions.
     */
    fun prepareWidgetAvatarCache(
        context: Context,
        sourcePath: String = "",
    ): String {
        val candidate = resolveLocalSourceFile(context, sourcePath) ?: return ""
        return runCatching {
            val decoded = AppearanceImage.read(candidate, 1024) ?: return ""
            val baked = bakeCircularAvatar(decoded, WIDGET_AVATAR_SIZE_PX)
            if (baked !== decoded) decoded.recycle()
            val target = File(context.filesDir, WIDGET_AVATAR_FILENAME)
            val tmp = try {
                AppearanceImage.writeVerified(context.filesDir, target.name, baked)
            } finally {
                baked.recycle()
            }
            try {
                java.nio.file.Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
                target.absolutePath
            } finally {
                tmp.delete()
            }
        }.getOrDefault("")
    }

    fun clearWidgetAvatarCache(context: Context) {
        runCatching { File(context.filesDir, WIDGET_AVATAR_FILENAME).delete() }
    }

    fun clearWidgetPostcardCache(context: Context) {
        runCatching { File(context.filesDir, WIDGET_POSTCARD_FILENAME).delete() }
    }

    /**
     * Downsamples raw postcard photo bytes into a bounded <= 320px JPEG stored privately in
     * `filesDir` so RemoteViews binder budgets stay small while displaying real Polaroid photos.
     */
    fun prepareWidgetPostcardImageCache(
        context: Context,
        rawBytes: ByteArray,
    ): String {
        if (rawBytes.size < 64) return ""
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return ""
            var sampleSize = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxDim / sampleSize > WIDGET_POSTCARD_MAX_DIM_PX * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts) ?: return ""
            val scale = min(
                WIDGET_POSTCARD_MAX_DIM_PX.toFloat() / decoded.width.coerceAtLeast(1),
                WIDGET_POSTCARD_MAX_DIM_PX.toFloat() / decoded.height.coerceAtLeast(1),
            ).coerceAtMost(1f)
            val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
            val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
            val scaled = if (scale < 0.99f) {
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }
            val target = File(context.filesDir, WIDGET_POSTCARD_FILENAME)
            val tmp = File(context.filesDir, "${WIDGET_POSTCARD_FILENAME}.tmp")
            try {
                tmp.outputStream().use { out ->
                    if (!scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)) {
                        return ""
                    }
                }
                java.nio.file.Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
                target.absolutePath
            } finally {
                scaled.recycle()
                runCatching { tmp.delete() }
            }
        }.getOrDefault("")
    }

    /**
     * Safely decodes the bounded Polaroid postcard thumbnail bitmap for [CompanionPostcardWidget].
     */
    fun loadWidgetPostcardBitmap(path: String): Bitmap? {
        val clean = path.trim()
        if (clean.isBlank()) return null
        val file = File(clean)
        if (!file.exists() || !file.isFile || file.length() <= 64L) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(clean, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxDim / sampleSize > WIDGET_POSTCARD_MAX_DIM_PX) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(clean, opts)
        }.getOrNull()
    }

    /**
     * Safely decodes the pre-baked 144x144 widget avatar bitmap (capped <= 192px to guard
     * RemoteViews Binder size budgets).
     */
    fun loadWidgetAvatarBitmap(path: String): Bitmap? {
        val clean = path.trim()
        if (clean.isBlank()) return null
        val file = File(clean)
        if (!file.exists() || !file.isFile || file.length() <= 64L) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(clean, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxDim / sampleSize > 192) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(clean, opts)
        }.getOrNull()
    }

    internal fun bakeCircularAvatar(source: Bitmap, sizePx: Int = WIDGET_AVATAR_SIZE_PX): Bitmap {
        val side = min(source.width, source.height).coerceAtLeast(1)
        val left = (source.width - side) / 2
        val top = (source.height - side) / 2
        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val dst = RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat())
        canvas.drawOval(dst, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(source, Rect(left, top, left + side, top + side), dst, paint)
        return output
    }

    private fun resolveLocalSourceFile(context: Context, sourcePath: String): File? {
        val clean = sourcePath.trim().removePrefix("file://")
        if (clean.isNotBlank() &&
            !clean.startsWith("http://", ignoreCase = true) &&
            !clean.startsWith("https://", ignoreCase = true) &&
            !clean.startsWith("data:", ignoreCase = true)
        ) {
            val explicit = File(clean)
            if (explicit.exists() && explicit.isFile && explicit.length() > 64L) {
                return explicit
            }
        }
        if (clean.isBlank()) {
            val owner = readSnapshot(context).pairingId
            CompanionAvatarSyncer.localPath(context, owner).takeIf { it.isNotBlank() }?.let { return File(it) }
        }
        return null
    }

    suspend fun updateFromPresence(
        context: Context,
        presence: CompanionPresence,
        health: HealthSummarySnapshot? = null,
    ) = updateWidget {
        val todayIso = LocalDate.now().toString()
        val current = readSnapshot(context)
        val withSteps = if (health != null) {
            mergeHealthSteps(current, health.todaySteps, health.dateIso.ifBlank { todayIso })
        } else {
            current
        }
        val pairedPath = CompanionAvatarSyncer.localPath(context, current.pairingId)
        val version = File(pairedPath).name.takeIf { pairedPath.isNotBlank() }.orEmpty()
        val shouldClearStaleRemoteAvatar = !current.customAvatar &&
            pairedPath.isBlank() &&
            presence.avatarUrl.isBlank() &&
            current.cachedAvatarLocalPath.isNotBlank()
        val needsAvatar = !current.customAvatar && pairedPath.isNotBlank() && pairedPath == presence.avatarUrl &&
            (current.avatarVersion != version || current.cachedAvatarLocalPath.isBlank())
        val preparedAvatar = if (needsAvatar) prepareWidgetAvatarCache(context, pairedPath) else ""
        val nextAvatar = when {
            shouldClearStaleRemoteAvatar -> {
                clearWidgetAvatarCache(context)
                ""
            }
            needsAvatar -> preparedAvatar.ifBlank { current.cachedAvatarLocalPath }
            else -> current.cachedAvatarLocalPath
        }
        val nextVersion = when {
            shouldClearStaleRemoteAvatar -> ""
            needsAvatar && preparedAvatar.isNotBlank() -> version
            else -> current.avatarVersion
        }
        val resolvedSchedule = CottageScheduleCapsuleResolver.resolveFromPresence(
            presence = presence,
            enabled = true,
            accentPalette = BotanicalGlanceThemeResolver.parsePreset(current.accentPaletteName),
            isDark = presence.weather.isNight == true,
        )
        val explicitSchedule = resolvedSchedule?.takeIf { it.isExplicitSchedule }
        val updated = withSteps.copy(
            roleName = presence.roleName.ifBlank { "伙伴" },
            moodEmoji = presence.moodEmoji.ifBlank { "🌿" },
            moodLabel = presence.moodLabel.ifBlank { "安静陪伴中" },
            shortQuote = presence.shortQuote.ifBlank { current.shortQuote },
            companionCity = presence.localCity.ifBlank { current.companionCity },
            companionLocalTime = presence.localTimeDisplay.ifBlank { current.companionLocalTime },
            companionWeatherLabel = presence.weather.label,
            companionWeatherCondition = presence.weather.condition,
            companionWeatherCode = presence.weather.weatherCode,
            companionIsNight = presence.weather.isNight,
            companionTempC = presence.weather.temperatureC,
            roomAndActivity = listOf(presence.room, presence.activity)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { current.roomAndActivity },
            cottageScheduleTitle = explicitSchedule?.title.orEmpty(),
            cottageScheduleTimeRange = explicitSchedule?.timeRange.orEmpty(),
            cottageScheduleProgress = explicitSchedule?.progressLabel.orEmpty(),
            cottageScheduleDateIso = explicitSchedule?.dateIso.orEmpty(),
            cottageScheduleEndEpochMs = explicitSchedule?.endEpochMs,
            cottageScheduleIsExplicit = explicitSchedule != null,
            cottageScheduleStatus = explicitSchedule?.status.orEmpty(),
            cottageCanonicalTheme = presence.cottageTheme.trim().ifBlank {
                resolvedSchedule?.canonicalThemeId ?: current.cottageCanonicalTheme
            },
            userCity = presence.userCity.ifBlank { current.userCity },
            distanceKm = presence.distanceKm ?: current.distanceKm,
            cachedAvatarLocalPath = nextAvatar,
            avatarVersion = nextVersion,
            updatedAtMs = System.currentTimeMillis(),
        )
        persistAndRefresh(context, updated)
    }

    suspend fun updateThemeAndAppearance(
        context: Context,
        accentPalette: AccentPalettePreset? = null,
        themeMode: ThemeMode? = null,
        customAvatarPath: String? = null,
        dynamicSeedArgb: Long? = null,
        clearDynamicSeed: Boolean = false,
        mapEnabled: Boolean? = null,
        showCottageScheduleCapsule: Boolean? = null,
    ): Boolean {
        var refreshed = false
        updateWidget {
            val current = readSnapshot(context)
            val source = customAvatarPath?.ifBlank { CompanionAvatarSyncer.localPath(context, current.pairingId) }
            val version = source?.let { File(it).name } ?: current.avatarVersion
            val nextAvatarPath = when {
                source == null -> current.cachedAvatarLocalPath
                source.isBlank() -> {
                    clearWidgetAvatarCache(context)
                    ""
                }
                version == current.avatarVersion && current.cachedAvatarLocalPath.isNotBlank() &&
                    File(current.cachedAvatarLocalPath).isFile -> current.cachedAvatarLocalPath
                else -> prepareWidgetAvatarCache(context, source).ifBlank { return@updateWidget }
            }
            val nextSeed = when {
                clearDynamicSeed -> null
                dynamicSeedArgb != null -> dynamicSeedArgb
                else -> current.dynamicSeedArgb
            }
            val updated = mergeAppearance(
                current = current,
                accentPalette = accentPalette,
                themeMode = themeMode,
                dynamicSeedArgb = nextSeed,
                cachedAvatarLocalPath = nextAvatarPath,
                mapEnabled = mapEnabled,
                showCottageScheduleCapsule = showCottageScheduleCapsule,
            ).copy(
                customAvatar = customAvatarPath?.isNotBlank() ?: current.customAvatar,
                avatarVersion = version,
                updatedAtMs = current.updatedAtMs,
            )
            refreshed = persistAndRefresh(context, updated)
        }
        return refreshed
    }

    suspend fun updateShowCottageScheduleCapsule(
        context: Context,
        show: Boolean,
    ) = updateWidget {
        val current = readSnapshot(context)
        if (current.showCottageScheduleCapsule == show) return@updateWidget
        persistAndRefresh(context, current.copy(showCottageScheduleCapsule = show))
    }

    suspend fun updateMapEnabled(
        context: Context,
        mapEnabled: Boolean,
    ) = updateWidget {
        val current = readSnapshot(context)
        if (current.mapEnabled == mapEnabled) return@updateWidget
        val updated = current.copy(
            mapEnabled = mapEnabled,
        )
        persistAndRefresh(context, updated)
    }

    suspend fun updateTodayLifeMoment(
        context: Context,
        summary: String,
    ) = updateWidget {
        val current = readSnapshot(context)
        val updated = current.copy(
            todayLifeMoment = summary.trim(),
        )
        persistAndRefresh(context, updated)
    }

    /**
     * Pure JVM-testable live map/co-build activity merger so Glance widgets refresh immediately
     * when a room co-build edit, photo pin, or memory capsule arrives without clobbering existing
     * city, weather, steps, or anniversary fields.
     */
    fun mergeMapActivity(
        current: WidgetDisplaySnapshot,
        roomName: String = "",
        activityHint: String = "",
        shortQuote: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): WidgetDisplaySnapshot {
        val cleanRoom = roomName.trim()
        val cleanActivity = activityHint.trim()
        val cleanQuote = shortQuote.trim()
        val resolvedRoomAndActivity = when {
            cleanRoom.isNotEmpty() && cleanActivity.isNotEmpty() -> "$cleanRoom · $cleanActivity"
            cleanRoom.isNotEmpty() -> {
                val existingAct = current.roomAndActivity.substringAfter(" · ", "").trim()
                if (existingAct.isNotEmpty()) "$cleanRoom · $existingAct" else cleanRoom
            }
            cleanActivity.isNotEmpty() -> {
                val existingRoom = current.roomAndActivity.substringBefore(" · ", "").trim()
                if (existingRoom.isNotEmpty() && current.roomAndActivity.contains(" · ")) {
                    "$existingRoom · $cleanActivity"
                } else {
                    cleanActivity
                }
            }
            else -> current.roomAndActivity
        }
        return current.copy(
            roomAndActivity = resolvedRoomAndActivity.ifBlank { current.roomAndActivity },
            shortQuote = cleanQuote.ifBlank { current.shortQuote },
            updatedAtMs = nowMs,
        )
    }

    suspend fun updateFromMapActivity(
        context: Context,
        roomName: String = "",
        activityHint: String = "",
        shortQuote: String = "",
    ) = updateWidget {
        val current = readSnapshot(context)
        val updated = mergeMapActivity(
            current = current,
            roomName = roomName,
            activityHint = activityHint,
            shortQuote = shortQuote,
        )
        persistAndRefresh(context, updated)
    }

    suspend fun clearHealth(context: Context) = updateWidget {
        val previous = readSnapshot(context)
        if (previous.todaySteps != null || previous.stepsDateIso.isNotBlank()) {
            persistAndRefresh(context, previous.copy(todaySteps = null, stepsDateIso = ""))
        }
    }

    suspend fun updateHealthSteps(
        context: Context,
        steps: Int?,
        todayDateIso: String = LocalDate.now().toString(),
    ) = updateWidget {
        val current = readSnapshot(context)
        val updated = mergeHealthSteps(current, steps, todayDateIso, nowMs = current.updatedAtMs)
        persistAndRefresh(context, updated)
    }

    suspend fun touchAndRefreshAll(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ) = updateWidget {
        val updated = readSnapshot(context).copy(lastAttemptMs = nowMs)
        persistAndRefresh(context, updated)
    }

    suspend fun updateLatestPostcard(
        context: Context,
        caption: String,
        city: String = "",
        pinId: String = "",
        weatherLabel: String = "",
        nowMs: Long = System.currentTimeMillis(),
        placeName: String = "",
        porchLightOn: Boolean? = null,
        cachedImageLocalPath: String? = null,
        imageUrl: String? = null,
    ) = updateWidget {
        val current = readSnapshot(context)
        val updated = current.copy(
            latestPostcardCaption = caption.trim().ifBlank { current.latestPostcardCaption },
            latestPostcardCity = city.trim().ifBlank { current.latestPostcardCity },
            latestPostcardPinId = pinId.trim().ifBlank { current.latestPostcardPinId },
            latestPostcardWeather = weatherLabel.trim().ifBlank { current.latestPostcardWeather },
            latestPostcardPlace = placeName.trim().ifBlank { current.latestPostcardPlace },
            latestPostcardPorchLightOn = porchLightOn ?: current.latestPostcardPorchLightOn,
            latestPostcardImageLocalPath = cachedImageLocalPath ?: current.latestPostcardImageLocalPath,
            latestPostcardImageUrl = imageUrl ?: current.latestPostcardImageUrl,
            latestPostcardUpdatedMs = nowMs,
            updatedAtMs = maxOf(current.updatedAtMs, nowMs),
        )
        persistAndRefresh(context, updated)
    }

    private suspend fun persistAndRefresh(context: Context, snapshot: WidgetDisplaySnapshot): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_SNAPSHOT, json.encodeToString(snapshot)).apply()
        return refreshAll(context)
    }

    private val changes = MutableStateFlow(0L)
    internal val revision = changes.asStateFlow()

    /** Open Glance sessions observe changes directly. updateAll also wakes inactive widgets. */
    suspend fun refreshAll(context: Context): Boolean = withContext(Dispatchers.IO) {
        changes.update { it + 1 }
        var refreshed = true
        for (widget in listOf(
            CompanionMiniWidget(),
            CompanionDualCityWidget(),
            CompanionDashboardWidget(),
            CompanionPostcardWidget(),
        )) {
            try {
                widget.updateAll(context)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                refreshed = false
            }
        }
        refreshed
    }
}
