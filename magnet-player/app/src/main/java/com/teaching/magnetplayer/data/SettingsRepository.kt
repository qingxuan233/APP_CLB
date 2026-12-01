package com.teaching.magnetplayer.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.teaching.magnetplayer.engine.EngineMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    DARK("深色"),
    LIGHT("浅色"),
}

data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicColor: Boolean = true,
    val engineMode: EngineMode = EngineMode.AUTO,
    val maxDownloadSpeedKiB: Int = 0, // 0 = 不限速
    val defaultPlaybackSpeed: Float = 1.0f,
    val resumePlayback: Boolean = true,
    val warnMobileData: Boolean = true,
    val clipboardWatch: Boolean = true,
    val torznabUrl: String = "",
    val torznabKey: String = "",
)

private val Context.dataStore by preferencesDataStore(name = "magnet_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val ENGINE_MODE = stringPreferencesKey("engine_mode")
        val SPEED_LIMIT = intPreferencesKey("speed_limit_kib")
        val PLAYBACK_SPEED = floatPreferencesKey("default_playback_speed")
        val RESUME_PLAYBACK = booleanPreferencesKey("resume_playback")
        val WARN_MOBILE = booleanPreferencesKey("warn_mobile_data")
        val CLIPBOARD_WATCH = booleanPreferencesKey("clipboard_watch")
        val TORZNAB_URL = stringPreferencesKey("torznab_url")
        val TORZNAB_KEY = stringPreferencesKey("torznab_key")
    }

    val settings: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        UserSettings(
            themeMode = prefs[Keys.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.DARK,
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
            engineMode = prefs[Keys.ENGINE_MODE]?.let { runCatching { EngineMode.valueOf(it) }.getOrNull() } ?: EngineMode.AUTO,
            maxDownloadSpeedKiB = prefs[Keys.SPEED_LIMIT] ?: 0,
            defaultPlaybackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            resumePlayback = prefs[Keys.RESUME_PLAYBACK] ?: true,
            warnMobileData = prefs[Keys.WARN_MOBILE] ?: true,
            clipboardWatch = prefs[Keys.CLIPBOARD_WATCH] ?: true,
            torznabUrl = prefs[Keys.TORZNAB_URL] ?: "",
            torznabKey = prefs[Keys.TORZNAB_KEY] ?: "",
        )
    }

    suspend fun setTorznab(url: String, key: String) = update {
        it[Keys.TORZNAB_URL] = url.trim()
        it[Keys.TORZNAB_KEY] = key.trim()
    }

    suspend fun setThemeMode(mode: ThemeMode) = update { it[Keys.THEME] = mode.name }
    suspend fun setDynamicColor(enabled: Boolean) = update { it[Keys.DYNAMIC_COLOR] = enabled }
    suspend fun setEngineMode(mode: EngineMode) = update { it[Keys.ENGINE_MODE] = mode.name }
    suspend fun setMaxDownloadSpeedKiB(kib: Int) = update { it[Keys.SPEED_LIMIT] = kib.coerceAtLeast(0) }
    suspend fun setDefaultPlaybackSpeed(speed: Float) = update { it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 3.0f) }
    suspend fun setResumePlayback(enabled: Boolean) = update { it[Keys.RESUME_PLAYBACK] = enabled }
    suspend fun setWarnMobileData(enabled: Boolean) = update { it[Keys.WARN_MOBILE] = enabled }
    suspend fun setClipboardWatch(enabled: Boolean) = update { it[Keys.CLIPBOARD_WATCH] = enabled }

    private suspend fun update(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }
}
