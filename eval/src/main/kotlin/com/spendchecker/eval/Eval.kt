package com.spendchecker.eval

import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.model.Money
import com.spendchecker.core.model.RawSms
import com.spendchecker.core.parsing.PipelineResult
import com.spendchecker.core.parsing.SmsPipeline
import java.security.MessageDigest

/**
 * One labelled row of eval/data/labelled.csv.
 * Columns: id, sender, sms_text_masked, is_txn, amount, direction, merchant, category, source
 * (CLAUDE.md's six columns plus `id` for the locked split, `sender` for the filter/parser,
 * and `source` = synthetic|real).
 */
data class LabelledSms(
    val id: String, val sender: String, val text: String, val isTxn: Boolean,
    val amountPaise: Long?, val direction: String?, val merchant: String?, val category: String?,
    val synthetic: Boolean = false,
) {
    companion object {
        fun from(row: Map<String, String>) = LabelledSms(
            id = row.getValue("id"), sender = row.getValue("sender"), text = row.getValue("sms_text_masked"),
            isTxn = row.getValue("is_txn").trim().lowercase() in setOf("1", "true", "yes"),
            amountPaise = row["amount"]?.takeIf { it.isNotBlank() }?.let { Money.parseToPaise(it) },
            direction = row["direction"]?.trim()?.uppercase()?.ifBlank { null },
            merchant = row["merchant"]?.trim()?.ifBlank { null },
            category = row["category"]?.trim()?.ifBlank { null },
            synthetic = row["source"]?.trim() == "synthetic",
        )
    }
}

/** Deterministic 80/20 split by id hash: a row never moves between train and test. */
object Split {
    fun isTest(id: String): Boolean = sha256(id)[0].toInt().and(0xff) % 5 == 0
    fun fingerprint(rows: List<LabelledSms>): String =
        rows.sortedBy { it.id }.joinToString("\n") { "${it.id}|${it.sender}|${it.text}|${it.isTxn}|${it.amountPaise}|${it.direction}|${it.merchant}|${it.category}" }
            .let { sha256(it).joinToString("") { b -> "%02x".format(b) } }
    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
}

data class Ratio(val hit: Int, val total: Int) {
    val value: Double? get() = if (total == 0) null else hit.toDouble() / total
    override fun toString() = value?.let { "%.1f%% (%d/%d)".format(it * 100, hit, total) } ?: "n/a"
}

data class Report(
    val rows: Int,
    val filterPrecision: Ratio, val filterRecall: Ratio,
    val parseExact: Ratio, val merchantMatch: Ratio,
    val categoryDictionary: Ratio, val categoryModel: Ratio, val categoryEndToEnd: Ratio,
    val avgMicrosPerSms: Double,
)

class Evaluator(
    private val pipeline: SmsPipeline,
    private val dictionaryOnly: Categorizer,
    private val withModel: Categorizer?,
) {
    fun run(rows: List<LabelledSms>): Report {
        var tp = 0; var fp = 0; var fn = 0
        var parseHit = 0; var parseTotal = 0
        var merchantHit = 0; var merchantTotal = 0
        var dictHit = 0; var modelHit = 0; var e2eHit = 0; var catTotal = 0
        val start = System.nanoTime()

        for (row in rows) {
            val result = pipeline.process(RawSms(row.sender, row.text, 0L))
            val predictedTxn = result !is PipelineResult.Dropped
            when {
                predictedTxn && row.isTxn -> tp++
                predictedTxn && !row.isTxn -> fp++
                !predictedTxn && row.isTxn -> fn++
            }
            if (!row.isTxn) continue
            val extracted = result as? PipelineResult.Extracted
            parseTotal++
            if (extracted != null && extracted.txn.amountPaise == row.amountPaise && extracted.txn.direction.name == row.direction) parseHit++
            if (row.merchant != null) {
                merchantTotal++
                if (extracted != null && extracted.merchant.display.equals(row.merchant, ignoreCase = true)) merchantHit++
            }
            if (row.category != null) {
                catTotal++
                // Both columns use the parsed merchant; a parse miss counts as a category miss.
                if (extracted != null) {
                    val d = dictionaryOnly.categorize(extracted.merchant.key, extracted.merchant.display, extracted.txn.direction)
                    if (d.categoryId == row.category) dictHit++
                    val m = (withModel ?: dictionaryOnly).categorize(extracted.merchant.key, extracted.merchant.display, extracted.txn.direction)
                    if (withModel != null && m.categoryId == row.category) modelHit++
                    if (m.categoryId == row.category) e2eHit++
                }
            }
        }
        val elapsedMicros = (System.nanoTime() - start) / 1000.0
        return Report(
            rows = rows.size,
            filterPrecision = Ratio(tp, tp + fp), filterRecall = Ratio(tp, tp + fn),
            parseExact = Ratio(parseHit, parseTotal), merchantMatch = Ratio(merchantHit, merchantTotal),
            categoryDictionary = Ratio(dictHit, catTotal),
            categoryModel = if (withModel == null) Ratio(0, 0) else Ratio(modelHit, catTotal),
            categoryEndToEnd = Ratio(e2eHit, catTotal),
            avgMicrosPerSms = if (rows.isEmpty()) 0.0 else elapsedMicros / rows.size,
        )
    }
}

fun Report.format(title: String): String = """
    |== $title ($rows SMS) ==
    |Filter precision       : $filterPrecision
    |Filter recall          : $filterRecall
    |Parse exact-match      : $parseExact
    |Merchant match         : $merchantMatch
    |Category (dictionary)  : $categoryDictionary
    |Category (model only)  : $categoryModel
    |Category (end-to-end)  : $categoryEndToEnd
    |Avg time per SMS       : ${"%.0f".format(avgMicrosPerSms)} µs (filter+parse+normalise+categorise)
""".trimMargin()
