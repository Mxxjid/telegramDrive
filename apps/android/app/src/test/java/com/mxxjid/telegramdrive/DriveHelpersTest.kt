package com.mxxjid.telegramdrive

import com.mxxjid.telegramdrive.feature.auth.AuthUiState
import com.mxxjid.telegramdrive.feature.auth.AuthorizedAccount
import com.mxxjid.telegramdrive.feature.auth.ProxyUiState
import com.mxxjid.telegramdrive.feature.drive.DriveFolderItem
import com.mxxjid.telegramdrive.feature.drive.DriveUiHelpers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.drive_ffi.FfiStorageSource

class DriveHelpersTest {
    @Test
    fun classifyFile_mapsTypesAndVaultPriority() {
        assertEquals("VAULT", DriveUiHelpers.classifyFile("secret.mp4", "video/mp4", true).badge)
        assertEquals("VIDEO", DriveUiHelpers.classifyFile("movie.mkv", "application/octet-stream", false).badge)
        assertEquals("AUDIO", DriveUiHelpers.classifyFile("track.mp3", "audio/mpeg", false).badge)
        assertEquals("IMAGE", DriveUiHelpers.classifyFile("pic.png", "image/png", false).badge)
        assertEquals("PDF", DriveUiHelpers.classifyFile("doc.pdf", "application/pdf", false).badge)
        assertEquals("ZIP", DriveUiHelpers.classifyFile("backup.7z", "application/octet-stream", false).badge)
        assertEquals("FILE", DriveUiHelpers.classifyFile("readme.bin", "application/octet-stream", false).badge)
    }

    @Test
    fun formatBreadcrumbPath_handlesRootAndNested() {
        assertEquals("Home", DriveUiHelpers.formatBreadcrumbPath(emptyList()))
        val crumbs = listOf(
            DriveFolderItem("1", "Work", null, FfiStorageSource.SavedMessages),
            DriveFolderItem("2", "Invoices", "1", FfiStorageSource.SavedMessages),
        )
        assertEquals("Home / Work / Invoices", DriveUiHelpers.formatBreadcrumbPath(crumbs))
    }

    @Test
    fun proxyUiState_isActiveValidatesHostAndPort() {
        assertFalse(ProxyUiState(enabled = false, host = "127.0.0.1", portText = "1080").isActive)
        assertFalse(ProxyUiState(enabled = true, host = "", portText = "1080").isActive)
        assertFalse(ProxyUiState(enabled = true, host = "127.0.0.1", portText = "0").isActive)
        assertFalse(ProxyUiState(enabled = true, host = "127.0.0.1", portText = "99999").isActive)
        assertTrue(ProxyUiState(enabled = true, host = "127.0.0.1", portText = "1080").isActive)
    }

    @Test
    fun authUiState_workspaceRoutingRespectsAccountAndOfflineFlag() {
        assertFalse(AuthUiState().shouldShowWorkspace)
        assertTrue(AuthUiState(offlineWorkspaceAllowed = true).shouldShowWorkspace)
        assertTrue(
            AuthUiState(
                account = AuthorizedAccount(1L, "Alice", "alice", null),
            ).shouldShowWorkspace,
        )
    }
}
