package com.mxxjid.telegramdrive

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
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
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.fragment.app.FragmentActivity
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
import com.mxxjid.telegramdrive.core.security.BiometricHelper
import com.mxxjid.telegramdrive.core.transfer.TransferDir
import com.mxxjid.telegramdrive.core.transfer.TransferState
import com.mxxjid.telegramdrive.di.AppContainer
import com.mxxjid.telegramdrive.feature.auth.AuthScreen
import com.mxxjid.telegramdrive.feature.auth.AuthViewModel
import com.mxxjid.telegramdrive.feature.docs.DocKind
import com.mxxjid.telegramdrive.feature.docs.DocsTabScreen
import com.mxxjid.telegramdrive.feature.docs.DocsViewModel
import com.mxxjid.telegramdrive.feature.drive.DeleteFileDialog
import com.mxxjid.telegramdrive.feature.drive.DriveBrowserScreen
import com.mxxjid.telegramdrive.feature.drive.DriveFileItem
import com.mxxjid.telegramdrive.feature.drive.DriveViewModel
import com.mxxjid.telegramdrive.feature.drive.FileDetailsSheet
import com.mxxjid.telegramdrive.feature.drive.MoveFileBottomSheet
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
import com.mxxjid.telegramdrive.feature.transfers.FloatingTransferPill
import com.mxxjid.telegramdrive.feature.transfers.TransfersBottomSheet
import com.mxxjid.telegramdrive.feature.vault.VaultTabScreen
import com.mxxjid.telegramdrive.feature.vault.VaultTabStatus
import com.mxxjid.telegramdrive.feature.vault.VaultViewModel
import com.mxxjid.telegramdrive.ui.components.AppToastHost
import com.mxxjid.telegramdrive.ui.components.DriveTab
import com.mxxjid.telegramdrive.ui.components.FloatingNavBar
import com.mxxjid.telegramdrive.ui.components.LocalAppHaptics
import com.mxxjid.telegramdrive.ui.components.LocalToastController
import com.mxxjid.telegramdrive.ui.components.ProvideAppHaptics
import com.mxxjid.telegramdrive.ui.components.ToastController
import com.mxxjid.telegramdrive.ui.components.ToastType
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TelegramDriveTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : FragmentActivity() {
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
                    CompositionLocalProvider(LocalToastController provides toastController) {
                        val authViewModel: AuthViewModel = viewModel(
                            factory = AuthViewModel.Factory(appContainer),
                        )
                        val driveViewModel: DriveViewModel = viewModel(
                            factory = DriveViewModel.Factory(appContainer),
                        )
                        val mediaViewModel: MediaViewModel = viewModel(
                            factory = MediaViewModel.Factory(appContainer),
                        )
                        val docsViewModel: DocsViewModel = viewModel(
                            factory = DocsViewModel.Factory(appContainer),
                        )
                        val vaultViewModel: VaultViewModel = viewModel(
                            factory = VaultViewModel.Factory(appContainer),
                        )
                        val settingsViewModel: SettingsViewModel = viewModel(
                            factory = SettingsViewModel.Factory(this, appContainer),
                        )
                        Box(modifier = Modifier.fillMaxSize()) {
                            TelegramDriveRoot(
                                appContainer = appContainer,
                                prefs = prefs,
                                authViewModel = authViewModel,
                                driveViewModel = driveViewModel,
                                mediaViewModel = mediaViewModel,
                                docsViewModel = docsViewModel,
                                vaultViewModel = vaultViewModel,
                                settingsViewModel = settingsViewModel,
                            )
                            AppToastHost(
                                controller = toastController,
                                modifier = Modifier.align(Alignment.TopCenter),
                            )
                        }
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
    docsViewModel: DocsViewModel,
    vaultViewModel: VaultViewModel,
    settingsViewModel: SettingsViewModel,
) {
    val authState by authViewModel.uiState.collectAsStateWithLifecycle()
    val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val transferCoordinator = appContainer.transferCoordinator
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = LocalContext.current as? FragmentActivity
    val haptics = LocalAppHaptics.current
    val toast = LocalToastController.current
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
    DisposableEffect(
        lifecycleOwner,
        vaultViewModel,
        prefs.appLockEnabled,
        prefs.appLockTimeout,
        prefs.vaultAutoLockTimeout,
        settingsState.hasStoredPin,
    ) {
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
            val canUseAppLockBio = prefs.appLockBiometricEnabled &&
                settingsState.isBiometricAvailable &&
                activity != null
            AppLockScreen(
                title = "Unlock Telegram Drive",
                subtitle = "Enter your App Lock PIN",
                errorMessage = appLockError,
                errorNonce = appLockErrorNonce,
                biometricEnabled = canUseAppLockBio,
                onBiometricClick = if (canUseAppLockBio && activity != null) {
                    {
                        BiometricHelper.authenticateAppLock(
                            activity = activity,
                            onSuccess = {
                                haptics.confirm()
                                appLocked = false
                                appLockError = null
                            },
                            onError = { err ->
                                if (!err.isNullOrBlank()) {
                                    appLockError = err
                                }
                            },
                        )
                    }
                } else {
                    null
                },
                onPinComplete = { pin ->
                    scope.launch {
                        val valid = withContext(Dispatchers.IO) {
                            val record = appContainer.securePrefs.loadAppLockPinRecord()
                                ?: return@withContext false
                            AppLockManager.verifyPin(pin, record)
                        }
                        if (valid) {
                            haptics.confirm()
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
            val docsState by docsViewModel.uiState.collectAsStateWithLifecycle()
            val vaultState by vaultViewModel.uiState.collectAsStateWithLifecycle()
            val transfers by transferCoordinator.transfers.collectAsStateWithLifecycle()
            val transferNotice by transferCoordinator.lastNotice.collectAsStateWithLifecycle()

            var activeViewer by remember { mutableStateOf<MediaViewerTarget?>(null) }
            var activePhotoGallery by remember { mutableStateOf<Pair<List<MediaViewerTarget>, Int>?>(null) }
            var showSettings by remember { mutableStateOf(false) }
            var showTransfersSheet by remember { mutableStateOf(false) }
            var selectedDocForSheet by remember { mutableStateOf<DriveFileItem?>(null) }

            val completedUploads = transfers.count {
                it.status == TransferState.Completed && it.direction == TransferDir.Upload
            }
            LaunchedEffect(completedUploads) {
                if (completedUploads > 0) {
                    driveViewModel.reloadCurrentDirectory()
                    mediaViewModel.load(showSpinner = false)
                    docsViewModel.load(showSpinner = false)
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

            val performSignOut: () -> Unit = {
                showSettings = false
                settingsViewModel.disableVaultBiometrics(notice = null)
                vaultViewModel.lockVault()
                authViewModel.signOut()
            }

            val openSettingsScreen: () -> Unit = {
                settingsViewModel.refreshMetadata()
                showSettings = true
            }

            val canUseVaultBio = prefs.vaultBiometricEnabled &&
                settingsState.hasVaultBiometricBlob &&
                settingsState.isBiometricAvailable &&
                activity != null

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
                                docsViewModel.load(showSpinner = false)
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
                                driveViewModel.moveFile(file, targetFolderId) { msg ->
                                    haptics.confirm()
                                    toast.show(msg, ToastType.Success)
                                }
                            },
                            onRequestDeleteFile = driveViewModel::setFilePendingDelete,
                            onConfirmDeleteFile = { file, deleteRemote ->
                                driveViewModel.deleteFile(file, deleteRemote)
                                docsViewModel.load(showSpinner = false)
                            },
                            onOpenFolderActions = driveViewModel::openFolderActions,
                            onDismissFolderActions = driveViewModel::dismissFolderActions,
                            onRequestRenameFolder = driveViewModel::openRenameFolderDialog,
                            onDismissRenameFolder = driveViewModel::dismissRenameFolderDialog,
                            onConfirmRenameFolder = { folder, newName ->
                                driveViewModel.renameFolder(folder, newName) { ok, msg ->
                                    if (ok) haptics.confirm() else haptics.reject()
                                    toast.show(msg, if (ok) ToastType.Success else ToastType.Error)
                                }
                            },
                            onRequestMoveFolder = driveViewModel::openMoveFolderSheet,
                            onDismissMoveFolder = driveViewModel::dismissMoveFolderSheet,
                            onConfirmMoveFolder = { folder, targetParentId ->
                                driveViewModel.moveFolder(folder, targetParentId) { ok, msg ->
                                    if (ok) haptics.confirm() else haptics.reject()
                                    toast.show(msg, if (ok) ToastType.Success else ToastType.Error)
                                }
                            },
                            onRequestDeleteFolder = driveViewModel::openDeleteFolderDialog,
                            onDismissDeleteFolder = driveViewModel::dismissDeleteFolderDialog,
                            onConfirmDeleteFolder = { folder, deleteRemote ->
                                driveViewModel.deleteFolder(folder, deleteRemote) { ok, msg ->
                                    if (ok) haptics.confirm() else haptics.reject()
                                    toast.show(msg, if (ok) ToastType.Success else ToastType.Error)
                                    docsViewModel.load(showSpinner = false)
                                    mediaViewModel.load(showSpinner = false)
                                }
                            },
                            onAccountSheetVisible = driveViewModel::setAccountSheetVisible,
                            onOpenProxySheet = { authViewModel.setProxySheetVisible(true) },
                            onDismissProxySheet = { authViewModel.setProxySheetVisible(false) },
                            onSaveProxy = authViewModel::saveProxy,
                            onReconnect = authViewModel::reconnectNow,
                            onSignOut = performSignOut,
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
                    composable(DriveTab.Docs.route) {
                        DocsTabScreen(
                            state = docsState,
                            onSelectFilter = docsViewModel::selectFilter,
                            onSearchQueryChanged = docsViewModel::onSearchQueryChanged,
                            onRefresh = docsViewModel::refresh,
                            onOpenDoc = { file, kind ->
                                if (kind == DocKind.Pdf) {
                                    openTarget(
                                        MediaViewerTarget(
                                            fileId = file.id,
                                            name = file.name,
                                            mimeType = file.mimeType,
                                            sizeBytes = file.sizeBytes,
                                            isEncrypted = false,
                                        ),
                                    )
                                } else {
                                    selectedDocForSheet = file
                                }
                            },
                            onOpenActions = { file -> selectedDocForSheet = file },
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
                            biometricUnlockAvailable = canUseVaultBio,
                            onBiometricUnlock = if (canUseVaultBio && activity != null) {
                                {
                                    val blob = appContainer.securePrefs.loadVaultBiometricBlob()
                                    if (blob != null) {
                                        BiometricHelper.unlockVaultWithBiometric(
                                            activity = activity,
                                            wrappedBlob = blob,
                                            onSuccess = { passphrase ->
                                                vaultViewModel.unlockVaultWithPassphrase(passphrase) { ok ->
                                                    if (ok) haptics.confirm()
                                                }
                                            },
                                            onInvalidated = {
                                                settingsViewModel.disableVaultBiometrics(notice = null)
                                                toast.show(
                                                    "Biometrics changed — unlock with passphrase to re-enable",
                                                    ToastType.Error,
                                                    durationMs = 3600L,
                                                )
                                            },
                                            onError = { err ->
                                                if (!err.isNullOrBlank()) {
                                                    toast.show(err, ToastType.Error)
                                                }
                                            },
                                        )
                                    }
                                }
                            } else {
                                null
                            },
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

                // Contextual Floating Live Transfer Pill anchored cleanly above the nav bar
                FloatingTransferPill(
                    transfers = transfers,
                    onClick = { showTransfersSheet = true },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )

                FloatingNavBar(
                    selectedTab = selectedTab,
                    onTabSelected = { tab ->
                        when (tab) {
                            DriveTab.Media -> mediaViewModel.load(showSpinner = false)
                            DriveTab.Docs -> docsViewModel.load(showSpinner = false)
                            DriveTab.Vault -> vaultViewModel.refreshStatus()
                            DriveTab.Drive -> Unit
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

                // Shared Docs Tab File Action Sheets
                selectedDocForSheet?.let { docFile ->
                    FileDetailsSheet(
                        file = docFile,
                        folderPath = "Docs",
                        imageLoader = appContainer.imageLoader,
                        onDismiss = { selectedDocForSheet = null },
                        onOpen = {
                            selectedDocForSheet = null
                            openTarget(
                                MediaViewerTarget(
                                    fileId = docFile.id,
                                    name = docFile.name,
                                    mimeType = docFile.mimeType,
                                    sizeBytes = docFile.sizeBytes,
                                    isEncrypted = false,
                                ),
                            )
                        },
                        onDownload = {
                            selectedDocForSheet = null
                            driveViewModel.downloadFile(docFile)
                            toast.show("Downloading ${docFile.name}", ToastType.Info)
                        },
                        onShare = {
                            selectedDocForSheet = null
                            driveViewModel.downloadFile(docFile)
                            toast.show("Downloading to share…", ToastType.Info)
                        },
                        onMove = {
                            selectedDocForSheet = null
                            driveViewModel.openMoveSheet(docFile)
                        },
                        onDelete = {
                            selectedDocForSheet = null
                            driveViewModel.setFilePendingDelete(docFile)
                        },
                    )
                }

                if (selectedTab != DriveTab.Drive) {
                    driveState.filePendingMove?.let { file ->
                        MoveFileBottomSheet(
                            file = file,
                            allFolders = driveState.allFolders,
                            onDismiss = driveViewModel::dismissMoveSheet,
                            onNewFolder = {
                                driveViewModel.dismissMoveSheet()
                                navController.navigate(DriveTab.Drive.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                                driveViewModel.setNewFolderDialogVisible(true)
                            },
                            onSelectDestination = { targetFolderId ->
                                haptics.confirm()
                                driveViewModel.moveFile(file, targetFolderId) { msg ->
                                    toast.show(msg, ToastType.Success)
                                    docsViewModel.load(showSpinner = false)
                                }
                            },
                        )
                    }
                    driveState.filePendingDelete?.let { file ->
                        DeleteFileDialog(
                            file = file,
                            onDismiss = { driveViewModel.setFilePendingDelete(null) },
                            onRemoveLocally = {
                                driveViewModel.deleteFile(file, false)
                                docsViewModel.load(showSpinner = false)
                            },
                            onDeleteRemotely = {
                                driveViewModel.deleteFile(file, true)
                                docsViewModel.load(showSpinner = false)
                            },
                        )
                    }
                }

                if (showTransfersSheet) {
                    TransfersBottomSheet(
                        transfers = transfers,
                        lastNotice = transferNotice,
                        onDismiss = { showTransfersSheet = false },
                        onPause = transferCoordinator::pause,
                        onResume = transferCoordinator::resume,
                        onRetry = transferCoordinator::retry,
                        onCancel = transferCoordinator::cancel,
                        onPauseAll = transferCoordinator::pauseAllActive,
                        onClearCompleted = transferCoordinator::clearCompleted,
                        onClearNotice = transferCoordinator::clearNotice,
                    )
                }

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
                        onToggleAppLockBiometric = { enable ->
                            if (enable && !settingsState.isBiometricAvailable) {
                                toast.show("No biometrics enrolled on this device", ToastType.Error)
                            } else {
                                settingsViewModel.setAppLockBiometricEnabled(enable)
                            }
                        },
                        onToggleVaultBiometric = { enable ->
                            if (!enable) {
                                settingsViewModel.disableVaultBiometrics()
                            } else if (vaultState.status != VaultTabStatus.Unlocked) {
                                toast.show("Unlock your Vault first to enable biometrics", ToastType.Info)
                            } else if (activity == null || !settingsState.isBiometricAvailable) {
                                toast.show("Strong biometrics unavailable", ToastType.Error)
                            } else {
                                val pass = vaultViewModel.getActivePassphraseForBiometricEnroll()
                                if (pass.isNullOrEmpty()) {
                                    toast.show("Re-unlock Vault with passphrase to enable biometrics", ToastType.Info)
                                } else {
                                    BiometricHelper.enrollVaultBiometric(
                                        activity = activity,
                                        passphrase = pass,
                                        onSuccess = { blob ->
                                            haptics.confirm()
                                            settingsViewModel.saveVaultBiometricBlob(blob)
                                        },
                                        onError = { err ->
                                            if (!err.isNullOrBlank()) {
                                                toast.show(err, ToastType.Error)
                                            }
                                        },
                                    )
                                }
                            }
                        },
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
                        onConfirmSignOut = performSignOut,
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
            }
        }
    }
}
