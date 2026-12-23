package com.mxxjid.telegramdrive.feature.auth

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mxxjid.telegramdrive.core.security.StoredApiCredentials
import com.mxxjid.telegramdrive.core.security.StoredProxyConfig
import com.mxxjid.telegramdrive.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.drive_ffi.DriveEngine
import uniffi.drive_ffi.FfiAuthState
import uniffi.drive_ffi.FfiProxyConfig

@Immutable
sealed interface AuthStep {
    data object Phone : AuthStep
    data class Code(val phone: String) : AuthStep
    data class Password(val hint: String?) : AuthStep
}

@Immutable
data class AuthorizedAccount(
    val userId: Long,
    val firstName: String,
    val username: String?,
    val phone: String?,
)

@Immutable
data class ProxyUiState(
    val enabled: Boolean = false,
    val host: String = "",
    val portText: String = "1080",
    val username: String = "",
    val password: String = "",
) {
    val isActive: Boolean
        get() = enabled && host.isNotBlank() && (portText.toIntOrNull() ?: 0) in 1..65535
}

@Immutable
data class AuthUiState(
    val isInitializing: Boolean = true,
    val isBusy: Boolean = false,
    val hasBuiltInCredentials: Boolean = false,
    val hasSavedSession: Boolean = false,
    val isConnected: Boolean = false,
    val step: AuthStep = AuthStep.Phone,
    val account: AuthorizedAccount? = null,
    val phoneInput: String = "",
    val codeInput: String = "",
    val passwordInput: String = "",
    val showPassword: Boolean = false,
    val customApiIdInput: String = "",
    val customApiHashInput: String = "",
    val showCustomApiSheet: Boolean = false,
    val showProxySheet: Boolean = false,
    val proxy: ProxyUiState = ProxyUiState(),
    val errorMessage: String? = null,
    val offlineWorkspaceAllowed: Boolean = false,
) {
    val shouldShowWorkspace: Boolean
        get() = account != null || offlineWorkspaceAllowed
}

class AuthViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    init {
        bootstrap()
    }

    private fun bootstrap() {
        viewModelScope.launch {
            val savedProxy = withContext(Dispatchers.IO) { container.securePrefs.loadProxy() }
            val savedCreds = withContext(Dispatchers.IO) { container.securePrefs.loadCustomCredentials() }

            _uiState.update {
                it.copy(
                    proxy = savedProxy?.let { p ->
                        ProxyUiState(
                            enabled = p.enabled,
                            host = p.host,
                            portText = p.port.toString(),
                            username = p.username.orEmpty(),
                            password = p.password.orEmpty(),
                        )
                    } ?: ProxyUiState(),
                    customApiIdInput = savedCreds?.apiId?.toString().orEmpty(),
                    customApiHashInput = savedCreds?.apiHash.orEmpty(),
                )
            }

            val engine = container.getEngine().getOrElse { err ->
                _uiState.update {
                    it.copy(
                        isInitializing = false,
                        errorMessage = err.message ?: "Failed to initialize core engine",
                    )
                }
                return@launch
            }

            val info = runCatching {
                withContext(Dispatchers.IO) { engine.engineInfo() }
            }.getOrNull()

            val hasBuiltIn = info?.hasBuiltInCredentials ?: false
            val hasSession = info?.hasSavedSession ?: false

            _uiState.update {
                it.copy(
                    isInitializing = false,
                    hasBuiltInCredentials = hasBuiltIn,
                    hasSavedSession = hasSession,
                    // Allow immediate offline browsing of cached SQLite files when a session exists.
                    offlineWorkspaceAllowed = hasSession,
                )
            }

            if (hasSession && (hasBuiltIn || savedCreds != null)) {
                autoConnect(engine, savedCreds)
            }
        }
    }

    private fun autoConnect(engine: DriveEngine, creds: StoredApiCredentials?) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.connect(creds?.apiId, creds?.apiHash)
                }
            }.onSuccess { authState ->
                applyAuthState(authState)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isConnected = false,
                        errorMessage = err.message,
                    )
                }
            }
        }
    }

    fun onPhoneChanged(value: String) {
        _uiState.update { it.copy(phoneInput = value, errorMessage = null) }
    }

    fun onCodeChanged(value: String) {
        _uiState.update { it.copy(codeInput = value.filter { ch -> ch.isDigit() || ch == '-' }, errorMessage = null) }
    }

    fun onPasswordChanged(value: String) {
        _uiState.update { it.copy(passwordInput = value, errorMessage = null) }
    }

    fun togglePasswordVisibility() {
        _uiState.update { it.copy(showPassword = !it.showPassword) }
    }

    fun setProxySheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showProxySheet = visible, errorMessage = null) }
    }

    fun setCustomApiSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showCustomApiSheet = visible, errorMessage = null) }
    }

    fun saveCustomCredentials(apiIdText: String, apiHash: String) {
        val apiId = apiIdText.trim().toIntOrNull()
        val trimmedHash = apiHash.trim()
        if (apiId == null || apiId <= 0 || trimmedHash.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Enter a valid positive API ID and API hash.") }
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                container.securePrefs.saveCustomCredentials(StoredApiCredentials(apiId, trimmedHash))
            }
            _uiState.update {
                it.copy(
                    customApiIdInput = apiId.toString(),
                    customApiHashInput = trimmedHash,
                    showCustomApiSheet = false,
                    errorMessage = null,
                )
            }
        }
    }

    fun saveProxy(next: ProxyUiState) {
        val port = next.portText.trim().toIntOrNull()
        if (next.enabled && (next.host.trim().isEmpty() || port == null || port !in 1..65535)) {
            _uiState.update { it.copy(errorMessage = "Enter a valid SOCKS5 host and port (1–65535).") }
            return
        }

        viewModelScope.launch {
            val stored = StoredProxyConfig(
                host = next.host.trim(),
                port = (port ?: 1080).coerceIn(1, 65535),
                username = next.username.trim().ifEmpty { null },
                password = next.password.ifEmpty { null },
                enabled = next.enabled,
            )
            val engine = container.getEngine().getOrNull()
            runCatching {
                withContext(Dispatchers.IO) {
                    container.securePrefs.saveProxy(stored)
                    val ffiProxy = if (stored.enabled) {
                        FfiProxyConfig(
                            host = stored.host,
                            port = stored.port.toUShort(),
                            username = stored.username,
                            password = stored.password,
                        )
                    } else {
                        null
                    }
                    engine?.setProxyConfig(ffiProxy)
                }
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        proxy = next.copy(
                            host = stored.host,
                            portText = stored.port.toString(),
                        ),
                        showProxySheet = false,
                        errorMessage = null,
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Invalid proxy configuration") }
            }
        }
    }

    fun requestCode() {
        val phone = _uiState.value.phoneInput.trim()
        if (phone.length < 6) {
            _uiState.update { it.copy(errorMessage = "Enter your full phone number with country code.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val engine = container.getEngine().getOrElse { err ->
                _uiState.update { it.copy(isBusy = false, errorMessage = err.message) }
                return@launch
            }
            val customCreds = resolveCustomCreds()
            runCatching {
                withContext(Dispatchers.IO) {
                    if (!_uiState.value.isConnected) {
                        val initial = engine.connect(customCreds?.apiId, customCreds?.apiHash)
                        if (initial is FfiAuthState.Authorized) {
                            return@withContext initial
                        }
                    }
                    engine.requestLoginCode(phone)
                }
            }.onSuccess { state ->
                applyAuthState(state)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = err.message ?: "Failed to request verification code",
                    )
                }
            }
        }
    }

    fun submitCode() {
        val code = _uiState.value.codeInput.trim()
        if (code.length < 4) {
            _uiState.update { it.copy(errorMessage = "Enter the verification code sent to Telegram.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val engine = container.getEngine().getOrElse { err ->
                _uiState.update { it.copy(isBusy = false, errorMessage = err.message) }
                return@launch
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.signInWithCode(code)
                }
            }.onSuccess { state ->
                applyAuthState(state)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = err.message ?: "Invalid verification code",
                    )
                }
            }
        }
    }

    fun submitPassword() {
        val password = _uiState.value.passwordInput
        if (password.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Enter your Telegram two-step password.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val engine = container.getEngine().getOrElse { err ->
                _uiState.update { it.copy(isBusy = false, errorMessage = err.message) }
                return@launch
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.checkPassword(password)
                }
            }.onSuccess { state ->
                _uiState.update { it.copy(passwordInput = "") }
                applyAuthState(state)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = err.message ?: "Incorrect 2FA password",
                    )
                }
            }
        }
    }

    fun backToPhoneStep() {
        _uiState.update {
            it.copy(
                step = AuthStep.Phone,
                codeInput = "",
                passwordInput = "",
                errorMessage = null,
            )
        }
    }

    fun reconnectNow() {
        viewModelScope.launch {
            val engine = container.getEngine().getOrNull() ?: return@launch
            val creds = resolveCustomCreds()
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            runCatching {
                withContext(Dispatchers.IO) {
                    engine.connect(creds?.apiId, creds?.apiHash)
                }
            }.onSuccess { state ->
                applyAuthState(state)
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, errorMessage = err.message) }
            }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, errorMessage = null) }
            val engine = container.getEngine().getOrNull()
            runCatching {
                withContext(Dispatchers.IO) {
                    engine?.signOut()
                }
            }
            _uiState.update {
                it.copy(
                    isBusy = false,
                    isConnected = false,
                    hasSavedSession = false,
                    offlineWorkspaceAllowed = false,
                    account = null,
                    step = AuthStep.Phone,
                    codeInput = "",
                    passwordInput = "",
                )
            }
        }
    }

    fun browseOffline() {
        _uiState.update { it.copy(offlineWorkspaceAllowed = true, errorMessage = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    private fun resolveCustomCreds(): StoredApiCredentials? {
        val state = _uiState.value
        val id = state.customApiIdInput.trim().toIntOrNull()
        val hash = state.customApiHashInput.trim()
        return if (id != null && id > 0 && hash.isNotEmpty()) {
            StoredApiCredentials(id, hash)
        } else {
            null
        }
    }

    private fun applyAuthState(state: FfiAuthState) {
        when (state) {
            is FfiAuthState.SignedOut -> _uiState.update {
                it.copy(
                    isBusy = false,
                    isConnected = true,
                    step = AuthStep.Phone,
                    account = null,
                )
            }
            is FfiAuthState.AwaitingCode -> _uiState.update {
                it.copy(
                    isBusy = false,
                    isConnected = true,
                    step = AuthStep.Code(state.phone),
                )
            }
            is FfiAuthState.AwaitingPassword -> _uiState.update {
                it.copy(
                    isBusy = false,
                    isConnected = true,
                    step = AuthStep.Password(state.hint),
                )
            }
            is FfiAuthState.Authorized -> _uiState.update {
                it.copy(
                    isBusy = false,
                    isConnected = true,
                    hasSavedSession = true,
                    offlineWorkspaceAllowed = true,
                    account = AuthorizedAccount(
                        userId = state.userId,
                        firstName = state.firstName,
                        username = state.username,
                        phone = state.phone,
                    ),
                    errorMessage = null,
                )
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AuthViewModel(container) as T
        }
    }
}
