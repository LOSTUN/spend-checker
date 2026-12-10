package com.spendchecker.core.parsing

import com.spendchecker.core.model.Masking
import com.spendchecker.core.model.Money
import com.spendchecker.core.model.ParsedTxn
import com.spendchecker.core.model.RawSms

/**
 * Stage 2: extracts amount, direction, account last-4, date and raw merchant using
 * per-bank templates, then generic fallbacks. Returns null when nothing matches.
 * The SMS body is not retained anywhere in the result.
 */
class SmsParser(
    private val dateParser: SmsDateParser = SmsDateParser(),
    private val templates: List<BankTemplate> = BankTemplates.ALL,
    private val generic: List<BankTemplate> = BankTemplates.GENERIC,
) {

    /** Result plus which template matched (useful for eval and debugging without logging the SMS). */
    data class Result(val txn: ParsedTxn, val templateId: String)

    fun parse(sms: RawSms): ParsedTxn? = parseWithTemplate(sms)?.txn

    fun parseWithTemplate(sms: RawSms): Result? {
        val sender = SenderId.parse(sms.sender) ?: return null
        val bankCode = BankRegistry.bankCodeFor(sender.header) ?: return null
        val body = sms.body.replace("\r\n", "\n")

        for (template in templates) {
            if (template.bankCode != bankCode) continue
            val match = template.pattern.find(body) ?: continue
            build(match, template, bankCode, sms, body)?.let { return Result(it, template.id) }
        }
        for (template in generic) {
            val match = template.pattern.find(body) ?: continue
            build(match, template, bankCode, sms, body)?.let { return Result(it, template.id) }
        }
        return null
    }

    private fun build(match: MatchResult, template: BankTemplate, bankCode: String, sms: RawSms, body: String): ParsedTxn? {
        val groups = match.groups
        val amountText = group(groups, "amt") ?: group(groups, "amt2") ?: return null
        val amount = Money.parseToPaise(amountText) ?: return null
        val named = group(groups, "merchant")?.trim()?.takeIf { it.isNotEmpty() }
        val merchant = named ?: template.fixedMerchant
        return ParsedTxn(
            amountPaise = amount,
            direction = template.direction,
            instrument = template.instrument,
            accountLast4 = Masking.last4(group(groups, "acct")),
            bankCode = bankCode,
            senderId = sms.sender.trim().uppercase(),
            rawMerchant = merchant,
            occurredAtMillis = dateParser.occurredAt(group(groups, "date"), sms.receivedAtMillis),
            receivedAtMillis = sms.receivedAtMillis,
            mode = PaymentModeDetector.detect(template.instrument, body),
            payeeId = PaymentModeDetector.payeeId(merchant, fixed = named == null),
        )
    }

    private fun group(groups: MatchGroupCollection, name: String): String? =
        try {
            (groups as MatchNamedGroupCollection)[name]?.value
        } catch (_: IllegalArgumentException) {
            null // group name not present in this pattern
        }
}
