package com.spendchecker.core.categorize

import com.google.common.truth.Truth.assertThat
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.PaymentMode
import org.junit.jupiter.api.Test

class PersonalLearnerTest {

    private val provider = FakeEmbeddingProvider()
    private val embed: (String) -> FloatArray = { VectorMath.l2Normalize(provider.embed(listOf(it)).single()) }
    private val ctx = LearnContext(PaymentMode.UPI, "ybl", 25_000)
    private fun fix(name: String, cat: String) = LearnExample(name, PaymentMode.UPI, "ybl", 25_000, cat)

    @Test
    fun `a fixed shop teaches similar shops, not unrelated ones`() {
        val learner = PersonalLearner(embed, provider.dimension, emptyList(), listOf(fix("Gupta Kirana Store", "groceries")), gate = 2f)
        val similar = learner.suggest("Sharma Kirana Store", ctx)
        assertThat(similar?.categoryId).isEqualTo("groceries")
        assertThat(similar?.source).isEqualTo(CategorySource.LEARNED)
        assertThat(learner.suggest("Zeta Motors", ctx)).isNull()
    }

    @Test
    fun `the head learns from examples and stays quiet when unsure`() {
        val examples = listOf(
            fix("Hotel Annapoorna Meals", "food"), fix("Annapoorna Tiffin Meals", "food"),
            fix("City Pharmacy Medicals", "health"), fix("Apollo Medicals Pharmacy", "health"),
        )
        val learner = PersonalLearner(embed, provider.dimension, examples, emptyList(), tau = 2f)
        assertThat(learner.suggest("Meals Corner", ctx)?.categoryId).isEqualTo("food")
        assertThat(learner.suggest("Night Medicals", ctx)?.categoryId).isEqualTo("health")
        // Strict gate: nothing is confident enough, so the payment falls through to the model.
        val strict = PersonalLearner(embed, provider.dimension, examples, emptyList(), tau = 2f, gate = 0.99f)
        assertThat(strict.suggest("Meals Corner", ctx)).isNull()
    }

    @Test
    fun `training is deterministic`() {
        val examples = listOf(fix("Annapoorna Meals", "food"), fix("Apollo Medicals", "health"))
        val a = PersonalLearner(embed, provider.dimension, examples, emptyList(), tau = 2f).suggest("Meals Hub", ctx)
        val b = PersonalLearner(embed, provider.dimension, examples, emptyList(), tau = 2f).suggest("Meals Hub", ctx)
        assertThat(a).isEqualTo(b)
    }

    @Test
    fun `only named debits are learnable, and handles come from UPI ids`() {
        assertThat(PersonalLearner.learnable("gupta kirana", Direction.DEBIT)).isTrue()
        assertThat(PersonalLearner.learnable("gupta kirana", Direction.CREDIT)).isFalse()
        assertThat(PersonalLearner.learnable("upi:q123@ybl", Direction.DEBIT)).isFalse()
        assertThat(PersonalLearner.learnable("unknown", Direction.DEBIT)).isFalse()
        assertThat(PersonalLearner.upiHandle("Shop.1@OKAXIS")).isEqualTo("okaxis")
        assertThat(PersonalLearner.upiHandle("AMAZON PAY INDIA")).isNull()
    }

    @Test
    fun `public examples are dictionary brands plus the shipped invented examples`() {
        val dictionary = MerchantDictionary.loadDefault()
        val pub = PersonalLearner.publicExamples(dictionary)
        assertThat(pub.size).isGreaterThan(dictionary.size)
        val known = DefaultCategories.ALL.map { it.id }.toSet()
        assertThat(pub.map { it.categoryId }.toSet() - known).isEmpty()
    }

    @Test
    fun `categorizer order - user fix and dictionary beat learned, learned beats the model`() {
        val categorizer = Categorizer(MerchantDictionary.loadDefault(), EmbeddingCategorizer(provider))
        val learned = LearnedLookup { _, _ -> CategoryResult("health", CategorySource.LEARNED, 0.9f) }
        fun cat(key: String, overrides: Map<String, String> = emptyMap(), dir: Direction = Direction.DEBIT) =
            categorizer.categorize(key, key, dir, overrides = { overrides[it] }, learned = learned)
        assertThat(cat("swiggy").source).isEqualTo(CategorySource.DICTIONARY)
        assertThat(cat("qwerty shop", mapOf("qwerty shop" to "travel")).categoryId).isEqualTo("travel")
        assertThat(cat("qwerty shop").source).isEqualTo(CategorySource.LEARNED)
        assertThat(cat("qwerty shop", dir = Direction.CREDIT).categoryId).isEqualTo(DefaultCategories.INCOME)
        assertThat(cat("upi:q1@ybl").categoryId).isEqualTo(DefaultCategories.UNCATEGORISED)
    }
}
