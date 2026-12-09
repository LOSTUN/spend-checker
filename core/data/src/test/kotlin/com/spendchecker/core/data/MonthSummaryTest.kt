package com.spendchecker.core.data

import com.google.common.truth.Truth.assertThat
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.model.Direction
import org.junit.Test

class MonthSummaryTest {

    private val categories = DefaultCategories.ALL.mapIndexed { i, c ->
        CategoryEntity(c.id, c.name, c.kind.name, c.icon, c.colorHex, i, isSystem = true, description = c.description)
    }

    private fun t(dir: Direction, cat: String, paise: Long, n: Int = 1) = MonthlyTotal("2025-01", dir, cat, paise, n)

    @Test
    fun `transfers and investments are kept out of money in and money out`() {
        val s = MonthSummary.from(
            listOf(
                t(Direction.DEBIT, "food", 30_000, 3),
                t(Direction.DEBIT, "shopping", 10_000),
                t(Direction.DEBIT, "transfers", 3_000_000),   // paid the card bill
                t(Direction.DEBIT, "investments", 500_000),   // SIP
                t(Direction.CREDIT, "income", 8_000_000),     // salary
                t(Direction.CREDIT, "transfers", 200_000),    // a friend paid back
            ),
            categories,
        )
        assertThat(s.moneyOutPaise).isEqualTo(40_000)
        assertThat(s.moneyInPaise).isEqualTo(8_000_000)
        assertThat(s.transfersOutPaise).isEqualTo(3_500_000)
        assertThat(s.transfersInPaise).isEqualTo(200_000)
    }

    @Test
    fun `spending by category is biggest first with shares of spending`() {
        val s = MonthSummary.from(
            listOf(t(Direction.DEBIT, "shopping", 10_000), t(Direction.DEBIT, "food", 30_000, 3), t(Direction.DEBIT, "transfers", 99_999)),
            categories,
        )
        assertThat(s.spendingByCategory.map { it.categoryId }).containsExactly("food", "shopping").inOrder()
        assertThat(s.spendingByCategory[0].share).isWithin(1e-6f).of(0.75f)
        assertThat(s.spendingByCategory[0].txnCount).isEqualTo(3)
    }

    @Test
    fun `uncategorised debits are counted for the fix-it banner and still count as spending`() {
        val s = MonthSummary.from(
            listOf(t(Direction.DEBIT, "uncategorised", 12_000, 4), t(Direction.CREDIT, "uncategorised", 5_000, 2)),
            categories,
        )
        assertThat(s.uncategorisedCount).isEqualTo(4)
        assertThat(s.moneyOutPaise).isEqualTo(12_000)
        assertThat(s.moneyInPaise).isEqualTo(5_000)
    }

    @Test
    fun `an empty month is all zeros`() {
        assertThat(MonthSummary.from(emptyList(), categories)).isEqualTo(MonthSummary.EMPTY)
    }
}
