package com.mxxjid.telegramdrive

import com.mxxjid.telegramdrive.feature.auth.ApiCredentialsValidator
import com.mxxjid.telegramdrive.feature.auth.CountryCodes
import com.mxxjid.telegramdrive.ui.components.ToastController
import com.mxxjid.telegramdrive.ui.components.ToastType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V100Tests {
    @Test
    fun normalizeToE164_stripsFormattingAndLeadingZero() {
        assertEquals("+989123456789", CountryCodes.normalizeToE164("+98", "0912 345 6789"))
        assertEquals("+989123456789", CountryCodes.normalizeToE164("+98", "912-345-6789"))
        assertEquals("+14155550132", CountryCodes.normalizeToE164("+1", "(415) 555-0132"))
        assertEquals("+447700900077", CountryCodes.normalizeToE164("+44", "07700 900077"))
        assertEquals("", CountryCodes.normalizeToE164("+98", "000"))
    }

    @Test
    fun splitInternationalNumber_autoDetectsLongestDialCode() {
        val iran = CountryCodes.splitInternationalNumber("+98 0912-345-6789")
        assertNotNull(iran)
        assertEquals("+98", iran!!.first.dialCode)
        assertEquals("9123456789", iran.second)

        val uae = CountryCodes.splitInternationalNumber("+971501234567")
        assertNotNull(uae)
        assertEquals("+971", uae!!.first.dialCode)
        assertEquals("501234567", uae.second)

        val us = CountryCodes.splitInternationalNumber("+1 (415) 555-0132")
        assertNotNull(us)
        assertEquals("+1", us!!.first.dialCode)
        assertEquals("4155550132", us.second)

        assertNull(CountryCodes.splitInternationalNumber("09123456789"))
    }

    @Test
    fun countrySearch_matchesNameIsoAndDialCode() {
        assertTrue(CountryCodes.search("iran").any { it.dialCode == "+98" })
        assertTrue(CountryCodes.search("971").any { it.isoCode == "AE" })
        assertTrue(CountryCodes.search("+49").any { it.isoCode == "DE" })
        assertTrue(CountryCodes.search("gb").any { it.dialCode == "+44" })
    }

    @Test
    fun apiCredentialsValidator_checksPositiveIntAnd32HexChars() {
        val ok = ApiCredentialsValidator.parseAndValidate(
            "12345678",
            "0123456789ABCDEF0123456789abcdef",
        )
        assertTrue(ok.isSuccess)
        assertEquals(12345678 to "0123456789abcdef0123456789abcdef", ok.getOrThrow())

        assertTrue(ApiCredentialsValidator.parseAndValidate("0", "0123456789abcdef0123456789abcdef").isFailure)
        assertTrue(ApiCredentialsValidator.parseAndValidate("abc", "0123456789abcdef0123456789abcdef").isFailure)
        assertTrue(ApiCredentialsValidator.parseAndValidate("12345", "too-short").isFailure)
        assertTrue(ApiCredentialsValidator.parseAndValidate("12345", "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz").isFailure)
    }

    @Test
    fun toastController_infersSemanticTypesAndReplacesActiveToast() {
        assertEquals(ToastType.Error, ToastController.inferToastType("Failed to move file"))
        assertEquals(ToastType.Success, ToastController.inferToastType("Moved to Invoices"))
        assertEquals(ToastType.Info, ToastController.inferToastType("Syncing channel..."))

        val controller = ToastController()
        controller.show("First")
        val firstId = controller.current.value?.id
        controller.show("Second", ToastType.Success)
        val second = controller.current.value
        assertNotNull(second)
        assertEquals("Second", second!!.message)
        assertTrue(second.id > firstId!!)
        controller.dismiss()
        assertNull(controller.current.value)
    }
}
