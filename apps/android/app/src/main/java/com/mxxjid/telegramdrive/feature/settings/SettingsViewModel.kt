package com.mxxjid.telegramdrive.feature.settings

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mxxjid.telegramdrive.core.preferences.DefaultDriveLayout
import com.mxxjid.telegramdrive.core.preferences.LockTimeout
import com.mxxjid.telegramdrive.core.preferences.ThemeMode
import com.mxxjid.telegramdrive.core.security.BiometricHelper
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
data class CloudStorageSnapshot(
    val totalBytes: Long = 0L,
    val totalFiles: Long = 0L,
    val photosBytes: Long = 0L,
    val videosBytes: Long = 0L,
    val docsBytes: Long = 0L,
    val audioBytes: Long = 0L,
    val vaultBytes: Long = 0L,
    val otherBytes: Long = 0L,
)

@Immutable
data class SettingsUiState(
    val rustCoreVersion: String = "—",
    val hasBuiltInCredentials: Boolean = false,
    val hasStoredPin: Boolean = false,
    val isBiometricAvailable: Boolean = false,
    val hasVaultBiometricBlob: Boolean = false,
    val pinFlowMode: PinFlowMode = PinFlowMode.None,
    val pinPendingFirst: String = "",
    val pinError: String? = null,
    val pinErrorNonce: Int = 0,
    val storage: StorageUsageSnapshot = StorageUsageSnapshot(),
    val cloudStorage: CloudStorageSnapshot = CloudStorageSnapshot(),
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
            val data = withContext(Dispatchers.IO) {
                val engine = container.getEngine().getOrNull()
                val info = engine?.let { runCatching { it.engineInfo() }.getOrNull() }
                val breakdown = engine?.let { runCatching { it.getStorageBreakdown() }.getOrNull() }
                val cloud = if (breakdown != null) {
                    CloudStorageSnapshot(
                        totalBytes = breakdown.totalBytes.toLong(),
                        totalFiles = breakdown.totalFiles.toLong(),
                        photosBytes = breakdown.photosBytes.toLong(),
                        videosBytes = breakdown.videosBytes.toLong(),
                        docsBytes = breakdown.docsBytes.toLong(),
                        audioBytes = breakdown.audioBytes.toLong(),
                        vaultBytes = breakdown.vaultBytes.toLong(),
                        otherBytes = breakdown.otherBytes.toLong(),
                    )
                } else {
                    CloudStorageSnapshot()
                }
                val pinExists = container.securePrefs.loadAppLockPinRecord() != null
                val bioAvailable = BiometricHelper.isStrongBiometricAvailable(context)
                val vaultBioBlob = container.securePrefs.loadVaultBiometricBlob() != null
                val usage = computeStorageUsage()
                MetaSnapshot(
                    coreVersion = info?.version ?: "—",
                    hasBuiltIn = info?.hasBuiltInCredentials ?: false,
                    hasPin = pinExists,
                    bioAvailable = bioAvailable,
                    hasVaultBioBlob = vaultBioBlob,
                    storage = usage,
                    cloudStorage = cloud,
                )
            }
            _uiState.update {
                it.copy(
                    rustCoreVersion = data.coreVersion,
                    hasBuiltInCredentials = data.hasBuiltIn,
                    hasStoredPin = data.hasPin,
                    isBiometricAvailable = data.bioAvailable,
                    hasVaultBiometricBlob = data.hasVaultBioBlob,
                    storage = data.storage,
                    cloudStorage = data.cloudStorage,
                )
            }
        }
    }

    fun setAppLockBiometricEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.appPreferences.setAppLockBiometricEnabled(enabled)
        }
    }

    fun saveVaultBiometricBlob(blob: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                container.securePrefs.saveVaultBiometricBlob(blob)
            }
            container.appPreferences.setVaultBiometricEnabled(true)
            _uiState.update {
                it.copy(
                    hasVaultBiometricBlob = true,
                    notice = "Vault biometrics enabled",
                )
            }
        }
    }

    fun disableVaultBiometrics(notice: String? = "Vault biometrics disabled") {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                container.securePrefs.saveVaultBiometricBlob(null)
                BiometricHelper.clearVaultBiometricKey()
            }
            container.appPreferences.setVaultBiometricEnabled(false)
            _uiState.update {
                it.copy(
                    hasVaultBiometricBlob = false,
                    notice = notice,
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
                    container.appPreferences.setAppLockBiometricEnabled(false)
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

    private data class MetaSnapshot(
        val coreVersion: String,
        val hasBuiltIn: Boolean,
        val hasPin: Boolean,
        val bioAvailable: Boolean,
        val hasVaultBioBlob: Boolean,
        val storage: StorageUsageSnapshot,
        val cloudStorage: CloudStorageSnapshot,
    )

    class Factory(
        private val context: Context,
        private val container: AppContainer,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SettingsViewModel(context.applicationContext, container) as T
    }
}
