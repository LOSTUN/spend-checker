package com.spendchecker.core.parsing

import com.spendchecker.core.model.RawSms

/** Why an SMS was kept or dropped. Only [TRANSACTION] continues down the pipeline. */
enum class FilterDecision {
    TRANSACTION,
    NOT_DLT_SENDER,      // personal number or unknown short code
    PROMOTIONAL,         // -P sender or marketing wording
    OTP,
    NOT_COMPLETED,       // future mandate, collect request, failed/declined, bill due
    NO_TRANSACTION_SIGNAL,
}

/**
 * Stage 1: decides whether an SMS is a completed bank/card/UPI transaction.
 * Cheap keyword logic only — the parser does the real extraction.
 */
class SmsFilter {

    fun classify(sms: RawSms): FilterDecision {
        val sender = SenderId.parse(sms.sender) ?: return FilterDecision.NOT_DLT_SENDER
        val body = sms.body
        if (OTP.containsMatchIn(body)) return FilterDecision.OTP
        if (sender.isPromotional || PROMO.containsMatchIn(body)) return FilterDecision.PROMOTIONAL
        if (NOT_COMPLETED.containsMatchIn(body)) return FilterDecision.NOT_COMPLETED
        if (!AMOUNT.containsMatchIn(body) || !MONEY_MOVED.containsMatchIn(body)) {
            return FilterDecision.NO_TRANSACTION_SIGNAL
        }
        return FilterDecision.TRANSACTION
    }

    fun isTransaction(sms: RawSms): Boolean = classify(sms) == FilterDecision.TRANSACTION

    private companion object {
        val OTP = Regex("""\b(OTP|one[ -]time password|verification code)\b""", RegexOption.IGNORE_CASE)
        val PROMO = Regex(
            """\b(pre-?approved|apply now|offer|limited period|congratulations|you have won|loan of up to|""" +
                """loan up to|upgrade your card|eligible for)\b""",
            RegexOption.IGNORE_CASE,
        )
        val NOT_COMPLETED = Regex(
            """\b(will be debited|will be auto-?debited|has requested|requested money|collect request|""" +
                """failed|declined|unsuccessful|reversed|amt due|amount due|min(imum)? amt|due by|due on|""" +
                """statement)\b""",
            RegexOption.IGNORE_CASE,
        )
        val AMOUNT = Regex("""(Rs\.?|INR|₹)\s*[\d,]+|\bby\s+[\d,]+(\.\d{1,2})?\b""", RegexOption.IGNORE_CASE)
        val MONEY_MOVED = Regex(
            """\b(debited|credited|spent|sent|paid|withdrawn|deposited|received|purchase)\b""",
            RegexOption.IGNORE_CASE,
        )
    }
}
