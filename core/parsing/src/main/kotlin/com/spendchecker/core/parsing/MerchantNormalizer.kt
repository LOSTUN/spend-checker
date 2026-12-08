package com.spendchecker.core.parsing

import com.spendchecker.core.model.NormalizedMerchant

/**
 * Stage 3: turns bank-written payee text into a stable key + display name.
 *   "UPI-SWIGGY-9876@ybl"          -> swiggy / Swiggy
 *   "UPI/P2M/412345678907/NETFLIX" -> netflix / Netflix
 *   "NEFT Cr-ACME TECH PVT LTD"    -> acme tech / Acme Tech
 *   "RAZ*Swiggy  Bangalore  IND"   -> swiggy / Swiggy
 *   "9876543210@ybl"               -> upi transfer / UPI transfer   (a phone number = a person)
 *   "q123456789@ybl"               -> upi:q123456789@ybl / UPI payment   (a shop's QR code: no name)
 *   "anandsweets.6313@hdfcbank"    -> anandsweets / Anandsweets
 */
class MerchantNormalizer(private val aliases: List<Pair<String, String>> = DEFAULT_ALIASES) {

    fun normalize(raw: String?): NormalizedMerchant {
        if (raw.isNullOrBlank()) return UNKNOWN
        var text = raw.trim()
        FIXED[text.lowercase()]?.let { return it }
        if (MASKED_ACCOUNT.matches(text)) return BANK_TRANSFER

        val vpa = VPA.find(text)
        vpa?.let { m -> classifyVpa(m.groupValues[1], m.groupValues[2])?.let { return it }; text = m.groupValues[1] }

        text = GATEWAY.replace(text, " ")
        text = PREFIXES.replace(text, " ")
        text = text.replace(Regex("""[^A-Za-z& ]"""), " ")  // drop digits, punctuation, ref numbers
        var words = text.lowercase().split(' ').filter { it.isNotBlank() }
        // card networks cut names at ~22 characters, mid-word: "EFFINGUT BREWERIES   S" -> drop the stray last
        // letter. Short texts keep it: "PRIYA S" is a person's initial.
        if (vpa == null && raw.trim().length >= 20 && words.size >= 2 && words.last().length == 1 && words.last() != "&") words = words.dropLast(1)
        val meaningful = words.filterNot { it in NOISE_WORDS }.ifEmpty { words }
        val cleaned = meaningful.joinToString(" ")

        if (cleaned.isBlank() || cleaned.replace(" ", "").length < 2) return P2P_UPI

        aliasFor(cleaned)?.let { return NormalizedMerchant(it.lowercase(), it) }
        return NormalizedMerchant(cleaned, cleaned.split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) })
    }

    /**
     * A UPI id names a person, a shop's QR sticker, or a shop. Returns null when the user part should be
     * cleaned like any other merchant text ("swiggy@icici", "anandsweets.6313@hdfcbank").
     */
    private fun classifyVpa(user: String, handle: String): NormalizedMerchant? {
        val u = user.lowercase()
        val digits = u.count(Char::isDigit)
        if (PHONE.matches(u)) return P2P_UPI
        if (aliasFor(u.replace(Regex("""[^a-z]"""), " ").trim().replace(Regex("""\s+"""), " ")) != null) return null
        if (QR_CODE.containsMatchIn(u) || (digits == u.length) || (digits >= 6 && GATEWAY_SUFFIX.find(u) == null && !SHOP_ID.matches(u))) {
            return NormalizedMerchant("upi:$u@${handle.lowercase()}", UPI_PAYMENT_DISPLAY)
        }
        if (SHOP_ID.matches(u) || GATEWAY_SUFFIX.containsMatchIn(u) || BUSINESS_HINT.containsMatchIn(u)) return null
        if (handle.lowercase() in PERSONAL_HANDLES) return P2P_UPI  // "ravi.k92@oksbi": a person's id
        return null
    }

    private fun aliasFor(cleaned: String): String? {
        if (cleaned.isBlank()) return null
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
        const val UPI_PAYMENT_DISPLAY = "UPI payment"
        /** Keys starting with this are payments to a QR code with no shop name; only the user can name them. */
        const val QR_KEY_PREFIX = "upi:"

        val UNKNOWN = NormalizedMerchant("unknown", "Unknown")
        val P2P_UPI = NormalizedMerchant("upi transfer", "UPI transfer")
        val BANK_TRANSFER = NormalizedMerchant("bank transfer", BankTemplates.BANK_TRANSFER)
        /** A UPI payment whose SMS names no payee at all. */
        val UPI_PAYMENT = NormalizedMerchant("upi payment", UPI_PAYMENT_DISPLAY)

        /** Payee labels set by templates for layouts that never name one. */
        private val FIXED: Map<String, NormalizedMerchant> = listOf(
            BANK_TRANSFER, UPI_PAYMENT,
            NormalizedMerchant("card bill payment", BankTemplates.CARD_BILL_PAYMENT),
            NormalizedMerchant("cash deposit", BankTemplates.CASH_DEPOSIT),
            NormalizedMerchant("atm withdrawal", BankTemplates.ATM_WITHDRAWAL),
            NormalizedMerchant("fastag", "FASTag"),
            NormalizedMerchant("fastag recharge", "FASTag recharge"),
            NormalizedMerchant("debit card charges", "Debit card charges"),
            NormalizedMerchant("reversal", "Reversal"),
        ).associateBy { it.display.lowercase() }

        private val VPA = Regex("""([A-Za-z0-9._-]+)@([A-Za-z]{2,})""")
        private val MASKED_ACCOUNT = Regex("""[Xx*]{2,}\d{2,6}""")
        private val PHONE = Regex("""(\+?91)?[6-9]\d{9}""")
        /** QR sticker / terminal codes issued by PhonePe, Paytm, BharatPe, HDFC Vyapar and others. */
        private val QR_CODE = Regex("""^(q\d|paytmqr|bharatpe|vyapar\.|paytm\.[sd]|paytm-\d|ombk|yespay\.)""")
        /** "shopname.12345678" (HDFC SmartHub merchant ids). */
        private val SHOP_ID = Regex("""[a-z]{3,}\.\d{4,}""")
        /** Payment-gateway sub-merchant ids: "netflix2.payu", "blinkit.rzp", "spotify.bdsi". */
        private val GATEWAY_SUFFIX = Regex("""\.(rzp|payu|bdsi|bdpg|hypg|hyperpg|esbz|cfp|eazypay|razorpay|cashfree)\b""")
        private val BUSINESS_HINT = Regex(
            """(store|shop|mart|medical|pharma|cafe|restaurant|foods|hotel|traders|enterprise|services|llp|ltd|pvt|""" +
                """recharge|bill|bbps|metro|parking|fuel|petrol)""",
        )
        /** PSP handles individuals use. A letters-and-digits id on one of these is a person. */
        private val PERSONAL_HANDLES = setOf(
            "okaxis", "oksbi", "okicici", "okhdfcbank", "axl", "ibl", "ybl", "apl", "upi", "paytm", "ptys", "pty",
            "ptsbi", "ptaxis", "ptyes", "ptybl", "ptyesbank", "pthdfc", "jupiteraxis", "fam", "slc", "naviaxis",
            "yapl", "superyes", "barodampay", "freecharge", "pz", "axisb", "abfspay", "ikwik", "sbi", "icici",
            "kotak", "idfcbank", "hdfc", "unitype", "fbpe", "pta",
        )
        /** Card-gateway prefixes and city/country suffixes card networks append ("RAZ*Swiggy   Bangalore  IND"). */
        private val GATEWAY = Regex(
            """(?i)\b(RAZ|PYU|PAYU|CCA|BDS|RSP|CAS|PhiCom|CYBS)\*|\b(BANGALORE|BENGALURU|MUMBAI|GURGAON|GURUGRAM|NEW DELHI|DELHI|NOIDA|PUNE|HYDERABAD|CHENNAI|KAR|IND)\s*$""",
        )
        private val PREFIXES = Regex(
            """(?i)\b(UPI|P2M|P2A|NEFT|IMPS|RTGS|POS|VPA|ECOM|Cr|Dr|BIL|ONL|MMT|ACH|NACH)\b[-/ ]*""",
        )
        private val NOISE_WORDS = setOf(
            "pvt", "ltd", "private", "limited", "india", "in", "ind", "technologies", "technology", "services",
            "online", "payments", "payment", "retail", "the", "llp", "co", "corp", "inc", "www", "com",
            // card networks cut names at ~22 chars: "PRIVATE" arrives as "PR", "PRI", "PRIVA", "PRIVAT"; "LIMITED" as "LI", "LIMI"
            "pr", "pri", "priva", "privat", "pv", "lt", "li", "limi", "limit", "e",
            "bangalore", "bengaluru", "mumbai", "gurgaon", "kar",
            // payment-gateway tags in UPI ids: "netflix2.payu", "blinkit.rzp"
            "rzp", "payu", "bdsi", "bdpg", "hypg", "hyperpg", "esbz", "cfp", "eazypay",
        )

        /** needle (lowercase) -> canonical display name. Most specific first. */
        val DEFAULT_ALIASES: List<Pair<String, String>> = listOf(
            "swiggy instamart" to "Instamart", "instamart" to "Instamart", "swiggystores" to "Instamart",
            "swiggy" to "Swiggy", "bundl" to "Swiggy",
            "zomato" to "Zomato", "blinkit" to "Blinkit", "blink commerce" to "Blinkit", "grofers" to "Blinkit",
            "zepto" to "Zepto", "bigbasket" to "BigBasket", "innovative retail" to "BigBasket", "jiomart" to "JioMart",
            "amazon pay" to "Amazon", "amazon" to "Amazon", "amzn" to "Amazon",
            "flipkart" to "Flipkart", "myntra" to "Myntra", "ajio" to "Ajio", "nykaa" to "Nykaa",
            "meesho" to "Meesho", "lenskart" to "Lenskart",
            "uber" to "Uber", "ola" to "Ola", "olacabs" to "Ola", "rapido" to "Rapido",
            "irctc" to "IRCTC", "makemytrip" to "MakeMyTrip", "redbus" to "redBus", "cleartrip" to "Cleartrip",
            "netflix" to "Netflix", "spotify" to "Spotify", "hotstar" to "Disney+ Hotstar",
            "bookmyshow" to "BookMyShow", "youtube" to "YouTube", "playstore" to "Google Play",
            "airtel" to "Airtel", "jio" to "Jio", "bescom" to "BESCOM", "tata power" to "Tata Power", "tata play" to "Tata Play",
            "anthropic" to "Anthropic", "districtdining" to "District", "dmrcupi" to "Delhi Metro",
            "dominos" to "Domino's", "mcdonalds" to "McDonald's",
            "starbucks" to "Starbucks", "kfc" to "KFC",
            "apollo pharmacy" to "Apollo Pharmacy", "pharmeasy" to "PharmEasy",
            "cred club" to "CRED", "dmrc" to "Delhi Metro",
            "sbi atm" to "ATM withdrawal", "atm" to "ATM withdrawal",
        )
    }
}
