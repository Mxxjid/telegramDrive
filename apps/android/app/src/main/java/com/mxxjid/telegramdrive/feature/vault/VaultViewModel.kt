package com.mxxjid.telegramdrive.feature.vault

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mxxjid.telegramdrive.di.AppContainer
import com.mxxjid.telegramdrive.feature.drive.DriveFileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.drive_ffi.FfiFileNode
import uniffi.drive_ffi.FfiVaultStatus

@Immutable
enum class VaultTabStatus {
    Uninitialized,
    Locked,
    Unlocked,
}

@Immutable
data class VaultUiState(
    val isLoading: Boolean = true,
    val isBusy: Boolean = false,
    val status: VaultTabStatus = VaultTabStatus.Locked,
    val passphraseInput: String = "",
    val confirmInput: String = "",
    val passphraseVisible: Boolean = false,
    val files: List<DriveFileItem> = emptyList(),
    val errorMessage: String? = null,
    val notice: String? = null,
    val selectedFileForSheet: DriveFileItem? = null,
    val filePendingDelete: DriveFileItem? = null,
) {
    val strength: VaultSecurityRules.PassphraseStrength
        get() = VaultSecurityRules.evaluateStrength(passphraseInput)
}

class VaultViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(VaultUiState())
    val uiState: StateFlow<VaultUiState> = _uiState.asStateFlow()

    @Volatile
    private var backgroundedAtMs: Long? = null

    // Kept transiently in memory only while Vault is unlocked so Settings can wrap it via BiometricPrompt.
    @Volatile
    private var sessionPassphrase: CharArray? = null

    init {
        refreshStatus()
    }

    fun getActivePassphraseForBiometricEnroll(): String? =
        sessionPassphrase?.let { String(it) }

    private fun wipeSessionPassphrase() {
        sessionPassphrase?.fill('\u0000')
        sessionPassphrase = null
    }

    override fun onCleared() {
        wipeSessionPassphrase()
        super.onCleared()
    }

    fun onPassphraseChanged(value: String) {
        _uiState.update { it.copy(passphraseInput = value, errorMessage = null) }
    }

    fun onConfirmChanged(value: String) {
        _uiState.update { it.copy(confirmInput = value, errorMessage = null) }
    }

    fun togglePassphraseVisibility() {
        _uiState.update { it.copy(passphraseVisible = !it.passphraseVisible) }
    }

    fun refreshStatus() {
        viewModelScope.launch {
            val engine = container.getEngine().getOrElse { err ->
                _uiState.update { it.copy(isLoading = false, errorMessage = err.message) }
                return@launch
            }
            val (status, files) = withContext(Dispatchers.IO) {
                val st = engine.vaultStatus().toUiStatus()
                val items = if (st == VaultTabStatus.Unlocked) {
                    engine.listVaultFiles(200u, 0u).map { it.toDriveItem() }
                } else {
                    emptyList()
                }
                st to items
            }
            _uiState.update {
                it.copy(
                    isLoading = false,
                    status = status,
                    files = files,
                    errorMessage = null,
                )
            }
        }
    }

    fun setupVault() {
        val state = _uiState.value
        val validationError = VaultSecurityRules.validateSetup(state.passphraseInput, state.confirmInput)
        if (validationError != null) {
            _uiState.update { it.copy(errorMessage = validationError) }
            return
        }
        val passphrase = state.passphraseInput
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val engine = container.getEngine().getOrElse { err ->
                _uiState.update { it.copy(isBusy = false, errorMessage = err.message) }
                return@launch
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.setupVault(passphrase)
                    engine.listVaultFiles(200u, 0u).map { it.toDriveItem() }
                }
            }.onSuccess { items ->
                wipeSessionPassphrase()
                sessionPassphrase = passphrase.toCharArray()
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        status = VaultTabStatus.Unlocked,
                        passphraseInput = "",
                        confirmInput = "",
                        passphraseVisible = false,
                        files = items,
                        errorMessage = null,
                        notice = "Vault initialized with TDV1 AES-256-GCM",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, errorMessage = err.message ?: "Failed to initialize Vault")
                }
            }
        }
    }

    fun unlockVault() {
        unlockVaultWithPassphrase(_uiState.value.passphraseInput)
    }

    fun unlockVaultWithPassphrase(passphrase: String, onResult: ((Boolean) -> Unit)? = null) {
        if (passphrase.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Enter your Vault passphrase") }
            onResult?.invoke(false)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val engine = container.getEngine().getOrElse { err ->
                _uiState.update { it.copy(isBusy = false, errorMessage = err.message) }
                onResult?.invoke(false)
                return@launch
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.unlockVault(passphrase)
                    engine.listVaultFiles(200u, 0u).map { it.toDriveItem() }
                }
            }.onSuccess { items ->
                wipeSessionPassphrase()
                sessionPassphrase = passphrase.toCharArray()
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        status = VaultTabStatus.Unlocked,
                        passphraseInput = "",
                        confirmInput = "",
                        passphraseVisible = false,
                        files = items,
                        errorMessage = null,
                    )
                }
                onResult?.invoke(true)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, errorMessage = err.message ?: "Incorrect passphrase")
                }
                onResult?.invoke(false)
            }
        }
    }

    fun lockVault(reason: String? = null) {
        wipeSessionPassphrase()
        viewModelScope.launch {
            val engine = container.getEngine().getOrNull()
            withContext(Dispatchers.IO) { engine?.lockVault() }
            _uiState.update { state ->
                val nextStatus = if (state.status == VaultTabStatus.Uninitialized) {
                    VaultTabStatus.Uninitialized
                } else {
                    VaultTabStatus.Locked
                }
                state.copy(
                    status = nextStatus,
                    files = emptyList(),
                    passphraseInput = "",
                    confirmInput = "",
                    passphraseVisible = false,
                    selectedFileForSheet = null,
                    filePendingDelete = null,
                    notice = reason,
                )
            }
        }
    }

    fun uploadToVault(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (_uiState.value.status != VaultTabStatus.Unlocked) {
            _uiState.update { it.copy(notice = "Unlock Vault first") }
            return
        }
        container.transferCoordinator.enqueueUploads(uris, folderId = null, encryptVault = true)
    }

    fun downloadVaultFile(file: DriveFileItem) {
        _uiState.update { it.copy(selectedFileForSheet = null) }
        container.transferCoordinator.enqueueDownload(file.raw)
    }

    fun deleteVaultFile(file: DriveFileItem, deleteRemote: Boolean) {
        _uiState.update { it.copy(filePendingDelete = null, selectedFileForSheet = null) }
        viewModelScope.launch {
            val engine = container.getEngine().getOrNull() ?: return@launch
            runCatching {
                withContext(Dispatchers.IO) { engine.deleteFile(file.id, deleteRemote) }
            }.onSuccess {
                refreshFilesOnly()
                _uiState.update {
                    it.copy(
                        notice = if (deleteRemote) {
                            "Deleted \"${file.name}\" locally and on Telegram"
                        } else {
                            "Removed \"${file.name}\" from local index"
                        },
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(notice = err.message ?: "Failed to delete file") }
            }
        }
    }

    fun refreshFilesOnly() {
        if (_uiState.value.status != VaultTabStatus.Unlocked) return
        viewModelScope.launch {
            val engine = container.getEngine().getOrNull() ?: return@launch
            val items = withContext(Dispatchers.IO) {
                engine.listVaultFiles(200u, 0u).map { it.toDriveItem() }
            }
            _uiState.update { it.copy(files = items) }
        }
    }

    fun setSelectedFileForSheet(file: DriveFileItem?) {
        _uiState.update { it.copy(selectedFileForSheet = file) }
    }

    fun setFilePendingDelete(file: DriveFileItem?) {
        _uiState.update { it.copy(filePendingDelete = file) }
    }

    fun clearNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    fun onAppBackgrounded(nowMs: Long = System.currentTimeMillis()) {
        if (_uiState.value.status == VaultTabStatus.Unlocked) {
            backgroundedAtMs = nowMs
        }
    }

    fun onAppForegrounded(
        timeoutMs: Long = VaultSecurityRules.AUTO_LOCK_BACKGROUND_MS,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val bgAt = backgroundedAtMs
        backgroundedAtMs = null
        if (VaultSecurityRules.shouldAutoLock(bgAt, nowMs, timeoutMs)) {
            lockVault(reason = "Vault auto-locked after staying in background")
        }
    }

    private fun FfiVaultStatus.toUiStatus(): VaultTabStatus = when (this) {
        FfiVaultStatus.UNINITIALIZED -> VaultTabStatus.Uninitialized
        FfiVaultStatus.LOCKED -> VaultTabStatus.Locked
        FfiVaultStatus.UNLOCKED -> VaultTabStatus.Unlocked
    }

    private fun FfiFileNode.toDriveItem() = DriveFileItem(
        id = id,
        name = name,
        mimeType = mimeType,
        sizeBytes = sizeBytes.toLong(),
        updatedAtEpochSec = updatedAt,
        isEncrypted = isEncrypted,
        hasManifest = !manifestJson.isNullOrBlank(),
        raw = this,
    )

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = VaultViewModel(container) as T
    }
}
