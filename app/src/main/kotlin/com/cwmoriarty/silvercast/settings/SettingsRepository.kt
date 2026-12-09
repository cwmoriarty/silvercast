package com.cwmoriarty.silvercast.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

data class SilvercastSettings(
    val deviceName: String = "Silvercast",
    val dlnaEnabled: Boolean = true,
    val youtubeEnabled: Boolean = true,
    val airplayEnabled: Boolean = false,
    val spotifyEnabled: Boolean = false,
    val startOnBoot: Boolean = true,
    val keepScreenOn: Boolean = true,
    val idleDimSeconds: Int = 300
)

class SettingsRepository(private val dataStore: DataStore<Preferences>) {

    private object Keys {
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val DLNA_ENABLED = booleanPreferencesKey("dlna_enabled")
        val YOUTUBE_ENABLED = booleanPreferencesKey("youtube_enabled")
        val AIRPLAY_ENABLED = booleanPreferencesKey("airplay_enabled")
        val SPOTIFY_ENABLED = booleanPreferencesKey("spotify_enabled")
        val START_ON_BOOT = booleanPreferencesKey("start_on_boot")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val IDLE_DIM_SECONDS = intPreferencesKey("idle_dim_seconds")
    }

    val settings: Flow<SilvercastSettings> = dataStore.data.map { prefs ->
        SilvercastSettings(
            deviceName = prefs[Keys.DEVICE_NAME]?.takeIf { it.isNotBlank() } ?: "Silvercast",
            dlnaEnabled = prefs[Keys.DLNA_ENABLED] ?: true,
            youtubeEnabled = prefs[Keys.YOUTUBE_ENABLED] ?: true,
            airplayEnabled = prefs[Keys.AIRPLAY_ENABLED] ?: false,
            spotifyEnabled = prefs[Keys.SPOTIFY_ENABLED] ?: false,
            startOnBoot = prefs[Keys.START_ON_BOOT] ?: true,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            idleDimSeconds = prefs[Keys.IDLE_DIM_SECONDS] ?: 300
        )
    }

    suspend fun update(block: (SilvercastSettings) -> SilvercastSettings) {
        dataStore.edit { prefs ->
            val current = SilvercastSettings(
                deviceName = prefs[Keys.DEVICE_NAME]?.takeIf { it.isNotBlank() } ?: "Silvercast",
                dlnaEnabled = prefs[Keys.DLNA_ENABLED] ?: true,
                youtubeEnabled = prefs[Keys.YOUTUBE_ENABLED] ?: true,
                airplayEnabled = prefs[Keys.AIRPLAY_ENABLED] ?: false,
                spotifyEnabled = prefs[Keys.SPOTIFY_ENABLED] ?: false,
                startOnBoot = prefs[Keys.START_ON_BOOT] ?: true,
                keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
                idleDimSeconds = prefs[Keys.IDLE_DIM_SECONDS] ?: 300
            )
            val updated = block(current)
            prefs[Keys.DEVICE_NAME] = updated.deviceName.trim().ifBlank { "Silvercast" }
            prefs[Keys.DLNA_ENABLED] = updated.dlnaEnabled
            prefs[Keys.YOUTUBE_ENABLED] = updated.youtubeEnabled
            prefs[Keys.AIRPLAY_ENABLED] = updated.airplayEnabled
            prefs[Keys.SPOTIFY_ENABLED] = updated.spotifyEnabled
            prefs[Keys.START_ON_BOOT] = updated.startOnBoot
            prefs[Keys.KEEP_SCREEN_ON] = updated.keepScreenOn
            prefs[Keys.IDLE_DIM_SECONDS] = updated.idleDimSeconds.coerceAtLeast(0)
        }
    }
}
