package com.mxxjid.telegramdrive

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mxxjid.telegramdrive.core.preferences.AppPreferencesState
import com.mxxjid.telegramdrive.core.transfer.TransferDir
import com.mxxjid.telegramdrive.core.transfer.TransferState
import com.mxxjid.telegramdrive.di.AppContainer
import com.mxxjid.telegramdrive.feature.auth.AuthScreen
import com.mxxjid.telegramdrive.feature.auth.AuthViewModel
import com.mxxjid.telegramdrive.feature.drive.DriveBrowserScreen
import com.mxxjid.telegramdrive.feature.drive.DriveFileItem
import com.mxxjid.telegramdrive.feature.drive.DriveViewModel
import com.mxxjid.telegramdrive.feature.media.MediaTimelineScreen
import com.mxxjid.telegramdrive.feature.media.MediaViewModel
import com.mxxjid.telegramdrive.feature.media.PdfViewerScreen
import com.mxxjid.telegramdrive.feature.media.PhotoViewerScreen
import com.mxxjid.telegramdrive.feature.player.MediaPlayerScreen
import com.mxxjid.telegramdrive.feature.player.MediaViewerTarget
import com.mxxjid.telegramdrive.feature.settings.AppLockManager
import com.mxxjid.telegramdrive.feature.settings.AppLockScreen
import com.mxxjid.telegramdrive.feature.settings.SettingsScreen
import com.mxxjid.telegramdrive.feature.settings.SettingsViewModel
import com.mxxjid.telegramdrive.feature.transfers.TransfersTabScreen
import com.mxxjid.telegramdrive.feature.vault.VaultTabScreen
import com.mxxjid.telegramdrive.feature.vault.VaultTabStatus
import com.mxxjid.telegramdrive.feature.vault.VaultViewModel
import com.mxxjid.telegramdrive.ui.components.AppToastHost
import com.mxxjid.telegramdrive.ui.components.DriveTab
import com.mxxjid.telegramdrive.ui.components.FloatingNavBar
import com.mxxjid.telegramdrive.ui.components.LocalToastController
import com.mxxjid.telegramdrive.ui.components.ProvideAppHaptics
import com.mxxjid.telegramdrive.ui.components.ToastController
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TelegramDriveTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )

        val appContainer = (application as TelegramDriveApp).container

        setContent {
            val prefs by appContainer.appPreferences.state.collectAsStateWithLifecycle(
                initialValue = AppPreferencesState(),
            )
            TelegramDriveTheme(themeMode = prefs.themeMode) {
                ProvideAppHaptics(enabled = prefs.hapticsEnabled) {
                val toastController = remember { ToastController() }
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalToastController provides toastController,
                ) {
                val authViewModel: AuthViewModel = viewModel(
                    factory = AuthViewModel.Factory(appContainer),
                )
                val driveViewModel: DriveViewModel = viewModel(
                    factory = DriveViewModel.Factory(appContainer),
                )
                val mediaViewModel: MediaViewModel = viewModel(
                    factory = MediaViewModel.Factory(appContainer),
                )
                val vaultViewModel: VaultViewModel = viewModel(
                    factory = VaultViewModel.Factory(appContainer),
                )
                val settingsViewModel: SettingsViewModel = viewModel(
                    factory = SettingsViewModel.Factory(this, appContainer),
                )
                TelegramDriveRoot(
                    appContainer = appContainer,
                    prefs = prefs,
                    authViewModel = authViewModel,
                    driveViewModel = driveViewModel,
                    mediaViewModel = mediaViewModel,
                    vaultViewModel = vaultViewModel,
                    settingsViewModel = settingsViewModel,
                )
                }
                }
            }
        }
    }
}

@Composable
private fun TelegramDriveRoot(
    appContainer: AppContainer,
    prefs: AppPreferencesState,
    authViewModel: AuthViewModel,
    driveViewModel: DriveViewModel,
    mediaViewModel: MediaViewModel,
    vaultViewModel: VaultViewModel,
    settingsViewModel: SettingsViewModel,
) {
    val authState by authViewModel.uiState.collectAsStateWithLifecycle()
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val transferCoordinator = appContainer.transferCoordinator
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = LocalContext.current as? Activity
    val scope = rememberCoroutineScope()

    var appLocked by remember { mutableStateOf(false) }
    var checkedColdStartLock by remember { mutableStateOf(false) }
    var appLockError by remember { mutableStateOf<String?>(null) }
    var appLockErrorNonce by remember { mutableIntStateOf(0) }
    var appBackgroundedAtMs by remember { mutableLongStateOf(0L) }

    // Gate cold start if App Lock PIN is enabled and configured.
    LaunchedEffect(prefs.appLockEnabled, settingsState.hasStoredPin) {
        if (!checkedColdStartLock && prefs.appLockEnabled && settingsState.hasStoredPin) {
            appLocked = true
            checkedColdStartLock = true
        }
    }

    // Background lifecycle auto-lock for BOTH App Lock PIN and encrypted Vault.
    DisposableEffect(lifecycleOwner, vaultViewModel, prefs.appLockEnabled, prefs.appLockTimeout, prefs.vaultAutoLockTimeout, settingsState.hasStoredPin) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    val now = System.currentTimeMillis()
                    appBackgroundedAtMs = now
                    vaultViewModel.onAppBackgrounded(now)
                }
                Lifecycle.Event.ON_START -> {
                    val now = System.currentTimeMillis()
                    vaultViewModel.onAppForegrounded(
                        timeoutMs = prefs.vaultAutoLockTimeout.durationMs,
                        nowMs = now,
                    )
                    if (AppLockManager.shouldRequireUnlock(
                            enabled = prefs.appLockEnabled,
                            hasStoredPin = settingsState.hasStoredPin,
                            backgroundedAtMs = appBackgroundedAtMs.takeIf { it > 0L },
                            nowMs = now,
                            timeoutMs = prefs.appLockTimeout.durationMs,
                        )
                    ) {
                        appLocked = true
                        appLockError = null
                    }
                    appBackgroundedAtMs = 0L
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val colors = DriveTheme.colors

    when {
        appLocked -> {
            AppLockScreen(
                title = "Unlock Telegram Drive",
                subtitle = "Enter your App Lock PIN",
                errorMessage = appLockError,
                errorNonce = appLockErrorNonce,
                onPinComplete = { pin ->
                    scope.launch {
                        val valid = withContext(Dispatchers.IO) {
                            val record = appContainer.securePrefs.loadAppLockPinRecord()
                                ?: return@withContext false
                            AppLockManager.verifyPin(pin, record)
                        }
                        if (valid) {
                            appLocked = false
                            appLockError = null
                        } else {
                            appLockError = "Incorrect PIN"
                            appLockErrorNonce++
                        }
                    }
                },
            )
        }

        authState.isInitializing -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(32.dp),
                    strokeWidth = 2.5.dp,
                    color = colors.accent,
                )
            }
        }

        !authState.shouldShowWorkspace -> {
            AuthScreen(
                state = authState,
                onPhoneChanged = authViewModel::onPhoneChanged,
                onCountrySelected = authViewModel::onCountrySelected,
                onCustomDialCodeSelected = authViewModel::onCustomDialCodeSelected,
                onCodeChanged = authViewModel::onCodeChanged,
                onPasswordChanged = authViewModel::onPasswordChanged,
                onTogglePasswordVisibility = authViewModel::togglePasswordVisibility,
                onRequestCode = authViewModel::requestCode,
                onSubmitCode = authViewModel::submitCode,
                onSubmitPassword = authViewModel::submitPassword,
                onBackToPhone = authViewModel::backToPhoneStep,
                onOpenApiSetup = authViewModel::openApiSetup,
                onOpenProxy = { authViewModel.setProxySheetVisible(true) },
                onDismissProxy = { authViewModel.setProxySheetVisible(false) },
                onSaveProxy = authViewModel::saveProxy,
                onOpenCustomApi = { authViewModel.setCustomApiSheetVisible(true) },
                onDismissCustomApi = { authViewModel.setCustomApiSheetVisible(false) },
                onSaveCustomApi = { id, hash -> authViewModel.saveCustomCredentials(id, hash, advanceToPhone = false) },
                onSaveOnboardingApi = { id, hash -> authViewModel.saveCustomCredentials(id, hash, advanceToPhone = true) },
                onBrowseOffline = authViewModel::browseOffline,
            )
        }

        else -> {
            val isOnline = authState.account != null && authState.isConnected
            LaunchedEffect(isOnline) {
                if (isOnline) {
                    driveViewModel.loadChannelsIfOnline(true)
                }
            }

            val driveState by driveViewModel.uiState.collectAsStateWithLifecycle()
            val mediaState by mediaViewModel.uiState.collectAsStateWithLifecycle()
            val vaultState by vaultViewModel.uiState.collectAsStateWithLifecycle()
            val transfers by transferCoordinator.transfers.collectAsStateWithLifecycle()
            val transferNotice by transferCoordinator.lastNotice.collectAsStateWithLifecycle()

            var activeViewer by remember { mutableStateOf<MediaViewerTarget?>(null) }
            var activePhotoGallery by remember { mutableStateOf<Pair<List<MediaViewerTarget>, Int>?>(null) }
            var showSettings by remember { mutableStateOf(false) }

            val completedUploads = transfers.count {
                it.status == TransferState.Completed && it.direction == TransferDir.Upload
            }
            LaunchedEffect(completedUploads) {
                if (completedUploads > 0) {
                    driveViewModel.reloadCurrentDirectory()
                    mediaViewModel.load(showSpinner = false)
                    vaultViewModel.refreshFilesOnly()
                }
            }

            LaunchedEffect(vaultState.status) {
                if (vaultState.status != VaultTabStatus.Unlocked) {
                    if (activeViewer?.isEncrypted == true) activeViewer = null
                    if (activePhotoGallery?.first?.any { it.isEncrypted } == true) {
                        activePhotoGallery = null
                    }
                }
            }

            val navController = rememberNavController()
            val backStackEntry by navController.currentBackStackEntryAsState()
            val currentRoute = backStackEntry?.destination?.route ?: DriveTab.Drive.route
            val selectedTab = DriveTab.entries.firstOrNull { it.route == currentRoute } ?: DriveTab.Drive

            val protectScreen =
                (selectedTab == DriveTab.Vault && vaultState.status == VaultTabStatus.Unlocked) ||
                    activeViewer?.isEncrypted == true ||
                    activePhotoGallery?.first?.any { it.isEncrypted } == true
            DisposableEffect(activity, protectScreen) {
                val window = activity?.window
                if (window != null) {
                    if (protectScreen) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
                onDispose {
                    window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            val openTarget: (MediaViewerTarget) -> Unit = { target ->
                if (target.isImage) {
                    activePhotoGallery = listOf(target) to 0
                } else {
                    activeViewer = target
                }
            }

            val openDriveFile: (DriveFileItem) -> Unit = { file ->
                val target = MediaViewerTarget(
                    fileId = file.id,
                    name = file.name,
                    mimeType = file.mimeType,
                    sizeBytes = file.sizeBytes,
                    isEncrypted = file.isEncrypted,
                )
                val canOpen = target.isVideo || target.isAudio || target.isImage || target.isPdf
                if (canOpen && (!file.isEncrypted || vaultState.status == VaultTabStatus.Unlocked)) {
                    openTarget(target)
                } else {
                    driveViewModel.setSelectedFileForSheet(file)
                }
            }

            val openSettingsScreen: () -> Unit = {
                settingsViewModel.refreshMetadata()
                showSettings = true
            }

            val activeTransferCount = transfers.count {
                it.status == TransferState.Running ||
                    it.status == TransferState.Queued ||
                    it.status == TransferState.RateLimited
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background),
            ) {
                NavHost(
                    navController = navController,
                    startDestination = DriveTab.Drive.route,
                    enterTransition = { fadeIn(animationSpec = tween(180)) },
                    exitTransition = { fadeOut(animationSpec = tween(180)) },
                    popEnterTransition = { fadeIn(animationSpec = tween(180)) },
                    popExitTransition = { fadeOut(animationSpec = tween(180)) },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    composable(DriveTab.Drive.route) {
                        DriveBrowserScreen(
                            state = driveState,
                            authState = authState,
                            imageLoader = appContainer.imageLoader,
                            onSelectRoot = driveViewModel::selectRoot,
                            onOpenFolder = driveViewModel::openFolder,
                            onNavigateToBreadcrumb = driveViewModel::navigateToBreadcrumb,
                            onNavigateUp = driveViewModel::navigateUp,
                            onToggleViewMode = driveViewModel::toggleViewMode,
                            onSelectSort = driveViewModel::selectSort,
                            onToggleSearch = driveViewModel::toggleSearch,
                            onSearchQueryChanged = driveViewModel::onSearchQueryChanged,
                            onRefresh = {
                                driveViewModel.refresh(isOnline)
                                mediaViewModel.load(showSpinner = false)
                            },
                            onCreateSheetVisible = driveViewModel::setCreateSheetVisible,
                            onNewFolderDialogVisible = driveViewModel::setNewFolderDialogVisible,
                            onNewChannelDialogVisible = driveViewModel::setNewChannelDialogVisible,
                            onCreateFolder = driveViewModel::createVirtualFolder,
                            onCreateChannel = driveViewModel::createDriveChannel,
                            onUploadUris = driveViewModel::uploadFiles,
                            onOpenMedia = openDriveFile,
                            onSelectFile = driveViewModel::setSelectedFileForSheet,
                            onDownloadFile = driveViewModel::downloadFile,
                            onRequestMoveFile = driveViewModel::openMoveSheet,
                            onDismissMoveSheet = driveViewModel::dismissMoveSheet,
                            onConfirmMoveFile = { file, targetFolderId ->
                                driveViewModel.moveFile(file, targetFolderId)
                            },
                            onRequestDeleteFile = driveViewModel::setFilePendingDelete,
                            onConfirmDeleteFile = driveViewModel::deleteFile,
                            onAccountSheetVisible = driveViewModel::setAccountSheetVisible,
                            onOpenProxySheet = { authViewModel.setProxySheetVisible(true) },
                            onDismissProxySheet = { authViewModel.setProxySheetVisible(false) },
                            onSaveProxy = authViewModel::saveProxy,
                            onReconnect = authViewModel::reconnectNow,
                            onSignOut = {
                                vaultViewModel.lockVault()
                                authViewModel.signOut()
                            },
                            onOpenSettings = openSettingsScreen,
                            onClearNotice = driveViewModel::clearNotice,
                        )
                    }
                    composable(DriveTab.Media.route) {
                        MediaTimelineScreen(
                            state = mediaState,
                            imageLoader = appContainer.imageLoader,
                            onSelectFilter = mediaViewModel::selectFilter,
                            onRefresh = mediaViewModel::refresh,
                            onOpenMedia = openTarget,
                            onOpenPhotoGallery = { photos, idx ->
                                activePhotoGallery = photos to idx
                            },
                        )
                    }
                    composable(DriveTab.Transfers.route) {
                        TransfersTabScreen(
                            transfers = transfers,
                            lastNotice = transferNotice,
                            onPause = transferCoordinator::pause,
                            onResume = transferCoordinator::resume,
                            onRetry = transferCoordinator::retry,
                            onCancel = transferCoordinator::cancel,
                            onClearCompleted = transferCoordinator::clearCompleted,
                            onClearNotice = transferCoordinator::clearNotice,
                            onPauseAll = transferCoordinator::pauseAllActive,
                        )
                    }
                    composable(DriveTab.Vault.route) {
                        VaultTabScreen(
                            state = vaultState,
                            onPassphraseChanged = vaultViewModel::onPassphraseChanged,
                            onConfirmChanged = vaultViewModel::onConfirmChanged,
                            onToggleVisibility = vaultViewModel::togglePassphraseVisibility,
                            onSetupVault = vaultViewModel::setupVault,
                            onUnlockVault = vaultViewModel::unlockVault,
                            onLockVault = { vaultViewModel.lockVault() },
                            onUploadUris = vaultViewModel::uploadToVault,
                            onOpenFile = openTarget,
                            onSelectFileForSheet = vaultViewModel::setSelectedFileForSheet,
                            onDownloadFile = vaultViewModel::downloadVaultFile,
                            onRequestDeleteFile = vaultViewModel::setFilePendingDelete,
                            onConfirmDeleteFile = vaultViewModel::deleteVaultFile,
                            onClearNotice = vaultViewModel::clearNotice,
                        )
                    }
                }

                FloatingNavBar(
                    selectedTab = selectedTab,
                    activeTransferCount = activeTransferCount,
                    onTabSelected = { tab ->
                        if (tab == DriveTab.Media) {
                            mediaViewModel.load(showSpinner = false)
                        } else if (tab == DriveTab.Vault) {
                            vaultViewModel.refreshStatus()
                        }
                        navController.navigate(tab.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )

                AnimatedVisibility(
                    visible = showSettings,
                    enter = fadeIn(tween(200)) + slideInHorizontally(tween(220)) { it / 5 },
                    exit = fadeOut(tween(160)) + slideOutHorizontally(tween(180)) { it / 5 },
                ) {
                    SettingsScreen(
                        settings = settingsState,
                        prefs = prefs,
                        authState = authState,
                        vaultStatus = vaultState.status,
                        onClose = { showSettings = false },
                        onThemeModeSelected = settingsViewModel::setThemeMode,
                        onDefaultLayoutSelected = settingsViewModel::setDefaultDriveLayout,
                        onToggleHaptics = settingsViewModel::setHapticsEnabled,
                        onToggleAppLock = settingsViewModel::toggleAppLock,
                        onChangePin = settingsViewModel::startChangePin,
                        onPinStepSubmit = settingsViewModel::submitPinStep,
                        onPinFlowCancel = settingsViewModel::cancelPinFlow,
                        onAppLockTimeoutSelected = settingsViewModel::setAppLockTimeout,
                        onVaultTimeoutSelected = settingsViewModel::setVaultAutoLockTimeout,
                        onLockVaultNow = { vaultViewModel.lockVault() },
                        onOpenProxySheet = { authViewModel.setProxySheetVisible(true) },
                        onDismissProxySheet = { authViewModel.setProxySheetVisible(false) },
                        onSaveProxy = authViewModel::saveProxy,
                        onReconnect = authViewModel::reconnectNow,
                        onOpenCustomApi = { authViewModel.setCustomApiSheetVisible(true) },
                        onDismissCustomApi = { authViewModel.setCustomApiSheetVisible(false) },
                        onSaveCustomApi = authViewModel::saveCustomCredentials,
                        onClearPreviewCache = settingsViewModel::clearPreviewCache,
                        onSetSignOutDialogVisible = settingsViewModel::setSignOutDialogVisible,
                        onConfirmSignOut = {
                            showSettings = false
                            vaultViewModel.lockVault()
                            authViewModel.signOut()
                        },
                        onClearNotice = settingsViewModel::clearNotice,
                    )
                }

                activePhotoGallery?.let { (photos, idx) ->
                    PhotoViewerScreen(
                        photos = photos,
                        initialIndex = idx,
                        imageLoader = appContainer.imageLoader,
                        container = appContainer,
                        onClose = { activePhotoGallery = null },
                        onDownloadPhoto = { target ->
                            val match = (driveState.files + driveState.searchResults + vaultState.files)
                                .firstOrNull { it.id == target.fileId }
                            if (match != null) {
                                driveViewModel.downloadFile(match)
                            }
                        },
                        onMovePhoto = { target ->
                            val match = (driveState.files + driveState.searchResults)
                                .firstOrNull { it.id == target.fileId }
                            if (match != null) {
                                activePhotoGallery = null
                                driveViewModel.openMoveSheet(match)
                            }
                        },
                        onDeletePhoto = { target, deleteRemote ->
                            val driveMatch = (driveState.files + driveState.searchResults)
                                .firstOrNull { it.id == target.fileId }
                            val vaultMatch = vaultState.files.firstOrNull { it.id == target.fileId }
                            when {
                                vaultMatch != null -> vaultViewModel.deleteVaultFile(vaultMatch, deleteRemote)
                                driveMatch != null -> driveViewModel.deleteFile(driveMatch, deleteRemote)
                            }
                            activePhotoGallery = null
                            mediaViewModel.load(showSpinner = false)
                        },
                    )
                }

                activeViewer?.let { target ->
                    if (target.isPdf) {
                        PdfViewerScreen(
                            target = target,
                            container = appContainer,
                            onClose = { activeViewer = null },
                        )
                    } else {
                        MediaPlayerScreen(
                            target = target,
                            container = appContainer,
                            onClose = {
                                activeViewer = null
                                mediaViewModel.load(showSpinner = false)
                            },
                        )
                    }
                }
                AppToastHost(controller = LocalToastController.current)
            }
        }
    }
}
