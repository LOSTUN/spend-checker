package com.spendchecker.core.llm

/**
 * Hand-written saving ideas (resources/tips.csv) that model 1 (the embedding model) picks for this month,
 * so model 2 (the summary writer) adapts a fitting idea instead of writing "set a budget".
 *
 * How the pick works: every tip is embedded once ("<category>: <tip>"). For each of the month's top spending
 * areas, a query like "Food & Dining: Swiggy, Zomato" is embedded and the closest unused tip is taken. Shop
 * names matter here: a pub, a cab app or a streaming service pulls the matching idea even when the category
 * alone wouldn't. Tips contain no amounts and no numbers above 10, so they can't carry numbers past [FactGuard].
 *
 * [embed] is any L2-normalised sentence embedder: the app's bge-small, which is already loaded for categorising.
 */
class TipBank(private val embed: (List<String>) -> List<FloatArray>, val tips: List<Tip> = load()) {
    data class Tip(val category: String, val text: String)

    /** One spending area: a category and its biggest shops this month. */
    data class Area(val category: String, val shops: List<String>) {
        val query: String get() = if (shops.isEmpty()) category else "$category: ${shops.joinToString(", ")}"
    }

    private val vectors: List<FloatArray> by lazy { embed(tips.map { "${it.category}: ${it.text}" }) }

    /** Up to [count] different ideas, one per area in order (biggest area first), then general ones. */
    fun pick(areas: List<Area>, count: Int = 3): List<String> {
        val chosen = LinkedHashSet<Int>()
        if (areas.isNotEmpty()) {
            val q = embed(areas.map { it.query })
            for (v in q) {
                if (chosen.size >= count) break
                tips.indices.filter { it !in chosen }.maxByOrNull { dot(v, vectors[it]) }?.let(chosen::add)
            }
        }
        tips.indices.filter { tips[it].category == "Any" && it !in chosen }.forEach { if (chosen.size < count) chosen += it }
        return chosen.map { tips[it].text }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }

    companion object {
        fun load(): List<Tip> = requireNotNull(TipBank::class.java.getResourceAsStream("/tips.csv")) { "tips.csv missing" }
            .bufferedReader().readLines().drop(1).filter { it.isNotBlank() }
            .map { line -> line.substringBefore(',').let { Tip(it, line.substring(it.length + 1)) } }
    }
}
