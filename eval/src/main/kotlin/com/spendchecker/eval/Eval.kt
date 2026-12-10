package com.spendchecker.eval

import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.LearnContext
import com.spendchecker.core.categorize.PersonalLearner
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction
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

/** Merchant label for UPI payments that name only a QR/merchant code: no shop name, so category isn't scored. */
const val QR_ONLY_MERCHANT = "UPI payment"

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
    val categoryDictionary: Ratio, val categoryModel: Ratio, val categoryModelUnknown: Ratio,
    val categoryEndToEnd: Ratio,
    /** End-to-end as the app ships on day one: + PersonalLearner with public pretraining, before any fix. */
    val categoryDayOne: Ratio = Ratio(0, 0),
    val qrOnly: Ratio,
    val avgMicrosPerSms: Double,
    val paymentModes: Map<String, Int> = emptyMap(),
    val payeeShown: Ratio = Ratio(0, 0),
    val misses: List<String> = emptyList(), val unknownShops: List<UnknownShop> = emptyList(),
)

/**
 * [dictionaryOnly] = chain without a model; [withModel] = full chain (end-to-end);
 * [model] = the embedding matcher alone, scored on debit rows (credits are income by rule, never the model).
 * "Unknown" rows are debits whose merchant the dictionary and rules can't place: the CLAUDE.md 70% fallback rule.
 */
class Evaluator(
    private val pipeline: SmsPipeline,
    private val dictionaryOnly: Categorizer,
    private val withModel: Categorizer?,
    private val model: EmbeddingCategorizer? = null,
    private val dayOne: PersonalLearner? = null,
) {
    fun run(rows: List<LabelledSms>): Report {
        var tp = 0; var fp = 0; var fn = 0
        var parseHit = 0; var parseTotal = 0
        var merchantHit = 0; var merchantTotal = 0
        var dictHit = 0; var modelHit = 0; var modelTotal = 0; var unkHit = 0; var unkTotal = 0
        var dayOneHit = 0
        var e2eHit = 0; var catTotal = 0; var qrOnly = 0; var txnTotal = 0
        val misses = mutableListOf<String>()
        val unknown = mutableListOf<UnknownShop>()
        val modes = sortedMapOf<String, Int>()
        var payeeHit = 0
        val start = System.nanoTime()

        for (row in rows) {
            val result = pipeline.process(RawSms(row.sender, row.text, 0L))
            val predictedTxn = result !is PipelineResult.Dropped
            when {
                predictedTxn && row.isTxn -> tp++
                predictedTxn && !row.isTxn -> { fp++; misses += "${row.id}: filter kept a non-transaction" }
                !predictedTxn && row.isTxn -> { fn++; misses += "${row.id}: filter dropped a transaction (${(result as PipelineResult.Dropped).reason})" }
            }
            if (!row.isTxn) continue
            txnTotal++
            if (row.merchant.equals(QR_ONLY_MERCHANT, ignoreCase = true)) qrOnly++
            val extracted = result as? PipelineResult.Extracted
            extracted?.let {
                modes.merge(it.txn.mode.label, 1, Int::plus)
                if (it.txn.payeeId != null) payeeHit++
            }
            parseTotal++
            if (extracted != null && extracted.txn.amountPaise == row.amountPaise && extracted.txn.direction.name == row.direction) parseHit++
            else if (result !is PipelineResult.Dropped) misses += "${row.id}: parse expected ${row.amountPaise} ${row.direction}, got " +
                (extracted?.let { "${it.txn.amountPaise} ${it.txn.direction}" } ?: "unparsed")
            if (row.merchant != null) {
                merchantTotal++
                // Spacing and case don't count: "Sarowarwinestores" and "Sarowar Wine Stores" are the same name.
                if (extracted != null && sameName(extracted.merchant.display, row.merchant)) merchantHit++
                else if (extracted != null) misses += "${row.id}: merchant expected '${row.merchant}' got '${extracted.merchant.display}'"
            }
            if (row.category != null) {
                catTotal++
                // Both columns use the parsed merchant; a parse miss counts as a category miss.
                if (extracted != null) {
                    val key = extracted.merchant.key; val display = extracted.merchant.display; val dir = extracted.txn.direction
                    val d = dictionaryOnly.categorize(key, display, dir)
                    if (d.categoryId == row.category) dictHit++
                    val e2e = (withModel ?: dictionaryOnly).categorize(key, display, dir)
                    if (e2e.categoryId == row.category) e2eHit++
                    if (dayOne != null && withModel != null) {
                        val p = extracted.txn
                        val d1 = withModel.categorize(key, display, dir, learned = { k, disp ->
                            if (!PersonalLearner.learnable(k, dir)) null
                            else dayOne.suggest(disp, LearnContext(p.mode, PersonalLearner.upiHandle(p.payeeId), p.amountPaise))
                        })
                        if (d1.categoryId == row.category) dayOneHit++
                    }
                    else misses += "${row.id}: '$display' expected=${row.category} got=${e2e.categoryId} (${e2e.source}, %.2f)".format(e2e.confidence)
                    if (model != null && dir == Direction.DEBIT) {
                        val m = model.match(display)?.categoryId ?: DefaultCategories.UNCATEGORISED
                        modelTotal++
                        if (m == row.category) modelHit++
                        if (d.source == CategorySource.NONE) {
                            unkTotal++; if (m == row.category) unkHit++
                            unknown += UnknownShop(row.id, display, row.category, m, e2e.categoryId)
                        }
                    }
                } else misses += "${row.id}: not parsed"
            }
        }
        val elapsedMicros = (System.nanoTime() - start) / 1000.0
        return Report(
            rows = rows.size,
            filterPrecision = Ratio(tp, tp + fp), filterRecall = Ratio(tp, tp + fn),
            parseExact = Ratio(parseHit, parseTotal), merchantMatch = Ratio(merchantHit, merchantTotal),
            categoryDictionary = Ratio(dictHit, catTotal),
            categoryModel = Ratio(modelHit, modelTotal),
            categoryModelUnknown = Ratio(unkHit, unkTotal),
            categoryEndToEnd = Ratio(e2eHit, catTotal),
            categoryDayOne = Ratio(dayOneHit, if (dayOne != null) catTotal else 0),
            qrOnly = Ratio(qrOnly, txnTotal),
            paymentModes = modes,
            payeeShown = Ratio(payeeHit, txnTotal),
            avgMicrosPerSms = if (rows.isEmpty()) 0.0 else elapsedMicros / rows.size,
            misses = misses,
            unknownShops = unknown,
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
    |Category (model only)  : $categoryModel   [debits]
    |  ...unknown merchants : $categoryModelUnknown   [fallback rule: needs >= 70%]
    |Category (end-to-end)  : $categoryEndToEnd
    |  ...with learner, day 1: $categoryDayOne   [public pretraining, before any fix]
    |Payment modes          : ${paymentModes.entries.sortedByDescending { it.value }.joinToString(" · ") { "${it.key} ${it.value}" }}
    |Payee id shown         : $payeeShown of transactions (the rest: SMS names no payee)
    |QR-only payments       : $qrOnly of transactions name no shop (category not scored)
    |Avg time per SMS       : ${"%.0f".format(avgMicrosPerSms)} µs (filter+parse+normalise+categorise)
""".trimMargin()

internal fun sameName(a: String, b: String) = a.replace(" ", "").equals(b.replace(" ", ""), ignoreCase = true)

/** A debit whose shop the dictionary and rules can't place: what the model (or a chat model) must decide. */
data class UnknownShop(val id: String, val display: String, val gold: String, val miniLm: String, val endToEnd: String)
