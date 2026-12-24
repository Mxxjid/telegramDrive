package com.mxxjid.telegramdrive.feature.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.mxxjid.telegramdrive.ui.theme.DriveTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Socks5ProxySheet(
    current: ProxyUiState,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (ProxyUiState) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var enabled by remember(current) { mutableStateOf(current.enabled) }
    var host by remember(current) { mutableStateOf(current.host) }
    var port by remember(current) { mutableStateOf(current.portText) }
    var username by remember(current) { mutableStateOf(current.username) }
    var password by remember(current) { mutableStateOf(current.password) }
    var showPassword by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = DriveTheme.colors.surfaceElevated,
        scrimColor = Color.Black.copy(alpha = if (DriveTheme.colors.isLight) 0.40f else 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = DriveTheme.colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val haptics = com.mxxjid.telegramdrive.ui.components.LocalAppHaptics.current
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "SOCKS5 Proxy",
                        style = MaterialTheme.typography.titleMedium,
                        color = DriveTheme.colors.textPrimary,
                    )
                    Text(
                        text = "Credentials stay encrypted in Android Keystore",
                        style = MaterialTheme.typography.bodySmall,
                        color = DriveTheme.colors.textMuted,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = {
                        haptics.tick()
                        enabled = it
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = DriveTheme.colors.onAccent,
                        checkedTrackColor = DriveTheme.colors.accent,
                        uncheckedThumbColor = DriveTheme.colors.textSecondary,
                        uncheckedTrackColor = DriveTheme.colors.card,
                        uncheckedBorderColor = DriveTheme.colors.border,
                    ),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Host / IP") },
                    placeholder = { Text("127.0.0.1", color = DriveTheme.colors.textMuted) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = obsidianFieldColors(),
                    modifier = Modifier.weight(2f),
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
                    placeholder = { Text("1080", color = DriveTheme.colors.textMuted) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(12.dp),
                    colors = obsidianFieldColors(),
                    modifier = Modifier.weight(1f),
                )
            }

            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Username (optional)") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = obsidianFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password (optional)") },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = "Toggle password",
                            tint = DriveTheme.colors.textSecondary,
                        )
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = obsidianFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = DriveTheme.colors.error,
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = {
                    onSave(
                        ProxyUiState(
                            enabled = enabled,
                            host = host,
                            portText = port,
                            username = username,
                            password = password,
                        ),
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DriveTheme.colors.accent,
                    contentColor = DriveTheme.colors.onAccent,
                ),
            ) {
                Text(text = if (enabled) "Save & Enable Proxy" else "Save Proxy Settings")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomApiCredentialsSheet(
    currentApiId: String,
    currentApiHash: String,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var apiId by remember(currentApiId) { mutableStateOf(currentApiId) }
    var apiHash by remember(currentApiHash) { mutableStateOf(currentApiHash) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = DriveTheme.colors.surfaceElevated,
        scrimColor = Color.Black.copy(alpha = if (DriveTheme.colors.isLight) 0.40f else 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = DriveTheme.colors.border) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Custom Telegram API Credentials",
                style = MaterialTheme.typography.titleMedium,
                color = DriveTheme.colors.textPrimary,
            )
            Text(
                text = "Optional override from my.telegram.org. Stored encrypted in Android Keystore.",
                style = MaterialTheme.typography.bodySmall,
                color = DriveTheme.colors.textMuted,
            )

            OutlinedTextField(
                value = apiId,
                onValueChange = { apiId = it.filter(Char::isDigit) },
                label = { Text("API ID") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(12.dp),
                colors = obsidianFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = apiHash,
                onValueChange = { apiHash = it },
                label = { Text("API Hash") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                shape = RoundedCornerShape(12.dp),
                colors = obsidianFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = DriveTheme.colors.error,
                )
            }

            Button(
                onClick = { onSave(apiId, apiHash) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = DriveTheme.colors.accent,
                    contentColor = DriveTheme.colors.onAccent,
                ),
            ) {
                Text(text = "Save API Credentials")
            }
        }
    }
}

@Composable
internal fun obsidianFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = DriveTheme.colors.accent,
    unfocusedBorderColor = DriveTheme.colors.border,
    focusedContainerColor = DriveTheme.colors.card,
    unfocusedContainerColor = DriveTheme.colors.card,
    focusedTextColor = DriveTheme.colors.textPrimary,
    unfocusedTextColor = DriveTheme.colors.textPrimary,
    focusedLabelColor = DriveTheme.colors.accent,
    unfocusedLabelColor = DriveTheme.colors.textSecondary,
    cursorColor = DriveTheme.colors.accent,
)
