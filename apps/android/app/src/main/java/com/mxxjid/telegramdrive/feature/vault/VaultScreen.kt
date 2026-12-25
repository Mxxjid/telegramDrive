package com.mxxjid.telegramdrive.feature.vault

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mxxjid.telegramdrive.feature.auth.obsidianFieldColors
import com.mxxjid.telegramdrive.feature.drive.DriveFileItem
import com.mxxjid.telegramdrive.feature.player.MediaViewerTarget
import com.mxxjid.telegramdrive.ui.components.DriveMotion
import com.mxxjid.telegramdrive.ui.components.EmptyStateCard
import com.mxxjid.telegramdrive.ui.components.FilePreviewTile
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.util.Formatters

@Composable
fun VaultTabScreen(
    state: VaultUiState,
    onPassphraseChanged: (String) -> Unit,
    onConfirmChanged: (String) -> Unit,
    onToggleVisibility: () -> Unit,
    onSetupVault: () -> Unit,
    onUnlockVault: () -> Unit,
    biometricUnlockAvailable: Boolean = false,
    onBiometricUnlock: (() -> Unit)? = null,
    onLockVault: () -> Unit,
    onUploadUris: (List<Uri>) -> Unit,
    onOpenFile: (MediaViewerTarget) -> Unit,
    onSelectFileForSheet: (DriveFileItem?) -> Unit,
    onDownloadFile: (DriveFileItem) -> Unit,
    onRequestDeleteFile: (DriveFileItem?) -> Unit,
    onConfirmDeleteFile: (DriveFileItem, Boolean) -> Unit,
    onClearNotice: () -> Unit,
) {
    val colors = DriveTheme.colors
    val context = LocalContext.current

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ -> /* Non-blocking */ }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            onUploadUris(uris)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding(),
    ) {
        if (state.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.success, strokeWidth = 2.5.dp)
            }
        } else {
            AnimatedContent(
                targetState = state.status,
                transitionSpec = { DriveMotion.statusFadeTransform() },
                label = "vault-status-transition",
                modifier = Modifier.fillMaxSize(),
            ) { status ->
                when (status) {
                    VaultTabStatus.Uninitialized -> VaultSetupContent(
                        state = state,
                        onPassphraseChanged = onPassphraseChanged,
                        onConfirmChanged = onConfirmChanged,
                        onToggleVisibility = onToggleVisibility,
                        onSetup = onSetupVault,
                    )

                    VaultTabStatus.Locked -> VaultLockedContent(
                        state = state,
                        onPassphraseChanged = onPassphraseChanged,
                        onToggleVisibility = onToggleVisibility,
                        onUnlock = onUnlockVault,
                        biometricUnlockAvailable = biometricUnlockAvailable,
                        onBiometricUnlock = onBiometricUnlock,
                    )

                    VaultTabStatus.Unlocked -> VaultUnlockedContent(
                        state = state,
                        onLock = onLockVault,
                        onOpenFile = onOpenFile,
                        onOpenDetails = onSelectFileForSheet,
                        onUploadClick = { pickerLauncher.launch(arrayOf("*/*")) },
                        onClearNotice = onClearNotice,
                    )
                }
            }
        }

        state.selectedFileForSheet?.let { file ->
            VaultFileDetailsSheet(
                file = file,
                onDismiss = { onSelectFileForSheet(null) },
                onOpen = {
                    onSelectFileForSheet(null)
                    onOpenFile(file.toViewerTarget())
                },
                onDownload = { onDownloadFile(file) },
                onDelete = { onRequestDeleteFile(file) },
            )
        }

        state.filePendingDelete?.let { file ->
            AlertDialog(
                onDismissRequest = { onRequestDeleteFile(null) },
                containerColor = colors.surfaceElevated,
                shape = RoundedCornerShape(22.dp),
                title = { Text("Delete \"${file.name}\"?", color = colors.textPrimary) },
                text = {
                    Text(
                        "Remove this encrypted Vault file only from local storage or also delete the ciphertext message from Telegram.",
                        color = colors.textSecondary,
                    )
                },
                confirmButton = {
                    TextButton(onClick = { onConfirmDeleteFile(file, true) }) {
                        Text("Delete from Telegram too", color = colors.error, fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = { onRequestDeleteFile(null) }) {
                            Text("Cancel", color = colors.textSecondary)
                        }
                        TextButton(onClick = { onConfirmDeleteFile(file, false) }) {
                            Text("Local only", color = colors.accent)
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun VaultHeroAura(content: @Composable () -> Unit) {
    val colors = DriveTheme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        colors.success.copy(alpha = if (colors.isLight) 0.11f else 0.14f),
                        Color.Transparent,
                    ),
                    radius = 760f,
                ),
            ),
    ) {
        content()
    }
}

@Composable
private fun VaultSetupContent(
    state: VaultUiState,
    onPassphraseChanged: (String) -> Unit,
    onConfirmChanged: (String) -> Unit,
    onToggleVisibility: () -> Unit,
    onSetup: () -> Unit,
) {
    val colors = DriveTheme.colors
    val strength = state.strength
    val strengthColor = when (strength) {
        VaultSecurityRules.PassphraseStrength.Weak -> colors.error
        VaultSecurityRules.PassphraseStrength.Fair -> colors.warning
        VaultSecurityRules.PassphraseStrength.Strong -> colors.success
    }
    val animatedScore by animateFloatAsState(
        targetValue = if (state.passphraseInput.isEmpty()) 0f else strength.score,
        animationSpec = DriveMotion.GentleSpring,
        label = "strength-score",
    )
    val visual = if (state.passphraseVisible) VisualTransformation.None else PasswordVisualTransformation()

    VaultHeroAura {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 128.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(colors.card)
                    .border(1.dp, colors.border, RoundedCornerShape(24.dp))
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(62.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(colors.success.copy(alpha = if (colors.isLight) 0.12f else 0.16f))
                        .border(1.dp, colors.success.copy(alpha = 0.35f), RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.EnhancedEncryption,
                        contentDescription = null,
                        tint = colors.success,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Set up Zero-Knowledge Vault",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Client-side TDV1 AES-256-GCM streaming encryption with Argon2id key derivation.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(12.dp))
                ZeroKnowledgeBadge()

                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.warning.copy(alpha = if (colors.isLight) 0.08f else 0.12f))
                        .border(1.dp, colors.warning.copy(alpha = 0.32f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = colors.warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Your passphrase is never stored on disk or Telegram. If lost, Vault files cannot be recovered.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warning,
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))
                OutlinedTextField(
                    value = state.passphraseInput,
                    onValueChange = onPassphraseChanged,
                    label = { Text("Vault Passphrase") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    visualTransformation = visual,
                    trailingIcon = {
                        IconButton(onClick = onToggleVisibility) {
                            Icon(
                                imageVector = if (state.passphraseVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Toggle visibility",
                                tint = colors.textSecondary,
                            )
                        }
                    },
                    colors = obsidianFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { animatedScore },
                    color = strengthColor,
                    trackColor = colors.surface,
                    strokeCap = StrokeCap.Round,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape),
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (state.passphraseInput.isEmpty()) {
                        "Minimum ${VaultSecurityRules.MIN_PASSPHRASE_LENGTH} characters"
                    } else {
                        "Strength: ${strength.label}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.passphraseInput.isEmpty()) colors.textMuted else strengthColor,
                    modifier = Modifier.align(Alignment.Start),
                )

                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = state.confirmInput,
                    onValueChange = onConfirmChanged,
                    label = { Text("Confirm Passphrase") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    visualTransformation = visual,
                    colors = obsidianFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )

                state.errorMessage?.let { err ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = err, style = MaterialTheme.typography.bodySmall, color = colors.error)
                }

                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = onSetup,
                    enabled = !state.isBusy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.success,
                        contentColor = colors.onAccent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .pressScale(enabled = !state.isBusy, pressedScale = 0.97f, hapticOnPress = true),
                ) {
                    if (state.isBusy) {
                        CircularProgressIndicator(
                            color = colors.onAccent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                    } else {
                        Text("Initialize Vault", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultLockedContent(
    state: VaultUiState,
    onPassphraseChanged: (String) -> Unit,
    onToggleVisibility: () -> Unit,
    onUnlock: () -> Unit,
    biometricUnlockAvailable: Boolean = false,
    onBiometricUnlock: (() -> Unit)? = null,
) {
    val colors = DriveTheme.colors
    val visual = if (state.passphraseVisible) VisualTransformation.None else PasswordVisualTransformation()

    LaunchedEffect(biometricUnlockAvailable) {
        if (biometricUnlockAvailable && onBiometricUnlock != null) {
            onBiometricUnlock()
        }
    }

    VaultHeroAura {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, top = 56.dp, bottom = 128.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(colors.card)
                    .border(1.dp, colors.border, RoundedCornerShape(24.dp))
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(CircleShape)
                        .background(colors.success.copy(alpha = if (colors.isLight) 0.12f else 0.16f))
                        .border(1.dp, colors.success.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = colors.success,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = "Vault Locked",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = colors.textPrimary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Zero-knowledge encryption key cleared from memory.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(12.dp))
                ZeroKnowledgeBadge()

                Spacer(modifier = Modifier.height(22.dp))
                OutlinedTextField(
                    value = state.passphraseInput,
                    onValueChange = onPassphraseChanged,
                    label = { Text("Enter Vault Passphrase") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    visualTransformation = visual,
                    trailingIcon = {
                        IconButton(onClick = onToggleVisibility) {
                            Icon(
                                imageVector = if (state.passphraseVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Toggle visibility",
                                tint = colors.textSecondary,
                            )
                        }
                    },
                    colors = obsidianFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )

                state.errorMessage?.let { err ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = err, style = MaterialTheme.typography.bodySmall, color = colors.error)
                }

                state.notice?.let { msg ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = msg, style = MaterialTheme.typography.bodySmall, color = colors.warning)
                }

                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = onUnlock,
                    enabled = !state.isBusy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .pressScale(enabled = !state.isBusy, pressedScale = 0.97f, hapticOnPress = true),
                ) {
                    if (state.isBusy) {
                        CircularProgressIndicator(
                            color = colors.onAccent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp),
                        )
                    } else {
                        Text("Unlock Vault", fontWeight = FontWeight.SemiBold)
                    }
                }

                if (biometricUnlockAvailable && onBiometricUnlock != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onBiometricUnlock,
                        enabled = !state.isBusy,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.success.copy(alpha = 0.45f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = colors.success.copy(alpha = if (colors.isLight) 0.10f else 0.14f),
                            contentColor = colors.success,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .pressScale(enabled = !state.isBusy, pressedScale = 0.97f, hapticOnPress = true),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Fingerprint,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Unlock with Biometrics", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ZeroKnowledgeBadge() {
    val colors = DriveTheme.colors
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.success.copy(alpha = if (colors.isLight) 0.10f else 0.13f))
            .border(1.dp, colors.success.copy(alpha = 0.28f), CircleShape)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Shield,
            contentDescription = null,
            tint = colors.success,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = "TDV1 · Argon2id + AES-256-GCM",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.success,
        )
    }
}

@Composable
private fun VaultUnlockedContent(
    state: VaultUiState,
    onLock: () -> Unit,
    onOpenFile: (MediaViewerTarget) -> Unit,
    onOpenDetails: (DriveFileItem) -> Unit,
    onUploadClick: () -> Unit,
    onClearNotice: () -> Unit,
) {
    val colors = DriveTheme.colors
    var gridMode by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Crisp unlocked header with Emerald status pill + layout switch + 1-tap Lock button.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "Vault",
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.textPrimary,
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.success.copy(alpha = if (colors.isLight) 0.11f else 0.14f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LockOpen,
                            contentDescription = null,
                            tint = colors.success,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Vault Unlocked",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.success,
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .pressScale(pressedScale = 0.90f, hapticOnPress = true)
                            .clip(CircleShape)
                            .background(colors.card)
                            .border(1.dp, colors.border, CircleShape)
                            .clickable { gridMode = !gridMode },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (gridMode) Icons.Rounded.ViewAgenda else Icons.Rounded.GridView,
                            contentDescription = "Toggle Vault layout",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .pressScale(pressedScale = 0.93f, hapticOnPress = true)
                            .clip(CircleShape)
                            .background(colors.card)
                            .border(1.dp, colors.success.copy(alpha = 0.45f), CircleShape)
                            .clickable(onClick = onLock)
                            .padding(horizontal = 13.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = colors.success,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Lock",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.textPrimary,
                        )
                    }
                }
            }

            val toastController = com.mxxjid.telegramdrive.ui.components.LocalToastController.current
            androidx.compose.runtime.LaunchedEffect(state.notice) {
                val msg = state.notice
                if (!msg.isNullOrBlank()) {
                    toastController.show(msg)
                    onClearNotice()
                }
            }

            if (state.files.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    EmptyStateCard(
                        icon = Icons.Rounded.EnhancedEncryption,
                        title = "Your Vault is empty",
                        description = "Tap + to encrypt and upload files using TDV1 AES-256-GCM. Encrypted videos and audio still stream seamlessly.",
                        badge = "Zero-Knowledge · FLAG_SECURE Active",
                    )
                }
            } else {
                AnimatedContent(
                    targetState = gridMode,
                    transitionSpec = { DriveMotion.layoutSwitchTransform() },
                    label = "vault-layout-switch",
                    modifier = Modifier.fillMaxSize(),
                ) { isGrid ->
                    if (isGrid) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 164.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(state.files, key = { "vault-grid-${it.id}" }) { file ->
                                VaultFileCardGrid(
                                    file = file,
                                    onClick = {
                                        val target = file.toViewerTarget()
                                        if (target.isVideo || target.isAudio || target.isImage || target.isPdf) {
                                            onOpenFile(target)
                                        } else {
                                            onOpenDetails(file)
                                        }
                                    },
                                    onMoreClick = { onOpenDetails(file) },
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 164.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(state.files, key = { "vault-${it.id}" }) { file ->
                                VaultFileRow(
                                    file = file,
                                    onClick = {
                                        val target = file.toViewerTarget()
                                        if (target.isVideo || target.isAudio || target.isImage || target.isPdf) {
                                            onOpenFile(target)
                                        } else {
                                            onOpenDetails(file)
                                        }
                                    },
                                    onMoreClick = { onOpenDetails(file) },
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = onUploadClick,
            containerColor = colors.success,
            contentColor = colors.onAccent,
            shape = RoundedCornerShape(18.dp),
            elevation = FloatingActionButtonDefaults.elevation(
                defaultElevation = if (colors.isLight) 6.dp else 4.dp,
                pressedElevation = 2.dp,
            ),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 20.dp, bottom = 92.dp)
                .pressScale(pressedScale = 0.92f, hapticOnPress = true),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "Upload to Vault", modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun VaultFileCardGrid(
    file: DriveFileItem,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DriveTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(pressedScale = 0.965f)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.card)
            .border(1.dp, colors.success.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
    ) {
        FilePreviewTile(
            fileId = file.id,
            fileName = file.name,
            mimeType = file.mimeType,
            isEncrypted = true,
            imageLoader = null,
            cornerRadius = 0.dp,
            hasManifest = file.hasManifest,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.25f),
        )
        HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = com.mxxjid.telegramdrive.ui.util.Formatters.cleanDisplayName(file.name),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${Formatters.formatBytes(file.sizeBytes)} · TDV1",
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle),
                    color = colors.success,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .pressScale(pressedScale = 0.86f)
                    .clip(CircleShape)
                    .clickable(onClick = onMoreClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Vault file actions",
                    tint = colors.textMuted,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

@Composable
private fun VaultFileRow(
    file: DriveFileItem,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = DriveTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(66.dp)
            .pressScale(pressedScale = 0.975f)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.card)
            .border(1.dp, colors.success.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilePreviewTile(
            fileId = file.id,
            fileName = file.name,
            mimeType = file.mimeType,
            isEncrypted = true,
            imageLoader = null,
            cornerRadius = 12.dp,
            isCompact = true,
            showExtensionPill = false,
            modifier = Modifier.size(46.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = com.mxxjid.telegramdrive.ui.util.Formatters.cleanDisplayName(file.name),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "${Formatters.formatBytes(file.sizeBytes)} · TDV1${if (file.hasManifest) " · Split" else ""}",
                style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                color = colors.success,
                maxLines = 1,
            )
        }
        IconButton(
            onClick = onMoreClick,
            modifier = Modifier.pressScale(pressedScale = 0.88f),
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Vault file actions",
                tint = colors.textMuted,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VaultFileDetailsSheet(
    file: DriveFileItem,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = DriveTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val target = file.toViewerTarget()
    val canPreview = target.isVideo || target.isAudio || target.isImage || target.isPdf
    val remoteEncSize = file.raw.encryptedSizeBytes?.toLong()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = colors.surfaceElevated,
        scrimColor = Color.Black.copy(alpha = if (colors.isLight) 0.40f else 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilePreviewTile(
                    fileId = file.id,
                    fileName = file.name,
                    mimeType = file.mimeType,
                    isEncrypted = true,
                    imageLoader = null,
                    cornerRadius = 12.dp,
                    isCompact = true,
                    showExtensionPill = false,
                    modifier = Modifier.size(50.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = com.mxxjid.telegramdrive.ui.util.Formatters.cleanDisplayName(file.name),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Plaintext: ${Formatters.formatBytes(file.sizeBytes)}" +
                            (remoteEncSize?.let { " · Ciphertext: ${Formatters.formatBytes(it)}" } ?: ""),
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                        color = colors.textSecondary,
                    )
                }
            }
            ZeroKnowledgeBadge()
            Spacer(modifier = Modifier.height(2.dp))
            if (canPreview) {
                Button(
                    onClick = onOpen,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .pressScale(pressedScale = 0.97f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.success,
                        contentColor = colors.onAccent,
                    ),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (target.isVideo || target.isAudio) "Stream Decrypted" else "Preview Decrypted",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Button(
                onClick = onDownload,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .pressScale(pressedScale = 0.97f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent,
                ),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Decrypt & Download", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = onDelete,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .pressScale(pressedScale = 0.97f),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, colors.error.copy(alpha = 0.45f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Delete File", fontWeight = FontWeight.Medium)
            }
        }
    }
}

private fun DriveFileItem.toViewerTarget(): MediaViewerTarget = MediaViewerTarget(
    fileId = id,
    name = name,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    isEncrypted = isEncrypted,
)
