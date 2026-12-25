package com.mxxjid.telegramdrive.core.preferences

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appPreferencesDataStore by preferencesDataStore(name = "td_app_preferences")

@Immutable
enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

@Immutable
enum class DefaultDriveLayout(val label: String) {
    LIST("List"),
    GRID("Grid"),
}

@Immutable
enum class LockTimeout(val durationMs: Long, val label: String) {
    IMMEDIATE(0L, "Immediately"),
    ONE_MIN(60_000L, "1 minute"),
    FIVE_MIN(300_000L, "5 minutes"),
    FIFTEEN_MIN(900_000L, "15 minutes"),
}

@Immutable
data class AppPreferencesState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val defaultDriveLayout: DefaultDriveLayout = DefaultDriveLayout.GRID,
    val hapticsEnabled: Boolean = true,
    val appLockEnabled: Boolean = false,
    val appLockBiometricEnabled: Boolean = false,
    val appLockTimeout: LockTimeout = LockTimeout.FIVE_MIN,
    val vaultBiometricEnabled: Boolean = false,
    val vaultAutoLockTimeout: LockTimeout = LockTimeout.FIVE_MIN,
)

class AppPreferences(context: Context) {
    private val dataStore = context.applicationContext.appPreferencesDataStore

    val state: Flow<AppPreferencesState> = dataStore.data.map { prefs ->
        AppPreferencesState(
            themeMode = parseThemeMode(prefs[KEY_THEME_MODE]),
            defaultDriveLayout = parseDriveLayout(prefs[KEY_DEFAULT_LAYOUT]),
            hapticsEnabled = prefs[KEY_HAPTICS_ENABLED] ?: true,
            appLockEnabled = prefs[KEY_APP_LOCK_ENABLED] ?: false,
            appLockBiometricEnabled = prefs[KEY_APP_LOCK_BIOMETRIC_ENABLED] ?: false,
            appLockTimeout = parseLockTimeout(prefs[KEY_APP_LOCK_TIMEOUT]),
            vaultBiometricEnabled = prefs[KEY_VAULT_BIOMETRIC_ENABLED] ?: false,
            vaultAutoLockTimeout = parseLockTimeout(prefs[KEY_VAULT_AUTO_LOCK_TIMEOUT]),
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setDefaultDriveLayout(layout: DefaultDriveLayout) {
        dataStore.edit { it[KEY_DEFAULT_LAYOUT] = layout.name }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_HAPTICS_ENABLED] = enabled }
    }

    suspend fun setAppLockEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_APP_LOCK_ENABLED] = enabled }
    }

    suspend fun setAppLockBiometricEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_APP_LOCK_BIOMETRIC_ENABLED] = enabled }
    }

    suspend fun setVaultBiometricEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_VAULT_BIOMETRIC_ENABLED] = enabled }
    }

    suspend fun setAppLockTimeout(timeout: LockTimeout) {
        dataStore.edit { it[KEY_APP_LOCK_TIMEOUT] = timeout.name }
    }

    suspend fun setVaultAutoLockTimeout(timeout: LockTimeout) {
        dataStore.edit { it[KEY_VAULT_AUTO_LOCK_TIMEOUT] = timeout.name }
    }

    companion object {
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_DEFAULT_LAYOUT = stringPreferencesKey("default_drive_layout")
        private val KEY_HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        private val KEY_APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        private val KEY_APP_LOCK_BIOMETRIC_ENABLED = booleanPreferencesKey("app_lock_biometric_enabled")
        private val KEY_APP_LOCK_TIMEOUT = stringPreferencesKey("app_lock_timeout")
        private val KEY_VAULT_BIOMETRIC_ENABLED = booleanPreferencesKey("vault_biometric_enabled")
        private val KEY_VAULT_AUTO_LOCK_TIMEOUT = stringPreferencesKey("vault_auto_lock_timeout")

        fun parseThemeMode(raw: String?): ThemeMode =
            ThemeMode.entries.firstOrNull { it.name == raw } ?: ThemeMode.SYSTEM

        fun parseDriveLayout(raw: String?): DefaultDriveLayout =
            DefaultDriveLayout.entries.firstOrNull { it.name == raw } ?: DefaultDriveLayout.GRID

        fun parseLockTimeout(raw: String?): LockTimeout =
            LockTimeout.entries.firstOrNull { it.name == raw } ?: LockTimeout.FIVE_MIN
    }
}
