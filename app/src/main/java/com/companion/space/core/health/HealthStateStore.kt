package com.companion.space.core.health

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.HealthSyncState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

private val Context.healthStateDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "companion_health_state",
)

data class StepCounterLedgerState(
    val dateIso: String = "",
    val baselineRawCounter: Float = -1f,
    val grantId: String = "",
    val estimated: Boolean = false,
    val lastRawCounter: Float = -1f,
    val accumulatedBeforeReboot: Int = 0,
    val lastBootCount: Int = -1,
    val todaySteps: Int = 0,
    val updatedAtMs: Long = 0L,
)

/**
 * Local DataStore backing:
 * 1. Hardware step counter ledger (`dateIso`, baseline, reboot accumulator, `todaySteps`)
 * 2. Persisted [HealthSummarySnapshot] keyed by `dateIso` so cold start NEVER resets to `"步数待同步"`.
 */
@Singleton
class HealthStateStore(
    private val dataStore: DataStore<Preferences>,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(context.healthStateDataStore)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    suspend fun readStepLedger(): StepCounterLedgerState {
        val prefs = dataStore.data
            .catch { cause -> if (cause is IOException) emit(emptyPreferences()) else throw cause }
            .first()
        return StepCounterLedgerState(
            dateIso = prefs[KEY_STEP_DATE_ISO] ?: "",
            grantId = prefs[KEY_STEP_GRANT].orEmpty(),
            estimated = prefs[KEY_STEP_ESTIMATED] ?: false,
            baselineRawCounter = prefs[KEY_STEP_BASELINE_RAW] ?: -1f,
            lastRawCounter = prefs[KEY_STEP_LAST_RAW] ?: -1f,
            accumulatedBeforeReboot = prefs[KEY_STEP_ACCUMULATED_REBOOT] ?: 0,
            lastBootCount = prefs[KEY_STEP_LAST_BOOT_COUNT] ?: -1,
            todaySteps = prefs[KEY_STEP_TODAY_STEPS] ?: 0,
            updatedAtMs = prefs[KEY_STEP_UPDATED_AT_MS] ?: 0L,
        )
    }

    suspend fun saveStepLedger(state: StepCounterLedgerState) {
        dataStore.edit { prefs ->
            prefs[KEY_STEP_DATE_ISO] = state.dateIso
            prefs[KEY_STEP_GRANT] = state.grantId
            prefs[KEY_STEP_ESTIMATED] = state.estimated
            prefs[KEY_STEP_BASELINE_RAW] = state.baselineRawCounter
            prefs[KEY_STEP_LAST_RAW] = state.lastRawCounter
            prefs[KEY_STEP_ACCUMULATED_REBOOT] = state.accumulatedBeforeReboot
            prefs[KEY_STEP_LAST_BOOT_COUNT] = state.lastBootCount
            prefs[KEY_STEP_TODAY_STEPS] = state.todaySteps
            prefs[KEY_STEP_UPDATED_AT_MS] = state.updatedAtMs
        }
    }

    /**
     * Reads today's persisted [HealthSummarySnapshot], returning `null` if stored data belongs to
     * an earlier calendar day (midnight rollover!) or has never been persisted.
     */
    suspend fun readTodaySummary(todayDateIso: String = currentLocalDateIso()): HealthSummarySnapshot? {
        val raw = dataStore.data
            .catch { cause -> if (cause is IOException) emit(emptyPreferences()) else throw cause }
            .map { prefs -> prefs[KEY_SUMMARY_JSON] }
            .first()
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val decoded = runCatching { json.decodeFromString<HealthSummarySnapshot>(raw) }.getOrNull()
            ?: return null
        if (decoded.dateIso.isNotBlank() && decoded.dateIso != todayDateIso) {
            return null
        }
        return decoded
    }

    suspend fun saveTodaySummary(snapshot: HealthSummarySnapshot) {
        val normalized = if (snapshot.dateIso.isBlank()) {
            snapshot.copy(dateIso = currentLocalDateIso())
        } else {
            snapshot
        }
        dataStore.edit { prefs ->
            prefs[KEY_SUMMARY_JSON] = json.encodeToString(normalized)
        }
    }

    suspend fun clearSummary() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_SUMMARY_JSON)
        }
    }

    companion object {
        private val KEY_STEP_GRANT = stringPreferencesKey("step_grant")
        private val KEY_STEP_ESTIMATED = androidx.datastore.preferences.core.booleanPreferencesKey("step_estimated")
        private val KEY_STEP_DATE_ISO = stringPreferencesKey("hw_step_date_iso")
        private val KEY_STEP_BASELINE_RAW = floatPreferencesKey("hw_step_baseline_raw")
        private val KEY_STEP_LAST_RAW = floatPreferencesKey("hw_step_last_raw")
        private val KEY_STEP_ACCUMULATED_REBOOT = intPreferencesKey("hw_step_accumulated_reboot")
        private val KEY_STEP_LAST_BOOT_COUNT = intPreferencesKey("hw_step_last_boot_count")
        private val KEY_STEP_TODAY_STEPS = intPreferencesKey("hw_step_today_steps")
        private val KEY_STEP_UPDATED_AT_MS = longPreferencesKey("hw_step_updated_at_ms")
        private val KEY_SUMMARY_JSON = stringPreferencesKey("health_summary_snapshot_json")

        fun currentLocalDateIso(zoneId: ZoneId = ZoneId.systemDefault()): String =
            LocalDate.now(zoneId).toString()
    }
}
