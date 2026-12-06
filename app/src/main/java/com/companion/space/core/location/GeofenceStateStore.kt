package com.companion.space.core.location

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.geofenceStateDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "companion_geofence_state",
)

/**
 * Durable geofence active-place state persisted across service restarts and Doze process kills
 * so arrival dwell remains continuous and duplicate ENTER / dropped EXIT events never occur.
 */
data class PersistedGeofenceState(
    val activePlaceId: Long? = null,
    val activePlaceEnteredAtMs: Long = 0L,
    val dwellReportedForPlaceId: Long? = null,
    val lastConfirmedPlaceName: String = "",
    val lastConfirmedPlaceKind: String = "custom",
)

@Singleton
class GeofenceStateStore(
    private val dataStore: DataStore<Preferences>,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(context.geofenceStateDataStore)

    suspend fun read(): PersistedGeofenceState {
        val prefs = dataStore.data
            .catch { cause -> if (cause is IOException) emit(emptyPreferences()) else throw cause }
            .first()
        val activeId = prefs[KEY_ACTIVE_PLACE_ID]?.takeIf { it > 0L }
        val dwellId = prefs[KEY_DWELL_REPORTED_PLACE_ID]?.takeIf { it > 0L }
        return PersistedGeofenceState(
            activePlaceId = activeId,
            activePlaceEnteredAtMs = prefs[KEY_ACTIVE_PLACE_ENTERED_AT_MS] ?: 0L,
            dwellReportedForPlaceId = dwellId,
            lastConfirmedPlaceName = prefs[KEY_LAST_CONFIRMED_PLACE_NAME].orEmpty(),
            lastConfirmedPlaceKind = prefs[KEY_LAST_CONFIRMED_PLACE_KIND].orEmpty().ifBlank { "custom" },
        )
    }

    suspend fun save(state: PersistedGeofenceState) {
        dataStore.edit { prefs ->
            prefs[KEY_ACTIVE_PLACE_ID] = state.activePlaceId ?: -1L
            prefs[KEY_ACTIVE_PLACE_ENTERED_AT_MS] = state.activePlaceEnteredAtMs
            prefs[KEY_DWELL_REPORTED_PLACE_ID] = state.dwellReportedForPlaceId ?: -1L
            prefs[KEY_LAST_CONFIRMED_PLACE_NAME] = state.lastConfirmedPlaceName
            prefs[KEY_LAST_CONFIRMED_PLACE_KIND] = state.lastConfirmedPlaceKind.ifBlank { "custom" }
        }
    }

    suspend fun clear() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_ACTIVE_PLACE_ID)
            prefs.remove(KEY_ACTIVE_PLACE_ENTERED_AT_MS)
            prefs.remove(KEY_DWELL_REPORTED_PLACE_ID)
            prefs.remove(KEY_LAST_CONFIRMED_PLACE_NAME)
            prefs.remove(KEY_LAST_CONFIRMED_PLACE_KIND)
        }
    }

    companion object {
        private val KEY_ACTIVE_PLACE_ID = longPreferencesKey("active_place_id")
        private val KEY_ACTIVE_PLACE_ENTERED_AT_MS = longPreferencesKey("active_place_entered_at_ms")
        private val KEY_DWELL_REPORTED_PLACE_ID = longPreferencesKey("dwell_reported_for_place_id")
        private val KEY_LAST_CONFIRMED_PLACE_NAME = stringPreferencesKey("last_confirmed_place_name")
        private val KEY_LAST_CONFIRMED_PLACE_KIND = stringPreferencesKey("last_confirmed_place_kind")
    }
}
