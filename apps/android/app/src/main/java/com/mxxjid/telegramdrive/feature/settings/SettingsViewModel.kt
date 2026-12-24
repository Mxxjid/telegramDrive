package com.mxxjid.telegramdrive.feature.settings

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mxxjid.telegramdrive.core.preferences.DefaultDriveLayout
import com.mxxjid.telegramdrive.core.preferences.LockTimeout
import com.mxxjid.telegramdrive.core.preferences.ThemeMode
import com.mxxjid.telegramdrive.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Immutable
enum class PinFlowMode {
    None,
    SetupFirst,
    SetupConfirm,
    DisableVerify,
    ChangeVerify,
}

@Immutable
data class StorageUsageSnapshot(
    val previewCacheBytes: Long = 0L,
    val tempStagingBytes: Long = 0L,
    val databaseBytes: Long = 0L,
)

@Immutable
data class SettingsUiState(
    val rustCoreVersion: String = "—",
    val hasBuiltInCredentials: Boolean = false,
    val hasStoredPin: Boolean = false,
    val pinFlowMode: PinFlowMode = PinFlowMode.None,
    val pinPendingFirst: String = "",
    val pinError: String? = null,
    val pinErrorNonce: Int = 0,
    val storage: StorageUsageSnapshot = StorageUsageSnapshot(),
    val showSignOutDialog: Boolean = false,
    val notice: String? = null,
)

class SettingsViewModel(
    private val context: Context,
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        refreshMetadata()
    }

    fun refreshMetadata() {
        viewModelScope.launch {
            val (coreVersion, hasBuiltIn, hasPin, storage) = withContext(Dispatchers.IO) {
                val info = container.getEngine().getOrNull()?.let { engine ->
                    runCatching { engine.engineInfo() }.getOrNull()
                }
                val pinExists = container.securePrefs.loadAppLockPinRecord() != null
                val usage = computeStorageUsage()
                Quad(info?.version ?: "—", info?.hasBuiltInCredentials ?: false, pinExists, usage)
            }
            _uiState.update {
                it.copy(
                    rustCoreVersion = coreVersion,
                    hasBuiltInCredentials = hasBuiltIn,
                    hasStoredPin = hasPin,
                    storage = storage,
                )
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            container.appPreferences.setThemeMode(mode)
        }
    }

    fun setDefaultDriveLayout(layout: DefaultDriveLayout) {
        viewModelScope.launch {
            container.appPreferences.setDefaultDriveLayout(layout)
        }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.appPreferences.setHapticsEnabled(enabled)
        }
    }

    fun setAppLockTimeout(timeout: LockTimeout) {
        viewModelScope.launch {
            container.appPreferences.setAppLockTimeout(timeout)
        }
    }

    fun setVaultAutoLockTimeout(timeout: LockTimeout) {
        viewModelScope.launch {
            container.appPreferences.setVaultAutoLockTimeout(timeout)
        }
    }

    fun toggleAppLock(enable: Boolean) {
        if (enable) {
            if (_uiState.value.hasStoredPin) {
                viewModelScope.launch { container.appPreferences.setAppLockEnabled(true) }
            } else {
                _uiState.update {
                    it.copy(pinFlowMode = PinFlowMode.SetupFirst, pinPendingFirst = "", pinError = null)
                }
            }
        } else {
            if (_uiState.value.hasStoredPin) {
                _uiState.update {
                    it.copy(pinFlowMode = PinFlowMode.DisableVerify, pinError = null)
                }
            } else {
                viewModelScope.launch { container.appPreferences.setAppLockEnabled(false) }
            }
        }
    }

    fun startChangePin() {
        val nextMode = if (_uiState.value.hasStoredPin) PinFlowMode.ChangeVerify else PinFlowMode.SetupFirst
        _uiState.update { it.copy(pinFlowMode = nextMode, pinPendingFirst = "", pinError = null) }
    }

    fun cancelPinFlow() {
        _uiState.update { it.copy(pinFlowMode = PinFlowMode.None, pinPendingFirst = "", pinError = null) }
    }

    fun submitPinStep(pin: String) {
        val state = _uiState.value
        when (state.pinFlowMode) {
            PinFlowMode.None -> Unit
            PinFlowMode.SetupFirst -> {
                if (!AppLockManager.isValidPinFormat(pin)) {
                    emitPinError("Enter 4 to 6 digits")
                } else {
                    _uiState.update {
                        it.copy(pinFlowMode = PinFlowMode.SetupConfirm, pinPendingFirst = pin, pinError = null)
                    }
                }
            }
            PinFlowMode.SetupConfirm -> {
                if (pin != state.pinPendingFirst) {
                    emitPinError("PINs do not match — try again")
                } else {
                    viewModelScope.launch {
                        withContext(Dispatchers.IO) {
                            val encoded = AppLockManager.encode(AppLockManager.hashPin(pin))
                            container.securePrefs.saveAppLockPinRecord(encoded)
                        }
                        container.appPreferences.setAppLockEnabled(true)
                        _uiState.update {
                            it.copy(
                                hasStoredPin = true,
                                pinFlowMode = PinFlowMode.None,
                                pinPendingFirst = "",
                                pinError = null,
                                notice = "App Lock PIN enabled",
                            )
                        }
                    }
                }
            }
            PinFlowMode.DisableVerify -> {
                verifyExistingPin(pin) {
                    container.securePrefs.saveAppLockPinRecord(null)
                    container.appPreferences.setAppLockEnabled(false)
                    _uiState.update {
                        it.copy(
                            hasStoredPin = false,
                            pinFlowMode = PinFlowMode.None,
                            pinError = null,
                            notice = "App Lock disabled",
                        )
                    }
                }
            }
            PinFlowMode.ChangeVerify -> {
                verifyExistingPin(pin) {
                    _uiState.update {
                        it.copy(pinFlowMode = PinFlowMode.SetupFirst, pinPendingFirst = "", pinError = null)
                    }
                }
            }
        }
    }

    private fun verifyExistingPin(pin: String, onVerified: suspend () -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                val stored = container.securePrefs.loadAppLockPinRecord() ?: return@withContext false
                AppLockManager.verifyPin(pin, stored)
            }
            if (ok) {
                onVerified()
            } else {
                emitPinError("Incorrect PIN")
            }
        }
    }

    private fun emitPinError(message: String) {
        _uiState.update { it.copy(pinError = message, pinErrorNonce = it.pinErrorNonce + 1) }
    }

    fun clearPreviewCache() {
        viewModelScope.launch {
            val cleared = withContext(Dispatchers.IO) {
                val bytes = container.previewCache.clear()
                runCatching { container.imageLoader.memoryCache?.clear() }
                bytes
            }
            refreshMetadata()
            _uiState.update {
                it.copy(
                    notice = if (cleared > 0L) {
                        "Cleared preview cache"
                    } else {
                        "Preview cache is already empty"
                    },
                )
            }
        }
    }

    fun setSignOutDialogVisible(visible: Boolean) {
        _uiState.update { it.copy(showSignOutDialog = visible) }
    }

    fun clearNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    private fun computeStorageUsage(): StorageUsageSnapshot {
        val previewBytes = container.previewCache.currentSizeBytes()
        val stagingBytes = dirSize(File(context.cacheDir, "upload_staging")) +
            dirSize(File(context.cacheDir, "download_staging")) +
            dirSize(File(context.cacheDir, "pdf_preview")) +
            dirSize(File(context.filesDir, "tmp_parts"))
        val dbBytes = listOf("drive.db", "drive.db-wal", "drive.db-shm")
            .sumOf { File(context.filesDir, it).takeIf(File::exists)?.length() ?: 0L }
        return StorageUsageSnapshot(
            previewCacheBytes = previewBytes,
            tempStagingBytes = stagingBytes,
            databaseBytes = dbBytes,
        )
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    class Factory(
        private val context: Context,
        private val container: AppContainer,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SettingsViewModel(context.applicationContext, container) as T
    }
}
