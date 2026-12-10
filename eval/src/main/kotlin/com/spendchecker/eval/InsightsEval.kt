package com.spendchecker.eval

import com.spendchecker.core.categorize.CategoryKind
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.llm.BpeTokenizer
import com.spendchecker.core.llm.InsightWriter
import com.spendchecker.core.llm.MonthFacts
import com.spendchecker.core.llm.OnnxTextGenerator
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.RawSms
import com.spendchecker.core.parsing.PipelineResult
import com.spendchecker.core.parsing.SmsPipeline
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * `--insights`: the on-device AI summary, run on the laptop with the same code the phone runs.
 *
 * Each month of labelled REAL payments that has a month before it becomes one [MonthFacts] (gold amounts,
 * directions and categories; the date written in the SMS, see [SmsDates]). The labelled set is a sample of
 * each month's SMS, so totals are not real monthly totals: this measures how faithfully the model writes
 * from the facts it is given, which is what the phone depends on. For every month: generation time, sentences the number
 * check dropped, and whether the result was usable or the card would fall back to the written tips.
 * The prompt and guard are tuned on TRAIN months only; TEST months are reported once and never printed.
 */
object InsightsEval {
    private val transfer = DefaultCategories.ALL.filter { it.kind == CategoryKind.TRANSFER }.map { it.id }.toSet()
    private val names = DefaultCategories.ALL.associate { it.id to it.name }

    private data class Pay(val month: YearMonth, val day: LocalDate, val paise: Long, val debit: Boolean, val category: String, val payee: String, val mode: String)

    fun run(train: List<LabelledSms>, test: List<LabelledSms>, llmDir: File, limit: Int, withTest: Boolean) {
        require(File(llmDir, "model.onnx").exists()) { "--insights needs the AI model: run scripts/fetch_llm.sh" }
        OnnxTextGenerator(File(llmDir, "model.onnx"), BpeTokenizer.fromFile(File(llmDir, "tokenizer.json"))).use { gen ->
            val writer = InsightWriter(gen)
            report("TRAIN", months(train).take(limit), writer, print = true)
            // Locked test: only for the final report, never while changing the prompt or the checks.
            if (withTest) report("TEST (locked)", months(test).take(limit), writer, print = false)
            else println("(TEST months not run: add --with-test for the final report only)")
        }
    }

    private fun months(rows: List<LabelledSms>): List<MonthFacts> {
        val pipeline = SmsPipeline()
        val pays = rows.filter { it.isTxn && it.amountPaise != null && it.direction != null && it.category != null }.mapNotNull { r ->
            val e = pipeline.process(RawSms(r.sender, r.text, 0L)) as? PipelineResult.Extracted ?: return@mapNotNull null
            val day = SmsDates.find(r.text) ?: return@mapNotNull null
            Pay(YearMonth.from(day), day, r.amountPaise!!, r.direction == Direction.DEBIT.name, r.category!!, r.merchant ?: e.merchant.display, e.txn.mode.label)
        }
        val byMonth = pays.groupBy { it.month }.toSortedMap()
        return byMonth.keys.mapNotNull { m ->
            val prev = byMonth[m.minusMonths(1)] ?: return@mapNotNull null
            val now = byMonth.getValue(m)
            val out = now.filter { it.debit && it.category !in transfer }
            if (out.size < 5) return@mapNotNull null   // too thin to summarise
            val prevOut = prev.filter { it.debit && it.category !in transfer }
            val seenBefore = pays.filter { it.month < m }.map { it.payee }.toSet()
            val nowCat = out.groupBy { it.category }.mapValues { (_, v) -> v.sumOf { it.paise } }
            val prevCat = prevOut.groupBy { it.category }.mapValues { (_, v) -> v.sumOf { it.paise } }
            val total = out.sumOf { it.paise }
            MonthFacts(
                monthName = m.format(MONTH_LONG), previousName = m.minusMonths(1).format(MONTH_SHORT), throughDay = null,
                outPaise = total, previousOutPaise = prevOut.sumOf { it.paise },
                inPaise = now.filter { !it.debit && it.category !in transfer }.sumOf { it.paise },
                categories = (nowCat.keys + prevCat.keys).filter { it != DefaultCategories.UNCATEGORISED }
                    .map { MonthFacts.Category(names[it] ?: it, nowCat[it] ?: 0, prevCat[it] ?: 0) }
                    .sortedByDescending { it.nowPaise }.take(6),
                uncategorisedPaise = nowCat[DefaultCategories.UNCATEGORISED] ?: 0,
                uncategorisedCount = out.count { it.category == DefaultCategories.UNCATEGORISED },
                frequentPayees = out.groupBy { it.payee }.filter { it.value.size >= 3 }
                    .map { (p, v) -> MonthFacts.Payee(p, v.sumOf { it.paise }, v.size) }.sortedByDescending { it.count }.take(3),
                newPayees = out.filter { it.payee !in seenBefore }.groupBy { it.payee }
                    .map { (p, v) -> MonthFacts.Payee(p, v.sumOf { it.paise }, v.size) }.sortedByDescending { it.totalPaise }.take(2),
                biggest = out.maxByOrNull { it.paise }?.let { MonthFacts.Biggest(it.payee, it.paise, it.day.format(DAY)) },
                byMode = out.groupBy { it.mode }.map { (k, v) -> k to v.sumOf { it.paise } }.sortedByDescending { it.second },
            )
        }
    }

    private fun report(label: String, months: List<MonthFacts>, writer: InsightWriter, print: Boolean) {
        if (months.isEmpty()) { println("== AI summary — $label: no month with a month before it\n"); return }
        var usable = 0; var kept = 0; var dropped = 0; var millis = 0L; var tokens = 0; var promptTokens = 0
        var tipsShown = 0; var tipsSpecific = 0
        months.forEachIndexed { i, f ->
            val o = writer.write(f)
            millis += o.generation.millis; tokens += o.generation.newTokens; promptTokens += o.generation.promptTokens
            o.insight?.let { w ->
                usable++; kept += w.keptSentences; dropped += w.droppedSentences
                // "Specific" = names a category or shop from this month's facts, not just "set a budget".
                val names = (f.categories.map { it.name } + f.frequentPayees.map { it.name } + f.newPayees.map { it.name } + listOfNotNull(f.biggest?.payee))
                    .flatMap { n -> listOf(n.lowercase(), n.lowercase().substringBefore(" &")) }
                tipsShown += w.tips.size
                tipsSpecific += w.tips.count { t -> names.any { it.length > 3 && it in t.lowercase() } }
            }
                ?: run { val (k, d) = countRaw(o.raw, f); kept += k; dropped += d }
            if (print) {
                println("--- ${f.monthName} (${if (o.insight != null) "usable" else "fallback"}, ${o.generation.newTokens} tokens, ${o.generation.millis} ms)")
                println(o.insight?.let { "Summary: ${it.summary}\n" + it.tips.joinToString("\n") { t -> "- $t" } } ?: o.raw)
                println()
            } else println("  test month ${i + 1}/${months.size} done")
        }
        val sentences = kept + dropped
        println("== AI summary — $label (${months.size} months)")
        println("Usable (summary + >= 2 checked tips): ${Ratio(usable, months.size)}   fallback to written tips: ${months.size - usable}")
        println("Sentences dropped by the checks: ${Ratio(dropped, sentences)}")
        println("Tips that name a category or shop from the facts: ${Ratio(tipsSpecific, tipsShown)}")
        println("Average: prompt ${promptTokens / months.size} tokens, output ${tokens / months.size} tokens, ${millis / months.size} ms on the laptop")
        println()
    }

    /** For fallbacks: how many of the raw sentences would have passed, so the dropped rate covers every month. */
    private fun countRaw(raw: String, f: MonthFacts): Pair<Int, Int> {
        val g = com.spendchecker.core.llm.NumberGuard(f.lines())
        val s = raw.split(Regex("(?<=[.!?])\\s+|\\n")).map { it.trim() }.filter { it.length > 8 }
        val ok = s.count(g::ok)
        return ok to (s.size - ok)
    }

    private val MONTH_LONG = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    private val MONTH_SHORT = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
}
