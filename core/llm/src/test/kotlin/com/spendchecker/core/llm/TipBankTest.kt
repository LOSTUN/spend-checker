package com.spendchecker.core.llm

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TipBankTest {
    /** Toy embedder: one dimension per keyword, so the test checks the picking logic, not a model. */
    private val words = listOf("food", "cab", "subscription", "grocer", "shopping")
    private val embed: (List<String>) -> List<FloatArray> = { texts ->
        texts.map { t -> FloatArray(words.size) { i -> if (words[i] in t.lowercase()) 1f else 0f } }
    }
    private val bank = TipBank(embed, listOf(
        TipBank.Tip("Food & Dining", "Cook at home instead of ordering food."),
        TipBank.Tip("Transport", "Take the metro instead of a cab."),
        TipBank.Tip("Entertainment", "Cancel a subscription you don't use."),
        TipBank.Tip("Any", "Set a weekly limit."),
    ))

    @Test
    fun `one idea per area, biggest area first, then general ones`() {
        val picked = bank.pick(listOf(TipBank.Area("Transport", listOf("Cab Co")), TipBank.Area("Food & Dining", emptyList())))
        assertThat(picked).containsExactly("Take the metro instead of a cab.", "Cook at home instead of ordering food.", "Set a weekly limit.").inOrder()
    }

    @Test
    fun `an idea is never repeated`() {
        val picked = bank.pick(listOf(TipBank.Area("Food & Dining", emptyList()), TipBank.Area("Food & Dining", listOf("food court"))))
        assertThat(picked.toSet()).hasSize(picked.size)
    }

    @Test
    fun `the shipped tip bank has no amounts and no numbers above ten`() {
        val tips = TipBank.load()
        assertThat(tips.size).isAtLeast(30)
        tips.forEach { t ->
            assertThat(t.text).doesNotContain("₹")
            Regex("\\d+").findAll(t.text).forEach { assertThat(it.value.toInt()).isAtMost(10) }
        }
    }
}
