package com.spendchecker.core.parsing

import com.spendchecker.core.model.Instrument
import com.spendchecker.core.model.Masking
import com.spendchecker.core.model.PaymentMode

/**
 * Works out how a payment was made from the template's instrument plus the wording of the SMS
 * ("Credit Card", "BLOCK CC 1234", "debit card", "NEFT"). Pure function: the SMS text is not kept.
 */
object PaymentModeDetector {

    fun detect(instrument: Instrument, body: String): PaymentMode {
        val t = body.lowercase()
        val cardWords = instrument == Instrument.CARD || CARD.containsMatchIn(t)
        return when {
            ATM.containsMatchIn(t) -> PaymentMode.ATM_CASH
            cardWords && CREDIT_CARD.containsMatchIn(t) -> PaymentMode.CREDIT_CARD
            cardWords && DEBIT_CARD.containsMatchIn(t) -> PaymentMode.DEBIT_CARD
            AUTOPAY.containsMatchIn(t) -> PaymentMode.AUTOPAY
            instrument == Instrument.CARD -> PaymentMode.CARD
            instrument == Instrument.UPI || UPI.containsMatchIn(t) -> PaymentMode.UPI
            NET_BANKING.containsMatchIn(t) -> PaymentMode.NET_BANKING
            else -> PaymentMode.OTHER
        }
    }

    /**
     * The payee exactly as the bank wrote it, for the details screen: a UPI id is kept whole (the user asked
     * to see full ids, phone numbers included); other text has ref numbers masked. Null for layouts that never
     * name a payee ([fixed] = the template's stand-in label like "Bank transfer").
     */
    fun payeeId(rawMerchant: String?, fixed: Boolean): String? {
        if (fixed || rawMerchant.isNullOrBlank()) return null
        VPA.find(rawMerchant)?.let { return it.value }
        PHONE_PAYER.matchEntire(rawMerchant.trim())?.let { m -> return "${m.groupValues[1]}@${m.groupValues[2]}" }
        return Masking.maskDigits(rawMerchant.trim().replace(Regex("""\s+"""), " ")).take(MAX_LEN)
    }

    private const val MAX_LEN = 60
    private val CARD = Regex("""\bcard\b""")
    private val CREDIT_CARD = Regex("""credit\s*card|\bcc\b|credit limit|avl\.? ?(?:cr\.? )?l(?:i)?mi?t|available limit|credited to your card|towards your card""")
    private val DEBIT_CARD = Regex("""debit\s*card|\bdc\b""")
    private val ATM = Regex("""\batm\b|cash withdrawal|withdrawn at""")
    private val AUTOPAY = Regex("""auto\s*pay|e-?mandate|\bnach\b|standing instruction|\bsi\b""")
    private val UPI = Regex("""\bupi\b|[a-z0-9._-]+@[a-z]{2,}""")
    private val NET_BANKING = Regex("""\bneft\b|\bimps\b|\brtgs\b|net\s*banking|netbanking|internet banking""")
    private val VPA = Regex("""[A-Za-z0-9._-]+@[A-Za-z]{2,}""")
    private val PHONE_PAYER = Regex("""(\+?\d{10,12})_([A-Za-z]+)""")
}
