package com.spendchecker.core.data

import com.spendchecker.core.categorize.CategoryKind
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.model.Direction

/**
 * The dashboard's numbers for one month, from the `monthly_totals` view (excluded rows already left out).
 *
 * Moving money between your own pockets is not income or spending: paying a card bill, sending money to a
 * friend, investing. Categories of kind TRANSFER (Transfers, Investments) are therefore left out of
 * [moneyInPaise] and [moneyOutPaise] and shown on their own in [transfersOutPaise] / [transfersInPaise].
 */
data class MonthSummary(
    val moneyInPaise: Long,
    val moneyOutPaise: Long,
    val transfersOutPaise: Long,
    val transfersInPaise: Long,
    /** Spending (debits, no transfers) per category, biggest first. */
    val spendingByCategory: List<CategorySpend>,
    /** Debits still waiting for a category: what the "fix these" banner counts. */
    val uncategorisedCount: Int,
) {
    data class CategorySpend(val categoryId: String, val totalPaise: Long, val txnCount: Int, val share: Float)

    companion object {
        val EMPTY = MonthSummary(0, 0, 0, 0, emptyList(), 0)

        fun from(totals: List<MonthlyTotal>, categories: List<CategoryEntity>): MonthSummary {
            val kinds = categories.associate { it.id to it.kind }
            fun isTransfer(t: MonthlyTotal) = kinds[t.categoryId] == CategoryKind.TRANSFER.name
            val debits = totals.filter { it.direction == Direction.DEBIT }
            val credits = totals.filter { it.direction == Direction.CREDIT }
            val spending = debits.filterNot(::isTransfer)
            val moneyOut = spending.sumOf { it.totalPaise }
            val byCategory = spending.groupBy { it.categoryId }
                .map { (id, rows) -> id to (rows.sumOf { it.totalPaise } to rows.sumOf { it.txnCount }) }
                .filter { it.second.first > 0 }
                .sortedByDescending { it.second.first }
                .map { (id, v) -> CategorySpend(id, v.first, v.second, if (moneyOut == 0L) 0f else v.first.toFloat() / moneyOut) }
            return MonthSummary(
                moneyInPaise = credits.filterNot(::isTransfer).sumOf { it.totalPaise },
                moneyOutPaise = moneyOut,
                transfersOutPaise = debits.filter(::isTransfer).sumOf { it.totalPaise },
                transfersInPaise = credits.filter(::isTransfer).sumOf { it.totalPaise },
                spendingByCategory = byCategory,
                uncategorisedCount = debits.filter { it.categoryId == DefaultCategories.UNCATEGORISED }.sumOf { it.txnCount },
            )
        }
    }
}
