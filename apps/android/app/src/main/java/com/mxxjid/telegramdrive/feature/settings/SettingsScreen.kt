package com.mxxjid.telegramdrive.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.util.Formatters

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
        // Slim Header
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
                    .background(colors.card)
                    .border(1.dp, colors.border, CircleShape)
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
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
        ) {
            val toastController = com.mxxjid.telegramdrive.ui.components.LocalToastController.current
            androidx.compose.runtime.LaunchedEffect(settings.notice) {
                val msg = settings.notice
                if (!msg.isNullOrBlank()) {
                    toastController.show(msg)
                    onClearNotice()
                }
            }

            // 1. ACCOUNT
            GroupHeader("ACCOUNT")
            InsetGroupCard {
                val account = authState.account
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(contentAlignment = Alignment.BottomEnd) {
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(CircleShape)
                                .background(colors.accent.copy(alpha = if (colors.isLight) 0.12f else 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = (account?.firstName?.firstOrNull() ?: 'T').uppercase(),
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                color = colors.accent,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(13.dp)
                                .clip(CircleShape)
                                .background(if (authState.isConnected) colors.success else colors.warning)
                                .border(2.dp, colors.card, CircleShape),
                        )
                    }
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = account?.firstName ?: "Offline Session",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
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
                    }
                    Row(
                        modifier = Modifier
                            .pressScale(pressedScale = 0.92f, hapticOnPress = true)
                            .clip(CircleShape)
                            .background(colors.error.copy(alpha = if (colors.isLight) 0.09f else 0.12f))
                            .border(1.dp, colors.error.copy(alpha = 0.30f), CircleShape)
                            .clickable { onSetSignOutDialogVisible(true) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Logout,
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Sign Out",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.error,
                        )
                    }
                }
            }

            // 2. APPEARANCE
            GroupHeader("APPEARANCE")
            InsetGroupCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Theme",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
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
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = colors.textSecondary,
                        )
                        AnimatedSegmentedControl(
                            options = DefaultDriveLayout.entries.map { it to it.label },
                            selected = prefs.defaultDriveLayout,
                            onSelect = onDefaultLayoutSelected,
                        )
                    }
                    HorizontalDivider(color = colors.border.copy(alpha = 0.6f), thickness = 0.5.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Haptic Feedback",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.textPrimary,
                            )
                            Text(
                                text = "Subtle tactile pulses on taps & switches",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        val haptics = com.mxxjid.telegramdrive.ui.components.LocalAppHaptics.current
                        Switch(
                            checked = prefs.hapticsEnabled,
                            onCheckedChange = { enabled ->
                                onToggleHaptics(enabled)
                                if (enabled) {
                                    // Trigger after preference flip completes via local tick when re-enabling.
                                    haptics.tick()
                                }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = colors.onAccent,
                                checkedTrackColor = colors.accent,
                            ),
                        )
                    }
                }
            }

            // 3. SECURITY
            GroupHeader("SECURITY")
            InsetGroupCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("App Lock PIN", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = colors.textPrimary)
                        Text(
                            text = "PBKDF2-SHA256 hashed in Android Keystore",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = prefs.appLockEnabled && settings.hasStoredPin,
                        onCheckedChange = onToggleAppLock,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.onAccent,
                            checkedTrackColor = colors.accent,
                            uncheckedThumbColor = colors.textSecondary,
                            uncheckedTrackColor = colors.surface,
                            uncheckedBorderColor = colors.border,
                        ),
                    )
                }
                HairlineInsetDivider()
                InsetRowItem(
                    title = if (settings.hasStoredPin) "Change App Lock PIN" else "Set App Lock PIN",
                    value = if (settings.hasStoredPin) "Configured" else "Off",
                    showChevron = true,
                    onClick = onChangePin,
                )
                HairlineInsetDivider()
                Box {
                    InsetRowItem(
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
                HairlineInsetDivider()
                InsetRowItem(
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
                HairlineInsetDivider()
                Box {
                    InsetRowItem(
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
            }

            // 4. NETWORK
            GroupHeader("NETWORK")
            InsetGroupCard {
                InsetRowItem(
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
                HairlineInsetDivider()
                InsetRowItem(
                    title = "MTProto Connection",
                    value = if (authState.isConnected) "Connected" else "Offline · Reconnect",
                    valueColor = if (authState.isConnected) colors.success else colors.warning,
                    trailingIcon = Icons.Rounded.Refresh,
                    onClick = onReconnect,
                )
            }

            // 5. STORAGE
            GroupHeader("STORAGE")
            InsetGroupCard {
                InsetRowItem(
                    title = "Preview Thumbnail Cache",
                    value = Formatters.formatBytes(settings.storage.previewCacheBytes),
                    tabular = true,
                )
                HairlineInsetDivider()
                InsetRowItem(
                    title = "Temp Staging Cache",
                    value = Formatters.formatBytes(settings.storage.tempStagingBytes),
                    tabular = true,
                )
                HairlineInsetDivider()
                InsetRowItem(
                    title = "Local SQLite Index",
                    value = Formatters.formatBytes(settings.storage.databaseBytes),
                    tabular = true,
                )
                HairlineInsetDivider()
                Box(modifier = Modifier.padding(14.dp)) {
                    OutlinedButton(
                        onClick = onClearPreviewCache,
                        border = BorderStroke(1.dp, colors.border),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.accent),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .pressScale(pressedScale = 0.97f, hapticOnPress = true),
                    ) {
                        Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Clear Preview Cache", fontWeight = FontWeight.Medium)
                    }
                }
            }

            // 6. ABOUT
            GroupHeader("ABOUT")
            InsetGroupCard {
                InsetRowItem(
                    title = "App Version",
                    value = "v${com.mxxjid.telegramdrive.BuildConfig.VERSION_NAME}",
                    tabular = true,
                )
                HairlineInsetDivider()
                InsetRowItem(title = "Rust Core Engine", value = "v${settings.rustCoreVersion}", tabular = true)
                HairlineInsetDivider()
                InsetRowItem(
                    title = "Telegram API Credentials",
                    value = if (settings.hasBuiltInCredentials) "Built-in" else "Custom / Unset",
                    trailingIcon = Icons.Rounded.Key,
                    onClick = onOpenCustomApi,
                )
            }

            // 7. GITHUB FOOTER
            Spacer(modifier = Modifier.height(22.dp))
            val context = androidx.compose.ui.platform.LocalContext.current
            val footerHaptics = com.mxxjid.telegramdrive.ui.components.LocalAppHaptics.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .pressScale(pressedScale = 0.96f)
                        .clip(CircleShape)
                        .background(colors.card)
                        .border(1.dp, colors.border, CircleShape)
                        .clickable {
                            footerHaptics.tap()
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse("https://github.com/Mxxjid"),
                                    ),
                                )
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = androidx.compose.ui.res.painterResource(com.mxxjid.telegramdrive.R.drawable.ic_github),
                        contentDescription = "GitHub",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "github.com/Mxxjid",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary,
                    )
                }
                Text(
                    text = "Open Source on GitHub · TelegramDrive v${com.mxxjid.telegramdrive.BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelSmall,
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
                    "This logs out remotely from Telegram, locks your Vault, and wipes the local session file.",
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
private fun GroupHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp,
        ),
        color = DriveTheme.colors.textMuted,
        modifier = Modifier.padding(start = 8.dp, top = 18.dp, bottom = 7.dp),
    )
}

@Composable
private fun InsetGroupCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = DriveTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.card)
            .border(1.dp, colors.border, RoundedCornerShape(20.dp)),
        content = content,
    )
}

@Composable
private fun HairlineInsetDivider() {
    HorizontalDivider(
        color = DriveTheme.colors.border.copy(alpha = 0.7f),
        thickness = 0.5.dp,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
private fun InsetRowItem(
    title: String,
    value: String,
    valueColor: Color? = null,
    tabular: Boolean = false,
    showChevron: Boolean = false,
    trailingIcon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = DriveTheme.colors
    val rowMod = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .pressScale(pressedScale = 0.98f)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    }
    Row(
        modifier = rowMod,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = colors.textPrimary,
        )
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

@Composable
private fun <T> AnimatedSegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = com.mxxjid.telegramdrive.ui.components.LocalAppHaptics.current
    val selectedIndex = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(12.dp))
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
                .background(colors.card)
                .border(1.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(9.dp)),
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
