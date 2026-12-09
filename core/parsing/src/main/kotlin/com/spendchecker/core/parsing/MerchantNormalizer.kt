package com.spendchecker.core.parsing

import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Instrument
import com.spendchecker.core.model.NormalizedMerchant
import java.security.MessageDigest

/**
 * Stage 3: turns bank-written payee text into a stable key + display name.
 *   "UPI-SWIGGY-9876@ybl"          -> swiggy / Swiggy
 *   "UPI/P2M/412345678907/NETFLIX" -> netflix / Netflix
 *   "NEFT Cr-ACME TECH PVT LTD"    -> acme tech / Acme Tech
 *   "RAZ*Swiggy  Bangalore  IND"   -> swiggy / Swiggy
 *   "9876543210@ybl"               -> p2p:<hash> / UPI transfer   (a phone number = a person)
 *   "RAVI MEHTA" (credit, not card) -> p2p:<hash> / Ravi Mehta     (money from a person)
 *   "q123456789@ybl"               -> upi:q123456789@ybl / UPI payment   (a shop's QR code: no name)
 *   "anandsweets.6313@hdfcbank"    -> anandsweets / Anandsweets
 *   "govindmedicalstores@ybl"      -> govind medical stores / Govind Medical Stores
 */
class MerchantNormalizer(private val aliases: List<Pair<String, String>> = DEFAULT_ALIASES) {

    /**
     * [direction] and [instrument] let credits from a person's name ("by RAVI MEHTA") become a per-person
     * transfer. Card credits are refunds from shops, and debits to a bare name are too often shops to guess.
     */
    fun normalize(raw: String?, direction: Direction? = null, instrument: Instrument? = null): NormalizedMerchant {
        if (raw.isNullOrBlank()) return UNKNOWN
        var text = raw.trim()
        FIXED[text.lowercase()]?.let { return it }
        if (MASKED_ACCOUNT.matches(text)) return BANK_TRANSFER
        if (PHONE_PAYER.matches(text)) return person(text.filter(Char::isDigit))  // "9876543210_ybl"

        val vpa = VPA.find(text)
        vpa?.let { m -> classifyVpa(m.groupValues[1], m.groupValues[2])?.let { return it }; text = m.groupValues[1] }

        text = GATEWAY.replace(text, " ")
        text = PREFIXES.replace(text, " ")
        text = text.replace(Regex("""[^A-Za-z& ]"""), " ")  // drop digits, punctuation, ref numbers
        var words = text.lowercase().split(' ').filter { it.isNotBlank() }
        // "M/S THEOBROMA FOODS": M/S (Messrs) is not part of the name
        if (words.size > 2 && words[0] == "m" && words[1] == "s") words = words.drop(2)
        // card networks cut names at ~22 characters, mid-word: "EFFINGUT BREWERIES   S" -> drop the stray last
        // letter. Short texts keep it: "PRIYA S" is a person's initial.
        if (vpa == null && raw.trim().length >= 20 && words.size >= 2 && words.last().length == 1 && words.last() != "&") words = words.dropLast(1)
        // Split squashed ids last, so the splitter only ever adds spaces: "govindmedicalstores" -> govind medical stores
        val meaningful = words.filterNot { it in NOISE_WORDS }.ifEmpty { words }.flatMap { WordSplitter.split(it).split(' ') }
        val cleaned = meaningful.joinToString(" ")

        if (cleaned.isBlank() || cleaned.replace(" ", "").length < 2) return P2P_UPI

        aliasFor(cleaned)?.let { return NormalizedMerchant(it.lowercase(), it) }
        val display = cleaned.split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
        if (direction == Direction.CREDIT && instrument != Instrument.CARD && looksLikePersonName(words, raw)) {
            return NormalizedMerchant(personKey(cleaned), display)
        }
        return NormalizedMerchant(cleaned, display)
    }

    /**
     * 2-5 plain words, none of them a business word: "R VIJAY KUMAR", "Priya S". The raw text must be
     * written as a name too: a lowercase id with digits or an underscore ("supermoney1_yes") is an app's
     * payer id, not a person.
     */
    private fun looksLikePersonName(words: List<String>, raw: String): Boolean =
        words.size in 2..5 && words.all { w -> w.all(Char::isLetter) } && !looksLikeId(raw) &&
            !COMPANY_WORDS.containsMatchIn(raw.lowercase())

    private fun looksLikeId(raw: String) = '_' in raw || (raw.any(Char::isDigit) && raw == raw.lowercase())

    private fun person(id: String) = NormalizedMerchant(personKey(id), P2P_DISPLAY)

    /**
     * A UPI id names a person, a shop's QR sticker, or a shop. Returns null when the user part should be
     * cleaned like any other merchant text ("swiggy@icici", "anandsweets.6313@hdfcbank").
     */
    private fun classifyVpa(user: String, handle: String): NormalizedMerchant? {
        val u = user.lowercase()
        val digits = u.count(Char::isDigit)
        if (PHONE.matches(u)) return person(u)
        if (aliasFor(u.replace(Regex("""[^a-z]"""), " ").trim().replace(Regex("""\s+"""), " ")) != null) return null
        if (QR_CODE.containsMatchIn(u) || (digits == u.length) || (digits >= 6 && GATEWAY_SUFFIX.find(u) == null && !SHOP_ID.matches(u))) {
            return NormalizedMerchant("upi:$u@${handle.lowercase()}", UPI_PAYMENT_DISPLAY)
        }
        if (SHOP_ID.matches(u) || GATEWAY_SUFFIX.containsMatchIn(u) || BUSINESS_HINT.containsMatchIn(u)) return null
        if (handle.lowercase() in PERSONAL_HANDLES) return person("$u@${handle.lowercase()}")  // "ravi.k92@oksbi": a person's id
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

        /** Keys starting with this are one person (phone number, UPI id or name, hashed so none is stored). */
        const val P2P_KEY_PREFIX = "p2p:"
        const val P2P_DISPLAY = "UPI transfer"

        val UNKNOWN = NormalizedMerchant("unknown", "Unknown")
        /** A UPI transfer whose payee can't be told apart from others. */
        val P2P_UPI = NormalizedMerchant("upi transfer", P2P_DISPLAY)

        /** Same person -> same key, so a "fix a category" on one payee (say, a vendor paid by personal UPI) sticks to them only. */
        fun personKey(id: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(id.trim().lowercase().toByteArray())
            return P2P_KEY_PREFIX + digest.take(6).joinToString("") { "%02x".format(it) }
        }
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
        /** BOB credits name the payer as "<phone>_<handle>". */
        private val PHONE_PAYER = Regex("""(\+?91)?[6-9]\d{9}_[A-Za-z]+""")
        /** Words that make a payer name a company (salary, refunds) rather than a person. */
        private val COMPANY_WORDS = Regex(
            """\b(pvt|private|ltd|limited|llp|inc|corp|corporation|company|co|technologies|technology|tech|solutions|""" +
                """services|systems|software|labs|enterprises?|traders|industries|india|bank|finance|financial|capital|""" +
                """securities|insurance|salary|payroll|interest|dividend|refund|cashback|reversal|foods?|cafe|restaurant|stores?|""" +
                """mart|hotel|hospitality|global|international|trust|foundation|school|college|hospital)\b""",
        )
        /** QR sticker / terminal codes issued by PhonePe, Paytm, BharatPe, HDFC Vyapar and others. */
        private val QR_CODE = Regex("""^(q\d|paytmqr|bharatpe|vyapar\.|paytm\.[sd]|paytm-\d|ombk|yespay\.)""")
        /** "shopname.12345678" (HDFC SmartHub merchant ids). */
        private val SHOP_ID = Regex("""[a-z]{3,}\.\d{4,}""")
        /** Payment-gateway sub-merchant ids: "netflix2.payu", "blinkit.rzp", "spotify.bdsi". */
        private val GATEWAY_SUFFIX = Regex("""\.(rzp|payu|bdsi|bdpg|hypg|hyperpg|esbz|cfp|eazypay|razorpay|cashfree)\b""")
        private val BUSINESS_HINT = Regex(
            """(store|shop|mart|medical|pharma|cafe|restaurant|foods|hotel|traders|enterprise|services|llp|ltd|pvt|""" +
                """recharge|bill|bbps|metro|parking|fuel|petrol|govt|treasury|""" +
                // money companies send you: "acme.payroll@icici" is an employer, not a friend
                """salary|payroll|refund|cashback|dividend)""",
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
            "rzp", "payu", "bdsi", "bdpg", "hypg", "hyperpg", "esbz", "cfp", "eazypay", "cf",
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
            "theobroma" to "Theobroma", "sonyliv" to "SonyLIV", "yatra" to "Yatra", "zara" to "Zara", "gokhana" to "GoKhana",
            "snabbit" to "Snabbit", "drinkprime" to "DrinkPrime", "eternal" to "Eternal",
            "mybmtc" to "BMTC", "bmtc" to "BMTC", "ncrtc" to "Namo Bharat", "upgovt" to "UP Govt treasury",
            "gpay utility" to "Google Pay recharge", "gpay insurance" to "Google Pay insurance", "bbpsbp" to "BBPS bill payment",
            "bobcreditcards" to BankTemplates.CARD_BILL_PAYMENT,
            "sbi atm" to "ATM withdrawal", "atm" to "ATM withdrawal",
        )
    }
}
