package com.spendchecker.core.llm

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxTensorLike
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.LongBuffer

/**
 * Greedy text generation with a decoder-only ONNX export that has a key/value cache
 * (inputs `input_ids`, `attention_mask`, `position_ids`, `past_key_values.N.key|value`;
 * outputs `logits`, `present.N.key|value`), as exported by Hugging Face Optimum (Qwen2, Qwen3, Llama/SmolLM2).
 * Layer count and cache shape are read from the model's inputs; `position_ids` is fed only if the export has it.
 *
 * Deterministic on purpose: greedy decoding with the model's own repetition penalty, so the same facts
 * always give the same summary, and the laptop eval measures exactly what the phone will show.
 *
 * Memory: the prompt goes in [PREFILL_CHUNK]-token pieces, because logits are vocab-size (up to 151,936) floats
 * per position; only the last row is ever read.
 */
class OnnxTextGenerator(
    modelFile: File,
    val tokenizer: BpeTokenizer,
    val template: ChatTemplate = ChatTemplate.CHATML,
    threads: Int = 4,
    private val repetitionPenalty: Float = 1.1f,
) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        modelFile.absolutePath,
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        },
    )
    private val layers = session.inputNames.count { it.startsWith("past_key_values.") && it.endsWith(".key") }
    private val kvShape: LongArray = (session.inputInfo.getValue("past_key_values.0.key").info as ai.onnxruntime.TensorInfo).shape
    private val kvHeads = kvShape[1]
    private val headDim = kvShape[3]
    private val hasPositionIds = "position_ids" in session.inputNames
    private val stopIds = listOf("<|im_end|>", "<|endoftext|>").mapNotNull(tokenizer::idOrNull).toSet()
        .also { require(it.isNotEmpty()) { "tokenizer has no end-of-turn token" } }

    data class Result(val text: String, val promptTokens: Int, val newTokens: Int, val millis: Long, val stoppedAtEnd: Boolean) {
        val tokensPerSecond: Double get() = if (millis == 0L) 0.0 else newTokens * 1000.0 / millis
    }

    /**
     * Continues [prompt] (already in chat format, see [chatPrompt]) for up to [maxNewTokens].
     * [onText] gets the text so far after each token; [cancelled] is checked between tokens.
     */
    fun generate(
        prompt: String,
        maxNewTokens: Int = 200,
        onText: (String) -> Unit = {},
        cancelled: () -> Boolean = { false },
    ): Result {
        val start = System.nanoTime()
        val promptIds = tokenizer.encode(prompt)
        val generated = ArrayList<Int>()
        val seen = HashSet<Int>().apply { promptIds.forEach { add(it) } }
        var past: OrtSession.Result? = null
        var pastLen = 0
        var logits: FloatArray
        var stoppedAtEnd = false
        try {
            // Prefill in chunks; keep the cache between chunks.
            var lastLogits: FloatArray? = null
            var i = 0
            while (i < promptIds.size) {
                val chunk = promptIds.copyOfRange(i, minOf(i + PREFILL_CHUNK, promptIds.size))
                val (res, row) = step(chunk, pastLen, past)
                past?.close(); past = res; pastLen += chunk.size; lastLogits = row
                i += chunk.size
            }
            logits = lastLogits ?: error("empty prompt")
            while (generated.size < maxNewTokens && !cancelled()) {
                val next = pick(logits, seen)
                if (next in stopIds) { stoppedAtEnd = true; break }
                generated += next; seen += next
                onText(tokenizer.decode(generated.toIntArray()))
                val (res, row) = step(intArrayOf(next), pastLen, past)
                past?.close(); past = res; pastLen += 1; logits = row
            }
        } finally {
            past?.close()
        }
        return Result(
            text = tokenizer.decode(generated.toIntArray()).trim(),
            promptTokens = promptIds.size, newTokens = generated.size,
            millis = (System.nanoTime() - start) / 1_000_000, stoppedAtEnd = stoppedAtEnd,
        )
    }

    /** Runs [ids] after [pastLen] cached positions; returns the new cache (as a Result to close later) and the last logits row. */
    private fun step(ids: IntArray, pastLen: Int, past: OrtSession.Result?): Pair<OrtSession.Result, FloatArray> {
        val n = ids.size.toLong()
        val owned = ArrayList<OnnxTensor>()
        fun longs(values: LongArray, shape: LongArray) = OnnxTensor.createTensor(env, LongBuffer.wrap(values), shape).also { owned += it }
        try {
            val inputs = HashMap<String, OnnxTensorLike>()
            inputs["input_ids"] = longs(LongArray(ids.size) { ids[it].toLong() }, longArrayOf(1, n))
            inputs["attention_mask"] = longs(LongArray(pastLen + ids.size) { 1L }, longArrayOf(1, pastLen + n))
            if (hasPositionIds) inputs["position_ids"] = longs(LongArray(ids.size) { (pastLen + it).toLong() }, longArrayOf(1, n))
            for (l in 0 until layers) for (kv in KV) {
                inputs["past_key_values.$l.$kv"] = (past?.get("present.$l.$kv")?.get() as OnnxTensorLike?)
                    ?: OnnxTensor.createTensor(env, java.nio.FloatBuffer.allocate(0), longArrayOf(1, kvHeads, 0, headDim)).also { owned += it }
            }
            val res = session.run(inputs)
            val t = res.get("logits").get() as OnnxTensor
            val vocab = t.info.shape[2].toInt()
            val buf = t.floatBuffer
            val row = FloatArray(vocab)
            buf.position((ids.size - 1) * vocab); buf.get(row)
            return res to row
        } finally {
            owned.forEach { it.close() }
        }
    }

    /** Greedy pick after the CTRL-style repetition penalty (the model's generation_config uses 1.1). */
    private fun pick(logits: FloatArray, seen: Set<Int>): Int {
        if (repetitionPenalty != 1f) for (id in seen) {
            if (id < logits.size) logits[id] = if (logits[id] > 0) logits[id] / repetitionPenalty else logits[id] * repetitionPenalty
        }
        var best = 0
        for (i in 1 until logits.size) if (logits[i] > logits[best]) best = i
        return best
    }

    override fun close() = session.close()

    companion object {
        const val PREFILL_CHUNK = 32
        private val KV = arrayOf("key", "value")
    }

    /** One system turn, one user turn, then the assistant's turn left open, in this model's chat format. */
    fun chatPrompt(system: String, user: String): String = template.prompt(system, user)
}
