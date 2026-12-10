package com.spendchecker.core.llm

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * The Kotlin decode loop must produce the same tokens as the Python reference run
 * (eval/tools/llm_reference.py -> golden/generate_golden.json) for the same prompt and settings.
 * The reference uses Python onnxruntime 1.19 and the app 1.32: their kernels round slightly differently,
 * which can flip a greedy pick at a near-tie (a synonym), so the start must match exactly and the rest 90%.
 * Skipped when the model has not been fetched (`scripts/fetch_llm.sh`).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OnnxTextGeneratorTest {
    private lateinit var gen: OnnxTextGenerator
    private val golden = Json.parseToJsonElement(File(System.getProperty("golden.dir"), "generate_golden.json").readText()).jsonObject

    @BeforeAll
    fun load() {
        val dir = File(System.getProperty("llm.dir"))
        assumeTrue(File(dir, "model.onnx").exists(), "run scripts/fetch_llm.sh first")
        gen = OnnxTextGenerator(File(dir, "model.onnx"), BpeTokenizer.fromFile(File(dir, "tokenizer.json")))
    }

    @AfterAll
    fun close() { if (::gen.isInitialized) gen.close() }

    @Test
    fun `greedy output matches the reference run`() {
        val prompt = OnnxTextGenerator.chatPrompt(golden.str("system"), golden.str("user"))
        val max = golden.getValue("max_new_tokens").jsonPrimitive.int
        val streamed = mutableListOf<String>()
        val r = gen.generate(prompt, maxNewTokens = max, onText = { streamed += it })
        val ids = golden.getValue("token_ids").jsonArray.map { it.jsonPrimitive.int }
        val ours = gen.tokenizer.encode(r.text).toList()
        assertThat(ours.take(20)).isEqualTo(ids.take(20))
        val same = ours.zip(ids).count { (a, b) -> a == b }
        assertThat(same.toDouble() / ids.size).isAtLeast(0.9)
        assertThat(r.newTokens).isEqualTo(ids.size)
        println("LLM golden: $same/${ids.size} tokens identical to the reference")
        assertThat(streamed).hasSize(ids.size)
        // Prompt longer than one prefill chunk, so chunked prefill is exercised.
        assertThat(r.promptTokens).isGreaterThan(OnnxTextGenerator.PREFILL_CHUNK)
        println("LLM laptop: prompt ${r.promptTokens} tokens, ${r.newTokens} new in ${r.millis} ms (%.1f tokens/s)".format(r.tokensPerSecond))
    }

    @Test
    fun `cancelling stops between tokens`() {
        var calls = 0
        val r = gen.generate(OnnxTextGenerator.chatPrompt("Be brief.", "Count to fifty."), maxNewTokens = 50, cancelled = { calls++ >= 3 })
        assertThat(r.newTokens).isEqualTo(3)
    }

    private fun kotlinx.serialization.json.JsonObject.str(k: String) = getValue(k).jsonPrimitive.content
}
