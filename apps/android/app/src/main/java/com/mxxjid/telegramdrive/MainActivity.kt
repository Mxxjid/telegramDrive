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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mxxjid.telegramdrive.ui.components.DriveTab
import com.mxxjid.telegramdrive.ui.components.FloatingNavBar
import com.mxxjid.telegramdrive.ui.screens.DriveScreen
import com.mxxjid.telegramdrive.ui.screens.MediaScreen
import com.mxxjid.telegramdrive.ui.screens.TransfersScreen
import com.mxxjid.telegramdrive.ui.screens.VaultScreen
import com.mxxjid.telegramdrive.ui.state.MainViewModel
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
                val mainViewModel: MainViewModel = viewModel(
                    factory = MainViewModel.Factory(appContainer),
                )
                TelegramDriveShell(viewModel = mainViewModel)
            }
        }
    }
}

@Composable
private fun TelegramDriveShell(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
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
                DriveScreen(
                    state = state,
                    onToggleSearch = viewModel::toggleSearch,
                    onSearchQueryChanged = viewModel::onSearchQueryChanged,
                    onCreateTestFolder = viewModel::createTestFolder,
                    onRefresh = viewModel::refreshEngineState,
                )
            }
            composable(DriveTab.Media.route) {
                MediaScreen()
            }
            composable(DriveTab.Transfers.route) {
                TransfersScreen(pendingCount = state.pendingTransferCount)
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
