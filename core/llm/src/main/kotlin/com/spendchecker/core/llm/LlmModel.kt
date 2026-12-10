package com.spendchecker.core.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * How to talk to one model family. All candidates use ChatML turns (`<|im_start|>role ... <|im_end|>`);
 * Qwen3 also thinks out loud unless the assistant turn starts with an empty think block, which is what its
 * own chat template does for `enable_thinking=False`.
 */
enum class ChatTemplate(private val assistantPrefix: String) {
    CHATML(""),
    QWEN3_NO_THINK("<think>\n\n</think>\n\n");

    fun prompt(system: String, user: String): String =
        "<|im_start|>system\n$system<|im_end|>\n<|im_start|>user\n$user<|im_end|>\n<|im_start|>assistant\n$assistantPrefix"

    companion object {
        /** From config.json's `model_type`: qwen2 and llama (SmolLM2) are plain ChatML, qwen3 needs thinking off. */
        fun forModelType(type: String): ChatTemplate = when (type) {
            "qwen3" -> QWEN3_NO_THINK
            "qwen2", "llama" -> CHATML
            else -> error("no chat template for model_type $type")
        }
    }
}

/** A fetched model folder (`scripts/fetch_llm.sh <name>`): model.onnx, tokenizer.json, config.json. */
class LlmModel(val dir: File) {
    val name: String = dir.name
    val modelFile = File(dir, "model.onnx")
    val tokenizerFile = File(dir, "tokenizer.json")
    val modelType: String = Json.parseToJsonElement(File(dir, "config.json").readText()).jsonObject
        .getValue("model_type").jsonPrimitive.content
    val template: ChatTemplate = ChatTemplate.forModelType(modelType)
    val exists: Boolean get() = modelFile.exists() && tokenizerFile.exists()

    fun open(threads: Int = 4): OnnxTextGenerator =
        OnnxTextGenerator(modelFile, BpeTokenizer.fromFile(tokenizerFile), template, threads)

    override fun toString() = name

    companion object {
        /** The bake-off candidates, smallest first (docs/LLM_BAKEOFF.md). */
        val CANDIDATES = listOf("qwen0.5b", "qwen3-0.6b", "qwen1.5b", "qwen3-1.7b", "smollm2-1.7b")
    }
}
