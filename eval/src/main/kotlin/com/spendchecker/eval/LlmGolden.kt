package com.spendchecker.eval

import com.spendchecker.core.llm.LlmModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File

/**
 * Writes golden/<model>/generate_golden.json from OUR engine, for exports the Python reference can't load
 * (the Qwen3 and SmolLM2 int8 files use a GroupQueryAttention attribute that needs onnxruntime > 1.19, and this Mac's
 * Python 3.9 can't install a newer one). It is then a regression lock, not a cross-check; "source" says which.
 * Same prompt and settings as eval/tools/llm_reference.py.
 */
object LlmGolden {
    private const val SYSTEM = "You are a helpful assistant. Answer in plain English."
    private const val USER = "In two short sentences, why is it useful to track monthly spending?"
    private const val MAX_NEW = 40

    fun write(name: String) {
        val m = LlmModel(File("models/llm/$name"))
        require(m.exists) { "run scripts/fetch_llm.sh $name first" }
        m.open().use { gen ->
            val prompt = gen.chatPrompt(SYSTEM, USER)
            val r = gen.generate(prompt, maxNewTokens = MAX_NEW)
            val ids = gen.tokenizer.encode(r.text)
            val json = buildJsonObject {
                put("system", SYSTEM); put("user", USER); put("prompt", prompt)
                put("max_new_tokens", MAX_NEW)
                put("source", "kotlin OnnxTextGenerator (regression lock: Python reference can't load this export, or ORT 1.19 vs 1.32 flips a near-tie first token)")
                putJsonArray("token_ids") { ids.forEach { add(JsonPrimitive(it)) } }
                put("text", r.text)
            }
            val out = File("core/llm/golden/$name/generate_golden.json").apply { parentFile.mkdirs() }
            out.writeText(Json { prettyPrint = true }.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), json))
            println("${ids.size} tokens -> $out: ${r.text}")
        }
    }
}
