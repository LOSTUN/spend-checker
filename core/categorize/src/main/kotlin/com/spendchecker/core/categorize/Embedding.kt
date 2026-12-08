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
 * Nearest-category matcher. Each category is represented by the embedding of its description
 * (an "anchor"). A merchant is assigned to the closest anchor only if the score is high enough
 * AND clearly ahead of the runner-up; otherwise it stays uncategorised.
 */
class EmbeddingCategorizer(
    private val provider: EmbeddingProvider,
    categories: List<CategoryDef> = DefaultCategories.MODEL_TARGETS,
    private val minScore: Float = 0.35f,
    private val minMargin: Float = 0.03f,
    precomputedAnchors: Map<String, FloatArray>? = null,
) {
    data class Match(val categoryId: String, val score: Float, val margin: Float)

    val anchors: Map<String, FloatArray> = precomputedAnchors ?: run {
        val vectors = provider.embed(categories.map { "${it.name}: ${it.description}" })
        categories.map { it.id }.zip(vectors.map(VectorMath::l2Normalize)).toMap()
    }

    val modelVersion: String get() = provider.modelVersion

    fun match(merchantDisplay: String): Match? {
        val v = provider.embed(listOf(merchantDisplay)).single()
        val ranked = anchors.map { (id, anchor) -> id to VectorMath.cosine(v, anchor) }.sortedByDescending { it.second }
        val (bestId, best) = ranked.firstOrNull() ?: return null
        val margin = best - (ranked.getOrNull(1)?.second ?: 0f)
        return if (best >= minScore && margin >= minMargin) Match(bestId, best, margin) else null
    }
}
