package com.spendchecker.core.data

import com.google.common.truth.Truth.assertThat
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Instrument
import com.spendchecker.core.model.PaymentMode
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** "What changed" compares like with like and never counts transfers or excluded payments. */
class MonthComparisonTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val categories = DefaultCategories.ALL.mapIndexed { i, c ->
        CategoryEntity(c.id, c.name, c.kind.name, c.icon, c.colorHex, i, true, c.description)
    }
    private var id = 0L
    private fun t(
        month: String, day: Int, cat: String, rupees: Long, dir: Direction = Direction.DEBIT,
        key: String = "k${id + 1}", name: String = "Shop ${id + 1}", mode: PaymentMode = PaymentMode.UPI, excluded: Boolean = false,
    ): TransactionEntity {
        val at = LocalDate.parse("$month-%02d".format(day)).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        return TransactionEntity(
            id = ++id, dedupeHash = "h$id", amountPaise = rupees * 100, direction = dir, instrument = Instrument.UPI, accountLast4 = null,
            bankCode = "HDFC", senderId = "AX-HDFCBK", merchantKey = key, merchantDisplay = name, occurredAt = at, receivedAt = at,
            yearMonth = month, categoryId = cat, categorySource = CategorySource.NONE, categoryConfidence = 0f,
            isExcluded = excluded, paymentMode = mode, createdAt = 0, updatedAt = 0,
        )
    }
    private fun compare(now: List<TransactionEntity>, before: List<TransactionEntity>, today: String = "2027-01-15", seen: Set<String> = emptySet()) =
        MonthComparison.from("2026-12", now, before, categories, seen, LocalDate.parse(today), zone)

    @Test
    fun `finished month compares whole months and ignores transfers and excluded rows`() {
        val nov = listOf(t("2026-11", 3, "food", 1000), t("2026-11", 28, "food", 1000))
        val dec = listOf(
            t("2026-12", 2, "food", 3000),
            t("2026-12", 5, "transfers", 50_000),            // card bill: not spending
            t("2026-12", 6, "food", 900, excluded = true),   // lent money: user said don't count
            t("2026-12", 7, "income", 80_000, Direction.CREDIT),
        )
        val c = compare(dec, nov)
        assertThat(c.partial).isFalse()
        assertThat(c.outPaise).isEqualTo(3000_00)
        assertThat(c.previousOutPaise).isEqualTo(2000_00)
        assertThat(c.deltaPercent).isEqualTo(50)
        assertThat(c.inPaise).isEqualTo(80_000_00)
        assertThat(c.categoryChanges.single().categoryId).isEqualTo("food")
    }

    @Test
    fun `running month is compared with the same days of the month before`() {
        val nov = listOf(t("2026-11", 4, "food", 500), t("2026-11", 20, "food", 5000))
        val dec = listOf(t("2026-12", 3, "food", 800))
        val c = compare(dec, nov, today = "2026-12-11")
        assertThat(c.partial).isTrue()
        assertThat(c.throughDay).isEqualTo(11)
        assertThat(c.previousOutPaise).isEqualTo(500_00)   // 20 Nov is after "day 11"
        assertThat(Insights.highlights(c).first().text).isEqualTo("Spent ₹300 more than 1–11 Nov (+60%).")
    }

    @Test
    fun `first month of data says so once instead of calling everything new`() {
        val c = compare(listOf(t("2026-12", 1, "food", 300, key = "a", name = "Cafe A"), t("2026-12", 2, "health", 900, key = "b", name = "Chemist B")), emptyList())
        assertThat(c.previousOutPaise).isNull()
        assertThat(c.newPayees).isEmpty()
        assertThat(Insights.highlights(c).map { it.text }).containsExactly(
            "No payments in Nov to compare with yet. Changes show up here from next month.",
            "Biggest payment: ₹900 to Chemist B on 2 Dec.",
        ).inOrder()
    }

    @Test
    fun `new and gone categories, new payees and the biggest payment`() {
        val nov = listOf(t("2026-11", 1, "travel", 2000, key = "irctc", name = "IRCTC"))
        val dec = listOf(
            t("2026-12", 9, "health", 1690, key = "apollo", name = "Apollo Pharmacy"),
            t("2026-12", 10, "food", 300, key = "irctc", name = "IRCTC"),
            t("2026-12", 11, "food", 120, key = "upi payment", name = "UPI payment"),
        )
        val c = compare(dec, nov, seen = setOf("irctc"))
        val lines = Insights.highlights(c).map { it.text }
        assertThat(lines).contains("No Travel this month (₹2,000 in Nov).")
        assertThat(lines).contains("Health: ₹1,690, nothing in Nov.")
        assertThat(lines).contains("New: Apollo Pharmacy, ₹1,690.")
        assertThat(lines).contains("Biggest payment: ₹1,690 to Apollo Pharmacy on 9 Dec.")
        // "UPI payment" is many unrelated payees, never a "new payee".
        assertThat(c.newPayees.map { it.payee }).containsExactly("Apollo Pharmacy")
    }

    @Test
    fun `lots of uncategorised money is called out early and tapping it opens that list`() {
        val dec = listOf(t("2026-12", 1, "uncategorised", 8000), t("2026-12", 2, "food", 2000))
        val c = compare(dec, listOf(t("2026-11", 1, "food", 2000)))
        val second = Insights.highlights(c)[1]
        assertThat(second.text).isEqualTo("₹8,000 (80%) still needs a category, so the split is rough.")
        assertThat(second.filter).isEqualTo(ListFilter.Category(DefaultCategories.UNCATEGORISED))
        // Uncategorised is not a "category change".
        assertThat(c.categoryChanges.map { it.categoryId }).doesNotContain(DefaultCategories.UNCATEGORISED)
    }

    @Test
    fun `tips use only numbers from the comparison`() {
        val nov = listOf(t("2026-11", 1, "food", 2000, key = "swiggy", name = "Swiggy"))
        val dec = (1..5).map { t("2026-12", it, "food", 800, key = "swiggy", name = "Swiggy", mode = PaymentMode.CREDIT_CARD) } +
            t("2026-12", 9, "groceries", 1000)
        val tips = Insights.tips(compare(dec, nov)).map { it.text }
        assertThat(tips[0]).isEqualTo("Food & Dining is up ₹2,000 on Nov. Getting back to Nov's ₹2,000 would save that much.")
        assertThat(tips[1]).isEqualTo("5 payments to Swiggy came to ₹4,000. Making half as many would save about ₹2,000.")
        assertThat(tips[2]).isEqualTo("₹4,000 (80%) went on credit card. Paying the full bill by the due date avoids interest.")
    }

    @Test
    fun `trend fills months with no payments with zero`() {
        val totals = listOf(
            MonthlyTotal("2026-10", Direction.DEBIT, "food", 500_00, 1),
            MonthlyTotal("2026-12", Direction.DEBIT, "food", 900_00, 2),
            MonthlyTotal("2026-12", Direction.DEBIT, "transfers", 9000_00, 1),
        )
        val points = MonthTrend.from("2026-12", 3, totals, categories)
        assertThat(points).containsExactly(MonthPoint("2026-10", 500_00), MonthPoint("2026-11", 0), MonthPoint("2026-12", 900_00)).inOrder()
    }

    @Test
    fun `AI facts carry the comparison's numbers but never a UPI handle or long number`() {
        val nov = listOf(t("2026-11", 4, "food", 500))
        val dec = listOf(
            t("2026-12", 3, "food", 800, key = "swiggy", name = "Swiggy"),
            t("2026-12", 4, "food", 200, key = "swiggy", name = "Swiggy"),
            t("2026-12", 5, "food", 100, key = "swiggy", name = "Swiggy"),
            t("2026-12", 6, "shopping", 5000, key = "q", name = "someone@okaxis"),
            t("2026-12", 7, "health", 300, key = "p", name = "9876543210"),
        )
        val f = MonthFactsMapper.from(compare(dec, nov, today = "2026-12-11", seen = setOf("old")))
        assertThat(f.monthName).isEqualTo("December 2026")
        assertThat(f.throughDay).isEqualTo(11)
        assertThat(f.outPaise).isEqualTo(6400_00)
        assertThat(f.previousOutPaise).isEqualTo(500_00)
        assertThat(f.categories.first().name).isEqualTo("Shopping")
        assertThat(f.frequentPayees.single().name).isEqualTo("Swiggy")
        assertThat(f.biggest!!.payee).isEqualTo("one payee")
        val prompt = com.spendchecker.core.llm.InsightPrompt.user(f)
        assertThat(prompt).doesNotContain("@")
        assertThat(prompt).doesNotContain("9876543210")
    }
}
