package com.spendchecker.core.llm

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The model only sees facts, and nothing it writes reaches the screen with a number the facts don't contain. */
class InsightPromptTest {
    private val facts = MonthFacts(
        monthName = "December 2026", previousName = "Nov", throughDay = 11,
        outPaise = 43_856_00, previousOutPaise = 8_989_00, inPaise = 50_000_00,
        categories = listOf(MonthFacts.Category("Food & Dining", 4_728_00, 1_350_00), MonthFacts.Category("Health", 1_690_00, 640_00)),
        uncategorisedPaise = 32_489_00, uncategorisedCount = 8,
        frequentPayees = listOf(MonthFacts.Payee("Swiggy", 4_000_00, 5)),
        newPayees = listOf(MonthFacts.Payee("Moonlight Kitchen", 399_00, 1)),
        biggest = MonthFacts.Biggest("a shop", 30_000_00, "4 Dec"),
        byMode = listOf("UPI" to 37_449_00L, "Credit card" to 6_407_00L),
    )

    @Test
    fun `fact lines carry the numbers as the app shows them`() {
        assertThat(facts.lines()).containsExactly(
            "Month: December 2026 (1–11 so far)",
            "Spent: ₹43,856 (1–11 Nov: ₹8,989, so ₹34,867 more, +388%)",
            "Money in: ₹50,000",
            "By category: Food & Dining ₹4,728 (up from ₹1,350 in Nov); Health ₹1,690 (up from ₹640 in Nov)",
            "Without a category: ₹32,489 (74% of spending, 8 payments)",
            "Paid most often: Swiggy 5 times, ₹4,000",
            "New this month: Moonlight Kitchen ₹399",
            "Biggest payment: ₹30,000 to a shop on 4 Dec",
            "Paid by: UPI ₹37,449 (85%); Credit card ₹6,407 (14%)",
        ).inOrder()
    }

    @Test
    fun `model 1 hand-off - not-sure line is a fact, ideas go in the prompt but not in the facts`() {
        val f = facts.copy(unsurePaise = 1_200_00, unsureCount = 3, ideas = listOf("Cook at home two nights a week."))
        assertThat(f.lines()).contains("Category not sure: ₹1,200 (3 payments; don't say what these were)")
        assertThat(f.lines().joinToString()).doesNotContain("Cook at home")
        val user = InsightPrompt.user(f)
        assertThat(user).contains("Ideas that may fit")
        assertThat(user).contains("- Cook at home two nights a week.")
        assertThat(InsightPrompt.user(facts)).doesNotContain("Ideas that may fit")
    }

    @Test
    fun `qwen3 prompt turns thinking off`() {
        assertThat(InsightPrompt.prompt(facts, ChatTemplate.QWEN3_NO_THINK)).endsWith("<|im_start|>assistant\n<think>\n\n</think>\n\n")
        assertThat(InsightPrompt.prompt(facts)).endsWith("<|im_start|>assistant\n")
    }

    @Test
    fun `guard passes known numbers, spoken rounding and small counts`() {
        val g = NumberGuard(facts.lines())
        assertThat(g.ok("You spent ₹43,856 this month, ₹34,867 more than last month.")).isTrue()
        assertThat(g.ok("Food went up to about ₹4,700.")).isTrue()             // rounded, within 5%
        assertThat(g.ok("Order from Swiggy 2 or 3 times a week.")).isTrue()    // small counts
        assertThat(g.ok("74% of spending has no category.")).isTrue()
        assertThat(g.ok("Spending rose by 388%.")).isTrue()
    }

    @Test
    fun `guard drops invented or recomputed numbers`() {
        val g = NumberGuard(facts.lines())
        assertThat(g.ok("You could save ₹12,000 a month.")).isFalse()          // not a fact
        assertThat(g.ok("Halving Swiggy saves ₹2,000.")).isFalse()            // derived, not stated
        assertThat(g.ok("Food is 40% of your budget.")).isFalse()
        assertThat(g.ok("You made 57 payments.")).isFalse()
        assertThat(g.ok("Spend Rs. 5,000 less on food.")).isFalse()
    }

    @Test
    fun `parse keeps checked sentences and tips, drops the rest`() {
        val out = """
            Summary: You spent ₹43,856 so far, ₹34,867 more than 1–11 Nov. Most of it, ₹32,489, still has no category.
            You saved ₹9,999 on rent.
            Tips:
            - Sort the 8 payments without a category to see where ₹32,489 went.
            - Swiggy took ₹4,000 over 5 orders; cooking twice a week would help.
            - Cut entertainment to save ₹15,000.
            - Pay the credit card bill of ₹6,407 in full.
        """.trimIndent()
        val w = InsightPrompt.parse(out, facts)!!
        assertThat(w.summary).isEqualTo("You spent ₹43,856 so far, ₹34,867 more than 1–11 Nov. Most of it, ₹32,489, still has no category.")
        assertThat(w.tips).containsExactly(
            "Sort the 8 payments without a category to see where ₹32,489 went.",
            "Swiggy took ₹4,000 over 5 orders; cooking twice a week would help.",
            "Pay the credit card bill of ₹6,407 in full.",
        ).inOrder()
        assertThat(w.droppedSentences).isEqualTo(2)   // ₹9,999 and ₹15,000
    }

    @Test
    fun `fact guard drops dollars, wrong directions and bad advice`() {
        val g = FactGuard(facts)
        assertThat(g.ok("Travel cost $5,272 this month.")).isFalse()
        assertThat(g.ok("Your spending dropped this month.")).isFalse()           // it rose
        assertThat(g.ok("Spending went up by ₹34,867.")).isTrue()
        assertThat(g.ok("Food & Dining fell to ₹4,728.")).isFalse()               // it rose
        assertThat(g.ok("Food & Dining rose to ₹4,728.")).isTrue()
        assertThat(g.ok("Use a credit card for larger purchases.")).isFalse()
        assertThat(g.ok("Savings can be invested in a mutual fund.")).isFalse()
        // Money in ₹50,000 is more than the ₹43,856 spent.
        assertThat(g.ok("My money in was ₹50,000, which is a bit under my total spending.")).isFalse()
        assertThat(g.ok("Money in of ₹50,000 covered the ₹43,856 you spent.")).isTrue()
        assertThat(g.ok("Cook at home twice a week instead of ordering from Swiggy.")).isTrue()
    }

    @Test
    fun `parse undoes the decorations small models add`() {
        val bold = "**Summary:** You spent ₹43,856 so far. Food & Dining rose to ₹4,728.\n\n**Tips:**\n1. Cook at home more often.\n2. Set a weekly limit for Swiggy."
        assertThat(InsightPrompt.parse(bold, facts)!!.tips).containsExactly("Cook at home more often.", "Set a weekly limit for Swiggy.").inOrder()
        val sameLine = "Summary: You spent ₹43,856 so far. Tips: Set a weekly limit for Swiggy. Cook at home more often."
        assertThat(InsightPrompt.parse(sameLine, facts)!!.summary).isEqualTo("You spent ₹43,856 so far.")
        assertThat(InsightPrompt.parse(sameLine, facts)!!.tips).containsExactly("Set a weekly limit for Swiggy.", "Cook at home more often.").inOrder()
        val inline = "- Summary: You spent ₹43,856 so far.\n- Tips: - Cook at home more often. - Set a weekly limit for Swiggy. - Cancel what you don't use."
        val w = InsightPrompt.parse(inline, facts)!!
        assertThat(w.summary).isEqualTo("You spent ₹43,856 so far.")
        assertThat(w.tips).hasSize(3)
    }

    @Test
    fun `too little left after the check means fall back to the written tips`() {
        assertThat(InsightPrompt.parse("Summary: You spent ₹1,11,111.\n- Save ₹5,555.\n- Save ₹6,666.", facts)).isNull()
        assertThat(InsightPrompt.parse("Nothing useful here.", facts)).isNull()
    }

    @Test
    fun `the prompt contains the facts and nothing else about the user`() {
        val p = InsightPrompt.prompt(facts)
        facts.lines().forEach { assertThat(p).contains(it) }
        assertThat(p).startsWith("<|im_start|>system\n")
        assertThat(p).endsWith("<|im_start|>assistant\n")
    }
}
