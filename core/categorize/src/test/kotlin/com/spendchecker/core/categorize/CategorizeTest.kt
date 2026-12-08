package com.spendchecker.core.categorize

import com.google.common.truth.Truth.assertThat
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction
import com.spendchecker.core.parsing.MerchantNormalizer
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Deterministic stand-in for MiniLM: bag-of-words, one dimension per distinct word (no collisions).
 * Texts sharing words get similar vectors, which is enough to test the matching logic.
 */
class FakeEmbeddingProvider : EmbeddingProvider {
    override val modelVersion = "fake-bow-1"
    override val dimension = 2048
    var calls = 0
    private val index = mutableMapOf<String, Int>()
    override fun embed(texts: List<String>): List<FloatArray> = texts.map { text ->
        calls++
        FloatArray(dimension).also { v ->
            text.lowercase().split(Regex("""[^a-z]+""")).filter { it.length > 1 }
                .forEach { w -> v[index.getOrPut(w) { index.size }] += 1f }
        }
    }
}

class CategorizeTest {

    private val dictionary = MerchantDictionary.loadDefault()

    @Nested
    inner class Dictionary {
        @Test
        fun `default dictionary loads and only uses known categories`() {
            assertThat(dictionary.size).isAtLeast(60)
            assertThat(dictionary.categoryFor("swiggy")).isEqualTo("food")
            assertThat(dictionary.categoryFor("amazon prime")).isEqualTo("shopping")
            assertThat(dictionary.categoryFor("acme tech")).isNull()
        }

        @Test
        fun `rejects dictionaries with unknown categories`() {
            assertThrows<IllegalArgumentException> {
                MerchantDictionary.fromJson("""{"version":1,"entries":{"x":"not_a_category"}}""")
            }
        }

        @Test
        fun `every normaliser alias resolves to a dictionary entry`() {
            val missing = MerchantNormalizer.DEFAULT_ALIASES.map { it.second.lowercase() }.distinct()
                .filter { it != "atm withdrawal" && dictionary.categoryFor(it) == null }
            assertThat(missing).isEmpty()
        }
    }

    @Nested
    inner class Chain {
        private val provider = FakeEmbeddingProvider()
        // Bag-of-words scores are lower than real sentence embeddings, so the test uses a lower bar.
        private val model = EmbeddingCategorizer(provider, minScore = 0.2f)
        private val categorizer = Categorizer(dictionary, model)

        @Test
        fun `user override beats everything`() {
            val r = categorizer.categorize("swiggy", "Swiggy", Direction.DEBIT, overrides = { "groceries" })
            assertThat(r).isEqualTo(CategoryResult("groceries", CategorySource.USER, 1f))
        }

        @Test
        fun `dictionary hit for known merchant`() {
            assertThat(categorizer.categorize("netflix", "Netflix", Direction.DEBIT))
                .isEqualTo(CategoryResult("entertainment", CategorySource.DICTIONARY, 1f))
        }

        @Test
        fun `rules handle atm and p2p transfers`() {
            assertThat(categorizer.categorize("atm withdrawal", "ATM withdrawal", Direction.DEBIT).categoryId).isEqualTo("cash")
            assertThat(categorizer.categorize("upi transfer", "UPI transfer", Direction.DEBIT).categoryId).isEqualTo("transfers")
        }

        @Test
        fun `credits from known merchants are refunds counted as income`() {
            assertThat(categorizer.categorize("amazon", "Amazon", Direction.CREDIT).categoryId).isEqualTo("income")
            assertThat(categorizer.categorize("acme tech", "Acme Tech", Direction.CREDIT))
                .isEqualTo(CategoryResult("income", CategorySource.DICTIONARY, 0.5f))
        }

        @Test
        fun `model picks closest category for unknown merchant`() {
            val r = categorizer.categorize("city pharmacy medicines", "City Pharmacy Medicines", Direction.DEBIT)
            assertThat(r.source).isEqualTo(CategorySource.MODEL)
            assertThat(r.categoryId).isEqualTo("health")
            assertThat(r.confidence).isAtLeast(0.2f)
        }

        @Test
        fun `low-confidence model result falls back to uncategorised`() {
            val r = categorizer.categorize("qwerty zxcv", "Qwerty Zxcv", Direction.DEBIT)
            assertThat(r).isEqualTo(CategoryResult("uncategorised", CategorySource.NONE, 0f))
        }

        @Test
        fun `cached model result skips the model`() {
            val before = provider.calls
            val cached = CategoryResult("travel", CategorySource.MODEL, 0.8f)
            val r = categorizer.categorize("some hotel", "Some Hotel", Direction.DEBIT,
                cache = { key, version -> if (key == "some hotel" && version == "fake-bow-1") cached else null })
            assertThat(r).isEqualTo(cached)
            assertThat(provider.calls).isEqualTo(before)
        }

        @Test
        fun `without a model unknown merchants are uncategorised`() {
            val r = Categorizer(dictionary).categorize("city pharmacy", "City Pharmacy", Direction.DEBIT)
            assertThat(r.source).isEqualTo(CategorySource.NONE)
        }

        @Test
        fun `unknown merchant key never calls the model`() {
            val before = provider.calls
            categorizer.categorize("unknown", "Unknown", Direction.DEBIT)
            assertThat(provider.calls).isEqualTo(before)
        }

        @Test
        fun `bank transfers, card bill payments and cash deposits are transfers either way`() {
            for (key in listOf("bank transfer", "card bill payment", "cash deposit", "fastag recharge")) {
                assertThat(categorizer.categorize(key, key, Direction.DEBIT).categoryId).isEqualTo("transfers")
                assertThat(categorizer.categorize(key, key, Direction.CREDIT).categoryId).isEqualTo("transfers")
            }
        }

        @Test
        fun `QR-only payments stay uncategorised without calling the model`() {
            val before = provider.calls
            for (key in listOf("upi:q123456789@ybl", "upi payment")) {
                assertThat(categorizer.categorize(key, "UPI payment", Direction.DEBIT))
                    .isEqualTo(CategoryResult("uncategorised", CategorySource.NONE, 0f))
            }
            assertThat(provider.calls).isEqualTo(before)
        }

        @Test
        fun `a fix on one QR code applies to every payment to it, and only to it`() {
            val overrides = OverrideLookup { if (it == "upi:q123456789@ybl") "food" else null }
            assertThat(categorizer.categorize("upi:q123456789@ybl", "UPI payment", Direction.DEBIT, overrides).categoryId).isEqualTo("food")
            assertThat(categorizer.categorize("upi:q999999999@ybl", "UPI payment", Direction.DEBIT, overrides).categoryId).isEqualTo("uncategorised")
        }

        @Test
        fun `a person's key is a transfer both ways unless the user re-labels that one person`() {
            val vendor = MerchantNormalizer.personKey("vendor42@oksbi")
            val friend = MerchantNormalizer.personKey("friend7@okaxis")
            assertThat(categorizer.categorize(friend, "UPI transfer", Direction.DEBIT).categoryId).isEqualTo("transfers")
            assertThat(categorizer.categorize(friend, "UPI transfer", Direction.CREDIT).categoryId).isEqualTo("transfers")
            val overrides = OverrideLookup { if (it == vendor) "entertainment" else null }
            assertThat(categorizer.categorize(vendor, "UPI transfer", Direction.DEBIT, overrides).categoryId).isEqualTo("entertainment")
            assertThat(categorizer.categorize(friend, "UPI transfer", Direction.DEBIT, overrides).categoryId).isEqualTo("transfers")
        }

        @Test
        fun `money received from a QR payment is still income`() {
            assertThat(categorizer.categorize("upi payment", "UPI payment", Direction.CREDIT).categoryId).isEqualTo("income")
        }
    }

    @Nested
    inner class Vectors {
        @Test
        fun `cosine and normalisation`() {
            assertThat(VectorMath.cosine(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f))).isWithin(1e-6f).of(1f)
            assertThat(VectorMath.cosine(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f))).isWithin(1e-6f).of(0f)
            assertThat(VectorMath.cosine(floatArrayOf(0f, 0f), floatArrayOf(1f, 1f))).isEqualTo(0f)
            val n = VectorMath.l2Normalize(floatArrayOf(3f, 4f))
            assertThat(n[0]).isWithin(1e-6f).of(0.6f)
            assertThat(n[1]).isWithin(1e-6f).of(0.8f)
        }

        @Test
        fun `dimension mismatch throws`() {
            assertThrows<IllegalArgumentException> { VectorMath.cosine(floatArrayOf(1f), floatArrayOf(1f, 2f)) }
        }

        @Test
        fun `anchors exist for every model target and exclude uncategorised`() {
            val m = EmbeddingCategorizer(FakeEmbeddingProvider())
            assertThat(m.anchors.keys).containsExactlyElementsIn(DefaultCategories.MODEL_TARGETS.map { it.id })
            assertThat(m.anchors.keys).doesNotContain("uncategorised")
        }
    }

    @Nested
    inner class Tokenizer {
        private val vocab = listOf("[PAD]", "[UNK]", "[CLS]", "[SEP]", "swig", "##gy", "food", "cafe", ".", "-")
        private val tok = WordPieceTokenizer(vocab, maxLength = 8)

        @Test
        fun `splits punctuation lowercases and strips accents`() {
            assertThat(tok.basicTokens("Café-Food.")).containsExactly("cafe", "-", "food", ".").inOrder()
        }

        @Test
        fun `greedy longest-match wordpieces`() {
            assertThat(tok.wordPieces("swiggy")).containsExactly("swig", "##gy").inOrder()
            assertThat(tok.wordPieces("zomato")).containsExactly("[UNK]")
        }

        @Test
        fun `encode adds cls sep pads and masks`() {
            val e = tok.encode("Swiggy food")
            assertThat(e.inputIds.toList()).containsExactly(2, 4, 5, 6, 3, 0, 0, 0).inOrder()
            assertThat(e.attentionMask.toList()).containsExactly(1, 1, 1, 1, 1, 0, 0, 0).inOrder()
            assertThat(e.tokenTypeIds.all { it == 0 }).isTrue()
        }

        @Test
        fun `encode truncates to max length`() {
            val e = tok.encode("food food food food food food food food food")
            assertThat(e.inputIds.first()).isEqualTo(2)
            assertThat(e.inputIds.last()).isEqualTo(3)
            assertThat(e.attentionMask.all { it == 1 }).isTrue()
        }
    }
}
