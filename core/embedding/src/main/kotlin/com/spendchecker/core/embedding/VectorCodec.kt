package com.spendchecker.core.embedding

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** float32 little-endian <-> bytes, for storing vectors in SQLite BLOBs and golden files. */
object VectorCodec {
    fun encode(v: FloatArray): ByteArray =
        ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach(::putFloat) }.array()

    fun decode(bytes: ByteArray): FloatArray {
        require(bytes.size % 4 == 0) { "blob length ${bytes.size} is not a multiple of 4" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 4) { buf.getFloat() }
    }
}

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
