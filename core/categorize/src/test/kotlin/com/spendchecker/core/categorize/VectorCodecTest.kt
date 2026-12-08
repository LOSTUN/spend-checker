package com.spendchecker.core.categorize

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class VectorCodecTest {
    @Test
    fun `round trips floats little-endian`() {
        val v = floatArrayOf(1.5f, -0.25f, 0f, Float.MIN_VALUE)
        val bytes = VectorCodec.encode(v)
        assertThat(bytes).hasLength(16)
        assertThat(bytes.take(4)).containsExactly(0.toByte(), 0.toByte(), 0xC0.toByte(), 0x3F.toByte()).inOrder()
        assertThat(VectorCodec.decode(bytes).toList()).isEqualTo(v.toList())
    }

    @Test
    fun `rejects truncated blobs`() {
        assertThrows<IllegalArgumentException> { VectorCodec.decode(ByteArray(5)) }
    }

    @Test
    fun `anchor version changes when phrases change`() {
        val a = EmbeddingCategorizer.anchorVersion("m1")
        val changed = DefaultCategories.MODEL_TARGETS.map { if (it.id == "food") it.copy(description = it.description + ", thali") else it }
        assertThat(EmbeddingCategorizer.anchorVersion("m1", changed)).isNotEqualTo(a)
        assertThat(EmbeddingCategorizer.anchorVersion("m2")).isNotEqualTo(a)
        assertThat(EmbeddingCategorizer.anchorVersion("m1")).isEqualTo(a)
    }
}
