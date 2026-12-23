package com.mxxjid.telegramdrive

import com.mxxjid.telegramdrive.feature.media.PreviewCacheManager
import com.mxxjid.telegramdrive.feature.player.MediaViewerTarget
import com.mxxjid.telegramdrive.feature.player.ReadAheadWindow
import com.mxxjid.telegramdrive.feature.vault.VaultSecurityRules
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class Phase5StreamingAndVaultTest {
    @Test
    fun readAheadWindow_servesSequentialHitsRefillsOnSeekAndClampsEof() {
        val window = ReadAheadWindow(capacityBytes = 8)
        assertFalse(window.isHit(0L))
        assertEquals(8, window.computeFetchLength(0L, 100L))
        assertEquals(5, window.computeFetchLength(95L, 100L))
        assertEquals(0, window.computeFetchLength(100L, 100L))
        assertEquals(8, window.computeFetchLength(42L, 0L))

        val chunk = byteArrayOf(10, 20, 30, 40, 50, 60, 70, 80)
        window.replace(start = 10L, data = chunk)
        assertTrue(window.isHit(10L))
        assertTrue(window.isHit(17L))
        assertFalse(window.isHit(9L))
        assertFalse(window.isHit(18L))

        val first = ByteArray(3)
        assertEquals(3, window.readInto(10L, first, 0, 3))
        assertArrayEquals(byteArrayOf(10, 20, 30), first)

        // Read straddling end of window returns only remaining buffered bytes.
        val tail = ByteArray(10)
        val copied = window.readInto(15L, tail, 0, 10)
        assertEquals(3, copied)
        assertArrayEquals(byteArrayOf(60, 70, 80), tail.copyOf(3))

        window.clear()
        assertFalse(window.isHit(10L))
    }

    @Test
    fun vaultSecurityRules_validatesPassphraseStrengthSetupAndAutoLock() {
        assertEquals(
            VaultSecurityRules.PassphraseStrength.Weak,
            VaultSecurityRules.evaluateStrength("abc"),
        )
        assertEquals(
            VaultSecurityRules.PassphraseStrength.Weak,
            VaultSecurityRules.evaluateStrength("abcdefgh"),
        )
        assertEquals(
            VaultSecurityRules.PassphraseStrength.Fair,
            VaultSecurityRules.evaluateStrength("Abcdef12"),
        )
        assertEquals(
            VaultSecurityRules.PassphraseStrength.Strong,
            VaultSecurityRules.evaluateStrength("Correct-Horse-99!"),
        )

        assertNotNull(VaultSecurityRules.validateSetup("12345", "12345"))
        assertNotNull(VaultSecurityRules.validateSetup("secret123", "secret124"))
        assertNull(VaultSecurityRules.validateSetup("secret123", "secret123"))

        assertFalse(VaultSecurityRules.shouldAutoLock(null, 999_999L))
        assertFalse(VaultSecurityRules.shouldAutoLock(1_000L, 1_000L + 299_999L))
        assertTrue(VaultSecurityRules.shouldAutoLock(1_000L, 1_000L + 300_000L))
        assertTrue(VaultSecurityRules.shouldAutoLock(1_000L, 1_000L + 600_000L))
    }

    @Test
    fun mediaViewerTarget_classifiesTypesAccurately() {
        assertTrue(MediaViewerTarget("1", "movie.mkv", "application/octet-stream", 10L, false).isVideo)
        assertTrue(MediaViewerTarget("2", "track.mp3", "audio/mpeg", 10L, true).isAudio)
        assertTrue(MediaViewerTarget("3", "pic.webp", "image/webp", 10L, false).isImage)
        assertTrue(MediaViewerTarget("4", "report.pdf", "application/pdf", 10L, true).isPdf)
    }

    @Test
    fun previewCacheManager_evictsLeastRecentlyUsedFilesWhenOverBudget() {
        val dir = Files.createTempDirectory("td-preview-cache-test").toFile()
        try {
            val cache = PreviewCacheManager(dir, maxBytes = 10L)
            val jpegStub = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
            val f1 = cache.put("k1", jpegStub)!!
            f1.setLastModified(1_000L)
            val f2 = cache.put("k2", jpegStub)!!
            f2.setLastModified(2_000L)
            // Adding 4 more bytes forces total=12 > 10, evicting oldest (k1).
            assertNotNull(cache.put("k3", jpegStub))

            assertNull(cache.get("k1"))
            assertNotNull(cache.get("k2"))
            assertNotNull(cache.get("k3"))
            assertTrue(cache.currentSizeBytes() <= 10L)
        } finally {
            dir.deleteRecursively()
        }
    }
}
