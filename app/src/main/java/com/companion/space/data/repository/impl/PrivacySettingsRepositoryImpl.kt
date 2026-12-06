package com.companion.space.data.repository.impl

import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.PrivacySettings
import com.companion.space.data.repository.PrivacySettingsRepository
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PrivacySettingsRepositoryImpl @Inject constructor(
    private val store: PrivacySettingsStore,
) : PrivacySettingsRepository {

    override val settings: Flow<PrivacySettings> = store.settings

    override suspend fun currentSettings(): PrivacySettings = store.currentSettings()

    override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        store.update(transform)
    }

    override suspend fun resetUiPreferencesPreservingConnection() {
        store.resetUiPreferencesPreservingConnection()
    }
}
