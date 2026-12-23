package com.mxxjid.telegramdrive

import com.mxxjid.telegramdrive.ui.util.Formatters
import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {
    @Test
    fun formatBytes_formatsExpectedUnits() {
        assertEquals("0 B", Formatters.formatBytes(0L))
        assertEquals("512 B", Formatters.formatBytes(512L))
        assertEquals("1.00 KB", Formatters.formatBytes(1024L))
        assertEquals("1.50 MB", Formatters.formatBytes(1_572_864L))
        assertEquals("12.5 MB", Formatters.formatBytes(13_107_200L))
        assertEquals("128 MB", Formatters.formatBytes(134_217_728L))
        assertEquals("2.00 GB", Formatters.formatBytes(2_147_483_648L))
    }

    @Test
    fun formatBytes_clampsNegativeValues() {
        assertEquals("0 B", Formatters.formatBytes(-42L))
    }

    @Test
    fun formatSpeed_appendsPerSecond() {
        assertEquals("4.00 MB/s", Formatters.formatSpeed(4L * 1024L * 1024L))
    }

    @Test
    fun formatDuration_formatsMinutesAndHours() {
        assertEquals("00:42", Formatters.formatDuration(42L))
        assertEquals("05:09", Formatters.formatDuration(309L))
        assertEquals("01:05:12", Formatters.formatDuration(3912L))
    }
}
