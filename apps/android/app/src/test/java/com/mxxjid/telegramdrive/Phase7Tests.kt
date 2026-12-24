package com.mxxjid.telegramdrive

import com.mxxjid.telegramdrive.feature.media.PreviewCacheManager
import com.mxxjid.telegramdrive.ui.util.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase7Tests {
    @Test
    fun cleanDisplayName_stripsLeadingUuidPrefix() {
        assertEquals(
            "IMG_20261224_120000.heic",
            Formatters.cleanDisplayName("3f2504e0-4f89-11d3-9a0c-0305e82c3301_IMG_20261224_120000.heic"),
        )
        assertEquals(
            "invoice.pdf",
            Formatters.cleanDisplayName("123e4567-e89b-12d3-a456-426614174000-invoice.pdf"),
        )
        assertEquals(
            "vacation.jpg",
            Formatters.cleanDisplayName("vacation.jpg"),
        )
        assertEquals(
            "3f2504e0-4f89-11d3-9a0c-0305e82c3301_",
            Formatters.cleanDisplayName("3f2504e0-4f89-11d3-9a0c-0305e82c3301_"),
        )
    }

    @Test
    fun isValidImageBytes_and_isHeifOrAvif_supportModernFormats() {
        val heic = byteArrayOf(
            0x00, 0x00, 0x00, 0x18,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'h'.code.toByte(), 'e'.code.toByte(), 'i'.code.toByte(), 'c'.code.toByte(),
            0x00, 0x00, 0x00, 0x00,
        )
        val avif = byteArrayOf(
            0x00, 0x00, 0x00, 0x1C,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'a'.code.toByte(), 'v'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(),
            0x00, 0x00, 0x00, 0x00,
        )
        val bmp = byteArrayOf(
            'B'.code.toByte(), 'M'.code.toByte(),
            0x36, 0x00, 0x00, 0x00, 0x00, 0x00,
        )
        val ico = byteArrayOf(
            0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x10, 0x10,
        )
        val randomGarbage = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88.toByte())

        assertTrue(PreviewCacheManager.isValidImageBytes(heic))
        assertTrue(PreviewCacheManager.isHeifOrAvif(heic))

        assertTrue(PreviewCacheManager.isValidImageBytes(avif))
        assertTrue(PreviewCacheManager.isHeifOrAvif(avif))

        assertTrue(PreviewCacheManager.isValidImageBytes(bmp))
        assertFalse(PreviewCacheManager.isHeifOrAvif(bmp))

        assertTrue(PreviewCacheManager.isValidImageBytes(ico))
        assertFalse(PreviewCacheManager.isHeifOrAvif(ico))

        assertFalse(PreviewCacheManager.isValidImageBytes(randomGarbage))
        assertFalse(PreviewCacheManager.isHeifOrAvif(randomGarbage))
    }
}
