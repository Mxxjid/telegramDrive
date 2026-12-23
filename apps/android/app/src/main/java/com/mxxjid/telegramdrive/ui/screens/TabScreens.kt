package com.mxxjid.telegramdrive.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.mxxjid.telegramdrive.ui.components.EmptyStateCard
import com.mxxjid.telegramdrive.ui.theme.ObsidianBase
import com.mxxjid.telegramdrive.ui.theme.TextPrimary

@Composable
fun MediaScreen() {
    ScreenPlaceholder(
        title = "Media",
        icon = Icons.Rounded.PermMedia,
        emptyTitle = "Gallery ready for Phase 5",
        description = "Coil 3 thumbnails and Media3 random-access byte-range streaming are wired in the build.",
        badge = "4 KiB MTProto Range Ready",
    )
}

@Composable
fun VaultScreen() {
    ScreenPlaceholder(
        title = "Vault",
        icon = Icons.Rounded.Lock,
        emptyTitle = "Vault is locked",
        description = "Files placed in Vault use streaming TDV1 AES-256-GCM encryption with 1 MiB seekable chunks.",
        badge = "TDV1 · Argon2id + AES-256-GCM",
    )
}

@Composable
private fun ScreenPlaceholder(
    title: String,
    icon: ImageVector,
    emptyTitle: String,
    description: String,
    badge: String,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBase)
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 104.dp),
    ) {
        Text(text = title, style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
        Spacer(modifier = Modifier.height(18.dp))
        EmptyStateCard(
            icon = icon,
            title = emptyTitle,
            description = description,
            badge = badge,
        )
    }
}
