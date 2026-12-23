package com.mxxjid.telegramdrive.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mxxjid.telegramdrive.core.preferences.AppPreferencesState
import com.mxxjid.telegramdrive.core.preferences.DefaultDriveLayout
import com.mxxjid.telegramdrive.core.preferences.LockTimeout
import com.mxxjid.telegramdrive.core.preferences.ThemeMode
import com.mxxjid.telegramdrive.feature.auth.AuthUiState
import com.mxxjid.telegramdrive.feature.auth.CustomApiCredentialsSheet
import com.mxxjid.telegramdrive.feature.auth.ProxyUiState
import com.mxxjid.telegramdrive.feature.auth.Socks5ProxySheet
import com.mxxjid.telegramdrive.feature.vault.VaultTabStatus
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
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.surface)
                    .border(1.dp, colors.border, CircleShape),
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = colors.textPrimary)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineSmall,
                color = colors.textPrimary,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            settings.notice?.let { msg ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.accent.copy(alpha = 0.12f))
                        .border(1.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .clickable(onClick = onClearNotice)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = colors.accent)
                    Text("Dismiss", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                }
            }

            // 1. Account Card
            SettingsSection(title = "Account", icon = Icons.Rounded.Person) {
                val account = authState.account
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(colors.accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = (account?.firstName?.firstOrNull() ?: 'T').uppercase(),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = colors.accent,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = account?.firstName ?: "Offline Session",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                        )
                        val detail = buildList {
                            account?.username?.takeIf { it.isNotBlank() }?.let { add("@$it") }
                            account?.phone?.takeIf { it.isNotBlank() }?.let { add(it) }
                            account?.userId?.let { add("ID $it") }
                        }.joinToString(" · ")
                        if (detail.isNotBlank()) {
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                                color = colors.textSecondary,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (authState.isConnected) colors.success else colors.warning),
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { onSetSignOutDialogVisible(true) },
                    border = BorderStroke(1.dp, colors.error.copy(alpha = 0.45f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Sign Out")
                }
            }

            // 2. Appearance
            SettingsSection(title = "Appearance", icon = Icons.Rounded.Palette) {
                Text("Theme", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                Spacer(modifier = Modifier.height(8.dp))
                SegmentedOptionRow(
                    options = ThemeMode.entries.map { it to it.label },
                    selected = prefs.themeMode,
                    onSelect = onThemeModeSelected,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text("Default Drive View", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                Spacer(modifier = Modifier.height(8.dp))
                SegmentedOptionRow(
                    options = DefaultDriveLayout.entries.map { it to it.label },
                    selected = prefs.defaultDriveLayout,
                    onSelect = onDefaultLayoutSelected,
                )
            }

            // 3. Security
            SettingsSection(title = "Security", icon = Icons.Rounded.Security) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("App Lock PIN", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text(
                            text = "PBKDF2-SHA256 hashed in Android Keystore",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted,
                        )
                    }
                    Switch(
                        checked = prefs.appLockEnabled && settings.hasStoredPin,
                        onCheckedChange = onToggleAppLock,
                        colors = SwitchDefaults.colors(checkedTrackColor = colors.accent),
                    )
                }
                SectionDivider()
                SettingsRowItem(
                    title = if (settings.hasStoredPin) "Change App Lock PIN" else "Set App Lock PIN",
                    value = if (settings.hasStoredPin) "Configured" else "Off",
                    onClick = onChangePin,
                )
                SectionDivider()
                Box {
                    SettingsRowItem(
                        title = "App Lock Timeout",
                        value = prefs.appLockTimeout.label,
                        onClick = { appTimeoutMenu = true },
                    )
                    DropdownMenu(
                        expanded = appTimeoutMenu,
                        onDismissRequest = { appTimeoutMenu = false },
                        containerColor = colors.surface,
                    ) {
                        LockTimeout.entries.forEach { t ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        t.label,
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
                SectionDivider()
                SettingsRowItem(
                    title = "Encrypted Vault",
                    value = when (vaultStatus) {
                        VaultTabStatus.Uninitialized -> "Not set up"
                        VaultTabStatus.Locked -> "Locked"
                        VaultTabStatus.Unlocked -> "Unlocked (tap to lock)"
                    },
                    valueColor = if (vaultStatus == VaultTabStatus.Unlocked) colors.success else colors.textSecondary,
                    onClick = { if (vaultStatus == VaultTabStatus.Unlocked) onLockVaultNow() },
                )
                SectionDivider()
                Box {
                    SettingsRowItem(
                        title = "Vault Auto-Lock Timeout",
                        value = prefs.vaultAutoLockTimeout.label,
                        onClick = { vaultTimeoutMenu = true },
                    )
                    DropdownMenu(
                        expanded = vaultTimeoutMenu,
                        onDismissRequest = { vaultTimeoutMenu = false },
                        containerColor = colors.surface,
                    ) {
                        LockTimeout.entries.forEach { t ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        t.label,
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

            // 4. Network & Proxy
            SettingsSection(title = "Network & Proxy", icon = Icons.Rounded.Lock) {
                SettingsRowItem(
                    title = "SOCKS5 Proxy",
                    value = if (authState.proxy.isActive) {
                        "${authState.proxy.host}:${authState.proxy.portText}"
                    } else {
                        "Disabled"
                    },
                    valueColor = if (authState.proxy.isActive) colors.success else colors.textSecondary,
                    onClick = onOpenProxySheet,
                )
                SectionDivider()
                SettingsRowItem(
                    title = "MTProto Connection",
                    value = if (authState.isConnected) "Connected" else "Offline — Reconnect",
                    valueColor = if (authState.isConnected) colors.success else colors.warning,
                    icon = Icons.Rounded.Refresh,
                    onClick = onReconnect,
                )
            }

            // 5. Storage & Cache
            SettingsSection(title = "Storage & Cache", icon = Icons.Rounded.Storage) {
                SettingsRowItem(
                    title = "Preview Thumbnail Cache",
                    value = Formatters.formatBytes(settings.storage.previewCacheBytes),
                    tabular = true,
                )
                SectionDivider()
                SettingsRowItem(
                    title = "Temp Staging Cache",
                    value = Formatters.formatBytes(settings.storage.tempStagingBytes),
                    tabular = true,
                )
                SectionDivider()
                SettingsRowItem(
                    title = "Local SQLite Index",
                    value = Formatters.formatBytes(settings.storage.databaseBytes),
                    tabular = true,
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onClearPreviewCache,
                    border = BorderStroke(1.dp, colors.border),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.accent),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Clear Preview Cache")
                }
            }

            // 6. About
            SettingsSection(title = "About", icon = Icons.Rounded.Code) {
                SettingsRowItem(title = "App Version", value = "0.1.0", tabular = true)
                SectionDivider()
                SettingsRowItem(title = "Rust Core Engine", value = "v${settings.rustCoreVersion}", tabular = true)
                SectionDivider()
                SettingsRowItem(
                    title = "Telegram API Credentials",
                    value = if (settings.hasBuiltInCredentials) "Built-in" else "Custom / Unset",
                    icon = Icons.Rounded.Key,
                    onClick = onOpenCustomApi,
                )
            }

            Spacer(modifier = Modifier.height(24.dp))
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
            containerColor = colors.surface,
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
                    Text("Sign Out", color = colors.error)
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
private fun SettingsSection(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    val colors = DriveTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.card)
            .border(1.dp, colors.border, RoundedCornerShape(18.dp))
            .padding(16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 12.dp),
        ) {
            Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = colors.textPrimary)
        }
        content()
    }
}

@Composable
private fun SettingsRowItem(
    title: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color? = null,
    tabular: Boolean = false,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = DriveTheme.colors
    val rowModifier = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    }
    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                style = if (tabular) {
                    MaterialTheme.typography.bodySmall.merge(TabularNumStyle)
                } else {
                    MaterialTheme.typography.bodySmall
                },
                color = valueColor ?: colors.textSecondary,
            )
            if (icon != null) {
                Spacer(modifier = Modifier.width(6.dp))
                Icon(icon, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(color = DriveTheme.colors.border, thickness = 1.dp)
}

@Composable
private fun <T> SegmentedOptionRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val colors = DriveTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.border, RoundedCornerShape(12.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (value, label) ->
            val active = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) colors.accent.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
                    .border(
                        width = if (active) 1.dp else 0.dp,
                        color = if (active) colors.accent.copy(alpha = 0.45f) else androidx.compose.ui.graphics.Color.Transparent,
                        shape = RoundedCornerShape(9.dp),
                    )
                    .clickable { onSelect(value) }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (active) colors.accent else colors.textSecondary,
                )
            }
        }
    }
}
