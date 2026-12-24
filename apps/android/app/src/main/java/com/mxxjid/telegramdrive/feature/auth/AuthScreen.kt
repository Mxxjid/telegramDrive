package com.mxxjid.telegramdrive.feature.auth

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mxxjid.telegramdrive.ui.components.LocalAppHaptics
import com.mxxjid.telegramdrive.ui.components.pressScale
import com.mxxjid.telegramdrive.ui.theme.DriveTheme
import com.mxxjid.telegramdrive.ui.theme.TabularNumStyle

@Composable
fun AuthScreen(
    state: AuthUiState,
    onPhoneChanged: (String) -> Unit,
    onCountrySelected: (CountryCode) -> Unit,
    onCustomDialCodeSelected: (String) -> Unit,
    onCodeChanged: (String) -> Unit,
    onPasswordChanged: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onRequestCode: () -> Unit,
    onSubmitCode: () -> Unit,
    onSubmitPassword: () -> Unit,
    onBackToPhone: () -> Unit,
    onOpenApiSetup: () -> Unit,
    onOpenProxy: () -> Unit,
    onDismissProxy: () -> Unit,
    onSaveProxy: (ProxyUiState) -> Unit,
    onOpenCustomApi: () -> Unit,
    onDismissCustomApi: () -> Unit,
    onSaveCustomApi: (String, String) -> Unit,
    onSaveOnboardingApi: (String, String) -> Unit,
    onBrowseOffline: () -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current
    var showCountryPicker by remember { mutableStateOf(false) }

    val stepIndex = when (state.step) {
        is AuthStep.ApiSetup -> 0
        is AuthStep.Phone -> 1
        is AuthStep.Code, is AuthStep.Password -> 2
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
                .padding(horizontal = 24.dp, vertical = 14.dp),
        ) {
            // Top bar with optional back button + always-accessible SOCKS5 Proxy chip.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.step !is AuthStep.ApiSetup && state.step !is AuthStep.Phone) {
                    IconButton(
                        onClick = {
                            haptics.tick()
                            onBackToPhone()
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .pressScale(pressedScale = 0.90f)
                            .clip(CircleShape)
                            .background(colors.card)
                            .border(1.dp, colors.border, CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(40.dp))
                }

                ProxyStatusChip(
                    isActive = state.proxy.isActive,
                    onClick = {
                        haptics.tick()
                        onOpenProxy()
                    },
                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Brand emblem + title.
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    colors.accent.copy(alpha = if (colors.isLight) 0.16f else 0.24f),
                                    colors.accent.copy(alpha = 0.06f),
                                ),
                            ),
                        )
                        .border(1.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudQueue,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(34.dp),
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Telegram Drive",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = when (state.step) {
                        is AuthStep.ApiSetup -> "Step 1: Connect your Telegram API keys"
                        is AuthStep.Phone -> "Step 2: Sign in with your phone number"
                        is AuthStep.Code -> "Step 3: Enter your verification code"
                        is AuthStep.Password -> "Step 3: Enter your 2FA password"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 3-step progress bar.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val stepLabels = listOf("1. API", "2. Phone", "3. Verify")
                    stepLabels.forEachIndexed { idx, label ->
                        val active = idx <= stepIndex
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(if (idx == stepIndex) 44.dp else 28.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(if (active) colors.accent else colors.border),
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = if (idx == stepIndex) colors.accent else colors.textMuted,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            AnimatedContent(
                targetState = state.step,
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 6 })
                        .togetherWith(fadeOut(tween(150)) + slideOutHorizontally(tween(150)) { -it / 6 })
                },
                label = "auth-step",
            ) { step ->
                when (step) {
                    is AuthStep.ApiSetup -> ApiSetupStepContent(
                        initialApiId = state.customApiIdInput,
                        initialApiHash = state.customApiHashInput,
                        errorMessage = state.errorMessage,
                        onSaveAndContinue = { id, hash ->
                            onSaveOnboardingApi(id, hash)
                        },
                    )

                    is AuthStep.Phone -> PhoneStepContent(
                        selectedCountry = state.selectedCountry,
                        phoneInput = state.phoneInput,
                        isBusy = state.isBusy,
                        errorMessage = state.errorMessage,
                        onOpenCountryPicker = {
                            haptics.tick()
                            showCountryPicker = true
                        },
                        onPhoneChanged = onPhoneChanged,
                        onRequestCode = onRequestCode,
                        onEditApiKeys = {
                            haptics.tick()
                            onOpenApiSetup()
                        },
                    )

                    is AuthStep.Code -> CodeStepContent(
                        phone = step.phone,
                        codeInput = state.codeInput,
                        isBusy = state.isBusy,
                        errorMessage = state.errorMessage,
                        onCodeChanged = onCodeChanged,
                        onSubmitCode = onSubmitCode,
                        onChangePhone = onBackToPhone,
                    )

                    is AuthStep.Password -> PasswordStepContent(
                        hint = step.hint,
                        passwordInput = state.passwordInput,
                        showPassword = state.showPassword,
                        isBusy = state.isBusy,
                        errorMessage = state.errorMessage,
                        onPasswordChanged = onPasswordChanged,
                        onTogglePasswordVisibility = onTogglePasswordVisibility,
                        onSubmitPassword = onSubmitPassword,
                    )
                }
            }

            if (state.hasSavedSession) {
                Spacer(modifier = Modifier.height(14.dp))
                OutlinedButton(
                    onClick = {
                        haptics.tap()
                        onBrowseOffline()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .pressScale(pressedScale = 0.97f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colors.border),
                ) {
                    Text(
                        text = "Browse cached files offline",
                        color = colors.textSecondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showCountryPicker) {
        CountryPickerBottomSheet(
            selected = state.selectedCountry,
            onDismiss = { showCountryPicker = false },
            onSelectCountry = { country ->
                haptics.tick()
                onCountrySelected(country)
                showCountryPicker = false
            },
            onSelectCustomDialCode = { code ->
                haptics.tick()
                onCustomDialCodeSelected(code)
                showCountryPicker = false
            },
        )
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

@Suppress("DEPRECATION")
@Composable
private fun ApiSetupStepContent(
    initialApiId: String,
    initialApiHash: String,
    errorMessage: String?,
    onSaveAndContinue: (String, String) -> Unit,
) {
    val colors = DriveTheme.colors
    val context = LocalContext.current
    val haptics = LocalAppHaptics.current
    val clipboard = LocalClipboardManager.current

    var apiId by remember(initialApiId) { mutableStateOf(initialApiId) }
    var apiHash by remember(initialApiHash) { mutableStateOf(initialApiHash) }
    var localError by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Concise 3-step guide card.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(colors.card)
                .border(1.dp, colors.border, RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "How to get your free keys",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
            )
            GuideNumberedLine("1", "Open my.telegram.org and sign in with Telegram.")
            GuideNumberedLine("2", "Tap API development tools and create an app.")
            GuideNumberedLine("3", "Paste your App api_id and App api_hash below.")

            Spacer(modifier = Modifier.height(2.dp))
            OutlinedButton(
                onClick = {
                    haptics.tap()
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org/apps")),
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .pressScale(pressedScale = 0.97f),
                shape = CircleShape,
                border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.5f)),
            ) {
                Icon(
                    imageVector = Icons.Rounded.OpenInNew,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Open my.telegram.org",
                    color = colors.accent,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        OutlinedTextField(
            value = apiId,
            onValueChange = {
                apiId = it.filter(Char::isDigit).take(12)
                localError = null
            },
            label = { Text("API ID") },
            placeholder = { Text("e.g. 12345678", color = colors.textMuted) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.merge(TabularNumStyle),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            trailingIcon = {
                IconButton(
                    onClick = {
                        haptics.tick()
                        clipboard.getText()?.text?.let { raw ->
                            apiId = raw.filter(Char::isDigit).take(12)
                            localError = null
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentPaste,
                        contentDescription = "Paste API ID",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
            shape = RoundedCornerShape(16.dp),
            colors = obsidianFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = apiHash,
            onValueChange = {
                apiHash = it.trim().take(32)
                localError = null
            },
            label = { Text("API Hash (32 hex chars)") },
            placeholder = { Text("0123456789abcdef...", color = colors.textMuted) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.merge(TabularNumStyle),
            trailingIcon = {
                IconButton(
                    onClick = {
                        haptics.tick()
                        clipboard.getText()?.text?.let { raw ->
                            apiHash = raw.trim().take(32)
                            localError = null
                        }
                    },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentPaste,
                        contentDescription = "Paste API Hash",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
            shape = RoundedCornerShape(16.dp),
            colors = obsidianFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )

        val shownError = localError ?: errorMessage
        if (!shownError.isNullOrBlank()) {
            Text(
                text = shownError,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        Spacer(modifier = Modifier.height(2.dp))

        Button(
            onClick = {
                val res = ApiCredentialsValidator.parseAndValidate(apiId, apiHash)
                if (res.isSuccess) {
                    haptics.confirm()
                    val (id, hash) = res.getOrThrow()
                    onSaveAndContinue(id.toString(), hash)
                } else {
                    haptics.reject()
                    localError = res.exceptionOrNull()?.message
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .pressScale(pressedScale = 0.97f),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.accent,
                contentColor = colors.onAccent,
            ),
        ) {
            Text(
                text = "Save & Continue",
                style = MaterialTheme.typography.labelLarge,
            )
        }

        Text(
            text = "Stored encrypted on your device via Android Keystore. Never uploaded anywhere.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun GuideNumberedLine(number: String, text: String) {
    val colors = DriveTheme.colors
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(colors.accent.copy(alpha = if (colors.isLight) 0.14f else 0.2f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelSmall.merge(TabularNumStyle).copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                ),
                color = colors.accent,
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PhoneStepContent(
    selectedCountry: CountryCode,
    phoneInput: String,
    isBusy: Boolean,
    errorMessage: String?,
    onOpenCountryPicker: () -> Unit,
    onPhoneChanged: (String) -> Unit,
    onRequestCode: () -> Unit,
    onEditApiKeys: () -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Split Country Code Pill + Phone Number Input.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .height(54.dp)
                    .pressScale(pressedScale = 0.95f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.card)
                    .border(1.dp, colors.border, RoundedCornerShape(16.dp))
                    .clickable(onClick = onOpenCountryPicker)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(text = selectedCountry.flag, fontSize = 18.sp)
                Text(
                    text = selectedCountry.dialCode,
                    style = MaterialTheme.typography.bodyLarge.merge(TabularNumStyle).copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    color = colors.textPrimary,
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Pick country code",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }

            OutlinedTextField(
                value = phoneInput,
                onValueChange = onPhoneChanged,
                placeholder = {
                    Text(
                        text = selectedCountry.placeholder,
                        style = MaterialTheme.typography.bodyLarge.merge(TabularNumStyle),
                        color = colors.textMuted,
                    )
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.merge(TabularNumStyle),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                shape = RoundedCornerShape(16.dp),
                colors = obsidianFieldColors(),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 54.dp),
            )
        }

        if (!errorMessage.isNullOrBlank()) {
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        Spacer(modifier = Modifier.height(2.dp))

        Button(
            onClick = {
                haptics.tap()
                onRequestCode()
            },
            enabled = !isBusy,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .pressScale(enabled = !isBusy, pressedScale = 0.97f),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.accent,
                contentColor = colors.onAccent,
            ),
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = colors.onAccent,
                )
            } else {
                Text(text = "Continue", style = MaterialTheme.typography.labelLarge)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            TextButton(onClick = onEditApiKeys) {
                Icon(
                    imageVector = Icons.Rounded.Key,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Edit API Keys",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun CodeStepContent(
    phone: String,
    codeInput: String,
    isBusy: Boolean,
    errorMessage: String?,
    onCodeChanged: (String) -> Unit,
    onSubmitCode: () -> Unit,
    onChangePhone: () -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "Code sent to $phone",
            style = MaterialTheme.typography.bodySmall.merge(TabularNumStyle),
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = codeInput,
            onValueChange = onCodeChanged,
            label = { Text("Verification Code") },
            placeholder = { Text("12345", color = colors.textMuted) },
            singleLine = true,
            textStyle = MaterialTheme.typography.titleMedium.merge(TabularNumStyle),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            shape = RoundedCornerShape(16.dp),
            colors = obsidianFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!errorMessage.isNullOrBlank()) {
            Text(text = errorMessage, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
        Button(
            onClick = {
                haptics.tap()
                onSubmitCode()
            },
            enabled = !isBusy,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .pressScale(enabled = !isBusy, pressedScale = 0.97f),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        ) {
            if (isBusy) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.onAccent)
            } else {
                Text("Verify Code", style = MaterialTheme.typography.labelLarge)
            }
        }
        TextButton(onClick = onChangePhone, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Change phone number", color = colors.textSecondary)
        }
    }
}

@Composable
private fun PasswordStepContent(
    hint: String?,
    passwordInput: String,
    showPassword: Boolean,
    isBusy: Boolean,
    errorMessage: String?,
    onPasswordChanged: (String) -> Unit,
    onTogglePasswordVisibility: () -> Unit,
    onSubmitPassword: () -> Unit,
) {
    val colors = DriveTheme.colors
    val haptics = LocalAppHaptics.current

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!hint.isNullOrBlank()) {
            Text(
                text = "Password hint: $hint",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        OutlinedTextField(
            value = passwordInput,
            onValueChange = onPasswordChanged,
            label = { Text("2FA Cloud Password") },
            singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = {
                    haptics.tick()
                    onTogglePasswordVisibility()
                }) {
                    Icon(
                        imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = "Toggle password",
                        tint = colors.textSecondary,
                    )
                }
            },
            shape = RoundedCornerShape(16.dp),
            colors = obsidianFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!errorMessage.isNullOrBlank()) {
            Text(text = errorMessage, style = MaterialTheme.typography.bodySmall, color = colors.error)
        }
        Button(
            onClick = {
                haptics.tap()
                onSubmitPassword()
            },
            enabled = !isBusy,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .pressScale(enabled = !isBusy, pressedScale = 0.97f),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        ) {
            if (isBusy) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.onAccent)
            } else {
                Text("Sign In", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CountryPickerBottomSheet(
    selected: CountryCode,
    onDismiss: () -> Unit,
    onSelectCountry: (CountryCode) -> Unit,
    onSelectCustomDialCode: (String) -> Unit,
) {
    val colors = DriveTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) { CountryCodes.search(query) }
    val customDigits = query.filter(Char::isDigit).take(4)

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
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = "Country Code",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search country or dial code...", color = colors.textMuted) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = colors.textMuted,
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = obsidianFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
            ) {
                if (customDigits.isNotEmpty() && filtered.none { it.dialCode == "+$customDigits" }) {
                    item(key = "custom-dial") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .pressScale(pressedScale = 0.985f)
                                .clickable { onSelectCustomDialCode(customDigits) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("🌐", fontSize = 20.sp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Use custom code +$customDigits",
                                style = MaterialTheme.typography.bodyLarge.merge(TabularNumStyle),
                                color = colors.accent,
                            )
                        }
                        HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                    }
                }
                itemsIndexed(filtered, key = { _, c -> "${c.isoCode}-${c.dialCode}" }) { idx, country ->
                    val isCurrent = country.dialCode == selected.dialCode && country.isoCode == selected.isoCode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .pressScale(pressedScale = 0.985f)
                            .clickable { onSelectCountry(country) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(text = country.flag, fontSize = 20.sp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = country.name,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                            ),
                            color = if (isCurrent) colors.accent else colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = country.dialCode,
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumStyle),
                            color = if (isCurrent) colors.accent else colors.textSecondary,
                        )
                        if (isCurrent) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Selected",
                                tint = colors.accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (idx < filtered.lastIndex) {
                        HorizontalDivider(color = colors.border.copy(alpha = 0.55f), thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProxyStatusChip(
    isActive: Boolean,
    onClick: () -> Unit,
) {
    val colors = DriveTheme.colors
    val tint = if (isActive) colors.success else colors.textSecondary
    Row(
        modifier = Modifier
            .height(38.dp)
            .pressScale(pressedScale = 0.94f)
            .clip(CircleShape)
            .background(if (isActive) colors.success.copy(alpha = 0.14f) else colors.card)
            .border(1.dp, if (isActive) colors.success.copy(alpha = 0.45f) else colors.border, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Security,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = if (isActive) "Proxy On" else "Proxy",
            style = MaterialTheme.typography.labelMedium,
            color = tint,
        )
    }
}
