package com.spendchecker.core.model

/** Money moving out of (DEBIT) or into (CREDIT) the user's account. */
enum class Direction { DEBIT, CREDIT }

/** What the transaction was made with. */
enum class Instrument { ACCOUNT, CARD, UPI, WALLET }

/** How the money moved, as shown to the user. [CARD] = a card whose SMS doesn't say credit or debit. */
enum class PaymentMode(val label: String) {
    CREDIT_CARD("Credit card"), DEBIT_CARD("Debit card"), CARD("Card"), UPI("UPI"),
    NET_BANKING("Net banking"), ATM_CASH("ATM / cash"), AUTOPAY("AutoPay"), OTHER("Bank account"),
}

/** Where a transaction's category came from (cheapest first). */
/** LEARNED = similar to a shop the user fixed, or the small learned layer (see PersonalLearner). */
enum class CategorySource { USER, DICTIONARY, MODEL, NONE, LEARNED }

/**
 * An SMS as read from the inbox or receiver. Lives in memory only: it is never
 * persisted and must never be logged ([toString] hides the body).
 */
class RawSms(
    val sender: String,
    val body: String,
    val receivedAtMillis: Long,
) {
    override fun toString(): String = "RawSms(sender=$sender, bodyLength=${body.length}, receivedAt=$receivedAtMillis)"
}

/**
 * The fields extracted from a transaction SMS by the parser.
 * [rawMerchant] is the merchant/payee text as written by the bank (masked before storage).
 * [occurredAtMillis] is the date printed in the SMS when present, else the receive time.
 */
data class ParsedTxn(
    val amountPaise: Long,
    val direction: Direction,
    val instrument: Instrument,
    val accountLast4: String?,
    val bankCode: String,
    val senderId: String,
    val rawMerchant: String?,
    val occurredAtMillis: Long,
    val receivedAtMillis: Long,
    val mode: PaymentMode = PaymentMode.OTHER,
    /** The payee as the bank wrote it (UPI id or card merchant text), ref numbers masked. Null if the SMS names none. */
    val payeeId: String? = null,
) {
    init {
        require(amountPaise > 0) { "amount must be positive" }
        require(accountLast4 == null || accountLast4.length in 1..4) { "only last 4 digits may be kept" }
    }
}

/** A merchant after normalisation: [key] is the stable lookup key, [display] is what the UI shows. */
data class NormalizedMerchant(val key: String, val display: String)
