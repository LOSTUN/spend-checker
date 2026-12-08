package com.spendchecker.core.parsing

import com.spendchecker.core.model.NormalizedMerchant

/**
 * Stage 3: turns bank-written payee text into a stable key + display name.
 *   "UPI-SWIGGY-9876@ybl"          -> swiggy / Swiggy
 *   "UPI/P2M/412345678907/NETFLIX" -> netflix / Netflix
 *   "NEFT Cr-ACME TECH PVT LTD"    -> acme tech / Acme Tech
 *   "9876543210@ybl"               -> upi transfer / UPI transfer
 */
class MerchantNormalizer(private val aliases: List<Pair<String, String>> = DEFAULT_ALIASES) {

    fun normalize(raw: String?): NormalizedMerchant {
        if (raw.isNullOrBlank()) return UNKNOWN
        var text = raw.trim()

        // UPI id: keep the user part only (the handle @ybl/@okhdfc says nothing about the merchant).
        VPA.find(text)?.let { text = it.groupValues[1] }

        text = PREFIXES.replace(text, " ")
        text = text.replace(Regex("""[^A-Za-z& ]"""), " ")  // drop digits, punctuation, ref numbers
        val words = text.lowercase().split(' ').filter { it.isNotBlank() }
        val meaningful = words.filterNot { it in NOISE_WORDS }.ifEmpty { words }
        val cleaned = meaningful.joinToString(" ")

        if (cleaned.isBlank() || cleaned.replace(" ", "").length < 2) return P2P_UPI

        aliasFor(cleaned)?.let { return NormalizedMerchant(it.lowercase(), it) }
        return NormalizedMerchant(cleaned, cleaned.split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) })
    }

    private fun aliasFor(cleaned: String): String? {
        val squashed = cleaned.replace(" ", "")
        val words = cleaned.split(' ')
        // Aliases are ordered most-specific first ("swiggy instamart" before "swiggy").
        // Short needles ("ola", "atm") must match a whole word so "olaf" or "atmosphere" don't hit.
        return aliases.firstOrNull { (needle, _) ->
            val n = needle.replace(" ", "")
            when {
                needle.contains(' ') -> cleaned.startsWith(needle) || squashed.startsWith(n)
                n.length >= 5 -> squashed.startsWith(n) || words.any { it.startsWith(n) }
                else -> words.any { it == n }
            }
        }?.second
    }

    companion object {
        val UNKNOWN = NormalizedMerchant("unknown", "Unknown")
        val P2P_UPI = NormalizedMerchant("upi transfer", "UPI transfer")

        private val VPA = Regex("""([A-Za-z0-9._-]+)@[A-Za-z]{2,}""")
        private val PREFIXES = Regex(
            """(?i)\b(UPI|P2M|P2A|NEFT|IMPS|RTGS|POS|VPA|ECOM|Cr|Dr|BIL|ONL|MMT|ACH|NACH)\b[-/ ]*""",
        )
        private val NOISE_WORDS = setOf(
            "pvt", "ltd", "private", "limited", "india", "in", "technologies", "technology", "services",
            "online", "payments", "payment", "retail", "the", "llp", "co", "corp", "inc", "www", "com",
        )

        /** needle (lowercase) -> canonical display name. Most specific first. */
        val DEFAULT_ALIASES: List<Pair<String, String>> = listOf(
            "swiggy instamart" to "Instamart", "instamart" to "Instamart",
            "swiggy" to "Swiggy", "bundl" to "Swiggy",
            "zomato" to "Zomato", "blinkit" to "Blinkit", "grofers" to "Blinkit", "zepto" to "Zepto",
            "bigbasket" to "BigBasket", "jiomart" to "JioMart",
            "amazon pay" to "Amazon", "amazon" to "Amazon", "amzn" to "Amazon",
            "flipkart" to "Flipkart", "myntra" to "Myntra", "ajio" to "Ajio", "nykaa" to "Nykaa",
            "meesho" to "Meesho", "lenskart" to "Lenskart",
            "uber" to "Uber", "ola" to "Ola", "olacabs" to "Ola", "rapido" to "Rapido",
            "irctc" to "IRCTC", "makemytrip" to "MakeMyTrip", "redbus" to "redBus",
            "netflix" to "Netflix", "spotify" to "Spotify", "hotstar" to "Disney+ Hotstar",
            "bookmyshow" to "BookMyShow", "youtube" to "YouTube",
            "airtel" to "Airtel", "jio" to "Jio", "bescom" to "BESCOM", "tata power" to "Tata Power",
            "dominos" to "Domino's", "mcdonalds" to "McDonald's", "starbucks" to "Starbucks", "kfc" to "KFC",
            "apollo pharmacy" to "Apollo Pharmacy", "pharmeasy" to "PharmEasy",
            "sbi atm" to "ATM withdrawal", "atm" to "ATM withdrawal",
        )
    }
}
