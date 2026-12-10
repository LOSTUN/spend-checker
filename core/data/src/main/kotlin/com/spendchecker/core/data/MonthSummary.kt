package com.spendchecker.core.data

import com.spendchecker.core.categorize.CategoryKind
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.PaymentMode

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

/** Money out for one payment mode ("Spent via"): same rows as Money out (no transfers, nothing excluded). */
data class ModeSpend(val mode: PaymentMode, val totalPaise: Long, val txnCount: Int, val share: Float)

/** What the transaction list is narrowed to. One at a time, so the screen always says what it shows. */
sealed interface ListFilter {
    data class Category(val id: String) : ListFilter
    data object MoneyIn : ListFilter
    data object MoneyOut : ListFilter
    data object Transfers : ListFilter
    data class Mode(val mode: PaymentMode) : ListFilter

    companion object {
        /**
         * Rows behind each dashboard number. Money in/out match the cards exactly: transfers and excluded rows
         * are left out. Category and mode filters show excluded rows too (greyed in the list) so they can be undone.
         */
        fun apply(filter: ListFilter?, txns: List<TransactionEntity>, categories: List<CategoryEntity>): List<TransactionEntity> {
            if (filter == null) return txns
            val transfer = categories.filter { it.kind == CategoryKind.TRANSFER.name }.map { it.id }.toSet()
            fun counted(t: TransactionEntity) = !t.isExcluded && t.categoryId !in transfer
            return when (filter) {
                is Category -> txns.filter { it.categoryId == filter.id }
                MoneyIn -> txns.filter { it.direction == Direction.CREDIT && counted(it) }
                MoneyOut -> txns.filter { it.direction == Direction.DEBIT && counted(it) }
                Transfers -> txns.filter { it.categoryId in transfer && !it.isExcluded }
                is Mode -> txns.filter { it.direction == Direction.DEBIT && counted(it) && it.paymentMode == filter.mode }
            }
        }

        /**
         * "Needs a category", biggest win first: payments are grouped by payee (one fix covers the group), and
         * groups go by total money, then by count. Within a group, newest first. Excluded rows go last.
         */
        fun sortByImpact(txns: List<TransactionEntity>): List<TransactionEntity> {
            fun group(t: TransactionEntity) = when {
                TransactionRepository.canApplyToShop(t.merchantKey) -> "k:" + t.merchantKey
                t.payeeId != null -> "p:" + t.payeeId
                else -> "id:" + t.id
            }
            return txns.groupBy(::group).values
                .sortedWith(
                    compareBy<List<TransactionEntity>> { g -> g.all { it.isExcluded } }
                        .thenByDescending { g -> g.sumOf { it.amountPaise } }
                        .thenByDescending { it.size },
                )
                .flatMap { g -> g.sortedByDescending { it.occurredAt } }
        }

        /** "Spent via": Money out split by payment mode, biggest first. */
        fun spendingByMode(txns: List<TransactionEntity>, categories: List<CategoryEntity>): List<ModeSpend> {
            val out = apply(MoneyOut, txns, categories)
            val total = out.sumOf { it.amountPaise }
            return out.groupBy { it.paymentMode }
                .map { (mode, rows) -> ModeSpend(mode, rows.sumOf { it.amountPaise }, rows.size, if (total == 0L) 0f else rows.sumOf { it.amountPaise }.toFloat() / total) }
                .sortedByDescending { it.totalPaise }
        }
    }
}
