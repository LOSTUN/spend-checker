package com.spendchecker.core.data

import com.spendchecker.core.llm.MonthFacts
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the on-device AI summary is told about a month: the same numbers the Insights tab shows
 * (hand-off B in docs/LLM_BAKEOFF.md: model 1's categories, nothing more).
 *
 * Payee names only when they are real names: a payment known only by its UPI handle or a number is left out,
 * so no UPI id, phone or account number ever reaches the prompt.
 */
object MonthFactsMapper {
    fun from(c: MonthComparison): MonthFacts {
        val ym = YearMonth.parse(c.month)
        return MonthFacts(
            monthName = LONG.format(ym),
            previousName = SHORT.format(ym.minusMonths(1)),
            throughDay = if (c.partial) c.throughDay else null,
            outPaise = c.outPaise,
            previousOutPaise = c.previousOutPaise,
            inPaise = c.inPaise,
            categories = c.categoryChanges.sortedByDescending { it.nowPaise }.take(6)
                .map { MonthFacts.Category(it.name, it.nowPaise, it.beforePaise) },
            uncategorisedPaise = c.uncategorisedPaise,
            uncategorisedCount = c.uncategorisedCount,
            frequentPayees = c.frequentPayees.filter { safe(it.payee) }.take(3)
                .map { MonthFacts.Payee(it.payee, it.totalPaise, it.count) },
            newPayees = c.newPayees.filter { safe(it.payee) }.take(2)
                .map { MonthFacts.Payee(it.payee, it.totalPaise, it.count) },
            biggest = c.biggestPayments.firstOrNull()?.let {
                MonthFacts.Biggest(if (safe(it.payee)) it.payee else "one payee", it.amountPaise, DAY.format(it.day))
            },
            byMode = c.byMode.entries.sortedByDescending { it.value }.map { it.key.label to it.value },
        )
    }

    /** A name a person would say, not a handle: no "@", and no run of 4+ digits (phone, account, reference). */
    fun safe(payee: String): Boolean = '@' !in payee && !DIGITS.containsMatchIn(payee) && payee.isNotBlank()

    private val DIGITS = Regex("\\d{4,}")
    private val LONG = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    private val SHORT = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
}
