package com.spendchecker.core.categorize

/** Bag-of-words stand-in for MiniLM (same idea as core/categorize's test fake). */
class FakeEmbeddingProviderForData : EmbeddingProvider {
    override val modelVersion = "fake-bow-1"
    override val dimension = 512
    private val index = mutableMapOf<String, Int>()
    override fun embed(texts: List<String>): List<FloatArray> = texts.map { text ->
        FloatArray(dimension).also { v ->
            text.lowercase().split(Regex("""[^a-z]+""")).filter { it.length > 1 }.forEach { w -> v[index.getOrPut(w) { index.size }] += 1f }
        }
    }
}
