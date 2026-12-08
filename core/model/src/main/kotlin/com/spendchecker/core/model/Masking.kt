package com.spendchecker.core.model

/**
 * Privacy helpers. Anything that might be logged or stored outside the extracted
 * fields goes through here first.
 */
object Masking {

    private val LONG_DIGIT_RUN = Regex("""\d{5,}""")
    private val VPA = Regex("""[A-Za-z0-9._-]+@[A-Za-z]{2,}""")
    private val PHONE = Regex("""(?:\+?91[\s-]?)?[6-9]\d{9}""")

    /** Keeps only the last 4 digits of an account/card number ("XX1234", "4321") or null if none. */
    fun last4(accountText: String?): String? {
        val digits = accountText?.filter(Char::isDigit) ?: return null
        if (digits.isEmpty()) return null
        return digits.takeLast(4)
    }

    /** Replaces every run of 5+ digits (account numbers, phone numbers, ref ids) with 'X's of the same length. */
    fun maskDigits(text: String): String = LONG_DIGIT_RUN.replace(text) { "X".repeat(it.value.length) }

    /** Masks the user part of UPI ids: "rahul.k@okhdfc" -> "***@okhdfc". */
    fun maskVpa(text: String): String = VPA.replace(text) { "***@" + it.value.substringAfter('@') }

    /**
     * Full scrub for anything that might end up in Logcat: phone numbers, UPI ids and long digit runs.
     * Use [SafeLog]-style wrappers on Android; never log SMS bodies even after scrubbing.
     */
    fun scrub(text: String): String = maskDigits(maskVpa(PHONE.replace(text) { "X".repeat(it.value.length) }))
}
