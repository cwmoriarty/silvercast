package com.cwmoriarty.silvercast.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsRepositoryTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `emits sensible defaults before any write`() = runTest {
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
            File(tempDir, "defaults.preferences_pb")
        }
        val repo = SettingsRepository(dataStore)

        val settings = repo.settings.first()
        assertEquals("Silvercast", settings.deviceName)
        assertTrue(settings.dlnaEnabled)
        assertTrue(settings.youtubeEnabled)
        assertFalse(settings.airplayEnabled)
        assertFalse(settings.spotifyEnabled)
        assertTrue(settings.startOnBoot)
        assertTrue(settings.keepScreenOn)
        assertEquals(300, settings.idleDimSeconds)
    }

    @Test
    fun `persists updated settings across reads`() = runTest {
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
            File(tempDir, "updated.preferences_pb")
        }
        val repo = SettingsRepository(dataStore)

        repo.update {
            it.copy(
                deviceName = "Kitchen Echo Show",
                dlnaEnabled = false,
                idleDimSeconds = 120
            )
        }

        val updated = repo.settings.first()
        assertEquals("Kitchen Echo Show", updated.deviceName)
        assertFalse(updated.dlnaEnabled)
        assertEquals(120, updated.idleDimSeconds)
    }
}
