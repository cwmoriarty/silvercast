package com.cwmoriarty.silvercast

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import com.cwmoriarty.silvercast.core.PlaybackCoordinator
import com.cwmoriarty.silvercast.settings.SettingsRepository

private val Context.silvercastDataStore by preferencesDataStore(name = "silvercast_settings")

class SilvercastApplication : Application() {
    val playbackCoordinator: PlaybackCoordinator by lazy { PlaybackCoordinator() }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(silvercastDataStore) }
}
