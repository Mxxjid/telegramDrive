package com.mxxjid.telegramdrive.feature.auth

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mxxjid.telegramdrive.ui.components.DriveMotion
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle

@Composable
fun AuthScreen(
    state: AuthUiState,
    onPhoneChanged: (String) -> Unit,
    onCodeChanged: (String) -> Unit,
    onPasswordChanged: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onRequestCode: () -> Unit,
    onSubmitCode: () -> Unit,
    onSubmitPassword: () -> Unit,
    onBackToPhone: () -> Unit,
    onOpenProxy: () -> Unit,
    onDismissProxy: () -> Unit,
    onSaveProxy: (ProxyUiState) -> Unit,
    onOpenCustomApi: () -> Unit,
    onDismissCustomApi: () -> Unit,
    onSaveCustomApi: (String, String) -> Unit,
    onBrowseOffline: () -> Unit,
) {
    val colors = DriveTheme.colors
    val needsCustomApi = !state.hasBuiltInCredentials && state.customApiIdInput.isBlank()
    val stepIndex = when (state.step) {
        is AuthStep.Phone -> 0
        is AuthStep.Code -> 1
        is AuthStep.Password -> 2
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        colors.accent.copy(alpha = if (colors.isLight) 0.12f else 0.15f),
                        Color.Transparent,
                    ),
                    radius = 860f,
                ),
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            // Top bar with back button and refined SOCKS5 Proxy chip.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.step !is AuthStep.Phone) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .pressScale(pressedScale = 0.90f, hapticOnPress = true)
                            .clip(CircleShape)
                            .background(colors.card)
                            .border(1.dp, colors.border, CircleShape)
                            .clickable(onClick = onBackToPhone),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Change number",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(40.dp))
                }

                ProxyStatusChip(
                    active = state.proxy.isActive,
                    onClick = onOpenProxy,
                )
            }

            Spacer(modifier = Modifier.height(38.dp))

            // Geometric brand mark with subtle Cyan glow.
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                colors.accent.copy(alpha = if (colors.isLight) 0.18f else 0.24f),
                                colors.card,
                            ),
                        ),
                    )
                    .border(1.dp, colors.accent.copy(alpha = 0.40f), RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.CloudQueue,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(32.dp),
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Smooth step-progress pills.
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(3) { idx ->
                    val active = idx == stepIndex
                    val completed = idx < stepIndex
                    val width by animateDpAsState(
                        targetValue = if (active) 28.dp else 8.dp,
                        animationSpec = DriveMotion.TabIndicatorSpring,
                        label = "auth-step-pill-w",
                    )
                    val color by animateColorAsState(
                        targetValue = when {
                            active -> colors.accent
                            completed -> colors.success
                            else -> colors.border
                        },
                        label = "auth-step-pill-c",
                    )
                    Box(
                        modifier = Modifier
                            .height(5.dp)
                            .width(width)
                            .clip(CircleShape)
                            .background(color),
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            AnimatedContent(
                targetState = state.step,
                transitionSpec = {
                    (fadeIn() + slideInHorizontally { it / 6 }) togetherWith
                        (fadeOut() + slideOutHorizontally { -it / 6 })
                },
                label = "auth-step",
            ) { step ->
                when (step) {
                    is AuthStep.Phone -> PhoneStep(
                        phone = state.phoneInput,
                        isBusy = state.isBusy,
                        errorMessage = state.errorMessage,
                        needsCustomApi = needsCustomApi,
                        onPhoneChanged = onPhoneChanged,
                        onContinue = onRequestCode,
                        onOpenCustomApi = onOpenCustomApi,
                    )

                    is AuthStep.Code -> CodeStep(
                        phone = step.phone,
                        code = state.codeInput,
                        isBusy = state.isBusy,
                        errorMessage = state.errorMessage,
                        onCodeChanged = onCodeChanged,
                        onSubmit = onSubmitCode,
                        onChangeNumber = onBackToPhone,
                    )

                    is AuthStep.Password -> PasswordStep(
                        hint = step.hint,
                        password = state.passwordInput,
                        showPassword = state.showPassword,
                        isBusy = state.isBusy,
                        errorMessage = state.errorMessage,
                        onPasswordChanged = onPasswordChanged,
                        onToggleVisibility = onTogglePasswordVisibility,
                        onSubmit = onSubmitPassword,
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f, fill = true))
            Spacer(modifier = Modifier.height(28.dp))

            if (state.hasSavedSession) {
                OutlinedButton(
                    onClick = onBrowseOffline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .pressScale(pressedScale = 0.97f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colors.border),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary),
                ) {
                    Text("Browse cached files offline")
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            if (needsCustomApi) {
                Button(
                    onClick = onOpenCustomApi,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .pressScale(pressedScale = 0.97f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.warning.copy(alpha = if (colors.isLight) 0.14f else 0.16f),
                        contentColor = colors.warning,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Key,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Configure Custom API Credentials", fontWeight = FontWeight.SemiBold)
                }
            } else {
                Text(
                    text = "Custom API Credentials",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScale(pressedScale = 0.97f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onOpenCustomApi() }
                        .padding(vertical = 10.dp),
                )
            }
        }
    }

    if (state.showProxySheet) {
        Socks5ProxySheet(
            current = state.proxy,
            errorMessage = state.errorMessage,
            onDismiss = onDismissProxy,
            onSave = onSaveProxy,
        )
    }

    if (state.showCustomApiSheet) {
        CustomApiCredentialsSheet(
            currentApiId = state.customApiIdInput,
            currentApiHash = state.customApiHashInput,
            errorMessage = state.errorMessage,
            onDismiss = onDismissCustomApi,
            onSave = onSaveCustomApi,
        )
    }
}

@Composable
private fun AuthPrimaryButton(
    label: String,
    isBusy: Boolean,
    onClick: () -> Unit,
) {
    val colors = DriveTheme.colors
    Button(
        onClick = onClick,
        enabled = !isBusy,
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .pressScale(enabled = !isBusy, pressedScale = 0.97f, hapticOnPress = true),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.accent,
            contentColor = colors.onAccent,
        ),
    ) {
        AnimatedContent(
            targetState = isBusy,
            label = "auth-btn-content",
        ) { loading ->
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = colors.onAccent,
                )
            } else {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onAccent,
                    ),
                )
            }
        }
    }
}

@Composable
private fun PhoneStep(
    phone: String,
    isBusy: Boolean,
    errorMessage: String?,
    needsCustomApi: Boolean,
    onPhoneChanged: (String) -> Unit,
    onContinue: () -> Unit,
    onOpenCustomApi: () -> Unit,
) {
    val colors = DriveTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = "Sign in to Telegram",
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = colors.textPrimary,
        )
        Text(
            text = "Your cloud files live securely in your own Telegram account — zero third-party storage.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        if (needsCustomApi) {
            Text(
                text = "This build has no bundled API keys. Tap below to supply your own from my.telegram.org.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.warning,
                modifier = Modifier.clickable { onOpenCustomApi() },
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        OutlinedTextField(
            value = phone,
            onValueChange = onPhoneChanged,
            label = { Text("Phone number") },
            placeholder = { Text("+1 555 010 9988", color = colors.textMuted) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            textStyle = MaterialTheme.typography.titleMedium.merge(TabularNumStyle),
            shape = RoundedCornerShape(14.dp),
            colors = obsidianFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )

        if (!errorMessage.isNullOrBlank()) {
            Text(text = errorMessage, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }

        AuthPrimaryButton(label = "Continue", isBusy = isBusy, onClick = onContinue)
    }
}

@Composable
private fun CodeStep(
    phone: String,
    code: String,
    isBusy: Boolean,
    errorMessage: String?,
    onCodeChanged: (String) -> Unit,
    onSubmit: () -> Unit,
    onChangeNumber: () -> Unit,
) {
    val colors = DriveTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = "Verification Code",
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = colors.textPrimary,
        )
        Text(
            text = "Enter the verification code sent to your Telegram app for $phone.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )

        Spacer(modifier = Modifier.height(6.dp))

        OutlinedTextField(
            value = code,
            onValueChange = onCodeChanged,
            label = { Text("Login code") },
            placeholder = { Text("12345", color = colors.textMuted) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = MaterialTheme.typography.headlineSmall.merge(TabularNumStyle),
            shape = RoundedCornerShape(14.dp),
            colors = obsidianFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )

        if (!errorMessage.isNullOrBlank()) {
            Text(text = errorMessage, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }

        AuthPrimaryButton(label = "Verify Code", isBusy = isBusy, onClick = onSubmit)

        TextButton(
            onClick = onChangeNumber,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .pressScale(pressedScale = 0.94f),
        ) {
            Text("Change phone number", color = colors.textSecondary)
        }
    }
}

@Composable
private fun PasswordStep(
    hint: String?,
    password: String,
    showPassword: Boolean,
    isBusy: Boolean,
    errorMessage: String?,
    onPasswordChanged: (String) -> Unit,
    onToggleVisibility: () -> Unit,
    onSubmit: () -> Unit,
) {
    val colors = DriveTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lock, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Two-Step Password",
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.textPrimary,
            )
        }
        Text(
            text = if (!hint.isNullOrBlank()) {
                "Your account is protected by 2FA. Hint: $hint"
            } else {
                "Enter your Telegram cloud password to finish signing in."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )

        Spacer(modifier = Modifier.height(6.dp))

        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChanged,
            label = { Text("Cloud password") },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = onToggleVisibility) {
                    Icon(
                        imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = "Toggle password visibility",
                        tint = colors.textSecondary,
                    )
                }
            },
            shape = RoundedCornerShape(14.dp),
            colors = obsidianFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )

        if (!errorMessage.isNullOrBlank()) {
            Text(text = errorMessage, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }

        AuthPrimaryButton(label = "Unlock Account", isBusy = isBusy, onClick = onSubmit)
    }
}

@Composable
private fun ProxyStatusChip(
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = DriveTheme.colors
    val dotColor = if (active) colors.success else colors.textMuted
    val label = if (active) "SOCKS5 Active" else "Proxy Off"
    Row(
        modifier = Modifier
            .pressScale(pressedScale = 0.93f, hapticOnPress = true)
            .clip(CircleShape)
            .background(colors.card)
            .border(
                width = 1.dp,
                color = if (active) colors.success.copy(alpha = 0.45f) else colors.border,
                shape = CircleShape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Security,
            contentDescription = null,
            tint = dotColor,
            modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = if (active) colors.success else colors.textSecondary,
        )
    }
}
