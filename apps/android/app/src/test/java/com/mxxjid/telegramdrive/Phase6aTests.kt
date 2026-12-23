package com.mxxjid.telegramdrive

import com.mxxjid.telegramdrive.core.preferences.AppPreferences
import com.mxxjid.telegramdrive.core.preferences.DefaultDriveLayout
import com.mxxjid.telegramdrive.core.preferences.LockTimeout
import com.mxxjid.telegramdrive.core.preferences.ThemeMode
import com.mxxjid.telegramdrive.feature.media.PreviewCacheManager
import com.mxxjid.telegramdrive.feature.settings.AppLockManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class Phase6aTests {
    @Test
    fun appLockManager_hashesVerifiesAndChecksTimeout() {
        assertFalse(AppLockManager.isValidPinFormat("123"))
        assertFalse(AppLockManager.isValidPinFormat("1234567"))
        assertFalse(AppLockManager.isValidPinFormat("12a4"))
        assertTrue(AppLockManager.isValidPinFormat("1234"))
        assertTrue(AppLockManager.isValidPinFormat("123456"))

        val salt = ByteArray(16) { (it + 1).toByte() }
        val hash = AppLockManager.hashPin("482910", salt)
        val encoded = AppLockManager.encode(hash)
        assertFalse(encoded.contains("482910"))

        assertTrue(AppLockManager.verifyPin("482910", encoded))
        assertFalse(AppLockManager.verifyPin("482911", encoded))
        assertFalse(AppLockManager.verifyPin("482910", "corrupt"))

        assertFalse(AppLockManager.shouldRequireUnlock(false, true, 1_000L, 999_999L, 0L))
        assertFalse(AppLockManager.shouldRequireUnlock(true, false, 1_000L, 999_999L, 0L))
        assertTrue(AppLockManager.shouldRequireUnlock(true, true, 1_000L, 1_001L, 0L))
        assertFalse(AppLockManager.shouldRequireUnlock(true, true, 1_000L, 60_999L, 60_000L))
        assertTrue(AppLockManager.shouldRequireUnlock(true, true, 1_000L, 61_000L, 60_000L))
    }

    @Test
    fun appPreferences_parsesThemeLayoutAndTimeoutWithSafeDefaults() {
        assertEquals(ThemeMode.SYSTEM, AppPreferences.parseThemeMode(null))
        assertEquals(ThemeMode.LIGHT, AppPreferences.parseThemeMode("LIGHT"))
        assertEquals(ThemeMode.DARK, AppPreferences.parseThemeMode("DARK"))
        assertEquals(ThemeMode.SYSTEM, AppPreferences.parseThemeMode("UNKNOWN"))

        assertEquals(DefaultDriveLayout.GRID, AppPreferences.parseDriveLayout(null))
        assertEquals(DefaultDriveLayout.LIST, AppPreferences.parseDriveLayout("LIST"))

        assertEquals(LockTimeout.FIVE_MIN, AppPreferences.parseLockTimeout(null))
        assertEquals(LockTimeout.IMMEDIATE, AppPreferences.parseLockTimeout("IMMEDIATE"))
        assertEquals(LockTimeout.FIFTEEN_MIN, AppPreferences.parseLockTimeout("FIFTEEN_MIN"))
    }

    @Test
    fun previewCacheManager_rejectsInvalidBytesAndPurgesCorruptEntries() {
        val dir = Files.createTempDirectory("td-preview-magic-test").toFile()
        try {
            val cache = PreviewCacheManager(dir, maxBytes = 1024L)
            assertNull(cache.put("bad1", byteArrayOf(0x01, 0x10, 0x10, 0xAA.toByte())))
            assertNull(cache.put("bad2", byteArrayOf()))
            assertEquals(0L, cache.currentSizeBytes())

            // Simulate a corrupt legacy file sitting in cacheDir.
            val jpegHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
            assertNotNull(cache.put("good", jpegHeader))
            val corruptFile = dir.resolve("legacy_corrupt.bin")
            corruptFile.writeBytes(byteArrayOf(0x00, 0x01, 0x02))
            assertEquals(1, cache.purgeInvalidEntries())
            assertFalse(corruptFile.exists())
            assertNotNull(cache.get("good"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
