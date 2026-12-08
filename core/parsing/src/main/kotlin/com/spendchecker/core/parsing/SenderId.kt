package com.spendchecker.core.parsing

/**
 * Indian DLT sender ids look like `AX-HDFCBK`, `VM-SBIUPI-S`, `JD-ICICIT-T`:
 * 2-letter operator/circle prefix, 6-char header, optional 1-letter type suffix
 * (S = service, T = transactional, P = promotional, G = government).
 */
data class SenderId(val prefix: String, val header: String, val suffix: String?) {
    val isPromotional: Boolean get() = suffix == "P"

    companion object {
        private val DLT = Regex("""^([A-Z]{2})-([A-Z0-9]{3,8})(?:-([SPTG]))?$""")

        fun parse(sender: String): SenderId? {
            val m = DLT.matchEntire(sender.trim().uppercase()) ?: return null
            return SenderId(m.groupValues[1], m.groupValues[2], m.groupValues[3].ifEmpty { null })
        }
    }
}

/** Maps DLT headers to our internal bank codes. Extend when adding a bank. */
object BankRegistry {
    private val HEADERS: Map<String, String> = mapOf(
        "HDFCBK" to "HDFC",
        "ICICIB" to "ICICI", "ICICIT" to "ICICI",
        "SBIINB" to "SBI", "SBIUPI" to "SBI", "ATMSBI" to "SBI", "SBICRD" to "SBI", "CBSSBI" to "SBI", "SBIBNK" to "SBI",
        "BOBSMS" to "BOB", "BOBTXN" to "BOB", "BOBCRD" to "BOB",
        "AXISBK" to "AXIS", "AXISCC" to "AXIS",
        "KOTAKB" to "KOTAK",
        "IDFCFB" to "IDFC",
        "YESBNK" to "YES",
        "INDUSB" to "INDUSIND", "INDUSL" to "INDUSIND",
    )

    fun bankCodeFor(header: String): String? = HEADERS[header.uppercase()]

    val supportedBanks: Set<String> get() = HEADERS.values.toSet()
}
