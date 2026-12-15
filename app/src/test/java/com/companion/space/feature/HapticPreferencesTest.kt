package com.companion.space.feature

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.HapticIntensity
import java.io.IOException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class HapticPreferencesTest {
    @Test
    fun unavailablePreferencesNeverEnableHaptics() = runTest {
        val store = PrivacySettingsStore(object : DataStore<Preferences> {
            override val data = flow<Preferences> { throw IOException("Unavailable") }

            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
                error("Unexpected write")
        })
        assertEquals(HapticIntensity.OFF, store.currentSettings().hapticIntensity)
    }
}
