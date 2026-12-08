package com.spendchecker.core.parsing

import com.spendchecker.core.model.NormalizedMerchant
import com.spendchecker.core.model.ParsedTxn
import com.spendchecker.core.model.RawSms

/** Stages 1–3 glued together. The raw SMS is not part of either result. */
sealed interface PipelineResult {
    data class Dropped(val reason: FilterDecision) : PipelineResult
    data object Unparsed : PipelineResult
    data class Extracted(val txn: ParsedTxn, val merchant: NormalizedMerchant, val templateId: String) : PipelineResult
}

class SmsPipeline(
    private val filter: SmsFilter = SmsFilter(),
    private val parser: SmsParser = SmsParser(),
    private val normalizer: MerchantNormalizer = MerchantNormalizer(),
) {
    fun process(sms: RawSms): PipelineResult {
        val decision = filter.classify(sms)
        if (decision != FilterDecision.TRANSACTION) return PipelineResult.Dropped(decision)
        val parsed = parser.parseWithTemplate(sms) ?: return PipelineResult.Unparsed
        return PipelineResult.Extracted(parsed.txn, normalizer.normalize(parsed.txn.rawMerchant, parsed.txn.direction, parsed.txn.instrument), parsed.templateId)
    }
}
