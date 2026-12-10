package com.spendchecker.core.embedding

import com.google.common.truth.Truth.assertThat
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.VectorCodec
import com.spendchecker.core.categorize.VectorMath
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.io.File
import kotlin.math.sqrt

/** Runs the REAL shipped model (bge-small). Needs scripts/fetch_model.sh to have been run. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OnnxEmbeddingProviderTest {

    private val provider = OnnxEmbeddingProvider.fromDirectory(EmbeddingModel.SHIPPED, File(System.getProperty("models.dir")))
    private val categorizer = EmbeddingCategorizer(provider, minScore = 0f, minMargin = 0f)

    @AfterAll fun close() = provider.close()

    @Test
    fun `vectors have 384 dims and unit length`() {
        val v = provider.embed(listOf("Swiggy")).single()
        assertThat(v.size).isEqualTo(384)
        assertThat(sqrt(v.fold(0.0) { a, x -> a + x * x })).isWithin(1e-4).of(1.0)
    }

    @Test
    fun `deterministic and batch equals single`() {
        val texts = listOf("Swiggy", "a much longer merchant name with many words in it", "Ola")
        val batch = provider.embed(texts)
        texts.forEachIndexed { i, t ->
            val single = provider.embed(listOf(t)).single()
            assertThat(VectorMath.cosine(batch[i], single)).isWithin(1e-5f).of(1f)
        }
        assertThat(provider.embed(listOf("Ola")).single().toList()).isEqualTo(provider.embed(listOf("Ola")).single().toList())
    }

    @Test
    fun `empty input gives empty output`() {
        assertThat(provider.embed(emptyList())).isEmpty()
    }

    @Test
    fun `similar meanings are closer than unrelated ones`() {
        val (cab, taxi, pizza) = provider.embed(listOf("cab ride", "taxi service", "pizza restaurant"))
        assertThat(VectorMath.cosine(cab, taxi)).isGreaterThan(VectorMath.cosine(cab, pizza))
    }

    @ParameterizedTest
    @CsvSource(
        "Sharma Medical Store, health",
        "Indian Coffee House, food",
        "Shell Petrol Pump, transport",
        "Fresh Vegetables Mart, groceries",
        "Bright Future Tuition Classes, education",
    )
    fun `unseen merchants land in the obvious category`(merchant: String, expected: String) {
        assertThat(categorizer.match(merchant)?.categoryId).isEqualTo(expected)
    }

    @Test
    fun `anchors cover all model targets`() {
        assertThat(categorizer.anchors.keys).containsExactlyElementsIn(DefaultCategories.MODEL_TARGETS.map { it.id })
    }

    @Test
    fun `matches golden vectors (the phone test checks the same file)`() {
        val golden = File(System.getProperty("golden.file"))
        val current = GoldenVectors.TEXTS.zip(provider.embed(GoldenVectors.TEXTS)).toMap()
        if (System.getProperty("update.golden") == "true" || !golden.exists()) {
            golden.writeText(GoldenVectors.format(current))
        }
        val expected = GoldenVectors.parse(golden.readText())
        GoldenVectors.TEXTS.forEach { t ->
            assertThat(VectorMath.cosine(expected.getValue(t), current.getValue(t))).isGreaterThan(0.9999f)
        }
    }

    @Test
    fun `vector codec round trips`() {
        val v = provider.embed(listOf("Swiggy")).single()
        assertThat(VectorCodec.decode(VectorCodec.encode(v)).toList()).isEqualTo(v.toList())
        assertThat(VectorCodec.encode(v)).hasLength(384 * 4)
    }

    @Test
    fun `latency is reasonable on the laptop`() {
        provider.embed(listOf("warm up"))
        val start = System.nanoTime()
        repeat(100) { provider.embed(listOf("Merchant $it Store")) }
        val msPer = (System.nanoTime() - start) / 1e6 / 100
        println("${provider.modelVersion} JVM latency: %.2f ms per merchant".format(msPer))
        assertThat(msPer).isLessThan(50.0)
    }
}
