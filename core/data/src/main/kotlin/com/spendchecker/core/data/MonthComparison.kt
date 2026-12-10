package com.spendchecker.core.data

import com.spendchecker.core.categorize.CategoryKind
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Money
import com.spendchecker.core.model.PaymentMode
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * This month against the month before, from the same rows as the Money out card (debits, no transfers,
 * nothing excluded). While a month is still running it is compared with the same days of the month before
 * ("1–11 Dec vs 1–11 Nov"), so a half-finished month never looks like a saving.
 *
 * Plain numbers only: the Insights tab shows them, and the on-device AI summary is given exactly these
 * facts, so anything it writes can be checked against them.
 */
data class MonthComparison(
    val month: String,
    val previousMonth: String,
    /** Last day counted in both months: the whole month, or "today" while the month is running. */
    val throughDay: Int,
    val partial: Boolean,
    val outPaise: Long,
    /** null when the month before has no payments at all (nothing to compare with). */
    val previousOutPaise: Long?,
    val inPaise: Long,
    val categoryChanges: List<CategoryChange>,
    /** Uncategorised money this month: the split by category is only as good as this is small. */
    val uncategorisedPaise: Long,
    val uncategorisedCount: Int,
    val biggestPayments: List<Payment>,
    /**
     * Payees paid this month and never before (only real shops/people, not "UPI payment").
     * Empty when there are no earlier payments at all: then everyone would be "new".
     */
    val newPayees: List<PayeeSpend>,
    /** Payees paid most often this month. */
    val frequentPayees: List<PayeeSpend>,
    val byMode: Map<PaymentMode, Long>,
    val daysWithSpending: Int,
) {
    data class CategoryChange(val categoryId: String, val name: String, val nowPaise: Long, val beforePaise: Long) {
        val deltaPaise get() = nowPaise - beforePaise
        /** Whole percent change; null when there was nothing before. */
        val percent: Int? get() = if (beforePaise == 0L) null else (deltaPaise * 100.0 / beforePaise).roundToInt()
    }
    data class Payment(val txnId: Long, val payee: String, val amountPaise: Long, val day: LocalDate)
    data class PayeeSpend(val payee: String, val totalPaise: Long, val count: Int)

    val deltaPaise: Long? get() = previousOutPaise?.let { outPaise - it }
    val deltaPercent: Int? get() = previousOutPaise?.takeIf { it > 0 }?.let { ((outPaise - it) * 100.0 / it).roundToInt() }
    val averagePerDayPaise: Long get() = if (throughDay == 0) 0 else outPaise / throughDay

    companion object {
        /**
         * @param seenBefore merchant keys of every payment before [month], to spot new payees.
         * @param today decides whether [month] is still running.
         */
        fun from(
            month: String,
            txns: List<TransactionEntity>,
            previousTxns: List<TransactionEntity>,
            categories: List<CategoryEntity>,
            seenBefore: Set<String>,
            today: LocalDate,
            zone: ZoneId = ZoneId.systemDefault(),
        ): MonthComparison {
            val ym = YearMonth.parse(month)
            val prev = ym.minusMonths(1)
            val partial = YearMonth.from(today) == ym
            val throughDay = if (partial) today.dayOfMonth else ym.lengthOfMonth()
            fun day(t: TransactionEntity) = Instant.ofEpochMilli(t.occurredAt).atZone(zone).toLocalDate()

            val transfer = categories.filter { it.kind == CategoryKind.TRANSFER.name }.map { it.id }.toSet()
            fun counted(t: TransactionEntity) = !t.isExcluded && t.categoryId !in transfer
            val out = txns.filter { it.direction == Direction.DEBIT && counted(it) }
            // Same days of the month before (Feb has fewer days: then all of it).
            val prevOut = previousTxns.filter { it.direction == Direction.DEBIT && counted(it) && day(it).dayOfMonth <= throughDay }
            val names = categories.associate { it.id to it.name }

            val nowByCat = out.groupBy { it.categoryId }.mapValues { (_, r) -> r.sumOf { it.amountPaise } }
            val beforeByCat = prevOut.groupBy { it.categoryId }.mapValues { (_, r) -> r.sumOf { it.amountPaise } }
            val changes = (nowByCat.keys + beforeByCat.keys)
                .filter { it != DefaultCategories.UNCATEGORISED }
                .map { CategoryChange(it, names[it] ?: it, nowByCat[it] ?: 0, beforeByCat[it] ?: 0) }
                .filter { it.deltaPaise != 0L }
                .sortedByDescending { abs(it.deltaPaise) }

            fun payeeName(t: TransactionEntity) =
                if (t.merchantDisplay.lowercase() in NAMELESS && t.payeeId != null) t.payeeId else t.merchantDisplay
            val known = out.filter { TransactionRepository.canApplyToShop(it.merchantKey) }
            val byPayee = known.groupBy { it.merchantKey }
                .map { (_, r) -> PayeeSpend(payeeName(r.first()), r.sumOf { it.amountPaise }, r.size) }

            return MonthComparison(
                month = month,
                previousMonth = prev.toString(),
                throughDay = throughDay,
                partial = partial,
                outPaise = out.sumOf { it.amountPaise },
                previousOutPaise = if (previousTxns.isEmpty()) null else prevOut.sumOf { it.amountPaise },
                inPaise = txns.filter { it.direction == Direction.CREDIT && counted(it) }.sumOf { it.amountPaise },
                categoryChanges = changes,
                uncategorisedPaise = nowByCat[DefaultCategories.UNCATEGORISED] ?: 0,
                uncategorisedCount = out.count { it.categoryId == DefaultCategories.UNCATEGORISED },
                biggestPayments = out.sortedByDescending { it.amountPaise }.take(3)
                    .map { Payment(it.id, payeeName(it), it.amountPaise, day(it)) },
                newPayees = if (seenBefore.isEmpty()) emptyList() else known.filter { it.merchantKey !in seenBefore }.groupBy { it.merchantKey }
                    .map { (_, r) -> PayeeSpend(payeeName(r.first()), r.sumOf { it.amountPaise }, r.size) }
                    .sortedByDescending { it.totalPaise },
                frequentPayees = byPayee.filter { it.count >= 3 }.sortedWith(compareByDescending<PayeeSpend> { it.count }.thenByDescending { it.totalPaise }),
                byMode = out.groupBy { it.paymentMode }.mapValues { (_, r) -> r.sumOf { it.amountPaise } },
                daysWithSpending = out.map { day(it) }.distinct().size,
            )
        }

        private val NAMELESS = setOf("upi payment", "upi transfer", "unknown", "bank transfer")
    }
}

/** One line of "What changed", and what tapping it opens (null = nothing to open). */
data class Highlight(val kind: Kind, val text: String, val filter: ListFilter? = null) {
    enum class Kind { UP, DOWN, NEW, INFO }
}

/** A saving idea worked out from the numbers (used when the AI model is not installed, and as its fallback). */
data class Tip(val text: String)

/** Turns a [MonthComparison] into the short sentences the Insights tab shows. */
object Insights {
    /** At most [max] lines, most important first. */
    fun highlights(c: MonthComparison, max: Int = 6): List<Highlight> {
        val out = mutableListOf<Highlight>()
        val prevName = monthName(c.previousMonth)
        // While the month runs, say which days are compared: "than 1–11 Nov".
        val than = if (c.partial) "1–${c.throughDay} $prevName" else prevName
        val d = c.deltaPaise
        out += when {
            c.previousOutPaise == null -> Highlight(Highlight.Kind.INFO, "No payments in $prevName to compare with yet. Changes show up here from next month.")
            d == 0L -> Highlight(Highlight.Kind.INFO, "Spent the same as $than.", ListFilter.MoneyOut)
            else -> Highlight(
                if (d!! > 0) Highlight.Kind.UP else Highlight.Kind.DOWN,
                "Spent ${Money.formatRupees(abs(d))} ${if (d > 0) "more" else "less"} than $than" +
                    (c.deltaPercent?.let { " (${signed(it)}%)" } ?: "") + ".",
                ListFilter.MoneyOut,
            )
        }
        // With nothing last month every category would read "new": that is noise, so skip the change lines.
        if (c.previousOutPaise != null) c.categoryChanges.filter { abs(it.deltaPaise) >= MIN_CHANGE }.take(3).forEach { ch ->
            out += when {
                ch.beforePaise == 0L -> Highlight(Highlight.Kind.NEW, "${ch.name}: ${Money.formatRupees(ch.nowPaise)}, nothing in $prevName.", ListFilter.Category(ch.categoryId))
                ch.nowPaise == 0L -> Highlight(Highlight.Kind.DOWN, "No ${ch.name} this month (${Money.formatRupees(ch.beforePaise)} in $prevName).", ListFilter.Category(ch.categoryId))
                else -> Highlight(
                    if (ch.deltaPaise > 0) Highlight.Kind.UP else Highlight.Kind.DOWN,
                    "${ch.name} ${if (ch.deltaPaise > 0) "up" else "down"} ${Money.formatRupees(abs(ch.deltaPaise))} (${signed(ch.percent!!)}%).",
                    ListFilter.Category(ch.categoryId),
                )
            }
        }
        c.newPayees.take(2).forEach { p ->
            out += Highlight(Highlight.Kind.NEW, "New: ${p.payee}, ${Money.formatRupees(p.totalPaise)}${if (p.count > 1) " over ${p.count} payments" else ""}.")
        }
        c.biggestPayments.firstOrNull()?.let { b ->
            out += Highlight(Highlight.Kind.INFO, "Biggest payment: ${Money.formatRupees(b.amountPaise)} to ${b.payee} on ${DAY.format(b.day)}.")
        }
        val un = c.uncategorisedShare()
        if (un >= 0.2f) {
            // Said early: if most money has no category, the category lines above are a rough picture.
            out.add(1, Highlight(
                Highlight.Kind.INFO,
                "${Money.formatRupees(c.uncategorisedPaise)} (${(un * 100).roundToInt()}%) still needs a category, so the split is rough.",
                ListFilter.Category(DefaultCategories.UNCATEGORISED),
            ))
        }
        return out.take(max)
    }

    /** Up to [max] saving ideas, each with numbers taken straight from [c]. */
    fun tips(c: MonthComparison, max: Int = 3): List<Tip> {
        val tips = mutableListOf<Tip>()
        c.categoryChanges.firstOrNull { it.deltaPaise >= MIN_CHANGE * 5 && it.beforePaise > 0 && (it.percent ?: 0) >= 15 }?.let { ch ->
            tips += Tip("${ch.name} is up ${Money.formatRupees(ch.deltaPaise)} on ${monthName(c.previousMonth)}. Getting back to ${monthName(c.previousMonth)}'s ${Money.formatRupees(ch.beforePaise)} would save that much.")
        }
        c.frequentPayees.firstOrNull { it.count >= 4 }?.let { p ->
            tips += Tip("${p.count} payments to ${p.payee} came to ${Money.formatRupees(p.totalPaise)}. Making half as many would save about ${Money.formatRupees(p.totalPaise / 2)}.")
        }
        val card = c.byMode[PaymentMode.CREDIT_CARD] ?: 0
        if (c.outPaise > 0 && card * 100 / c.outPaise >= 40) {
            tips += Tip("${Money.formatRupees(card)} (${card * 100 / c.outPaise}%) went on credit card. Paying the full bill by the due date avoids interest.")
        }
        if (c.uncategorisedShare() >= 0.2f) {
            tips += Tip("Sort the ${c.uncategorisedCount} payments without a category (${Money.formatRupees(c.uncategorisedPaise)}): the tips get sharper once you can see where that money went.")
        }
        val top = c.categoryChanges.filter { it.nowPaise > 0 }.maxByOrNull { it.nowPaise }
        if (top != null && c.outPaise > 0 && top.nowPaise * 100 / c.outPaise >= 40) {
            tips += Tip("${top.name} is ${top.nowPaise * 100 / c.outPaise}% of your spending (${Money.formatRupees(top.nowPaise)}). A monthly limit there is the biggest single lever.")
        }
        return tips.take(max)
    }

    private fun MonthComparison.uncategorisedShare() = if (outPaise == 0L) 0f else uncategorisedPaise.toFloat() / outPaise

    /** Below ₹100 a change is noise, not news. */
    private const val MIN_CHANGE = 100_00L

    private fun signed(p: Int) = if (p > 0) "+$p" else "−${abs(p)}"
    fun monthName(yearMonth: String): String = runCatching { MONTH.format(YearMonth.parse(yearMonth)) }.getOrDefault(yearMonth)
    private val MONTH = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
}

/** Money out per month for the trend chart, oldest first; months with no payments show as 0. */
data class MonthPoint(val month: String, val outPaise: Long)

object MonthTrend {
    fun from(lastMonth: String, count: Int, totals: List<MonthlyTotal>, categories: List<CategoryEntity>): List<MonthPoint> {
        val end = YearMonth.parse(lastMonth)
        val byMonth = totals.groupBy { it.yearMonth }
        return (count - 1 downTo 0).map { back ->
            val m = end.minusMonths(back.toLong()).toString()
            MonthPoint(m, MonthSummary.from(byMonth[m].orEmpty(), categories).moneyOutPaise)
        }
    }
}
