package com.mxxjid.telegramdrive.feature.vault

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mxxjid.telegramdrive.feature.auth.obsidianFieldColors
import com.mxxjid.telegramdrive.feature.drive.DriveFileItem
import com.mxxjid.telegramdrive.feature.drive.DriveUiHelpers
import com.mxxjid.telegramdrive.feature.player.MediaViewerTarget
import com.mxxjid.telegramdrive.ui.components.EmptyStateCard
import com.mxxjid.telegramdrive.ui.theme.AmberWarning
import com.mxxjid.telegramdrive.ui.theme.ElectricCyan
import com.mxxjid.telegramdrive.ui.theme.ElevatedCard
import com.mxxjid.telegramdrive.ui.theme.EmeraldSuccess
import com.mxxjid.telegramdrive.ui.theme.HairlineBorder
import com.mxxjid.telegramdrive.ui.theme.InteractiveSurface
import com.mxxjid.telegramdrive.ui.theme.ObsidianBase
import com.mxxjid.telegramdrive.ui.theme.RoseError
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle
import com.mxxjid.telegramdrive.ui.theme.TextMuted
import com.mxxjid.telegramdrive.ui.theme.TextPrimary
import com.mxxjid.telegramdrive.ui.theme.TextSecondary
import com.mxxjid.telegramdrive.ui.util.Formatters

@Composable
fun VaultTabScreen(
    state: VaultUiState,
    onPassphraseChanged: (String) -> Unit,
    onConfirmChanged: (String) -> Unit,
    onToggleVisibility: () -> Unit,
    onSetupVault: () -> Unit,
    onUnlockVault: () -> Unit,
    onLockVault: () -> Unit,
    onUploadUris: (List<Uri>) -> Unit,
    onOpenFile: (MediaViewerTarget) -> Unit,
    onSelectFileForSheet: (DriveFileItem?) -> Unit,
    onDownloadFile: (DriveFileItem) -> Unit,
    onRequestDeleteFile: (DriveFileItem?) -> Unit,
    onConfirmDeleteFile: (DriveFileItem, Boolean) -> Unit,
    onClearNotice: () -> Unit,
) {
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
            .background(ObsidianBase)
            .statusBarsPadding(),
    ) {
        if (state.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ElectricCyan, strokeWidth = 2.5.dp)
            }
        } else {
            AnimatedContent(
                targetState = state.status,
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
                containerColor = InteractiveSurface,
                title = { Text("Delete \"${file.name}\"?", color = TextPrimary) },
                text = {
                    Text(
                        "Remove this encrypted Vault file only from local storage or also delete the ciphertext message from Telegram.",
                        color = TextSecondary,
                    )
                },
                confirmButton = {
                    TextButton(onClick = { onConfirmDeleteFile(file, true) }) {
                        Text("Delete from Telegram too", color = RoseError)
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = { onRequestDeleteFile(null) }) {
                            Text("Cancel", color = TextSecondary)
                        }
                        TextButton(onClick = { onConfirmDeleteFile(file, false) }) {
                            Text("Local only", color = ElectricCyan)
                        }
                    }
                },
            )
        }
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
    val strength = state.strength
    val strengthColor = when (strength) {
        VaultSecurityRules.PassphraseStrength.Weak -> RoseError
        VaultSecurityRules.PassphraseStrength.Fair -> AmberWarning
        VaultSecurityRules.PassphraseStrength.Strong -> EmeraldSuccess
    }
    val animatedScore by animateFloatAsState(
        targetValue = if (state.passphraseInput.isEmpty()) 0f else strength.score,
        label = "strength-score",
    )
    val visual = if (state.passphraseVisible) VisualTransformation.None else PasswordVisualTransformation()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 120.dp),
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(EmeraldSuccess.copy(alpha = 0.14f))
                .border(1.dp, EmeraldSuccess.copy(alpha = 0.35f), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.EnhancedEncryption,
                contentDescription = null,
                tint = EmeraldSuccess,
                modifier = Modifier.size(28.dp),
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Set up Zero-Knowledge Vault",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Files are encrypted client-side using streaming TDV1 AES-256-GCM (1 MiB seekable chunks) with Argon2id key derivation before leaving your device.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )

        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(AmberWarning.copy(alpha = 0.1f))
                .border(1.dp, AmberWarning.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                .padding(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = null,
                tint = AmberWarning,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "Your passphrase is never stored on disk or Telegram. If lost, encrypted Vault files cannot be recovered.",
                style = MaterialTheme.typography.bodySmall,
                color = AmberWarning,
            )
        }

        Spacer(modifier = Modifier.height(20.dp))
        OutlinedTextField(
            value = state.passphraseInput,
            onValueChange = onPassphraseChanged,
            label = { Text("Vault Passphrase") },
            singleLine = true,
            visualTransformation = visual,
            trailingIcon = {
                IconButton(onClick = onToggleVisibility) {
                    Icon(
                        imageVector = if (state.passphraseVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = "Toggle visibility",
                        tint = TextSecondary,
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
            trackColor = InteractiveSurface,
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = if (state.passphraseInput.isEmpty()) "Minimum ${VaultSecurityRules.MIN_PASSPHRASE_LENGTH} characters" else "Strength: ${strength.label}",
            style = MaterialTheme.typography.labelSmall,
            color = if (state.passphraseInput.isEmpty()) TextMuted else strengthColor,
        )

        Spacer(modifier = Modifier.height(14.dp))
        OutlinedTextField(
            value = state.confirmInput,
            onValueChange = onConfirmChanged,
            label = { Text("Confirm Passphrase") },
            singleLine = true,
            visualTransformation = visual,
            colors = obsidianFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )

        state.errorMessage?.let { err ->
            Spacer(modifier = Modifier.height(10.dp))
            Text(text = err, style = MaterialTheme.typography.bodySmall, color = RoseError)
        }

        Spacer(modifier = Modifier.height(22.dp))
        Button(
            onClick = onSetup,
            enabled = !state.isBusy,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = ObsidianBase),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            if (state.isBusy) {
                CircularProgressIndicator(
                    color = ObsidianBase,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Text("Initialize Vault", fontWeight = FontWeight.SemiBold)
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
) {
    val visual = if (state.passphraseVisible) VisualTransformation.None else PasswordVisualTransformation()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(start = 20.dp, end = 20.dp, top = 48.dp, bottom = 120.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(EmeraldSuccess.copy(alpha = 0.14f))
                .border(1.dp, EmeraldSuccess.copy(alpha = 0.35f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = EmeraldSuccess,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(modifier = Modifier.height(18.dp))
        Text(
            text = "Vault Locked",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Zero-knowledge encryption key cleared from memory.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "TDV1 · Argon2id + AES-256-GCM",
            style = MaterialTheme.typography.labelSmall,
            color = EmeraldSuccess,
            modifier = Modifier
                .clip(CircleShape)
                .background(EmeraldSuccess.copy(alpha = 0.12f))
                .border(1.dp, EmeraldSuccess.copy(alpha = 0.3f), CircleShape)
                .padding(horizontal = 12.dp, vertical = 5.dp),
        )

        Spacer(modifier = Modifier.height(26.dp))
        OutlinedTextField(
            value = state.passphraseInput,
            onValueChange = onPassphraseChanged,
            label = { Text("Enter Vault Passphrase") },
            singleLine = true,
            visualTransformation = visual,
            trailingIcon = {
                IconButton(onClick = onToggleVisibility) {
                    Icon(
                        imageVector = if (state.passphraseVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = "Toggle visibility",
                        tint = TextSecondary,
                    )
                }
            },
            colors = obsidianFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )

        state.errorMessage?.let { err ->
            Spacer(modifier = Modifier.height(10.dp))
            Text(text = err, style = MaterialTheme.typography.bodySmall, color = RoseError)
        }

        state.notice?.let { msg ->
            Spacer(modifier = Modifier.height(10.dp))
            Text(text = msg, style = MaterialTheme.typography.bodySmall, color = AmberWarning)
        }

        Spacer(modifier = Modifier.height(22.dp))
        Button(
            onClick = onUnlock,
            enabled = !state.isBusy,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBase),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
        ) {
            if (state.isBusy) {
                CircularProgressIndicator(
                    color = ObsidianBase,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Text("Unlock Vault", fontWeight = FontWeight.SemiBold)
            }
        }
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
    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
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
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.LockOpen,
                            contentDescription = null,
                            tint = EmeraldSuccess,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Unlocked · Screen protected",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldSuccess,
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(InteractiveSurface)
                        .border(1.dp, EmeraldSuccess.copy(alpha = 0.45f), CircleShape)
                        .clickable(onClick = onLock)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = EmeraldSuccess,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Lock Vault",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                    )
                }
            }

            state.notice?.let { msg ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(InteractiveSurface)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                        .clickable(onClick = onClearNotice)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = ElectricCyan, modifier = Modifier.weight(1f))
                    Text("Dismiss", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                }
                Spacer(modifier = Modifier.height(10.dp))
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
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 152.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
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
                        )
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = onUploadClick,
            containerColor = EmeraldSuccess,
            contentColor = ObsidianBase,
            shape = RoundedCornerShape(18.dp),
            elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 104.dp),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "Upload to Vault")
        }
    }
}

@Composable
private fun VaultFileRow(
    file: DriveFileItem,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
) {
    val visual = DriveUiHelpers.classifyFile(file.name, file.mimeType, true)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(ElevatedCard)
            .border(1.dp, EmeraldSuccess.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(EmeraldSuccess.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(visual.icon, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(20.dp))
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = file.name,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${Formatters.formatBytes(file.sizeBytes)} · TDV1${if (file.hasManifest) " · Split" else ""}",
                style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                color = EmeraldSuccess,
            )
        }
        IconButton(onClick = onMoreClick) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "Vault file actions", tint = TextSecondary)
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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val target = file.toViewerTarget()
    val canPreview = target.isVideo || target.isAudio || target.isImage || target.isPdf
    val remoteEncSize = file.raw.encryptedSizeBytes?.toLong()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = InteractiveSurface.copy(alpha = 0.96f),
        scrimColor = Color.Black.copy(alpha = 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = HairlineBorder) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(file.name, style = MaterialTheme.typography.titleMedium, color = TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                text = "Plaintext: ${Formatters.formatBytes(file.sizeBytes)}" +
                    (remoteEncSize?.let { " · Ciphertext: ${Formatters.formatBytes(it)}" } ?: ""),
                style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
                color = TextSecondary,
            )
            Text(
                text = "Encrypted with TDV1 AES-256-GCM (1 MiB seekable chunks)",
                style = MaterialTheme.typography.labelSmall,
                color = EmeraldSuccess,
            )
            Spacer(modifier = Modifier.height(6.dp))
            if (canPreview) {
                Button(
                    onClick = onOpen,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = ObsidianBase),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (target.isVideo || target.isAudio) "Stream Decrypted" else "Preview Decrypted")
                }
            }
            Button(
                onClick = onDownload,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBase),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Decrypt & Download")
            }
            OutlinedButton(
                onClick = onDelete,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, RoseError.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseError),
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Delete File")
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
