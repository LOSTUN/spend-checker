package com.spendchecker.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.spendchecker.app.ml.ModelHolder
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.VectorMath
import com.spendchecker.core.embedding.EmbeddingModel
import com.spendchecker.core.embedding.GoldenVectors
import org.junit.AfterClass
import org.junit.Test
import org.junit.runner.RunWith

/** The model bundled in the APK must give the same vectors on the phone as on the laptop. */
@RunWith(AndroidJUnit4::class)
class ModelOnDeviceTest {

    companion object {
        private val provider by lazy {
            ModelHolder.loadProvider(InstrumentationRegistry.getInstrumentation().targetContext)
        }

        @JvmStatic @AfterClass fun close() = provider.close()
    }

    @Test
    fun vectorsMatchLaptopGoldenFile() {
        val testAssets = InstrumentationRegistry.getInstrumentation().context.assets
        val golden = GoldenVectors.parse(testAssets.open("model_golden.tsv").bufferedReader().readText())
        GoldenVectors.TEXTS.forEach { text ->
            val cos = VectorMath.cosine(golden.getValue(text), provider.embed(listOf(text)).single())
            Log.i("ModelOnDeviceTest", "golden cosine '$text' = $cos")
            assertThat(cos).isGreaterThan(0.999f)
        }
    }

    @Test
    fun unknownMerchantIsCategorisedOnDevice() {
        val model = EmbeddingModel.SHIPPED.categorizer(provider)
        assertThat(model.match("Sharma Medical Store")?.categoryId).isEqualTo("health")
        assertThat(model.match("Punjabi Dhaba")?.categoryId).isEqualTo("food")
    }

    @Test
    fun latencyPerMerchantIsLow() {
        provider.embed(listOf("warm up"))
        val start = System.nanoTime()
        repeat(100) { provider.embed(listOf("Merchant $it Store")) }
        val msPer = (System.nanoTime() - start) / 1e6 / 100
        Log.i("ModelOnDeviceTest", "Embedding model on-device latency: %.2f ms per merchant".format(msPer))
        assertThat(msPer).isLessThan(100.0)
    }
}
