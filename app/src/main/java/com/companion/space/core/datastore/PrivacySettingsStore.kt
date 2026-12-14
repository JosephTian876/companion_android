package com.companion.space.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.CallTalkMode
import com.companion.space.core.model.CoordSystemMode
import com.companion.space.core.model.HapticIntensity
import com.companion.space.core.model.LifeSignalDetailLevel
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.normalizedPackageName
import com.companion.space.core.model.ProactiveTravelMode
import com.companion.space.core.model.ReaderFontChoice
import com.companion.space.core.model.ReaderLineSpacing
import com.companion.space.core.model.ReaderPaperTheme
import com.companion.space.core.model.ThemeMode
import com.companion.space.core.model.TravelReactionMode
import com.companion.space.core.preferences.GameFeatureMode
import com.companion.space.core.preferences.MapFeatureMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.privacyPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "companion_privacy_settings",
)

/**
 * Persisted Wi-Fi anchor baseline used by [com.companion.space.core.signals.WifiAnchorDetector]
 * to prevent false `arrived_home` triggers on process cold start / LMKD restart / reboot.
 */
data class PersistedWifiAnchorState(
    val lastConfirmedAnchor: String? = null,
    val lastLeftHomeAtMs: Long = 0L,
)

/**
 * Preferences DataStore backing [PrivacySettings].
 *
 * PRIVACY INVARIANT:
 * ALL opt-in flags strictly default to `false` until explicitly toggled on by the user:
 * - healthConnectEnabled, healthStepsEnabled, healthSleepEnabled, healthHeartRateEnabled,
 *   healthBloodPressureEnabled
 * - nowPlayingEnabled, gentleRoutineEnabled, screenHeartbeatEnabled
 * - locationSharingEnabled, foregroundActivityEnabled
 */
@Singleton
class PrivacySettingsStore(
    private val dataStore: DataStore<Preferences>,
) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context.privacyPreferencesDataStore)

    val settings: Flow<PrivacySettings> = dataStore.data
        .catch { cause ->
            if (cause is IOException) emit(emptyPreferences()) else throw cause
        }
        .map { prefs -> mapPreferences(prefs) }

    suspend fun currentSettings(): PrivacySettings = settings.first()

    suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        dataStore.edit { prefs ->
            val current = mapPreferences(prefs)
            val rawUpdated = transform(current)
            val normalized = synchronizeUnifiedTravelMode(current, rawUpdated)
            val grantChanged = current.effectiveLocationShareMode != normalized.effectiveLocationShareMode ||
                current.locationPausedUntilEpochMs != normalized.locationPausedUntilEpochMs ||
                current.pairingId != normalized.pairingId
            val stepsChanged = current.allowsHardwareStepTracking != normalized.allowsHardwareStepTracking ||
                current.pairingId != normalized.pairingId
            val updated = normalized.copy(
                locationGrantId = if (grantChanged) java.util.UUID.randomUUID().toString() else normalized.locationGrantId,
                stepGrantId = if (stepsChanged) java.util.UUID.randomUUID().toString() else normalized.stepGrantId,
            )
            if (updated.pairingId != current.pairingId && current.activeTripPlanJson.isNotBlank() &&
                updated.activeTripPlanJson.isBlank()
            ) {
                // Keep hand-entered plans in local storage without making them active for a new pairing.
                val oldId = current.pairingId.ifBlank { "legacy" }
                prefs[stringPreferencesKey("inactive_trip_plan_$oldId")] = current.activeTripPlanJson
            }
            writeSettings(prefs, updated)
        }
    }

    suspend fun readWifiAnchorState(): PersistedWifiAnchorState {
        val prefs = dataStore.data
            .catch { cause ->
                if (cause is IOException) emit(emptyPreferences()) else throw cause
            }
            .first()
        val anchor = prefs[KEY_WIFI_LAST_CONFIRMED_ANCHOR]?.trim()?.takeIf { it.isNotEmpty() }
        val leftHomeAtMs = prefs[KEY_WIFI_LAST_LEFT_HOME_AT_MS] ?: 0L
        return PersistedWifiAnchorState(
            lastConfirmedAnchor = anchor,
            lastLeftHomeAtMs = leftHomeAtMs,
        )
    }

    suspend fun saveWifiAnchorState(state: PersistedWifiAnchorState) {
        dataStore.edit { prefs ->
            val cleanAnchor = state.lastConfirmedAnchor?.trim().orEmpty()
            if (cleanAnchor.isEmpty()) {
                prefs.remove(KEY_WIFI_LAST_CONFIRMED_ANCHOR)
            } else {
                prefs[KEY_WIFI_LAST_CONFIRMED_ANCHOR] = cleanAnchor
            }
            prefs[KEY_WIFI_LAST_LEFT_HOME_AT_MS] = state.lastLeftHomeAtMs.coerceAtLeast(0L)
        }
    }

    private fun synchronizeUnifiedTravelMode(
        previous: PrivacySettings,
        updated: PrivacySettings,
    ): PrivacySettings {
        val reactionChanged = updated.travelReactionMode != previous.travelReactionMode
        val proactiveChanged = updated.proactiveTravelMode != previous.proactiveTravelMode
        return when {
            reactionChanged && !proactiveChanged -> updated.copy(
                proactiveTravelMode = updated.travelReactionMode.toProactiveTravelMode(),
            )
            proactiveChanged && !reactionChanged -> updated.copy(
                travelReactionMode = updated.proactiveTravelMode.toTravelReactionMode(),
            )
            else -> updated
        }
    }

    /**
     * Resets UI, appearance, reader, and call preferences to defaults while preserving
     * gateway connection metadata and NEVER touching encrypted credentials in ResilientTokenVault.
     */
    suspend fun resetUiPreferencesPreservingConnection() {
        dataStore.edit { prefs ->
            val current = mapPreferences(prefs)
            val defaults = PrivacySettings()
            val reset = current.copy(
                themeMode = defaults.themeMode,
                accentPalette = defaults.accentPalette,
                dynamicAvatarThemeEnabled = defaults.dynamicAvatarThemeEnabled,
                frostedDepth = defaults.frostedDepth,
                customAvatarPath = "",
                dayWallpaperPath = "",
                nightWallpaperPath = "",
                atmosphereParticlesEnabled = defaults.atmosphereParticlesEnabled,
                hapticIntensity = defaults.hapticIntensity,
                callTalkMode = defaults.callTalkMode,
                callTtsLanguage = defaults.callTtsLanguage,
                watchTogetherAutoDuckAudio = defaults.watchTogetherAutoDuckAudio,
                readerFontSizeSp = defaults.readerFontSizeSp,
                readerLineSpacing = defaults.readerLineSpacing,
                readerFontChoice = defaults.readerFontChoice,
                readerPaperTheme = defaults.readerPaperTheme,
                readerEyeCareFilter = defaults.readerEyeCareFilter,
                readerAutoScroll = defaults.readerAutoScroll,
                readerVolumeKeyPageTurn = defaults.readerVolumeKeyPageTurn,
            )
            writeSettings(prefs, reset)
        }
    }

    private fun writeSettings(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        updated: PrivacySettings,
    ) {
        prefs[KEY_HEALTH_CONNECT_ENABLED] = updated.healthConnectEnabled
        prefs[KEY_HEALTH_STEPS_ENABLED] = updated.healthStepsEnabled
        prefs[KEY_STEP_GRANT] = updated.stepGrantId
        prefs[KEY_HEALTH_SLEEP_ENABLED] = updated.healthSleepEnabled
        prefs[KEY_HEALTH_HEART_RATE_ENABLED] = updated.healthHeartRateEnabled
        prefs[KEY_HEALTH_BLOOD_PRESSURE_ENABLED] = updated.healthBloodPressureEnabled
        prefs[KEY_HEALTH_AVERAGE_RATE] = updated.healthAverageRateEnabled
        prefs[KEY_HEALTH_WORKOUT_DETAILS] = updated.healthWorkoutDetailsEnabled
        prefs[KEY_HEALTH_BACKGROUND] = updated.healthBackgroundEnabled
        prefs[KEY_HEALTH_EXERCISE_ENABLED] = updated.healthExerciseEnabled
        prefs[KEY_NOW_PLAYING_ENABLED] = updated.nowPlayingEnabled
        prefs[KEY_GENTLE_ROUTINE_ENABLED] = updated.gentleRoutineEnabled
        prefs[KEY_SCREEN_HEARTBEAT_ENABLED] = updated.screenHeartbeatEnabled
        prefs[KEY_DEVICE_STATUS_SHARING_ENABLED] = updated.deviceStatusSharingEnabled

        prefs[KEY_LIFE_SIGNALS_ENABLED] = updated.lifeSignalsEnabled
        prefs[KEY_LIFE_SIGNAL_ENABLED_CATEGORIES] = updated.lifeSignalEnabledCategories
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
            .joinToString("\n")
        prefs[KEY_LIFE_SIGNAL_CUSTOM_PACKAGES] = updated.lifeSignalCustomPackages
            .mapNotNull(::normalizedPackageName).distinct().joinToString("\n")
        prefs[KEY_LIFE_SIGNAL_DETAIL_LEVEL] = updated.lifeSignalDetailLevel.name
        prefs[KEY_LIFE_SIGNAL_TRANSIENT_TTL_HOURS] = updated.lifeSignalTransientTtlHours.coerceIn(2, 6)
        prefs[KEY_LIFE_SIGNAL_PERSIST_TRANSIENT] = updated.lifeSignalPersistTransient
        prefs[KEY_SYSTEM_CONTEXT_SIGNALS_ENABLED] = updated.systemContextSignalsEnabled
        prefs[KEY_PROACTIVE_TRAVEL_MODE] = updated.proactiveTravelMode.name
        prefs[KEY_HOME_WIFI_ANCHOR_HASH] = updated.homeWifiAnchorHash
        prefs[KEY_HOME_WIFI_ANCHOR_LABEL] = if (updated.homeWifiAnchorHash.isBlank()) updated.homeWifiAnchorLabel else "家"
        prefs[KEY_WORK_WIFI_ANCHOR_HASH] = updated.workWifiAnchorHash
        prefs[KEY_WORK_WIFI_ANCHOR_LABEL] = if (updated.workWifiAnchorHash.isBlank()) updated.workWifiAnchorLabel else "公司"
        prefs[KEY_WIFI_ANCHOR_SALT] = updated.wifiAnchorSalt

        prefs[KEY_LOCATION_GRANT_ID] = updated.locationGrantId
        prefs[KEY_EXTERNAL_ADDRESS] = updated.externalAddressLookup
        prefs[KEY_EXTERNAL_TILES] = updated.externalMapTiles
        prefs[KEY_LOCATION_SHARING_ENABLED] = updated.effectiveLocationShareMode != LocationShareMode.OFF
        prefs[KEY_LOCATION_SHARE_MODE] = updated.effectiveLocationShareMode.name
        prefs[KEY_LOCATION_PAUSED_UNTIL] = updated.locationPausedUntilEpochMs
        prefs[KEY_LOCATION_ACTIVITY_NOTE] = updated.locationActivityNote
        prefs[KEY_FOREGROUND_ACTIVITY_ENABLED] = updated.foregroundActivityEnabled
        prefs[KEY_ACTIVITY_PRIVACY_MODE] = updated.activityPrivacyMode
        prefs[KEY_COORD_SYSTEM_MODE] = updated.coordSystemMode.name
        prefs[KEY_TRAVEL_REACTION_MODE] = updated.travelReactionMode.name
        prefs[KEY_UNIFIED_TRAVEL_MODE] = updated.travelReactionMode.name
        prefs[KEY_ACTIVE_TRIP_PLAN_JSON] = updated.activeTripPlanJson

        prefs[KEY_MAP_FEATURE_MODE] = updated.mapFeatureMode.name
        prefs[KEY_GAME_FEATURE_MODE] = updated.gameFeatureMode.name
        prefs[KEY_THEME_MODE] = updated.themeMode.name
        prefs[KEY_ACCENT_PALETTE] = updated.accentPalette.name
        prefs[KEY_DYNAMIC_AVATAR_THEME_ENABLED] = updated.dynamicAvatarThemeEnabled
        prefs[KEY_FROSTED_DEPTH] = updated.frostedDepth.coerceIn(0f, 1f)
        prefs[KEY_CUSTOM_AVATAR_PATH] = updated.customAvatarPath
        prefs[KEY_DAY_WALLPAPER_PATH] = updated.dayWallpaperPath
        prefs[KEY_NIGHT_WALLPAPER_PATH] = updated.nightWallpaperPath
        prefs[KEY_ATMOSPHERE_PARTICLES_ENABLED] = updated.atmosphereParticlesEnabled
        prefs[KEY_HAPTIC_INTENSITY] = updated.hapticIntensity.name
        prefs[KEY_LIVE_UPDATES_ENABLED] = updated.liveUpdatesEnabled

        prefs[KEY_CALL_TALK_MODE] = updated.callTalkMode.name
        prefs[KEY_CALL_TTS_LANGUAGE] = updated.callTtsLanguage.trim().ifBlank { "follow_plugin_tts" }
        prefs[KEY_WATCH_TOGETHER_AUTO_DUCK_AUDIO] = updated.watchTogetherAutoDuckAudio
        prefs[KEY_READER_FONT_SIZE_SP] = updated.readerFontSizeSp.coerceIn(14f, 24f)
        prefs[KEY_READER_LINE_SPACING] = updated.readerLineSpacing.name
        prefs[KEY_READER_FONT_CHOICE] = updated.readerFontChoice.name
        prefs[KEY_READER_PAPER_THEME] = updated.readerPaperTheme.name
        prefs[KEY_READER_EYE_CARE_FILTER] = updated.readerEyeCareFilter
        prefs[KEY_READER_AUTO_SCROLL] = updated.readerAutoScroll
        prefs[KEY_READER_VOLUME_KEY_PAGE_TURN] = updated.readerVolumeKeyPageTurn

        prefs[KEY_PAIRING_ID] = updated.pairingId
        prefs[KEY_GATEWAY_BASE_URL] = updated.gatewayBaseUrl
        prefs[KEY_GATEWAY_FALLBACK_URLS] = updated.gatewayFallbackUrls
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")
        prefs[KEY_TRUSTED_CLEARTEXT_HOSTS] = updated.trustedCleartextHosts
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")
        prefs[KEY_DEVICE_NAME] = updated.deviceName
        prefs[KEY_CUSTOM_ROLE_ALIAS] = updated.customRoleAlias
    }

    private fun mapPreferences(prefs: Preferences): PrivacySettings {
        val effectiveMode = if (prefs[KEY_LOCATION_SHARING_ENABLED] == true) {
            parseEnum(prefs[KEY_LOCATION_SHARE_MODE], LocationShareMode.OFF)
        } else LocationShareMode.OFF
        val locEnabled = effectiveMode != LocationShareMode.OFF

        val fallbackUrls = prefs[KEY_GATEWAY_FALLBACK_URLS]
            .orEmpty()
            .split('\n', ',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        val trustedCleartextHosts = prefs[KEY_TRUSTED_CLEARTEXT_HOSTS]
            .orEmpty()
            .split('\n', ',')
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()

        val enabledSignalCategories = prefs[KEY_LIFE_SIGNAL_ENABLED_CATEGORIES]
            .orEmpty()
            .split('\n', ',')
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()

        val customSignalPackages = prefs[KEY_LIFE_SIGNAL_CUSTOM_PACKAGES].orEmpty()
            .lineSequence().mapNotNull(::normalizedPackageName).distinct().toList()

        // Backward-compatible resolution for the unified travel companion mode:
        // 1. Prefer canonical `unified_travel_mode` when present.
        // 2. Otherwise migrate seamlessly from legacy `travel_reaction_mode` / `proactive_travel_mode`.
        val rawUnifiedTravel = prefs[KEY_UNIFIED_TRAVEL_MODE]
        val resolvedTravelReaction: TravelReactionMode
        val resolvedProactiveTravel: ProactiveTravelMode
        if (!rawUnifiedTravel.isNullOrBlank()) {
            resolvedTravelReaction = parseEnum(rawUnifiedTravel, TravelReactionMode.MILESTONES)
            resolvedProactiveTravel = resolvedTravelReaction.toProactiveTravelMode()
        } else {
            val legacyReactionRaw = prefs[KEY_TRAVEL_REACTION_MODE]
            val legacyProactiveRaw = prefs[KEY_PROACTIVE_TRAVEL_MODE]
            val legacyReaction = parseEnum(legacyReactionRaw, TravelReactionMode.MILESTONES)
            val legacyProactive = parseEnum(legacyProactiveRaw, ProactiveTravelMode.MINIMAL_QUIET)
            resolvedTravelReaction = when {
                !legacyProactiveRaw.isNullOrBlank() &&
                    legacyProactive == ProactiveTravelMode.WARM_CHECK_IN &&
                    legacyReaction != TravelReactionMode.SILENT -> TravelReactionMode.ACTIVE
                !legacyReactionRaw.isNullOrBlank() -> legacyReaction
                !legacyProactiveRaw.isNullOrBlank() -> legacyProactive.toTravelReactionMode()
                else -> TravelReactionMode.MILESTONES
            }
            resolvedProactiveTravel = resolvedTravelReaction.toProactiveTravelMode()
        }

        return PrivacySettings(
            // Mandatory opt-in switches — ALL strictly default to false!
            healthConnectEnabled = prefs[KEY_HEALTH_CONNECT_ENABLED] ?: false,
            healthStepsEnabled = prefs[KEY_HEALTH_STEPS_ENABLED] ?: false,
            stepGrantId = prefs[KEY_STEP_GRANT].orEmpty(),
            healthSleepEnabled = prefs[KEY_HEALTH_SLEEP_ENABLED] ?: false,
            healthHeartRateEnabled = prefs[KEY_HEALTH_HEART_RATE_ENABLED] ?: false,
            healthBloodPressureEnabled = prefs[KEY_HEALTH_BLOOD_PRESSURE_ENABLED] ?: false,
            healthAverageRateEnabled = prefs[KEY_HEALTH_AVERAGE_RATE] ?: false,
            healthWorkoutDetailsEnabled = prefs[KEY_HEALTH_WORKOUT_DETAILS] ?: false,
            healthBackgroundEnabled = prefs[KEY_HEALTH_BACKGROUND] ?: false,
            healthExerciseEnabled = prefs[KEY_HEALTH_EXERCISE_ENABLED] ?: false,
            nowPlayingEnabled = prefs[KEY_NOW_PLAYING_ENABLED] ?: false,
            gentleRoutineEnabled = prefs[KEY_GENTLE_ROUTINE_ENABLED] ?: false,
            screenHeartbeatEnabled = prefs[KEY_SCREEN_HEARTBEAT_ENABLED] ?: false,
            deviceStatusSharingEnabled = prefs[KEY_DEVICE_STATUS_SHARING_ENABLED] ?: true,

            // Life Signals & System Native Context — ALL opt-ins default OFF!
            lifeSignalsEnabled = prefs[KEY_LIFE_SIGNALS_ENABLED] ?: false,
            lifeSignalEnabledCategories = enabledSignalCategories,
            lifeSignalCustomPackages = customSignalPackages,
            lifeSignalDetailLevel = parseEnum(
                prefs[KEY_LIFE_SIGNAL_DETAIL_LEVEL],
                LifeSignalDetailLevel.BALANCED,
            ),
            lifeSignalTransientTtlHours = (prefs[KEY_LIFE_SIGNAL_TRANSIENT_TTL_HOURS] ?: 4).coerceIn(2, 6),
            lifeSignalPersistTransient = prefs[KEY_LIFE_SIGNAL_PERSIST_TRANSIENT] ?: false,
            systemContextSignalsEnabled = prefs[KEY_SYSTEM_CONTEXT_SIGNALS_ENABLED] ?: false,
            proactiveTravelMode = resolvedProactiveTravel,
            homeWifiAnchorHash = prefs[KEY_HOME_WIFI_ANCHOR_HASH] ?: "",
            homeWifiAnchorLabel = prefs[KEY_HOME_WIFI_ANCHOR_LABEL] ?: "",
            workWifiAnchorHash = prefs[KEY_WORK_WIFI_ANCHOR_HASH] ?: "",
            workWifiAnchorLabel = prefs[KEY_WORK_WIFI_ANCHOR_LABEL] ?: "",
            wifiAnchorSalt = prefs[KEY_WIFI_ANCHOR_SALT] ?: "",

            // Explicit consent location & foreground activity — default false!
            locationSharingEnabled = locEnabled,
            locationGrantId = prefs[KEY_LOCATION_GRANT_ID].orEmpty(),
            externalAddressLookup = prefs[KEY_EXTERNAL_ADDRESS] ?: false,
            externalMapTiles = prefs[KEY_EXTERNAL_TILES] ?: false,
            locationShareMode = effectiveMode,
            locationPausedUntilEpochMs = prefs[KEY_LOCATION_PAUSED_UNTIL] ?: 0L,
            locationActivityNote = prefs[KEY_LOCATION_ACTIVITY_NOTE] ?: "",
            foregroundActivityEnabled = prefs[KEY_FOREGROUND_ACTIVITY_ENABLED] ?: false,
            activityPrivacyMode = prefs[KEY_ACTIVITY_PRIVACY_MODE] ?: true,
            coordSystemMode = parseEnum(prefs[KEY_COORD_SYSTEM_MODE], CoordSystemMode.AUTO),
            travelReactionMode = resolvedTravelReaction,
            activeTripPlanJson = prefs[KEY_ACTIVE_TRIP_PLAN_JSON] ?: "",

            // Visual & tactile preferences
            mapFeatureMode = MapFeatureMode.fromRaw(prefs[KEY_MAP_FEATURE_MODE]),
            gameFeatureMode = GameFeatureMode.fromRaw(prefs[KEY_GAME_FEATURE_MODE]),
            themeMode = parseEnum(prefs[KEY_THEME_MODE], ThemeMode.SYSTEM),
            accentPalette = parseEnum(prefs[KEY_ACCENT_PALETTE], AccentPalettePreset.BOTANICAL_JADE),
            dynamicAvatarThemeEnabled = prefs[KEY_DYNAMIC_AVATAR_THEME_ENABLED] ?: false,
            frostedDepth = (prefs[KEY_FROSTED_DEPTH] ?: 0f).coerceIn(0f, 1f),
            customAvatarPath = prefs[KEY_CUSTOM_AVATAR_PATH] ?: "",
            dayWallpaperPath = prefs[KEY_DAY_WALLPAPER_PATH] ?: "",
            nightWallpaperPath = prefs[KEY_NIGHT_WALLPAPER_PATH] ?: "",
            atmosphereParticlesEnabled = prefs[KEY_ATMOSPHERE_PARTICLES_ENABLED] ?: true,
            hapticIntensity = parseEnum(prefs[KEY_HAPTIC_INTENSITY], HapticIntensity.STANDARD),
            liveUpdatesEnabled = prefs[KEY_LIVE_UPDATES_ENABLED] ?: true,

            // Call, Watch Together & Reader UX preferences
            callTalkMode = parseEnum(prefs[KEY_CALL_TALK_MODE], CallTalkMode.CONTINUOUS_VAD),
            callTtsLanguage = (prefs[KEY_CALL_TTS_LANGUAGE] ?: "follow_plugin_tts").trim().ifBlank { "follow_plugin_tts" },
            watchTogetherAutoDuckAudio = prefs[KEY_WATCH_TOGETHER_AUTO_DUCK_AUDIO] ?: false,
            readerFontSizeSp = (prefs[KEY_READER_FONT_SIZE_SP] ?: 17f).coerceIn(14f, 24f),
            readerLineSpacing = parseEnum(prefs[KEY_READER_LINE_SPACING], ReaderLineSpacing.COMFORTABLE),
            readerFontChoice = parseEnum(prefs[KEY_READER_FONT_CHOICE], ReaderFontChoice.SYSTEM),
            readerPaperTheme = parseEnum(prefs[KEY_READER_PAPER_THEME], ReaderPaperTheme.XUAN_PAPER),
            readerEyeCareFilter = prefs[KEY_READER_EYE_CARE_FILTER] ?: false,
            readerAutoScroll = prefs[KEY_READER_AUTO_SCROLL] ?: false,
            readerVolumeKeyPageTurn = prefs[KEY_READER_VOLUME_KEY_PAGE_TURN] ?: false,

            // Connection metadata (secrets stay strictly in ResilientTokenVault)
            pairingId = prefs[KEY_PAIRING_ID].orEmpty(),
            gatewayBaseUrl = prefs[KEY_GATEWAY_BASE_URL] ?: "",
            gatewayFallbackUrls = fallbackUrls,
            trustedCleartextHosts = trustedCleartextHosts,
            deviceName = prefs[KEY_DEVICE_NAME] ?: "",
            customRoleAlias = prefs[KEY_CUSTOM_ROLE_ALIAS] ?: "",
        )
    }

    private inline fun <reified E : Enum<E>> parseEnum(raw: String?, fallback: E): E {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { enumValueOf<E>(raw) }.getOrDefault(fallback)
    }

    companion object {
        private val KEY_HEALTH_CONNECT_ENABLED = booleanPreferencesKey("health_connect_enabled")
        private val KEY_STEP_GRANT = stringPreferencesKey("step_grant")
        private val KEY_HEALTH_STEPS_ENABLED = booleanPreferencesKey("health_steps_enabled")
        private val KEY_HEALTH_SLEEP_ENABLED = booleanPreferencesKey("health_sleep_enabled")
        private val KEY_HEALTH_HEART_RATE_ENABLED = booleanPreferencesKey("health_heart_rate_enabled")
        private val KEY_HEALTH_BLOOD_PRESSURE_ENABLED = booleanPreferencesKey("health_blood_pressure_enabled")
        private val KEY_HEALTH_AVERAGE_RATE = booleanPreferencesKey("health_average_rate_enabled")
        private val KEY_HEALTH_WORKOUT_DETAILS = booleanPreferencesKey("health_workout_details_enabled")
        private val KEY_HEALTH_BACKGROUND = booleanPreferencesKey("health_background_enabled")
        private val KEY_HEALTH_EXERCISE_ENABLED = booleanPreferencesKey("health_exercise_enabled")
        private val KEY_NOW_PLAYING_ENABLED = booleanPreferencesKey("now_playing_enabled")
        private val KEY_GENTLE_ROUTINE_ENABLED = booleanPreferencesKey("gentle_routine_enabled")
        private val KEY_SCREEN_HEARTBEAT_ENABLED = booleanPreferencesKey("screen_heartbeat_enabled")
        private val KEY_DEVICE_STATUS_SHARING_ENABLED = booleanPreferencesKey("device_status_sharing_enabled")

        private val KEY_LIFE_SIGNALS_ENABLED = booleanPreferencesKey("life_signals_enabled")
        private val KEY_LIFE_SIGNAL_ENABLED_CATEGORIES = stringPreferencesKey("life_signal_enabled_categories")
        private val KEY_LIFE_SIGNAL_CUSTOM_PACKAGES = stringPreferencesKey("life_signal_custom_packages")
        private val KEY_LIFE_SIGNAL_DETAIL_LEVEL = stringPreferencesKey("life_signal_detail_level")
        private val KEY_LIFE_SIGNAL_TRANSIENT_TTL_HOURS = intPreferencesKey("life_signal_transient_ttl_hours")
        private val KEY_LIFE_SIGNAL_PERSIST_TRANSIENT = booleanPreferencesKey("life_signal_persist_transient")
        private val KEY_SYSTEM_CONTEXT_SIGNALS_ENABLED = booleanPreferencesKey("system_context_signals_enabled")
        private val KEY_PROACTIVE_TRAVEL_MODE = stringPreferencesKey("proactive_travel_mode")
        private val KEY_HOME_WIFI_ANCHOR_HASH = stringPreferencesKey("home_wifi_anchor_hash")
        private val KEY_HOME_WIFI_ANCHOR_LABEL = stringPreferencesKey("home_wifi_anchor_label")
        private val KEY_WORK_WIFI_ANCHOR_HASH = stringPreferencesKey("work_wifi_anchor_hash")
        private val KEY_WORK_WIFI_ANCHOR_LABEL = stringPreferencesKey("work_wifi_anchor_label")
        private val KEY_WIFI_ANCHOR_SALT = stringPreferencesKey("wifi_anchor_salt")

        private val KEY_EXTERNAL_ADDRESS = booleanPreferencesKey("external_address_lookup")
        private val KEY_EXTERNAL_TILES = booleanPreferencesKey("external_map_tiles")
        private val KEY_LOCATION_GRANT_ID = stringPreferencesKey("location_grant_id")
        private val KEY_LOCATION_SHARING_ENABLED = booleanPreferencesKey("location_sharing_enabled")
        private val KEY_LOCATION_SHARE_MODE = stringPreferencesKey("location_share_mode")
        private val KEY_LOCATION_PAUSED_UNTIL = longPreferencesKey("location_paused_until_epoch_ms")
        private val KEY_LOCATION_ACTIVITY_NOTE = stringPreferencesKey("location_activity_note")
        private val KEY_FOREGROUND_ACTIVITY_ENABLED = booleanPreferencesKey("foreground_activity_enabled")
        private val KEY_ACTIVITY_PRIVACY_MODE = booleanPreferencesKey("activity_privacy_mode")
        private val KEY_COORD_SYSTEM_MODE = stringPreferencesKey("coord_system_mode")
        private val KEY_TRAVEL_REACTION_MODE = stringPreferencesKey("travel_reaction_mode")
        private val KEY_UNIFIED_TRAVEL_MODE = stringPreferencesKey("unified_travel_mode")
        private val KEY_ACTIVE_TRIP_PLAN_JSON = stringPreferencesKey("active_trip_plan_json")

        private val KEY_WIFI_LAST_CONFIRMED_ANCHOR = stringPreferencesKey("wifi_anchor_last_confirmed")
        private val KEY_WIFI_LAST_LEFT_HOME_AT_MS = longPreferencesKey("wifi_anchor_last_left_home_ms")

        private val KEY_MAP_FEATURE_MODE = stringPreferencesKey(MapFeatureMode.PREF_KEY)
        private val KEY_GAME_FEATURE_MODE = stringPreferencesKey(GameFeatureMode.PREF_KEY)
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_ACCENT_PALETTE = stringPreferencesKey("accent_palette")
        private val KEY_DYNAMIC_AVATAR_THEME_ENABLED = booleanPreferencesKey("dynamic_avatar_theme_enabled")
        private val KEY_FROSTED_DEPTH = floatPreferencesKey("frosted_depth")
        private val KEY_CUSTOM_AVATAR_PATH = stringPreferencesKey("custom_avatar_path")
        private val KEY_DAY_WALLPAPER_PATH = stringPreferencesKey("day_wallpaper_path")
        private val KEY_NIGHT_WALLPAPER_PATH = stringPreferencesKey("night_wallpaper_path")
        private val KEY_ATMOSPHERE_PARTICLES_ENABLED = booleanPreferencesKey("atmosphere_particles_enabled")
        private val KEY_HAPTIC_INTENSITY = stringPreferencesKey("haptic_intensity")
        private val KEY_LIVE_UPDATES_ENABLED = booleanPreferencesKey("live_updates_enabled")

        private val KEY_CALL_TALK_MODE = stringPreferencesKey("call_talk_mode")
        private val KEY_CALL_TTS_LANGUAGE = stringPreferencesKey("call_tts_language")
        private val KEY_WATCH_TOGETHER_AUTO_DUCK_AUDIO = booleanPreferencesKey("watch_together_auto_duck_audio")
        private val KEY_READER_FONT_SIZE_SP = floatPreferencesKey("reader_font_size_sp")
        private val KEY_READER_LINE_SPACING = stringPreferencesKey("reader_line_spacing")
        private val KEY_READER_FONT_CHOICE = stringPreferencesKey("reader_font_choice")
        private val KEY_READER_PAPER_THEME = stringPreferencesKey("reader_paper_theme")
        private val KEY_READER_EYE_CARE_FILTER = booleanPreferencesKey("reader_eye_care_filter")
        private val KEY_READER_AUTO_SCROLL = booleanPreferencesKey("reader_auto_scroll")
        private val KEY_READER_VOLUME_KEY_PAGE_TURN = booleanPreferencesKey("reader_volume_key_page_turn")

        private val KEY_PAIRING_ID = stringPreferencesKey("pairing_id")
        private val KEY_GATEWAY_BASE_URL = stringPreferencesKey("gateway_base_url")
        private val KEY_GATEWAY_FALLBACK_URLS = stringPreferencesKey("gateway_fallback_urls")
        private val KEY_TRUSTED_CLEARTEXT_HOSTS = stringPreferencesKey("trusted_cleartext_hosts")
        private val KEY_DEVICE_NAME = stringPreferencesKey("device_name")
        private val KEY_CUSTOM_ROLE_ALIAS = stringPreferencesKey("custom_role_alias")
    }
}
