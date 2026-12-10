package com.spendchecker.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.spendchecker.core.llm.InsightWriter
import com.spendchecker.core.llm.LlmModel
import com.spendchecker.core.llm.MonthFacts
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * On demand, for docs/LLM_BAKEOFF.md: how long the summary model takes on a phone CPU. Skipped unless a model
 * was copied into the debug app's private files (the summary itself is not logged, only its timing). Install the
 * app and test APKs first (a reinstall clears the folder), then copy and start the test without reinstalling:
 *   adb push models/llm/qwen3-0.6b /data/local/tmp/
 *   adb shell run-as com.spendchecker sh -c 'mkdir -p files/llm && cp -r /data/local/tmp/qwen3-0.6b files/llm/'
 *   adb shell am instrument -w -e class com.spendchecker.app.LlmOnDeviceTest com.spendchecker.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class LlmOnDeviceTest {
    private val facts = MonthFacts(
        monthName = "December 2026", previousName = "Nov", throughDay = null,
        outPaise = 43_856_00, previousOutPaise = 38_989_00, inPaise = 50_000_00,
        categories = listOf(MonthFacts.Category("Food & Dining", 14_728_00, 11_350_00), MonthFacts.Category("Shopping", 9_690_00, 12_640_00)),
        uncategorisedPaise = 2_489_00, uncategorisedCount = 3,
        frequentPayees = listOf(MonthFacts.Payee("Swiggy", 6_000_00, 9)),
        newPayees = listOf(MonthFacts.Payee("Moonlight Kitchen", 399_00, 1)),
        biggest = MonthFacts.Biggest("a furniture shop", 12_000_00, "4 Dec"),
        byMode = listOf("UPI" to 37_449_00L, "Credit card" to 6_407_00L),
    )

    @Test
    fun summaryTimeOnDevice() {
        val root = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "llm")
        val models = root.listFiles().orEmpty().filter { File(it, "config.json").exists() }.map(::LlmModel).filter { it.exists }
        assumeTrue("push a model first (see class doc)", models.isNotEmpty())
        val cores = Runtime.getRuntime().availableProcessors()
        models.forEach { m ->
            val t0 = System.nanoTime()
            m.open(threads = cores.coerceIn(1, 4)).use { gen ->
                val loadMs = (System.nanoTime() - t0) / 1_000_000
                val o = InsightWriter(gen).write(facts)
                val g = o.generation
                Log.i("LlmOnDeviceTest", "${m.name} on $cores cores: load $loadMs ms, prompt ${g.promptTokens} + ${g.newTokens} new tokens " +
                    "in ${g.millis} ms (%.1f tokens/s), usable=${o.insight != null}".format(g.tokensPerSecond))
                assertThat(g.newTokens).isGreaterThan(0)
            }
        }
    }
}
