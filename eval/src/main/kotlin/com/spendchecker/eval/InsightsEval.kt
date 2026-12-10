package com.spendchecker.eval

import com.spendchecker.core.categorize.CategoryKind
import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.categorize.EmbeddingProvider
import com.spendchecker.core.categorize.VectorMath
import com.spendchecker.core.llm.FactGuard
import com.spendchecker.core.llm.InsightWriter
import com.spendchecker.core.llm.LlmModel
import com.spendchecker.core.llm.MonthFacts
import com.spendchecker.core.llm.NumberGuard
import com.spendchecker.core.llm.TipBank
import com.spendchecker.core.model.CategorySource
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
 * `--insights` and `--llm-bakeoff`: the on-device AI summary (model 2), run on the laptop with the same code
 * the phone runs, fed by the categoriser (model 1) the way the phone feeds it.
 *
 * Each month of labelled REAL payments that has a month before it becomes one [MonthFacts] (gold amounts and
 * directions; the date written in the SMS, see [SmsDates]). The labelled set is a sample of each month's SMS,
 * so totals are not real monthly totals: this measures how faithfully and usefully the model writes from the
 * facts it is given.
 *
 * Hand-off variants (what model 1 passes to model 2):
 *   A  gold categories                                     upper bound, not possible on a phone
 *   B  model 1's categories (dictionary + bge-small)        what the phone does today
 *   C  B, but model answers below [UNSURE_BELOW] become a "not sure" line instead of a category
 *   D  C + saving ideas model 1 picked from the tip bank ([TipBank])
 *
 * Score (0–100) = 40 × usable + 30 × (1 − sentences the checks dropped) + 30 × tips naming this month's
 * category or shop. "Wrong vs truth" additionally checks every SHOWN sentence against the gold facts: in B–D
 * it catches claims that pass the phone's checks but rest on a wrong category.
 * Prompt, tip bank and cut-off are tuned on TRAIN months only; TEST months are reported once and never printed.
 */
object InsightsEval {
    enum class Variant(val label: String) { A("gold categories"), B("model 1 categories"), C("B + not-sure line"), D("C + picked ideas") }

    /** Model answers (cosine score) below this become "not sure": on TRAIN, answers under 0.70 were right 37% of the time (17/46), above it 78% ([Setup.confidenceTable]). */
    const val UNSURE_BELOW = 0.70f

    private val transfer = DefaultCategories.ALL.filter { it.kind == CategoryKind.TRANSFER }.map { it.id }.toSet()
    private val names = DefaultCategories.ALL.associate { it.id to it.name }

    private data class Pay(
        val month: YearMonth, val day: LocalDate, val paise: Long, val debit: Boolean,
        val gold: String, val predicted: String, val source: CategorySource, val confidence: Float,
        val goldPayee: String, val payee: String, val mode: String,
    )

    /** One month as model 2 sees it, plus the same month with gold labels (for "wrong vs truth"). */
    class Month(val shown: MonthFacts, val truth: MonthFacts)

    class Score(
        val variant: Variant, val months: Int, val usable: Int, val sentences: Int, val dropped: Int,
        val tips: Int, val specificTips: Int, val shownSentences: Int, val wrongVsTruth: Int, val millis: List<Long>,
    ) {
        private fun share(a: Int, b: Int) = if (b == 0) 0.0 else a.toDouble() / b
        val usableShare get() = share(usable, months)
        val droppedShare get() = share(dropped, sentences)
        val specificShare get() = share(specificTips, tips)
        val wrongShare get() = share(wrongVsTruth, shownSentences)
        val total get() = 40 * usableShare + 30 * (1 - droppedShare) + 30 * specificShare
        val medianMs get() = millis.sorted().let { it[it.size / 2] }
        val worstMs get() = millis.max()
    }

    class Setup(private val categorizer: Categorizer, provider: EmbeddingProvider) {
        val tipBank = TipBank({ texts -> provider.embed(texts).map(VectorMath::l2Normalize) })

        fun months(rows: List<LabelledSms>, v: Variant): List<Month> {
            val pays = pays(rows)
            val byMonth = pays.groupBy { it.month }.toSortedMap()
            return byMonth.keys.mapNotNull { m ->
                val prev = byMonth[m.minusMonths(1)] ?: return@mapNotNull null
                val now = byMonth.getValue(m)
                if (now.count { it.debit && it.gold !in transfer } < 5) return@mapNotNull null   // too thin to summarise
                val before = pays.filter { it.month < m }
                Month(facts(m, now, prev, before, v), facts(m, now, prev, before, Variant.A))
            }
        }

        private fun pays(rows: List<LabelledSms>): List<Pay> {
            val pipeline = SmsPipeline()
            return rows.filter { it.isTxn && it.amountPaise != null && it.direction != null && it.category != null }.mapNotNull { r ->
                val e = pipeline.process(RawSms(r.sender, r.text, 0L)) as? PipelineResult.Extracted ?: return@mapNotNull null
                val day = SmsDates.find(r.text) ?: return@mapNotNull null
                val debit = r.direction == Direction.DEBIT.name
                val c = categorizer.categorize(e.merchant.key, e.merchant.display, if (debit) Direction.DEBIT else Direction.CREDIT)
                Pay(YearMonth.from(day), day, r.amountPaise!!, debit, r.category!!, c.categoryId, c.source, c.confidence,
                    r.merchant ?: e.merchant.display, e.merchant.display, e.txn.mode.label)
            }
        }

        /** Model 1's own answers on TRAIN, by score band: how often a MODEL answer is right. Picks [UNSURE_BELOW]. */
        fun confidenceTable(rows: List<LabelledSms>) {
            val model = pays(rows).filter { it.source == CategorySource.MODEL }
            println("Model 1 answers by score (TRAIN, ${model.size} model-categorised payments):")
            listOf(0f, 0.55f, 0.60f, 0.65f, 0.70f, 1.01f).zipWithNext().forEach { (lo, hi) ->
                val band = model.filter { it.confidence >= lo && it.confidence < hi }
                println("  score %.2f–%.2f: %s right".format(lo, minOf(hi, 1f), Ratio(band.count { it.predicted == it.gold }, band.size)))
            }
            println()
        }

        private fun facts(m: YearMonth, now: List<Pay>, prev: List<Pay>, before: List<Pay>, v: Variant): MonthFacts {
            val gold = v == Variant.A
            fun Pay.cat() = if (gold) this.gold else predicted
            fun Pay.who() = if (gold) goldPayee else payee
            fun Pay.unsure() = v >= Variant.C && source == CategorySource.MODEL && confidence < UNSURE_BELOW
            fun List<Pay>.spending() = filter { it.debit && it.cat() !in transfer }
            val out = now.spending()
            val prevOut = prev.spending()
            val sure = out.filterNot { it.unsure() }
            val unsure = out.filter { it.unsure() }
            val seenBefore = before.map { it.who() }.toSet()
            val nowCat = sure.groupBy { it.cat() }.mapValues { (_, p) -> p.sumOf { it.paise } }
            val prevCat = prevOut.filterNot { it.unsure() }.groupBy { it.cat() }.mapValues { (_, p) -> p.sumOf { it.paise } }
            val categories = (nowCat.keys + prevCat.keys).filter { it != DefaultCategories.UNCATEGORISED }
                .map { MonthFacts.Category(names[it] ?: it, nowCat[it] ?: 0, prevCat[it] ?: 0) }
                .sortedByDescending { it.nowPaise }.take(6)
            val ideas = if (v == Variant.D) {
                // Model 1 -> model 2: the three biggest areas, each with its two biggest shops, pick the ideas.
                val areas = sure.filter { it.cat() != DefaultCategories.UNCATEGORISED }.groupBy { it.cat() }
                    .entries.sortedByDescending { (_, p) -> p.sumOf { it.paise } }.take(3)
                    .map { (c, p) ->
                        TipBank.Area(names[c] ?: c, p.groupBy { it.who() }.entries.sortedByDescending { (_, x) -> x.sumOf { it.paise } }.take(2).map { it.key })
                    }
                tipBank.pick(areas)
            } else emptyList()
            return MonthFacts(
                monthName = m.format(MONTH_LONG), previousName = m.minusMonths(1).format(MONTH_SHORT), throughDay = null,
                outPaise = out.sumOf { it.paise }, previousOutPaise = prevOut.sumOf { it.paise },
                inPaise = now.filter { !it.debit && it.cat() !in transfer }.sumOf { it.paise },
                categories = categories,
                uncategorisedPaise = nowCat[DefaultCategories.UNCATEGORISED] ?: 0,
                uncategorisedCount = sure.count { it.cat() == DefaultCategories.UNCATEGORISED },
                frequentPayees = out.groupBy { it.who() }.filter { it.value.size >= 3 }
                    .map { (p, x) -> MonthFacts.Payee(p, x.sumOf { it.paise }, x.size) }.sortedByDescending { it.count }.take(3),
                newPayees = out.filter { it.who() !in seenBefore }.groupBy { it.who() }
                    .map { (p, x) -> MonthFacts.Payee(p, x.sumOf { it.paise }, x.size) }.sortedByDescending { it.totalPaise }.take(2),
                biggest = out.maxByOrNull { it.paise }?.let { MonthFacts.Biggest(it.who(), it.paise, it.day.format(DAY)) },
                byMode = out.groupBy { it.mode }.map { (k, x) -> k to x.sumOf { it.paise } }.sortedByDescending { it.second },
                unsurePaise = unsure.sumOf { it.paise }, unsureCount = unsure.size, ideas = ideas,
            )
        }
    }

    /** `--insights`: one model, one variant, TRAIN outputs printed (TEST only with --with-test, never printed). */
    fun run(setup: Setup, train: List<LabelledSms>, test: List<LabelledSms>, llm: LlmModel, v: Variant, limit: Int, withTest: Boolean) {
        require(llm.exists) { "--insights needs the AI model: run scripts/fetch_llm.sh ${llm.name}" }
        println("AI model: ${llm.name}, hand-off ${v.name} (${v.label})\n")
        llm.open().use { gen ->
            val writer = InsightWriter(gen)
            report("TRAIN", score(setup.months(train, v).take(limit), v, writer, print = true))
            // Locked test: only for the final report, never while changing the prompt or the checks.
            if (withTest) report("TEST (locked)", score(setup.months(test, v).take(limit), v, writer, print = false))
            else println("(TEST months not run: add --with-test for the final report only)")
        }
    }

    /** `--llm-bakeoff`: every fetched candidate × every hand-off variant on TRAIN; --with-test adds one TEST row each. */
    fun bakeoff(setup: Setup, train: List<LabelledSms>, test: List<LabelledSms>, variants: List<Variant>, withTest: Boolean) {
        setup.confidenceTable(train)
        val rows = mutableListOf<String>()
        val header = "%-13s %-4s %5s  %-7s %-7s %-7s %-6s  %6s %6s  %7s %6s %7s".format(
            "model", "var", "score", "usable", "dropped", "specif", "wrong", "median", "worst", "load", "file", "memory")
        println(header)
        for (name in LlmModel.CANDIDATES) {
            val llm = LlmModel(File("models/llm/$name"))
            if (!llm.exists) { println("($name not fetched: scripts/fetch_llm.sh $name)"); continue }
            val zip = File("models/llm/spendchecker-llm-$name.zip").length()
            Rss.reset()
            val t0 = System.nanoTime()
            llm.open().use { gen ->
                val loadMs = (System.nanoTime() - t0) / 1_000_000
                val writer = InsightWriter(gen)
                fun row(split: String, s: Score) = "%-13s %-4s %5.1f  %-7s %-7s %-7s %-6s  %5.1fs %5.1fs  %6.1fs %5.2fG %6.2fG".format(
                    name, s.variant.name + split, s.total, pct(s.usableShare), pct(s.droppedShare), pct(s.specificShare), pct(s.wrongShare),
                    s.medianMs / 1000.0, s.worstMs / 1000.0, loadMs / 1000.0, zip / 1e9, Rss.peakGb())
                for (v in variants) {
                    rows += row("", score(setup.months(train, v), v, writer, print = false)); println(rows.last())
                }
                if (withTest) {
                    val v = variants.last()
                    rows += row("*", score(setup.months(test, v), v, writer, print = false)); println(rows.last())
                }
            }
        }
        println("\n== Summary model bake-off (TRAIN months; * = locked TEST, run once)")
        println(header); rows.forEach(::println)
        println("score = 40×usable + 30×(1−dropped) + 30×specific tips. wrong = shown sentences false against the gold facts.")
        println("median/worst = laptop seconds per summary (4 threads); load = model load; memory = peak process RSS.")
    }

    private fun score(months: List<Month>, v: Variant, writer: InsightWriter, print: Boolean): Score {
        var usable = 0; var kept = 0; var dropped = 0; var tips = 0; var specific = 0; var shown = 0; var wrong = 0
        val millis = mutableListOf<Long>()
        months.forEach { mo ->
            val f = mo.shown
            val o = writer.write(f)
            millis += o.generation.millis
            Rss.sample()
            val w = o.insight
            if (w != null) {
                usable++; kept += w.keptSentences; dropped += w.droppedSentences
                // "Specific" = names a category or shop from this month's facts, not just "set a budget".
                val names = (f.categories.map { it.name } + f.frequentPayees.map { it.name } + f.newPayees.map { it.name } + listOfNotNull(f.biggest?.payee))
                    .flatMap { n -> listOf(n.lowercase(), n.lowercase().substringBefore(" &")) }
                tips += w.tips.size
                specific += w.tips.count { t -> names.any { it.length > 3 && it in t.lowercase() } }
                // The "not sure" total is true too (a sum of real payments), so it counts as a fact here.
                val truth = FactGuard(mo.truth.copy(unsurePaise = f.unsurePaise, unsureCount = f.unsureCount))
                val sentences = w.summary.split(Regex("(?<=[.!?])\\s+")) + w.tips
                shown += sentences.size; wrong += sentences.count { !truth.ok(it) }
            } else { val (k, d) = countRaw(o.raw, f); kept += k; dropped += d }
            if (print) {
                println("--- ${f.monthName} (${if (w != null) "usable" else "fallback"}, ${o.generation.newTokens} tokens, ${o.generation.millis} ms)")
                if (f.ideas.isNotEmpty()) println("(ideas given: ${f.ideas.joinToString(" | ")})")
                println(w?.let { "Summary: ${it.summary}\n" + it.tips.joinToString("\n") { t -> "- $t" } } ?: o.raw)
                println()
            }
        }
        return Score(v, months.size, usable, kept + dropped, dropped, tips, specific, shown, wrong, millis.ifEmpty { listOf(0L) })
    }

    private fun report(label: String, s: Score) {
        if (s.months == 0) { println("== AI summary — $label: no month with a month before it\n"); return }
        println("== AI summary — $label (${s.months} months), hand-off ${s.variant.name}")
        println("Score: %.1f / 100".format(s.total))
        println("Usable (summary + >= 2 checked tips): ${Ratio(s.usable, s.months)}")
        println("Sentences dropped by the checks: ${Ratio(s.dropped, s.sentences)}")
        println("Tips that name a category or shop from the facts: ${Ratio(s.specificTips, s.tips)}")
        println("Shown sentences wrong against the gold facts: ${Ratio(s.wrongVsTruth, s.shownSentences)}")
        println("Laptop per summary: median %.1f s, worst %.1f s\n".format(s.medianMs / 1000.0, s.worstMs / 1000.0))
    }

    /** For fallbacks: how many of the raw sentences would have passed, so the dropped rate covers every month. */
    private fun countRaw(raw: String, f: MonthFacts): Pair<Int, Int> {
        val g = NumberGuard(f.lines())
        val s = raw.split(Regex("(?<=[.!?])\\s+|\\n")).map { it.trim() }.filter { it.length > 8 }
        val ok = s.count(g::ok)
        return ok to (s.size - ok)
    }

    private fun pct(x: Double) = "%.0f%%".format(x * 100)

    /** Peak resident memory of this process (JVM + ONNX Runtime's native buffers), sampled after each summary. */
    private object Rss {
        private var peakKb = 0L
        fun sample() {
            val p = ProcessBuilder("ps", "-o", "rss=", "-p", ProcessHandle.current().pid().toString()).start()
            p.inputStream.bufferedReader().readText().trim().toLongOrNull()?.let { if (it > peakKb) peakKb = it }
            p.waitFor()
        }
        fun peakGb() = peakKb / 1e6
        fun reset() { peakKb = 0 }
    }

    private val MONTH_LONG = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    private val MONTH_SHORT = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
}
