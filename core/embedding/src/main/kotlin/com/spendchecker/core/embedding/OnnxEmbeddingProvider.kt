package com.spendchecker.core.embedding

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.EmbeddingProvider
import com.spendchecker.core.categorize.VectorMath
import com.spendchecker.core.categorize.WordPieceTokenizer
import java.io.File
import java.nio.LongBuffer

/** How a model turns per-token outputs into one sentence vector (from each model's pooling config). */
enum class Pooling { MEAN, CLS }

/**
 * The small BERT-style embedding models the app can run. Both use the same uncased WordPiece vocab
 * (identical vocab.txt, git blob fb140275) and 384 dimensions. Files: models/<dir>/{model.onnx,vocab.txt},
 * fetched and checksum-verified by scripts/fetch_model.sh.
 */
/**
 * [minScore]/[minMargin]: EmbeddingCategorizer thresholds (`--tune`); [learnTau]/[learnGate]: PersonalLearner
 * memory and head thresholds (`--learn-sim`). All chosen on the TRAIN split only, per model, because each
 * model's similarity scores sit in a different range.
 */
enum class EmbeddingModel(
    val version: String, val dir: String, val pooling: Pooling,
    val minScore: Float, val minMargin: Float, val learnTau: Float, val learnGate: Float,
) {
    /** sentence-transformers/all-MiniLM-L6-v2, int8 arm64 export. Shipped in 0.1–0.3; kept for comparison. */
    MINILM("minilm-l6-v2-qint8@1110a24", "minilm", Pooling.MEAN, minScore = 0.40f, minMargin = 0.02f, learnTau = 0.40f, learnGate = 0.4f),
    /** BAAI/bge-small-en-v1.5 (MIT), int8 export from Xenova/bge-small-en-v1.5 @ ea104da. Won the bake-off. */
    /**
     * Its cosines sit higher than MiniLM's; any margin rule cost accuracy on train, so it always picks the best.
     * Learner: memory only. The learned head added nothing over memory in the train replay (84.6% both) and,
     * before any fix, lowered train end-to-end (REAL 78.3% -> 76.3%, SYNTHETIC 98.7% -> 94.9%), so it is off.
     */
    BGE_SMALL("bge-small-en-v1.5-qint8@ea104da", "bge-small", Pooling.CLS, minScore = 0.50f, minMargin = 0.0f, learnTau = 0.65f, learnGate = 2f /* head off: no probability reaches it */);

    /** The category matcher with this model's thresholds. */
    fun categorizer(provider: EmbeddingProvider, anchors: Map<String, List<FloatArray>>? = null) =
        EmbeddingCategorizer(provider, minScore = minScore, minMargin = minMargin, precomputedAnchors = anchors)

    companion object {
        /** The model the app bundles (app/build.gradle.kts copies models/bge-small into assets/model/). */
        val SHIPPED = BGE_SMALL
    }
}

/**
 * Sentence embeddings from a small int8 ONNX BERT model, run with ONNX Runtime.
 * Same code on the laptop (onnxruntime JVM) and the phone (onnxruntime-android).
 *
 * Pipeline: WordPiece tokens -> transformer -> pooling ([EmbeddingModel.pooling]: mean over real tokens,
 * or the [CLS] token) -> L2 normalise.
 */
class OnnxEmbeddingProvider(
    private val model: EmbeddingModel,
    modelBytes: ByteArray,
    vocab: List<String>,
    maxLength: Int = 32,
    threads: Int = 2,
) : EmbeddingProvider, AutoCloseable {

    override val modelVersion: String = model.version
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
                val pooled = when (model.pooling) {
                    Pooling.MEAN -> meanPool(hidden[0], mask, 0, len)
                    Pooling.CLS -> hidden[0][0].copyOf()
                }
                return VectorMath.l2Normalize(pooled)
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
        const val MODEL_FILE = "model.onnx"
        const val VOCAB_FILE = "vocab.txt"

        /** [modelsRoot] = the repo's models/ folder. */
        fun fromDirectory(model: EmbeddingModel, modelsRoot: File): OnnxEmbeddingProvider {
            val dir = File(modelsRoot, model.dir)
            val file = File(dir, MODEL_FILE)
            val vocab = File(dir, VOCAB_FILE)
            require(file.exists() && vocab.exists()) { "${model.name} files missing in $dir — run scripts/fetch_model.sh" }
            return OnnxEmbeddingProvider(model, file.readBytes(), vocab.readLines())
        }
    }
}
