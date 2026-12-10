package com.spendchecker.core.categorize

import kotlin.math.sqrt

/**
 * Turns short texts into vectors. The Android implementation wraps the MiniLM LiteRT model;
 * tests and the JVM eval use other implementations. Must be thread-safe.
 */
interface EmbeddingProvider {
    val modelVersion: String
    val dimension: Int
    fun embed(texts: List<String>): List<FloatArray>
}

object VectorMath {
    fun l2Normalize(v: FloatArray): FloatArray {
        val norm = sqrt(v.fold(0.0) { acc, x -> acc + x * x }).toFloat()
        return if (norm == 0f) v.copyOf() else FloatArray(v.size) { v[it] / norm }
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "dimension mismatch ${a.size} vs ${b.size}" }
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        if (na == 0.0 || nb == 0.0) return 0f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }
}

/**
 * Nearest-category matcher. Each category is represented by several anchor vectors: its name plus each
 * comma-separated phrase of its description ("dhaba", "pathology lab", ...). A merchant's score for a
 * category is its similarity to the closest of those phrases. This works better than one blended
 * vector, where single words get averaged away. The merchant goes to the best category only if the score
 * is high enough AND ahead of the runner-up; otherwise it stays uncategorised.
 */
class EmbeddingCategorizer(
    private val provider: EmbeddingProvider,
    categories: List<CategoryDef> = DefaultCategories.MODEL_TARGETS,
    private val minScore: Float = DEFAULT_MIN_SCORE,
    private val minMargin: Float = DEFAULT_MIN_MARGIN,
    precomputedAnchors: Map<String, List<FloatArray>>? = null,
) {
    data class Match(val categoryId: String, val score: Float, val margin: Float)

    val anchors: Map<String, List<FloatArray>> = precomputedAnchors ?: computeAnchors(provider, categories)

    val modelVersion: String get() = provider.modelVersion

    fun match(merchantDisplay: String): Match? {
        val v = provider.embed(listOf(merchantDisplay)).single()
        val ranked = anchors.map { (id, phrases) -> id to phrases.maxOf { VectorMath.cosine(v, it) } }
            .sortedByDescending { it.second }
        val (bestId, best) = ranked.firstOrNull() ?: return null
        val margin = best - (ranked.getOrNull(1)?.second ?: 0f)
        return if (best >= minScore && margin >= minMargin) Match(bestId, best, margin) else null
    }

    companion object {
        // Defaults for tests and fakes. Real models use their own tuned values (EmbeddingModel in core:embedding).
        const val DEFAULT_MIN_SCORE = 0.40f
        const val DEFAULT_MIN_MARGIN = 0.02f

        fun phrases(category: CategoryDef): List<String> =
            (listOf(category.name) + category.description.split(',')).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        /**
         * Identifies a set of stored anchors: the model version plus a hash of the phrases. A changed
         * description in an app update then forces a recompute, even with the same model.
         */
        fun anchorVersion(modelVersion: String, categories: List<CategoryDef> = DefaultCategories.MODEL_TARGETS): String {
            val text = categories.joinToString("|") { c -> c.id + ":" + phrases(c).joinToString(",") }
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            return modelVersion + "#" + digest.take(6).joinToString("") { "%02x".format(it) }
        }

        fun computeAnchors(provider: EmbeddingProvider, categories: List<CategoryDef> = DefaultCategories.MODEL_TARGETS) =
            categories.associate { c -> c.id to provider.embed(phrases(c)).map(VectorMath::l2Normalize) }
    }
}
