package com.spendchecker.core.categorize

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
