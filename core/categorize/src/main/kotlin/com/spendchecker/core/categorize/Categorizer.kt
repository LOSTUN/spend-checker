package com.spendchecker.core.categorize

import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction

data class CategoryResult(val categoryId: String, val source: CategorySource, val confidence: Float)

/** A user's "fix-a-category" choices, keyed by merchant key. */
fun interface OverrideLookup { fun categoryFor(merchantKey: String): String? }

/** What the user's fixes taught (PersonalLearner), for one payment; null = no confident suggestion. */
fun interface LearnedLookup { fun suggest(merchantKey: String, merchantDisplay: String): CategoryResult? }

/** Previously computed model results, keyed by merchant key (valid for one model version). */
fun interface ModelCacheLookup { fun cached(merchantKey: String, modelVersion: String): CategoryResult? }

/**
 * Stage 4: cheapest first.
 *   1. user override            (USER, 1.0)
 *   2. built-in rules           (DICTIONARY) — ATM -> cash; P2P UPI, bank transfers, card-bill payments,
 *                                              cash deposits, FASTag recharges -> transfers
 *      QR-only UPI payments ("upi:<id>", no shop name) stop here as uncategorised: nothing to match on,
 *      so they wait for the user's fix, which then applies to every payment to that QR code
 *   3. merchant dictionary      (DICTIONARY, 1.0)
 *   4. learned from user fixes  (LEARNED) — similar fixed shop, or the small learned layer; debits only
 *   5. cached model result      (MODEL)
 *   6. embedding model          (MODEL, cosine score) — debits only
 *   7. credits default to income, everything else to uncategorised (NONE)
 */
class Categorizer(
    private val dictionary: MerchantDictionary,
    private val model: EmbeddingCategorizer? = null,
) {
    fun categorize(
        merchantKey: String,
        merchantDisplay: String,
        direction: Direction,
        overrides: OverrideLookup = OverrideLookup { null },
        cache: ModelCacheLookup = ModelCacheLookup { _, _ -> null },
        learned: LearnedLookup = LearnedLookup { _, _ -> null },
    ): CategoryResult {
        overrides.categoryFor(merchantKey)?.let { return CategoryResult(it, CategorySource.USER, 1f) }

        ruleFor(merchantKey, direction)?.let { return CategoryResult(it, CategorySource.DICTIONARY, 1f) }

        if (isNameless(merchantKey) && direction == Direction.DEBIT) {
            return CategoryResult(DefaultCategories.UNCATEGORISED, CategorySource.NONE, 0f)
        }

        dictionary.categoryFor(merchantKey)?.let { cat ->
            // A refund from Amazon is income, not shopping.
            val id = if (direction == Direction.CREDIT) DefaultCategories.INCOME else cat
            return CategoryResult(id, CategorySource.DICTIONARY, 1f)
        }

        if (direction == Direction.CREDIT) {
            return CategoryResult(DefaultCategories.INCOME, CategorySource.DICTIONARY, 0.5f)
        }

        if (merchantKey != UNKNOWN_KEY) learned.suggest(merchantKey, merchantDisplay)?.let { return it }

        if (model != null && merchantKey != UNKNOWN_KEY) {
            cache.cached(merchantKey, model.modelVersion)?.let { return it }
            model.match(merchantDisplay)?.let { return CategoryResult(it.categoryId, CategorySource.MODEL, it.score) }
        }
        return CategoryResult(DefaultCategories.UNCATEGORISED, CategorySource.NONE, 0f)
    }

    private fun ruleFor(merchantKey: String, direction: Direction): String? = when {
        merchantKey == "atm withdrawal" && direction == Direction.DEBIT -> DefaultCategories.CASH
        merchantKey in TRANSFER_KEYS || merchantKey.startsWith(P2P_PREFIX) -> DefaultCategories.TRANSFERS
        else -> null
    }

    companion object {
        private const val UNKNOWN_KEY = "unknown"
        /** One person (see MerchantNormalizer.personKey): money to or from friends and family is a transfer. */
        private const val P2P_PREFIX = "p2p:"
        /** Money moving between people or your own accounts: not spending, not income. */
        val TRANSFER_KEYS = setOf("upi transfer", "bank transfer", "card bill payment", "cash deposit", "fastag recharge")

        /** A payment the SMS names no shop for: a QR code ("upi:q12345@ybl") or no payee at all. */
        fun isNameless(merchantKey: String) = merchantKey.startsWith("upi:") || merchantKey == "upi payment"
    }
}
