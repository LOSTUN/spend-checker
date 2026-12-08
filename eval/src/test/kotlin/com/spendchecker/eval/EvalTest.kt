package com.spendchecker.eval

import com.google.common.truth.Truth.assertThat
import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.MerchantDictionary
import com.spendchecker.core.parsing.SmsPipeline
import org.junit.jupiter.api.Test

class EvalTest {

    @Test
    fun `csv handles quotes commas and newlines`() {
        val rows = Csv.parse("a,b\n\"x, y\",\"line1\nline2 \"\"q\"\"\"\n")
        assertThat(rows).containsExactly(listOf("a", "b"), listOf("x, y", "line1\nline2 \"q\"")).inOrder()
    }

    @Test
    fun `split is deterministic and roughly 20 percent`() {
        val ids = (1..2000).map { "id$it" }
        val test = ids.count(Split::isTest)
        assertThat(test).isIn(300..500)
        assertThat(ids.map(Split::isTest)).isEqualTo(ids.map(Split::isTest))
    }

    @Test
    fun `fingerprint changes when a test row is edited`() {
        val a = LabelledSms("1", "AX-HDFCBK", "x", true, 100, "DEBIT", "Swiggy", "food")
        assertThat(Split.fingerprint(listOf(a))).isNotEqualTo(Split.fingerprint(listOf(a.copy(category = "groceries"))))
    }

    @Test
    fun `evaluator scores a tiny labelled set`() {
        val rows = listOf(
            LabelledSms("1", "AX-ICICIB", "ICICI Bank Acct XX123 debited for Rs 500.00 on 05-Jan-25; SWIGGY credited. UPI:1.", true, 50000, "DEBIT", "Swiggy", "food"),
            LabelledSms("2", "AX-HDFCBK", "123456 is your OTP. Do not share.", false, null, null, null, null),
            LabelledSms("3", "AX-HDFCBK", "Avl bal is INR 5.00", false, null, null, null, null),
        )
        val r = Evaluator(SmsPipeline(), Categorizer(MerchantDictionary.loadDefault()), null).run(rows)
        assertThat(r.filterPrecision.value).isEqualTo(1.0)
        assertThat(r.filterRecall.value).isEqualTo(1.0)
        assertThat(r.parseExact.value).isEqualTo(1.0)
        assertThat(r.merchantMatch.value).isEqualTo(1.0)
        assertThat(r.categoryEndToEnd.value).isEqualTo(1.0)
        assertThat(r.categoryModel.toString()).isEqualTo("n/a") // no model passed
    }

    @Test
    fun `labelled csv in repo parses and only uses known categories`() {
        val file = generateSequence(java.io.File("").absoluteFile) { it.parentFile }
            .map { java.io.File(it, "eval/data/labelled.csv") }.first { it.exists() }
        val rows = Csv.parseWithHeader(file.readText()).map(LabelledSms::from)
        assertThat(rows.size).isAtLeast(30)
        val known = com.spendchecker.core.categorize.DefaultCategories.ALL.map { it.id }.toSet()
        assertThat(rows.mapNotNull { it.category }.toSet() - known).isEmpty()
        assertThat(rows.map { it.id }.toSet()).hasSize(rows.size)
    }
}
