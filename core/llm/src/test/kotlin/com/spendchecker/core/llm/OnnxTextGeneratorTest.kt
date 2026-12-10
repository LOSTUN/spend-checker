package com.spendchecker.core.llm

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.io.File

/**
 * For every fetched model, the Kotlin decode loop must produce the same tokens as the Python reference run
 * (eval/tools/llm_reference.py -> golden/<model>/generate_golden.json) for the same prompt and settings.
 * The reference uses Python onnxruntime 1.19 and the app 1.32: their kernels round slightly differently,
 * which can flip a greedy pick at a near-tie (a synonym), so the start must match exactly and the rest 90%.
 */
class OnnxTextGeneratorTest {
    @ParameterizedTest(name = "{0}") @MethodSource("models")
    fun `greedy output matches the reference run`(m: LlmModel) = m.open().use { gen ->
        val golden = Json.parseToJsonElement(File(Models.golden, "${m.name}/generate_golden.json").readText()).jsonObject
        val prompt = gen.chatPrompt(golden.str("system"), golden.str("user"))
        assertThat(prompt).isEqualTo(golden.str("prompt"))
        val max = golden.getValue("max_new_tokens").jsonPrimitive.int
        val streamed = mutableListOf<String>()
        val r = gen.generate(prompt, maxNewTokens = max, onText = { streamed += it })
        val ids = golden.getValue("token_ids").jsonArray.map { it.jsonPrimitive.int }
        val ours = gen.tokenizer.encode(r.text).toList()
        assertThat(ours.take(20)).isEqualTo(ids.take(20))
        val same = ours.zip(ids).count { (a, b) -> a == b }
        assertThat(same.toDouble() / ids.size).isAtLeast(0.9)
        assertThat(r.newTokens).isEqualTo(ids.size)
        assertThat(streamed).hasSize(ids.size)
        // Prompt longer than one prefill chunk, so chunked prefill is exercised.
        assertThat(r.promptTokens).isGreaterThan(OnnxTextGenerator.PREFILL_CHUNK)
        println("LLM ${m.name}: $same/${ids.size} tokens identical to the reference; laptop %.1f tokens/s".format(r.tokensPerSecond))
    }

    @ParameterizedTest(name = "{0}") @MethodSource("models")
    fun `cancelling stops between tokens`(m: LlmModel) = m.open().use { gen ->
        var calls = 0
        val r = gen.generate(gen.chatPrompt("Be brief.", "Count to fifty."), maxNewTokens = 50, cancelled = { calls++ >= 3 })
        assertThat(r.newTokens).isEqualTo(3)
    }

    private fun kotlinx.serialization.json.JsonObject.str(k: String) = getValue(k).jsonPrimitive.content

    companion object {
        @JvmStatic fun models(): List<LlmModel> = Models.present("generate_golden.json").also {
            assumeTrue(it.isNotEmpty(), "run scripts/fetch_llm.sh first")
        }
    }
}
