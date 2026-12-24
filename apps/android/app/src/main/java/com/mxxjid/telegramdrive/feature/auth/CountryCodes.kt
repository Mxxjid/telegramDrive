package com.mxxjid.telegramdrive.feature.auth

import androidx.compose.runtime.Immutable

@Immutable
data class CountryCode(
    val flag: String,
    val name: String,
    val isoCode: String,
    val dialCode: String,
    val placeholder: String = "912 345 6789",
)

object CountryCodes {
    val ALL: List<CountryCode> = listOf(
        CountryCode("🇮🇷", "Iran", "IR", "+98", "912 345 6789"),
        CountryCode("🇺🇸", "United States / Canada", "US", "+1", "415 555 0132"),
        CountryCode("🇬🇧", "United Kingdom", "GB", "+44", "7700 900077"),
        CountryCode("🇩🇪", "Germany", "DE", "+49", "151 23456789"),
        CountryCode("🇹🇷", "Turkey", "TR", "+90", "532 123 4567"),
        CountryCode("🇦🇪", "United Arab Emirates", "AE", "+971", "50 123 4567"),
        CountryCode("🇫🇷", "France", "FR", "+33", "6 12 34 56 78"),
        CountryCode("🇳🇱", "Netherlands", "NL", "+31", "6 12345678"),
        CountryCode("🇦🇺", "Australia", "AU", "+61", "412 345 678"),
        CountryCode("🇷🇺", "Russia / Kazakhstan", "RU", "+7", "912 345 6789"),
        CountryCode("🇮🇳", "India", "IN", "+91", "98765 43210"),
        CountryCode("🇮🇹", "Italy", "IT", "+39", "312 345 6789"),
        CountryCode("🇪🇸", "Spain", "ES", "+34", "612 345 678"),
        CountryCode("🇸🇪", "Sweden", "SE", "+46", "70 123 45 67"),
        CountryCode("🇳🇴", "Norway", "NO", "+47", "412 34 567"),
        CountryCode("🇩🇰", "Denmark", "DK", "+45", "32 12 34 56"),
        CountryCode("🇫🇮", "Finland", "FI", "+358", "40 1234567"),
        CountryCode("🇨🇭", "Switzerland", "CH", "+41", "78 123 45 67"),
        CountryCode("🇦🇹", "Austria", "AT", "+43", "664 123456"),
        CountryCode("🇧🇪", "Belgium", "BE", "+32", "470 12 34 56"),
        CountryCode("🇵🇱", "Poland", "PL", "+48", "512 345 678"),
        CountryCode("🇺🇦", "Ukraine", "UA", "+380", "50 123 4567"),
        CountryCode("🇬🇪", "Georgia", "GE", "+995", "555 12 34 56"),
        CountryCode("🇦🇲", "Armenia", "AM", "+374", "77 123456"),
        CountryCode("🇦🇿", "Azerbaijan", "AZ", "+994", "50 123 45 67"),
        CountryCode("🇮🇶", "Iraq", "IQ", "+964", "770 123 4567"),
        CountryCode("🇸🇦", "Saudi Arabia", "SA", "+966", "50 123 4567"),
        CountryCode("🇶🇦", "Qatar", "QA", "+974", "5012 3456"),
        CountryCode("🇰🇼", "Kuwait", "KW", "+965", "5001 2345"),
        CountryCode("🇴🇲", "Oman", "OM", "+968", "9212 3456"),
        CountryCode("🇪🇬", "Egypt", "EG", "+20", "10 1234 5678"),
        CountryCode("🇵🇰", "Pakistan", "PK", "+92", "301 2345678"),
        CountryCode("🇦🇫", "Afghanistan", "AF", "+93", "70 123 4567"),
        CountryCode("🇨🇳", "China", "CN", "+86", "138 0013 8000"),
        CountryCode("🇯🇵", "Japan", "JP", "+81", "90 1234 5678"),
        CountryCode("🇰🇷", "South Korea", "KR", "+82", "10 1234 5678"),
        CountryCode("🇸🇬", "Singapore", "SG", "+65", "8123 4567"),
        CountryCode("🇲🇾", "Malaysia", "MY", "+60", "12 345 6789"),
        CountryCode("🇮🇩", "Indonesia", "ID", "+62", "812 3456 7890"),
        CountryCode("🇵🇭", "Philippines", "PH", "+63", "917 123 4567"),
        CountryCode("🇹🇭", "Thailand", "TH", "+66", "81 234 5678"),
        CountryCode("🇻🇳", "Vietnam", "VN", "+84", "91 234 56 78"),
        CountryCode("🇧🇷", "Brazil", "BR", "+55", "11 91234 5678"),
        CountryCode("🇲🇽", "Mexico", "MX", "+52", "55 1234 5678"),
        CountryCode("🇦🇷", "Argentina", "AR", "+54", "9 11 2345 6789"),
        CountryCode("🇿🇦", "South Africa", "ZA", "+27", "71 123 4567"),
        CountryCode("🇳🇬", "Nigeria", "NG", "+234", "802 123 4567"),
        CountryCode("🇳🇿", "New Zealand", "NZ", "+64", "21 123 4567"),
    )

    val DEFAULT: CountryCode = ALL.first()

    private val BY_DIAL_DESC: List<CountryCode> = ALL.sortedByDescending { it.dialCode.length }

    /**
     * Normalizes a selected [dialCode] and [localNumber] into strict E.164 format.
     * Strips whitespace, dashes, parentheses, and accidental leading `0`s on the local part.
     */
    fun normalizeToE164(dialCode: String, localNumber: String): String {
        val cleanDialDigits = dialCode.filter(Char::isDigit)
        if (cleanDialDigits.isEmpty()) return ""
        val cleanLocal = localNumber.filter(Char::isDigit).trimStart('0')
        if (cleanLocal.isEmpty()) return ""
        return "+$cleanDialDigits$cleanLocal"
    }

    /**
     * When a user pastes a full international number starting with `+`, detects the longest
     * matching country dial code and returns `(country, localNumberDigits)`.
     */
    fun splitInternationalNumber(raw: String): Pair<CountryCode, String>? {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("+")) return null
        val compact = "+" + trimmed.drop(1).filter(Char::isDigit)
        if (compact.length < 3) return null
        val match = BY_DIAL_DESC.firstOrNull { compact.startsWith(it.dialCode) } ?: return null
        val local = compact.removePrefix(match.dialCode).trimStart('0')
        return match to local
    }

    /** Filters countries by name, ISO code, or dial code (with or without leading `+`). */
    fun search(query: String): List<CountryCode> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return ALL
        val qDigits = q.filter(Char::isDigit)
        return ALL.filter { c ->
            c.name.lowercase().contains(q) ||
                c.isoCode.lowercase() == q ||
                c.dialCode.contains(q) ||
                (qDigits.isNotEmpty() && c.dialCode.drop(1).startsWith(qDigits))
        }
    }
}

object ApiCredentialsValidator {
    private val HEX_32_REGEX = Regex("^[0-9a-fA-F]{32}$")

    fun parseAndValidate(apiIdText: String, apiHashText: String): Result<Pair<Int, String>> {
        val idDigits = apiIdText.trim()
        val id = idDigits.toIntOrNull()
        if (id == null || id <= 0) {
            return Result.failure(IllegalArgumentException("Enter a valid positive numeric API ID."))
        }
        val hash = apiHashText.trim().lowercase()
        if (!HEX_32_REGEX.matches(hash)) {
            return Result.failure(
                IllegalArgumentException("API Hash must be a 32-character hexadecimal string."),
            )
        }
        return Result.success(id to hash)
    }
}
