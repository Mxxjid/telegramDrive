package com.mxxjid.telegramdrive

import com.mxxjid.telegramdrive.core.transfer.TransferDir
import com.mxxjid.telegramdrive.core.transfer.TransferState
import com.mxxjid.telegramdrive.core.transfer.TransferUiItem
import com.mxxjid.telegramdrive.feature.docs.DocKind
import com.mxxjid.telegramdrive.feature.docs.DocsClassifier
import com.mxxjid.telegramdrive.feature.docs.DocsFilter
import com.mxxjid.telegramdrive.feature.drive.DriveFolderItem
import com.mxxjid.telegramdrive.feature.drive.FolderDeleteStats
import com.mxxjid.telegramdrive.feature.drive.FolderHierarchyRules
import com.mxxjid.telegramdrive.feature.transfers.TransferPillLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.drive_ffi.FfiStorageSource

class ReleaseV110Tests {

    @Test
    fun docsClassifier_classifiesAndExcludesMediaAndVault() {
        // Excluded: encrypted Vault & media
        assertNull(DocsClassifier.classify("contract.pdf", "application/pdf", isEncrypted = true))
        assertNull(DocsClassifier.classify("photo.heic", "image/heic", isEncrypted = false))
        assertNull(DocsClassifier.classify("clip.mp4", "video/mp4", isEncrypted = false))
        assertNull(DocsClassifier.classify("track.mp3", "audio/mpeg", isEncrypted = false))

        // Included categories
        assertEquals(DocKind.Pdf, DocsClassifier.classify("report.pdf", "application/pdf", false))
        assertEquals(DocKind.Archive, DocsClassifier.classify("backup.7z", "application/octet-stream", false))
        assertEquals(DocKind.Archive, DocsClassifier.classify("logs.tar.gz", "application/gzip", false))
        assertEquals(DocKind.Apk, DocsClassifier.classify("release.apk", "application/vnd.android.package-archive", false))
        assertEquals(DocKind.Office, DocsClassifier.classify("budget.xlsx", "application/octet-stream", false))
        assertEquals(DocKind.Code, DocsClassifier.classify("Main.kt", "application/octet-stream", false))
        assertEquals(DocKind.Text, DocsClassifier.classify("notes.md", "text/markdown", false))
        assertEquals(DocKind.Other, DocsClassifier.classify("firmware.bin", "application/octet-stream", false))

        // Filter matching
        assertTrue(DocsClassifier.matchesFilter(DocKind.Pdf, DocsFilter.All))
        assertTrue(DocsClassifier.matchesFilter(DocKind.Pdf, DocsFilter.Pdf))
        assertFalse(DocsClassifier.matchesFilter(DocKind.Archive, DocsFilter.Pdf))
        assertTrue(DocsClassifier.matchesFilter(DocKind.Archive, DocsFilter.Archives))
        assertTrue(DocsClassifier.matchesFilter(DocKind.Apk, DocsFilter.Apps))
        assertTrue(DocsClassifier.matchesFilter(DocKind.Office, DocsFilter.Other))
        assertTrue(DocsClassifier.matchesFilter(DocKind.Code, DocsFilter.Other))
        assertTrue(DocsClassifier.matchesFilter(DocKind.Other, DocsFilter.Other))
    }

    @Test
    fun transferPillLogic_visibilityAndCopy() {
        // Idle / empty -> hidden
        val empty = TransferPillLogic.summarize(emptyList())
        assertFalse(empty.shouldShowLive)
        assertFalse(TransferPillLogic.shouldBeVisible(empty, showCompletedBanner = false))

        // Completed only without grace window -> hidden; with grace -> visible
        val done = listOf(
            TransferUiItem("1", "a.pdf", TransferDir.Upload, TransferState.Completed, "", 1000L, 1000L),
        )
        val doneSummary = TransferPillLogic.summarize(done)
        assertFalse(doneSummary.shouldShowLive)
        assertFalse(TransferPillLogic.shouldBeVisible(doneSummary, showCompletedBanner = false))
        assertTrue(TransferPillLogic.shouldBeVisible(doneSummary, showCompletedBanner = true))
        assertEquals("Transfers complete", doneSummary.title)

        // Active uploads -> visible with percentage
        val uploading = listOf(
            TransferUiItem("1", "a.pdf", TransferDir.Upload, TransferState.Running, "", 1000L, 500L),
            TransferUiItem("2", "b.pdf", TransferDir.Upload, TransferState.Queued, "", 1000L, 0L),
        )
        val upSummary = TransferPillLogic.summarize(uploading)
        assertTrue(upSummary.shouldShowLive)
        assertEquals("Uploading 2 files · 25%", upSummary.title)

        // Failed -> visible with error state
        val failed = listOf(
            TransferUiItem("1", "a.pdf", TransferDir.Download, TransferState.Failed, "", 1000L, 200L),
        )
        val failSummary = TransferPillLogic.summarize(failed)
        assertTrue(failSummary.shouldShowLive)
        assertTrue(failSummary.isError)
        assertEquals("1 transfer failed", failSummary.title)

        // Paused -> visible with warning state
        val paused = listOf(
            TransferUiItem("1", "a.pdf", TransferDir.Download, TransferState.Paused, "", 1000L, 500L),
        )
        val pauseSummary = TransferPillLogic.summarize(paused)
        assertTrue(pauseSummary.shouldShowLive)
        assertTrue(pauseSummary.isWarning)
        assertEquals("1 paused", pauseSummary.title)
    }

    @Test
    fun folderHierarchyRules_excludesSelfAndDescendantsAndValidatesNames() {
        val src = FfiStorageSource.SavedMessages
        val folders = listOf(
            DriveFolderItem("root-a", "A", null, src),
            DriveFolderItem("child-b", "B", "root-a", src),
            DriveFolderItem("grand-c", "C", "child-b", src),
            DriveFolderItem("sibling", "Sibling", null, src),
        )

        val excluded = FolderHierarchyRules.excludedIdsForMove("root-a", folders)
        assertEquals(setOf("root-a", "child-b", "grand-c"), excluded)
        assertFalse("sibling" in excluded)

        val excludedLeaf = FolderHierarchyRules.excludedIdsForMove("grand-c", folders)
        assertEquals(setOf("grand-c"), excludedLeaf)

        assertNull(FolderHierarchyRules.validateFolderName("Work 2026"))
        assertNotNull(FolderHierarchyRules.validateFolderName("   "))
        assertNotNull(FolderHierarchyRules.validateFolderName("a/b"))
        assertNotNull(FolderHierarchyRules.validateFolderName(".."))

        assertEquals(
            "Delete \"Work\" along with 2 subfolders and 14 files?",
            FolderHierarchyRules.formatDeleteSummary("Work", FolderDeleteStats(2, 14)),
        )
        assertEquals(
            "Delete empty folder \"Temp\"?",
            FolderHierarchyRules.formatDeleteSummary("Temp", FolderDeleteStats(0, 0)),
        )
    }
}
