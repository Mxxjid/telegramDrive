package com.mxxjid.telegramdrive.feature.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mxxjid.telegramdrive.BuildConfig
import com.mxxjid.telegramdrive.R
import com.mxxjid.telegramdrive.core.preferences.AppPreferencesState
import com.mxxjid.telegramdrive.core.preferences.DefaultDriveLayout
import com.mxxjid.telegramdrive.core.preferences.LockTimeout
import com.mxxjid.telegramdrive.core.preferences.ThemeMode
import com.mxxjid.telegramdrive.feature.auth.AuthUiState
import com.mxxjid.telegramdrive.feature.auth.CustomApiCredentialsSheet
import com.mxxjid.telegramdrive.feature.auth.ProxyUiState
import com.mxxjid.telegramdrive.feature.auth.Socks5ProxySheet
import com.mxxjid.telegramdrive.feature.vault.VaultTabStatus
import com.mxxjid.telegramdrive.ui.components.DriveMotion
import com.mxxjid.telegramdrive.ui.components.LocalAppHaptics
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.util.Formatters

private data class StorageSegment(
    val label: String,
    val bytes: Long,
    val color: Color,
)

@Composable
fun SettingsScreen(
    settings: SettingsUiState,
    prefs: AppPreferencesState,
    authState: AuthUiState,
    vaultStatus: VaultTabStatus,
    onClose: () -> Unit,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onDefaultLayoutSelected: (DefaultDriveLayout) -> Unit,
    onToggleHaptics: (Boolean) -> Unit,
    onToggleAppLock: (Boolean) -> Unit,
    onToggleAppLockBiometric: (Boolean) -> Unit,
    onToggleVaultBiometric: (Boolean) -> Unit,
    onChangePin: () -> Unit,
    onPinStepSubmit: (String) -> Unit,
    onPinFlowCancel: () -> Unit,
    onAppLockTimeoutSelected: (LockTimeout) -> Unit,
    onVaultTimeoutSelected: (LockTimeout) -> Unit,
    onLockVaultNow: () -> Unit,
    onOpenProxySheet: () -> Unit,
    onDismissProxySheet: () -> Unit,
    onSaveProxy: (ProxyUiState) -> Unit,
    onReconnect: () -> Unit,
    onOpenCustomApi: () -> Unit,
    onDismissCustomApi: () -> Unit,
    onSaveCustomApi: (String, String) -> Unit,
    onClearPreviewCache: () -> Unit,
    onSetSignOutDialogVisible: (Boolean) -> Unit,
    onConfirmSignOut: () -> Unit,
    onClearNotice: () -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    val context = LocalContext.current
    var appTimeoutMenu by remember { mutableStateOf(false) }
    var vaultTimeoutMenu by remember { mutableStateOf(false) }

    BackHandler {
        if (settings.pinFlowMode != PinFlowMode.None) {
            onPinFlowCancel()
        } else {
            onClose()
        }
    }

    if (settings.pinFlowMode != PinFlowMode.None) {
        val (title, subtitle) = when (settings.pinFlowMode) {
            PinFlowMode.SetupFirst -> "Set App Lock PIN" to "Choose a 4–6 digit PIN"
            PinFlowMode.SetupConfirm -> "Confirm PIN" to "Re-enter your PIN to confirm"
            PinFlowMode.DisableVerify -> "Disable App Lock" to "Enter your current PIN"
            PinFlowMode.ChangeVerify -> "Verify Current PIN" to "Enter your existing PIN first"
            PinFlowMode.None -> "" to ""
        }
        AppLockScreen(
            title = title,
            subtitle = subtitle,
            errorMessage = settings.pinError,
            errorNonce = settings.pinErrorNonce,
            showSubmitButton = settings.pinFlowMode == PinFlowMode.SetupFirst,
            onDismiss = onPinFlowCancel,
            onPinComplete = onPinStepSubmit,
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Slim borderless top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .pressScale(pressedScale = 0.90f, hapticOnPress = true)
                    .clip(CircleShape)
                    .background(colors.surface)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.textPrimary,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp),
        ) {
            AnimatedVisibility(
                visible = !settings.notice.isNullOrBlank(),
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                settings.notice?.let { msg ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                            .pressScale(pressedScale = 0.98f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.accent.copy(alpha = if (colors.isLight) 0.10f else 0.14f))
                            .clickable(onClick = onClearNotice)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Dismiss",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            // Borderless Hero Account Header (no Sign Out button crammed up top)
            val account = authState.account
            val statusColor = if (authState.isConnected) colors.success else colors.warning
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(contentAlignment = Alignment.BottomEnd) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = if (colors.isLight) 0.13f else 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = (account?.firstName?.firstOrNull() ?: 'T').uppercase(),
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                            color = colors.accent,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                            .border(2.5.dp, colors.background, CircleShape),
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = account?.firstName ?: "Offline Session",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary,
                    )
                    val detail = buildList {
                        account?.username?.takeIf { it.isNotBlank() }?.let { add("@$it") }
                        account?.phone?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }.joinToString(" · ")
                    if (detail.isNotBlank()) {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                            color = colors.textSecondary,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .clip(CircleShape)
                            .background(statusColor.copy(alpha = if (colors.isLight) 0.12f else 0.16f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(statusColor),
                        )
                        Text(
                            text = if (authState.isConnected) "Connected" else "Offline",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = statusColor,
                        )
                    }
                }
            }

            SeamlessDivider()

            // 1. STORAGE (Zero-network cloud storage breakdown + local preview cache)
            SectionTitle("STORAGE")
            CloudStorageBreakdownBlock(cloud = settings.cloudStorage)
            Spacer(modifier = Modifier.height(10.dp))
            SeamlessDivider()
            SeamlessRowItem(
                title = "Local Preview Cache",
                subtitle = "Thumbnails cached on device",
                value = Formatters.formatBytes(settings.storage.previewCacheBytes),
                tabular = true,
                trailingContent = {
                    Row(
                        modifier = Modifier
                            .pressScale(pressedScale = 0.93f, hapticOnPress = true)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = if (colors.isLight) 0.11f else 0.15f))
                            .clickable(onClick = onClearPreviewCache)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            Icons.Rounded.CleaningServices,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Clear Cache",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = colors.accent,
                        )
                    }
                },
            )
            SeamlessDivider()
            SeamlessRowItem(
                title = "Temp Staging Cache",
                value = Formatters.formatBytes(settings.storage.tempStagingBytes),
                tabular = true,
            )
            SeamlessDivider()
            SeamlessRowItem(
                title = "Local SQLite Index",
                value = Formatters.formatBytes(settings.storage.databaseBytes),
                tabular = true,
            )

            // 2. APPEARANCE
            SectionTitle("APPEARANCE")
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Theme",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary,
                    )
                    AnimatedSegmentedControl(
                        options = ThemeMode.entries.map { it to it.label },
                        selected = prefs.themeMode,
                        onSelect = onThemeModeSelected,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Default Drive View",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textSecondary,
                    )
                    AnimatedSegmentedControl(
                        options = DefaultDriveLayout.entries.map { it to it.label },
                        selected = prefs.defaultDriveLayout,
                        onSelect = onDefaultLayoutSelected,
                    )
                }
            }
            SeamlessDivider()
            SeamlessSwitchRow(
                title = "Haptic Feedback",
                subtitle = "Subtle tactile pulses on taps & switches",
                checked = prefs.hapticsEnabled,
                onCheckedChange = { enabled ->
                    onToggleHaptics(enabled)
                    if (enabled) haptics.tick()
                },
            )

            // 3. SECURITY
            SectionTitle("SECURITY")
            SeamlessSwitchRow(
                title = "App Lock PIN",
                subtitle = "PBKDF2-SHA256 hashed in Android Keystore",
                checked = prefs.appLockEnabled && settings.hasStoredPin,
                onCheckedChange = onToggleAppLock,
            )
            if (settings.hasStoredPin && prefs.appLockEnabled) {
                SeamlessDivider()
                SeamlessSwitchRow(
                    title = "App Lock Biometrics",
                    subtitle = if (settings.isBiometricAvailable) {
                        "Unlock with fingerprint or face"
                    } else {
                        "No strong biometrics enrolled on this device"
                    },
                    checked = prefs.appLockBiometricEnabled && settings.isBiometricAvailable,
                    enabled = settings.isBiometricAvailable,
                    onCheckedChange = onToggleAppLockBiometric,
                )
            }
            SeamlessDivider()
            SeamlessRowItem(
                title = if (settings.hasStoredPin) "Change App Lock PIN" else "Set App Lock PIN",
                value = if (settings.hasStoredPin) "Configured" else "Off",
                showChevron = true,
                onClick = onChangePin,
            )
            SeamlessDivider()
            Box {
                SeamlessRowItem(
                    title = "App Lock Timeout",
                    value = prefs.appLockTimeout.label,
                    showChevron = true,
                    onClick = { appTimeoutMenu = true },
                )
                DropdownMenu(
                    expanded = appTimeoutMenu,
                    onDismissRequest = { appTimeoutMenu = false },
                    containerColor = colors.surfaceElevated,
                ) {
                    LockTimeout.entries.forEach { t ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    t.label,
                                    fontWeight = if (t == prefs.appLockTimeout) FontWeight.Bold else FontWeight.Medium,
                                    color = if (t == prefs.appLockTimeout) colors.accent else colors.textPrimary,
                                )
                            },
                            onClick = {
                                appTimeoutMenu = false
                                onAppLockTimeoutSelected(t)
                            },
                        )
                    }
                }
            }
            SeamlessDivider()
            SeamlessRowItem(
                title = "Encrypted Vault",
                value = when (vaultStatus) {
                    VaultTabStatus.Uninitialized -> "Not set up"
                    VaultTabStatus.Locked -> "Locked"
                    VaultTabStatus.Unlocked -> "Unlocked · Lock"
                },
                valueColor = if (vaultStatus == VaultTabStatus.Unlocked) colors.success else colors.textSecondary,
                showChevron = vaultStatus == VaultTabStatus.Unlocked,
                onClick = if (vaultStatus == VaultTabStatus.Unlocked) onLockVaultNow else null,
            )
            if (vaultStatus != VaultTabStatus.Uninitialized) {
                SeamlessDivider()
                SeamlessSwitchRow(
                    title = "Vault Biometrics",
                    subtitle = when {
                        !settings.isBiometricAvailable -> "No strong biometrics enrolled on this device"
                        vaultStatus != VaultTabStatus.Unlocked && !prefs.vaultBiometricEnabled ->
                            "Unlock Vault first to enable biometrics"
                        else -> "Hardware Keystore AES-GCM wrapped key"
                    },
                    checked = prefs.vaultBiometricEnabled && settings.hasVaultBiometricBlob && settings.isBiometricAvailable,
                    enabled = settings.isBiometricAvailable,
                    onCheckedChange = onToggleVaultBiometric,
                )
            }
            SeamlessDivider()
            Box {
                SeamlessRowItem(
                    title = "Vault Auto-Lock",
                    value = prefs.vaultAutoLockTimeout.label,
                    showChevron = true,
                    onClick = { vaultTimeoutMenu = true },
                )
                DropdownMenu(
                    expanded = vaultTimeoutMenu,
                    onDismissRequest = { vaultTimeoutMenu = false },
                    containerColor = colors.surfaceElevated,
                ) {
                    LockTimeout.entries.forEach { t ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    t.label,
                                    fontWeight = if (t == prefs.vaultAutoLockTimeout) FontWeight.Bold else FontWeight.Medium,
                                    color = if (t == prefs.vaultAutoLockTimeout) colors.accent else colors.textPrimary,
                                )
                            },
                            onClick = {
                                vaultTimeoutMenu = false
                                onVaultTimeoutSelected(t)
                            },
                        )
                    }
                }
            }

            // 4. NETWORK
            SectionTitle("NETWORK")
            SeamlessRowItem(
                title = "SOCKS5 Proxy",
                value = if (authState.proxy.isActive) {
                    "${authState.proxy.host}:${authState.proxy.portText}"
                } else {
                    "Disabled"
                },
                valueColor = if (authState.proxy.isActive) colors.success else colors.textSecondary,
                showChevron = true,
                onClick = onOpenProxySheet,
            )
            SeamlessDivider()
            SeamlessRowItem(
                title = "MTProto Connection",
                value = if (authState.isConnected) "Connected" else "Offline · Reconnect",
                valueColor = if (authState.isConnected) colors.success else colors.warning,
                trailingIcon = Icons.Rounded.Refresh,
                onClick = onReconnect,
            )

            // 5. ABOUT
            SectionTitle("ABOUT")
            SeamlessRowItem(
                title = "App Version",
                value = "v${BuildConfig.VERSION_NAME}",
                tabular = true,
            )
            SeamlessDivider()
            SeamlessRowItem(
                title = "Rust Core Engine",
                value = "v${settings.rustCoreVersion}",
                tabular = true,
            )
            SeamlessDivider()
            SeamlessRowItem(
                title = "Telegram API Credentials",
                value = if (settings.hasBuiltInCredentials) "Built-in" else "Custom / Unset",
                trailingIcon = Icons.Rounded.Key,
                onClick = onOpenCustomApi,
            )

            Spacer(modifier = Modifier.height(28.dp))

            // Dedicated Bottom Sign Out Pill Button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .pressScale(pressedScale = 0.97f)
                    .clip(CircleShape)
                    .background(Color(0xFFEF4444).copy(alpha = if (colors.isLight) 0.10f else 0.14f))
                    .clickable {
                        haptics.tap()
                        onSetSignOutDialogVisible(true)
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                    contentDescription = null,
                    tint = colors.error,
                    modifier = Modifier.size(19.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Sign Out",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.error,
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // GitHub Octocat Footer
            Row(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .pressScale(pressedScale = 0.95f)
                    .clip(CircleShape)
                    .clickable {
                        haptics.tick()
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Mxxjid")),
                            )
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_github),
                    contentDescription = "GitHub",
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "github.com/Mxxjid",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textMuted,
                )
            }
        }
    }

    if (authState.showProxySheet) {
        Socks5ProxySheet(
            current = authState.proxy,
            errorMessage = authState.errorMessage,
            onDismiss = onDismissProxySheet,
            onSave = onSaveProxy,
        )
    }

    if (authState.showCustomApiSheet) {
        CustomApiCredentialsSheet(
            currentApiId = authState.customApiIdInput,
            currentApiHash = authState.customApiHashInput,
            errorMessage = authState.errorMessage,
            onDismiss = onDismissCustomApi,
            onSave = onSaveCustomApi,
        )
    }

    if (settings.showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { onSetSignOutDialogVisible(false) },
            containerColor = colors.surfaceElevated,
            shape = RoundedCornerShape(22.dp),
            title = { Text("Sign Out?", color = colors.textPrimary) },
            text = {
                Text(
                    "This logs out remotely from Telegram, locks your Vault, clears biometric Vault keys, and wipes the local session file.",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSetSignOutDialogVisible(false)
                        onConfirmSignOut()
                    },
                ) {
                    Text("Sign Out", color = colors.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { onSetSignOutDialogVisible(false) }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }
}

@Composable
private fun CloudStorageBreakdownBlock(cloud: CloudStorageSnapshot) {
    val colors = DriveTheme.colors
    val photosColor = if (colors.isLight) Color(0xFF0284C7) else Color(0xFF38BDF8)
    val videosColor = if (colors.isLight) Color(0xFF6366F1) else Color(0xFF818CF8)
    val docsColor = if (colors.isLight) Color(0xFFD97706) else Color(0xFFF59E0B)
    val audioColor = if (colors.isLight) Color(0xFFE11D48) else Color(0xFFFB7185)
    val vaultColor = if (colors.isLight) Color(0xFF059669) else Color(0xFF10B981)
    val otherColor = if (colors.isLight) Color(0xFF64748B) else Color(0xFF94A3B8)

    val segments = remember(cloud, colors.isLight) {
        listOf(
            StorageSegment("Photos", cloud.photosBytes, photosColor),
            StorageSegment("Videos", cloud.videosBytes, videosColor),
            StorageSegment("Docs", cloud.docsBytes, docsColor),
            StorageSegment("Audio", cloud.audioBytes, audioColor),
            StorageSegment("Vault", cloud.vaultBytes, vaultColor),
            StorageSegment("Other", cloud.otherBytes, otherColor),
        ).filter { it.bytes > 0L }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = Formatters.formatBytes(cloud.totalBytes),
                style = MaterialTheme.typography.headlineMedium.merge(TabularNumStyle).copy(
                    fontWeight = FontWeight.ExtraBold,
                ),
                color = colors.textPrimary,
            )
            Text(
                text = "across ${cloud.totalFiles} file${if (cloud.totalFiles == 1L) "" else "s"} in Telegram Cloud",
                style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                color = colors.textMuted,
            )
        }

        // Smooth rounded multi-color segmented progress bar (10dp height, 6dp radius, 2dp gaps)
        if (segments.isEmpty() || cloud.totalBytes <= 0L) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surface),
            )
        } else {
            val total = segments.sumOf { it.bytes }.coerceAtLeast(1L).toFloat()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                segments.forEach { seg ->
                    val weight = (seg.bytes.toFloat() / total).coerceAtLeast(0.03f)
                    Box(
                        modifier = Modifier
                            .weight(weight)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(6.dp))
                            .background(seg.color),
                    )
                }
            }
        }

        // Compact 2-column legend for non-zero categories
        if (segments.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                segments.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        pair.forEach { seg ->
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(seg.color),
                                    )
                                    Text(
                                        text = seg.label,
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = colors.textSecondary,
                                    )
                                }
                                Text(
                                    text = Formatters.formatBytes(seg.bytes),
                                    style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle).copy(
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = colors.textPrimary,
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.9.sp,
        ),
        color = DriveTheme.colors.textMuted,
        modifier = Modifier.padding(top = 24.dp, bottom = 6.dp),
    )
}

@Composable
private fun SeamlessDivider() {
    HorizontalDivider(
        color = DriveTheme.colors.border.copy(alpha = 0.55f),
        thickness = 0.5.dp,
    )
}

@Composable
private fun SeamlessSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = DriveTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                color = if (enabled) colors.textPrimary else colors.textMuted,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onAccent,
                checkedTrackColor = colors.accent,
                uncheckedThumbColor = colors.textSecondary,
                uncheckedTrackColor = colors.surface,
                uncheckedBorderColor = colors.border,
            ),
        )
    }
}

@Composable
private fun SeamlessRowItem(
    title: String,
    value: String,
    subtitle: String? = null,
    valueColor: Color? = null,
    tabular: Boolean = false,
    showChevron: Boolean = false,
    trailingIcon: ImageVector? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = DriveTheme.colors
    val rowMod = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .pressScale(pressedScale = 0.985f)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp)
    }
    Row(
        modifier = rowMod,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        if (trailingContent != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = value,
                    style = if (tabular) {
                        MaterialTheme.typography.bodySmall.merge(TabularNumStyle)
                    } else {
                        MaterialTheme.typography.bodySmall
                    },
                    color = valueColor ?: colors.textSecondary,
                )
                trailingContent()
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = value,
                    style = if (tabular) {
                        MaterialTheme.typography.bodySmall.merge(TabularNumStyle)
                    } else {
                        MaterialTheme.typography.bodySmall
                    },
                    color = valueColor ?: colors.textSecondary,
                )
                when {
                    trailingIcon != null -> Icon(trailingIcon, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(16.dp))
                    showChevron -> Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun <T> AnimatedSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    val selectedIndex = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .padding(4.dp),
    ) {
        val slotWidth = maxWidth / options.size
        val indicatorOffset by animateDpAsState(
            targetValue = slotWidth * selectedIndex,
            animationSpec = DriveMotion.TabIndicatorSpring,
            label = "segmented-pill-offset",
        )

        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(slotWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(9.dp))
                .background(colors.card),
        )

        Row(modifier = Modifier.matchParentSize()) {
            options.forEach { (value, label) ->
                val active = value == selected
                val textColor by animateColorAsState(
                    targetValue = if (active) colors.accent else colors.textSecondary,
                    label = "segmented-text-color",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (!active) {
                                haptics.tick()
                            }
                            onSelect(value)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                        ),
                        color = textColor,
                    )
                }
            }
        }
    }
}
