package com.mxxjid.telegramdrive

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.mxxjid.telegramdrive.feature.transfers.TransfersTabScreen
import com.mxxjid.telegramdrive.feature.vault.VaultTabScreen
import com.mxxjid.telegramdrive.feature.vault.VaultTabStatus
import com.mxxjid.telegramdrive.feature.vault.VaultViewModel
import com.mxxjid.telegramdrive.ui.components.DriveTab
import com.mxxjid.telegramdrive.ui.components.FloatingNavBar
import com.mxxjid.telegramdrive.ui.theme.ElectricCyan
import com.mxxjid.telegramdrive.ui.theme.ObsidianBase
import com.mxxjid.telegramdrive.ui.theme.TelegramDriveTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        val appContainer = (application as TelegramDriveApp).container

        setContent {
            TelegramDriveTheme {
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
                TelegramDriveRoot(
                    appContainer = appContainer,
                    authViewModel = authViewModel,
                    driveViewModel = driveViewModel,
                    mediaViewModel = mediaViewModel,
                    vaultViewModel = vaultViewModel,
                )
            }
        }
    }
}

@Composable
private fun TelegramDriveRoot(
    appContainer: AppContainer,
    authViewModel: AuthViewModel,
    driveViewModel: DriveViewModel,
    mediaViewModel: MediaViewModel,
    vaultViewModel: VaultViewModel,
) {
    val authState by authViewModel.uiState.collectAsStateWithLifecycle()
    val transferCoordinator = appContainer.transferCoordinator
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = LocalContext.current as? Activity

    // Auto-lock Vault cleanly after 5 minutes in background (zero background timers).
    DisposableEffect(lifecycleOwner, vaultViewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> vaultViewModel.onAppBackgrounded()
                Lifecycle.Event.ON_START -> vaultViewModel.onAppForegrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    when {
        authState.isInitializing -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ObsidianBase),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(32.dp),
                    strokeWidth = 2.5.dp,
                    color = ElectricCyan,
                )
            }
        }

        !authState.shouldShowWorkspace -> {
            AuthScreen(
                state = authState,
                onPhoneChanged = authViewModel::onPhoneChanged,
                onCodeChanged = authViewModel::onCodeChanged,
                onPasswordChanged = authViewModel::onPasswordChanged,
                onTogglePasswordVisibility = authViewModel::togglePasswordVisibility,
                onRequestCode = authViewModel::requestCode,
                onSubmitCode = authViewModel::submitCode,
                onSubmitPassword = authViewModel::submitPassword,
                onBackToPhone = authViewModel::backToPhoneStep,
                onOpenProxy = { authViewModel.setProxySheetVisible(true) },
                onDismissProxy = { authViewModel.setProxySheetVisible(false) },
                onSaveProxy = authViewModel::saveProxy,
                onOpenCustomApi = { authViewModel.setCustomApiSheetVisible(true) },
                onDismissCustomApi = { authViewModel.setCustomApiSheetVisible(false) },
                onSaveCustomApi = authViewModel::saveCustomCredentials,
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

            // Reload Drive, Media, and Vault lists whenever an upload completes.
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

            // Close any open encrypted viewer immediately if the Vault locks.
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

            // Apply FLAG_SECURE whenever viewing unlocked Vault or any encrypted Vault media/file.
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

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ObsidianBase),
            ) {
                NavHost(
                    navController = navController,
                    startDestination = DriveTab.Drive.route,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    composable(DriveTab.Drive.route) {
                        DriveBrowserScreen(
                            state = driveState,
                            authState = authState,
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

                // Full-screen Photo Gallery overlay
                activePhotoGallery?.let { (photos, idx) ->
                    PhotoViewerScreen(
                        photos = photos,
                        initialIndex = idx,
                        imageLoader = appContainer.imageLoader,
                        container = appContainer,
                        onClose = { activePhotoGallery = null },
                    )
                }

                // Full-screen Media3 Video/Audio or PdfRenderer overlay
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
