package com.spendchecker.core.model

/** Money moving out of (DEBIT) or into (CREDIT) the user's account. */
enum class Direction { DEBIT, CREDIT }

/** What the transaction was made with. */
enum class Instrument { ACCOUNT, CARD, UPI, WALLET }

/** Where a transaction's category came from (cheapest first). */
enum class CategorySource { USER, DICTIONARY, MODEL, NONE }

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
) {
    init {
        require(amountPaise > 0) { "amount must be positive" }
        require(accountLast4 == null || accountLast4.length in 1..4) { "only last 4 digits may be kept" }
    }
}

/** A merchant after normalisation: [key] is the stable lookup key, [display] is what the UI shows. */
data class NormalizedMerchant(val key: String, val display: String)
