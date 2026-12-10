package com.spendchecker.core.llm

import com.spendchecker.core.model.Money
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The only things the AI model is told about a month. Aggregates and shop names, nothing else:
 * no SMS text, account digits or UPI ids ever reach the prompt.
 */
data class MonthFacts(
    /** "December 2026" */
    val monthName: String,
    /** "Nov" */
    val previousName: String,
    /** Set while the month is running: compare "1–11 Dec" with "1–11 Nov". */
    val throughDay: Int?,
    val outPaise: Long,
    val previousOutPaise: Long?,
    val inPaise: Long,
    val categories: List<Category>,
    val uncategorisedPaise: Long,
    val uncategorisedCount: Int,
    val frequentPayees: List<Payee>,
    val newPayees: List<Payee>,
    val biggest: Biggest?,
    /** "UPI" -> paise, biggest first. */
    val byMode: List<Pair<String, Long>>,
    /** Hand-off from model 1: payments whose category it wasn't sure of, kept out of [categories]. */
    val unsurePaise: Long = 0,
    val unsureCount: Int = 0,
    /** Hand-off from model 1: saving ideas it picked for this month ([TipBank]); not facts, so not in [lines]. */
    val ideas: List<String> = emptyList(),
) {
    data class Category(val name: String, val nowPaise: Long, val beforePaise: Long)
    data class Payee(val name: String, val totalPaise: Long, val count: Int)
    data class Biggest(val payee: String, val amountPaise: Long, val day: String)

    /** Short fact lines for the prompt. Every number the model may use appears here, written as the app shows it. */
    fun lines(): List<String> = buildList {
        val r = Money::formatRupees
        val span = throughDay?.let { " (1–$it so far)" } ?: ""
        add("Month: $monthName$span")
        add(
            "Spent: ${r(outPaise)}" + (previousOutPaise?.let { prev ->
                val than = throughDay?.let { "1–$it $previousName" } ?: previousName
                val d = outPaise - prev
                val pct = if (prev > 0) ", ${signed((d * 100.0 / prev).roundToInt())}%" else ""
                " ($than: ${r(prev)}, so ${r(abs(d))} ${if (d >= 0) "more" else "less"}$pct)"
            } ?: " (no payments in $previousName to compare)"),
        )
        if (inPaise > 0) add("Money in: ${r(inPaise)}")
        // The direction is spelled out ("up from"), so the model copies it instead of guessing it.
        if (categories.isNotEmpty()) add("By category: " + categories.joinToString("; ") { c ->
            "${c.name} ${r(c.nowPaise)}" + when {
                previousOutPaise == null -> ""
                c.beforePaise == 0L -> " (new, nothing in $previousName)"
                c.nowPaise == 0L -> " (none, ${r(c.beforePaise)} in $previousName)"
                c.nowPaise > c.beforePaise -> " (up from ${r(c.beforePaise)} in $previousName)"
                c.nowPaise < c.beforePaise -> " (down from ${r(c.beforePaise)} in $previousName)"
                else -> " (same as $previousName)"
            }
        })
        if (uncategorisedPaise > 0 && outPaise > 0) {
            add("Without a category: ${r(uncategorisedPaise)} (${(uncategorisedPaise * 100 / outPaise)}% of spending, $uncategorisedCount payments)")
        }
        if (unsurePaise > 0) add("Category not sure: ${r(unsurePaise)} ($unsureCount payments; don't say what these were)")
        if (frequentPayees.isNotEmpty()) add("Paid most often: " + frequentPayees.joinToString("; ") { "${it.name} ${it.count} times, ${r(it.totalPaise)}" })
        if (newPayees.isNotEmpty()) add("New this month: " + newPayees.joinToString("; ") { "${it.name} ${r(it.totalPaise)}" })
        biggest?.let { add("Biggest payment: ${r(it.amountPaise)} to ${it.payee} on ${it.day}") }
        if (byMode.isNotEmpty() && outPaise > 0) add("Paid by: " + byMode.joinToString("; ") { (m, p) -> "$m ${r(p)} (${p * 100 / outPaise}%)" })
    }

    private fun signed(p: Int) = if (p > 0) "+$p" else "$p"

    /** +1 spending went up, -1 down, 0 same or nothing to compare. */
    val direction: Int get() = previousOutPaise?.let { outPaise.compareTo(it).coerceIn(-1, 1) } ?: 0
}

/** What the card shows: a short summary and saving tips that passed the number check. */
data class WrittenInsight(val summary: String, val tips: List<String>, val droppedSentences: Int, val keptSentences: Int)

/**
 * Prompt and output check for the monthly summary. Kept apart from the model so it is unit-tested without it.
 */
object InsightPrompt {
    const val SYSTEM = "You are a careful personal finance helper inside a private expense app in India. " +
        "Use only the facts given. Copy amounts exactly as written, in rupees (like ₹1,240). Never invent numbers. " +
        "Say \"up\" or \"down\" only as the facts say. Write plain, friendly English."

    fun user(facts: MonthFacts): String = buildString {
        appendLine("Facts about my spending:")
        facts.lines().forEach { appendLine("- $it") }
        appendLine()
        if (facts.ideas.isNotEmpty()) {
            appendLine("Ideas that may fit (rewrite them to name a category or shop from the facts, or write better ones):")
            facts.ideas.forEach { appendLine("- $it") }
            appendLine()
        }
        appendLine("Reply with no other text, in this layout:")
        appendLine("First a line that starts with \"Summary:\", followed by two sentences on how this month went and what changed.")
        appendLine("Then a line with only \"Tips:\".")
        appendLine("Then three lines that each start with \"- \", each one specific way to spend less next month.")
        appendLine()
        append("Good tips name a category or shop from the facts and suggest something simple, like cooking at home, " +
            "a weekly limit, or cancelling what isn't used. Do not suggest loans, investments or using a credit card.")
    }

    fun prompt(facts: MonthFacts, template: ChatTemplate = ChatTemplate.CHATML): String = template.prompt(SYSTEM, user(facts))

    /**
     * Splits the model's text into summary and tips and drops every sentence that states a number not
     * found in the facts (see [NumberGuard]). Fewer than [MIN_TIPS] surviving tips or no summary = not usable.
     */
    fun parse(output: String, facts: MonthFacts): WrittenInsight? {
        val guard = FactGuard(facts)
        // Small models decorate: **bold**, "- Summary:", all tips on the "Tips:" line. Undo that first.
        val clean = output.replace("**", "").replace("__", "").replace(Regex("(?m)^#+\\s*"), "")
            .replace(INLINE_TIPS_LABEL, "\nTips:")
        val lines = clean.lines().map { it.trim().replace(Regex("^[-•*]\\s+(?=(?i)(summary|tips)\\b)"), "") }.filter { it.isNotEmpty() }
        val tipsAt = lines.indexOfFirst { TIPS_LABEL.containsMatchIn(it) }
        val summaryPart = (if (tipsAt < 0) lines.takeWhile { !TIP_MARK.containsMatchIn(it) } else lines.take(tipsAt))
            .joinToString(" ").replace(SUMMARY_LABEL, "").trim()
        val tipPart = when {
            tipsAt >= 0 -> listOf(lines[tipsAt].replace(TIPS_LABEL, "")) + lines.drop(tipsAt + 1)
            else -> lines.dropWhile { !TIP_MARK.containsMatchIn(it) }
        }
        // "- a - b - c" on one line, one tip per line, or (often) a paragraph: then each sentence is a tip.
        var tipLines = tipPart.flatMap { it.split(INLINE_TIP) }.map { it.replace(TIP_MARK, "").trim() }.filter { it.length > 8 }
        if (tipLines.size < MIN_TIPS) tipLines = tipLines.flatMap { it.split(SENTENCE) }.map { it.trim() }.filter { it.length > 8 }

        var dropped = 0
        var kept = 0
        fun keep(s: String): Boolean = guard.ok(s).also { if (it) kept++ else dropped++ }

        val summary = summaryPart.split(SENTENCE).map { it.trim() }.filter { it.isNotEmpty() }.filter(::keep).take(3).joinToString(" ")
        val tips = tipLines.filter(::keep).take(3)
        if (summary.isEmpty() || tips.size < MIN_TIPS) return null
        return WrittenInsight(summary, tips, dropped, kept)
    }

    const val MIN_TIPS = 2
    private val TIP_MARK = Regex("^\\s*(?:[-•*]|\\d+[.)])\\s+")
    private val INLINE_TIP = Regex("\\s+(?:-|•|\\d+[.)])\\s+")
    private val SENTENCE = Regex("(?<=[.!?])\\s+")
    private val SUMMARY_LABEL = Regex("^(?i)summary\\s*:\\s*")
    private val TIPS_LABEL = Regex("^(?i)tips\\s*:?\\s*")
    /** "…last month. Tips: cook at home…" on one line: start the tips on their own line. */
    private val INLINE_TIPS_LABEL = Regex("(?<=[.!?])\\s+(?i)tips\\s*:")
}

/**
 * A sentence passes only if every amount, percentage and larger number in it appears in the facts.
 * Small whole numbers (counts like "two" or "3 times", up to 10) pass, and an amount may be rounded the way
 * people speak ("about ₹3,400" for ₹3,378: a multiple of ₹100 within 5%).
 */
class NumberGuard(factLines: List<String>) {
    private val rupees: Set<Long> = factLines.flatMap { RUPEES.findAll(it).map { m -> wholeRupees(m.value) } }.toSet()
    private val percents: Set<Int> = factLines.flatMap { PERCENT.findAll(it).map { m -> m.groupValues[1].toInt() } }.toSet()
    private val plain: Set<Long> = factLines.flatMap { NUMBER.findAll(it).map { m -> m.value.replace(",", "").toLong() } }.toSet()

    fun ok(sentence: String): Boolean {
        for (m in RUPEES.findAll(sentence)) {
            val v = wholeRupees(m.value)
            if (v !in rupees && rupees.none { known -> v % 100 == 0L && known > 0 && abs(v - known) <= known * 0.05 }) return false
        }
        val noRupees = RUPEES.replace(sentence, " ")
        for (m in PERCENT.findAll(noRupees)) if (m.groupValues[1].toInt().let { p -> percents.none { abs(it - p) <= 1 } }) return false
        for (m in NUMBER.findAll(PERCENT.replace(noRupees, " "))) {
            val v = m.value.replace(",", "").toLong()
            if (v > 10 && v !in plain && v !in rupees) return false
        }
        return true
    }

    private fun wholeRupees(s: String): Long {
        val digits = s.filter { it.isDigit() || it == '.' }
        return digits.toBigDecimal().setScale(0, java.math.RoundingMode.HALF_UP).toLong()
    }

    private companion object {
        val RUPEES = Regex("(?:₹|Rs\\.?\\s?|INR\\s?)\\d[\\d,]*(?:\\.\\d+)?")
        val PERCENT = Regex("[+−-]?(\\d{1,3})\\s?%")
        val NUMBER = Regex("\\d[\\d,]*")
    }
}

/**
 * Everything a sentence must pass before it is shown: [NumberGuard], no dollar amounts, no direction word
 * that contradicts the facts ("spending dropped" in a month it rose), and no advice the app should never give.
 */
class FactGuard(private val facts: MonthFacts) {
    private val numbers = NumberGuard(facts.lines())
    private val categoryDirection: Map<String, Int> = facts.categories.associate { c ->
        c.name.lowercase() to if (facts.previousOutPaise == null) 0 else c.nowPaise.compareTo(c.beforePaise).coerceIn(-1, 1)
    }

    fun ok(sentence: String): Boolean {
        if (!numbers.ok(sentence)) return false
        val s = sentence.lowercase()
        if (FOREIGN.containsMatchIn(sentence)) return false
        if (BAD_ADVICE.containsMatchIn(s)) return false
        // "Money in was a bit under my spending" when it was more (seen on the phone): check in vs out.
        if (MONEY_IN.containsMatchIn(s) && facts.inPaise > 0) {
            val saysLess = IN_BELOW.containsMatchIn(s)
            val saysMore = IN_ABOVE.containsMatchIn(s)
            if (saysLess != saysMore && saysLess != (facts.inPaise < facts.outPaise)) return false
        }
        val says = when {
            UP.containsMatchIn(s) && !DOWN.containsMatchIn(s) -> 1
            DOWN.containsMatchIn(s) && !UP.containsMatchIn(s) -> -1
            else -> 0
        }
        if (says == 0) return true
        // A sentence about one category is checked against that category; otherwise against the month's total.
        val named = categoryDirection.filterKeys { it in s || it.substringBefore(" &") in s }
        val truth = if (named.size == 1) named.values.single() else if (OVERALL.containsMatchIn(s)) facts.direction else 0
        return truth == 0 || truth == says
    }

    private companion object {
        val FOREIGN = Regex("\\$|\\bUSD\\b|\\bdollars?\\b|€|£")
        val UP = Regex("\\b(increase[ds]?|rose|risen|rise|rising|higher|grew|growth|went up|up by|up from|more than)\\b")
        val DOWN = Regex("\\b(decrease[ds]?|reduc(ed|tion|tions)|dropp?ed|drop|fell|lower|declin\\w*|went down|down by|down from|less than|saved)\\b")
        val OVERALL = Regex("\\b(spending|spent|expenses|expenditure|this month|overall|total)\\b")
        val MONEY_IN = Regex("\\b(money in|income|earned|earning|salary)\\b")
        val IN_BELOW = Regex("\\b(under|below|less than|short of|didn't cover|did not cover|not enough)\\b")
        val IN_ABOVE = Regex("\\b(over|above|more than|covered|cover|enough|exceed\\w*)\\b")
        val BAD_ADVICE = Regex("\\b(us(e|ing)|switch(ing)? to|get|take) (a |another |your )?(credit card|loan)|\\binvest(ed|ing|ments?)? in\\b|\\bborrow")
    }
}

/** Facts in, checked summary out: the whole on-device pipeline, used by the app and by the eval alike. */
class InsightWriter(private val generator: OnnxTextGenerator, private val maxNewTokens: Int = 220) {
    data class Outcome(val insight: WrittenInsight?, val raw: String, val generation: OnnxTextGenerator.Result)

    fun write(facts: MonthFacts, onText: (String) -> Unit = {}, cancelled: () -> Boolean = { false }): Outcome {
        val g = generator.generate(InsightPrompt.prompt(facts, generator.template), maxNewTokens, onText, cancelled)
        return Outcome(InsightPrompt.parse(g.text, facts), g.text, g)
    }
}
