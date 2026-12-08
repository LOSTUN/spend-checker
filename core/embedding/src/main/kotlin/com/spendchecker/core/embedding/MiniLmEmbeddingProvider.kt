package com.spendchecker.core.embedding

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.spendchecker.core.categorize.EmbeddingProvider
import com.spendchecker.core.categorize.VectorMath
import com.spendchecker.core.categorize.WordPieceTokenizer
import java.io.File
import java.nio.LongBuffer

/**
 * all-MiniLM-L6-v2 (int8 ONNX) sentence embeddings, run with ONNX Runtime.
 * Same code on the laptop (onnxruntime JVM) and the phone (onnxruntime-android).
 *
 * Pipeline: WordPiece tokens -> transformer -> mean pooling over real tokens -> L2 normalise
 * (matches the model's 1_Pooling/config.json + Normalize module).
 */
class MiniLmEmbeddingProvider(
    modelBytes: ByteArray,
    vocab: List<String>,
    maxLength: Int = 32,
    threads: Int = 2,
) : EmbeddingProvider, AutoCloseable {

    override val modelVersion: String = MODEL_VERSION
    override val dimension: Int = 384

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        modelBytes,
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        },
    )
    private val inputNames = session.inputNames
    private val tokenizer = WordPieceTokenizer(vocab, maxLength)

    /**
     * Thread-safe: OrtSession.run may be called concurrently.
     *
     * Each text runs on its own, with no padding. The int8 model quantises activations per run, so padding
     * a short text inside a batch measurably changes its vector (cosine ~0.99). One merchant must get the
     * same vector, and so the same category, whatever it was batched with. ~1 ms per text, so this is cheap.
     */
    override fun embed(texts: List<String>): List<FloatArray> = texts.map(::embedOne)

    private fun embedOne(text: String): FloatArray {
        val e = tokenizer.encode(text)
        val len = e.attentionMask.sum()
        val ids = LongArray(len) { e.inputIds[it].toLong() }
        val mask = LongArray(len) { 1L }
        val types = LongArray(len) { e.tokenTypeIds[it].toLong() }
        val shape = longArrayOf(1, len.toLong())
        val tensors = buildMap {
            put("input_ids", OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape))
            put("attention_mask", OnnxTensor.createTensor(env, LongBuffer.wrap(mask), shape))
            if ("token_type_ids" in inputNames) put("token_type_ids", OnnxTensor.createTensor(env, LongBuffer.wrap(types), shape))
        }
        try {
            session.run(tensors).use { result ->
                @Suppress("UNCHECKED_CAST")
                val hidden = result.get(0).value as Array<Array<FloatArray>> // [1][len][384]
                return VectorMath.l2Normalize(meanPool(hidden[0], mask, 0, len))
            }
        } finally {
            tensors.values.forEach { it.close() }
        }
    }

    private fun meanPool(tokens: Array<FloatArray>, mask: LongArray, offset: Int, len: Int): FloatArray {
        val out = FloatArray(dimension)
        var count = 0
        for (t in 0 until len) {
            if (mask[offset + t] == 0L) continue
            count++
            val v = tokens[t]
            for (d in 0 until dimension) out[d] += v[d]
        }
        if (count > 0) for (d in 0 until dimension) out[d] /= count
        return out
    }

    override fun close() = session.close()

    companion object {
        const val MODEL_VERSION = "minilm-l6-v2-qint8@1110a24"
        const val MODEL_FILE = "model.onnx"
        const val VOCAB_FILE = "vocab.txt"

        fun fromDirectory(dir: File): MiniLmEmbeddingProvider {
            val model = File(dir, MODEL_FILE)
            val vocab = File(dir, VOCAB_FILE)
            require(model.exists() && vocab.exists()) { "MiniLM files missing in $dir — run scripts/fetch_model.sh" }
            return MiniLmEmbeddingProvider(model.readBytes(), vocab.readLines())
        }
    }
}
