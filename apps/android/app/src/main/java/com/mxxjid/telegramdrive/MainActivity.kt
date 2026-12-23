package com.mxxjid.telegramdrive

import android.graphics.Color
import android.os.Bundle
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mxxjid.telegramdrive.core.transfer.TransferCoordinator
import com.mxxjid.telegramdrive.feature.auth.AuthScreen
import com.mxxjid.telegramdrive.feature.auth.AuthViewModel
import com.mxxjid.telegramdrive.feature.drive.DriveBrowserScreen
import com.mxxjid.telegramdrive.feature.drive.DriveViewModel
import com.mxxjid.telegramdrive.feature.transfers.TransfersTabScreen
import com.mxxjid.telegramdrive.ui.components.DriveTab
import com.mxxjid.telegramdrive.ui.components.FloatingNavBar
import com.mxxjid.telegramdrive.ui.screens.MediaScreen
import com.mxxjid.telegramdrive.ui.screens.VaultScreen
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
                TelegramDriveRoot(
                    authViewModel = authViewModel,
                    driveViewModel = driveViewModel,
                    transferCoordinator = appContainer.transferCoordinator,
                )
            }
        }
    }
}

@Composable
private fun TelegramDriveRoot(
    authViewModel: AuthViewModel,
    driveViewModel: DriveViewModel,
    transferCoordinator: TransferCoordinator,
) {
    val authState by authViewModel.uiState.collectAsStateWithLifecycle()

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
            val transfers by transferCoordinator.transfers.collectAsStateWithLifecycle()
            val transferNotice by transferCoordinator.lastNotice.collectAsStateWithLifecycle()

            // Reload Drive directory whenever an upload finishes so newly indexed files appear live.
            val completedUploads = transfers.count {
                it.status == com.mxxjid.telegramdrive.core.transfer.TransferState.Completed &&
                    it.direction == com.mxxjid.telegramdrive.core.transfer.TransferDir.Upload
            }
            LaunchedEffect(completedUploads) {
                if (completedUploads > 0) {
                    driveViewModel.reloadCurrentDirectory()
                }
            }

            val navController = rememberNavController()
            val backStackEntry by navController.currentBackStackEntryAsState()
            val currentRoute = backStackEntry?.destination?.route ?: DriveTab.Drive.route
            val selectedTab = DriveTab.entries.firstOrNull { it.route == currentRoute } ?: DriveTab.Drive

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
                            onRefresh = { driveViewModel.refresh(isOnline) },
                            onCreateSheetVisible = driveViewModel::setCreateSheetVisible,
                            onNewFolderDialogVisible = driveViewModel::setNewFolderDialogVisible,
                            onNewChannelDialogVisible = driveViewModel::setNewChannelDialogVisible,
                            onCreateFolder = driveViewModel::createVirtualFolder,
                            onCreateChannel = driveViewModel::createDriveChannel,
                            onUploadUris = driveViewModel::uploadFiles,
                            onSelectFile = driveViewModel::setSelectedFileForSheet,
                            onDownloadFile = driveViewModel::downloadFile,
                            onRequestDeleteFile = driveViewModel::setFilePendingDelete,
                            onConfirmDeleteFile = driveViewModel::deleteFile,
                            onAccountSheetVisible = driveViewModel::setAccountSheetVisible,
                            onOpenProxySheet = { authViewModel.setProxySheetVisible(true) },
                            onDismissProxySheet = { authViewModel.setProxySheetVisible(false) },
                            onSaveProxy = authViewModel::saveProxy,
                            onReconnect = authViewModel::reconnectNow,
                            onSignOut = authViewModel::signOut,
                            onClearNotice = driveViewModel::clearNotice,
                        )
                    }
                    composable(DriveTab.Media.route) {
                        MediaScreen()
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
                        VaultScreen()
                    }
                }

                FloatingNavBar(
                    selectedTab = selectedTab,
                    onTabSelected = { tab ->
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
            }
        }
    }
}
