package com.spendchecker.core.data

import com.google.common.truth.Truth.assertThat
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Instrument
import com.spendchecker.core.model.PaymentMode
import org.junit.Test

/** Tapping a dashboard number shows exactly the payments behind it. */
class ListFilterTest {
    private val categories = DefaultCategories.ALL.mapIndexed { i, c ->
        CategoryEntity(c.id, c.name, c.kind.name, c.icon, c.colorHex, i, true, c.description)
    }
    private var id = 0L
    private fun t(dir: Direction, cat: String, paise: Long, mode: PaymentMode = PaymentMode.UPI, excluded: Boolean = false) = TransactionEntity(
        id = ++id, dedupeHash = "h$id", amountPaise = paise, direction = dir, instrument = Instrument.UPI, accountLast4 = null,
        bankCode = "HDFC", senderId = "AX-HDFCBK", merchantKey = "m$id", merchantDisplay = "M$id", occurredAt = 0, receivedAt = 0,
        yearMonth = "2026-12", categoryId = cat, categorySource = CategorySource.NONE, categoryConfidence = 0f,
        isExcluded = excluded, paymentMode = mode, createdAt = 0, updatedAt = 0,
    )

    private val salary = t(Direction.CREDIT, "income", 5_000_000)
    private val fromFriend = t(Direction.CREDIT, "transfers", 100_000)
    private val food = t(Direction.DEBIT, "food", 40_000, PaymentMode.CREDIT_CARD)
    private val groceries = t(Direction.DEBIT, "groceries", 60_000, PaymentMode.UPI)
    private val cardBill = t(Direction.DEBIT, "transfers", 3_000_000, PaymentMode.NET_BANKING)
    private val lentMoney = t(Direction.DEBIT, "food", 20_000, PaymentMode.UPI, excluded = true)
    private val all = listOf(salary, fromFriend, food, groceries, cardBill, lentMoney)

    @Test
    fun `needs-a-category list puts the payee with the most money first`() {
        fun u(key: String, paise: Long, at: Long, payee: String? = null) =
            t(Direction.DEBIT, "uncategorised", paise).copy(merchantKey = key, payeeId = payee, occurredAt = at)
        val small = u("tea stall", 3_000, 1)
        val bigA = u("qr shop", 40_000, 2); val bigB = u("qr shop", 30_000, 5)   // 700 in total, two payments
        val single = u("bike repair", 60_000, 3)
        val nameless1 = u("upi payment", 10_000, 4, "q1@ybl")
        val sorted = ListFilter.sortByImpact(listOf(small, bigA, single, nameless1, bigB))
        assertThat(sorted).containsExactly(bigB, bigA, single, nameless1, small).inOrder()
    }

    @Test
    fun `money in and money out lists match the cards - no transfers, nothing excluded`() {
        assertThat(ListFilter.apply(ListFilter.MoneyIn, all, categories)).containsExactly(salary)
        assertThat(ListFilter.apply(ListFilter.MoneyOut, all, categories)).containsExactly(food, groceries)
        assertThat(ListFilter.apply(ListFilter.Transfers, all, categories)).containsExactly(fromFriend, cardBill)
        assertThat(ListFilter.apply(null, all, categories)).isEqualTo(all)
    }

    @Test
    fun `category filter still shows excluded rows so they can be switched back on`() {
        assertThat(ListFilter.apply(ListFilter.Category("food"), all, categories)).containsExactly(food, lentMoney)
    }

    @Test
    fun `spent via splits money out by payment mode, biggest first`() {
        val modes = ListFilter.spendingByMode(all, categories)
        assertThat(modes.map { it.mode }).containsExactly(PaymentMode.UPI, PaymentMode.CREDIT_CARD).inOrder()
        assertThat(modes[0].totalPaise).isEqualTo(60_000)
        assertThat(modes[0].share).isWithin(0.001f).of(0.6f)
        assertThat(ListFilter.apply(ListFilter.Mode(PaymentMode.CREDIT_CARD), all, categories)).containsExactly(food)
    }
}
