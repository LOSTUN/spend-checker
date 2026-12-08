package com.spendchecker.core.embedding

/** Golden vectors: one "text<TAB>v1,v2,..." line per string. Shared by JVM and on-device tests. */
object GoldenVectors {
    val TEXTS = listOf("Swiggy", "Sharma Medical Store", "UPI transfer")

    fun parse(text: String): Map<String, FloatArray> = text.lines().filter { it.isNotBlank() }.associate { line ->
        val (k, v) = line.split('\t', limit = 2)
        k to v.split(',').map(String::toFloat).toFloatArray()
    }

    fun format(vectors: Map<String, FloatArray>): String =
        vectors.entries.joinToString("\n", postfix = "\n") { (k, v) -> k + "\t" + v.joinToString(",") }
}
