package com.spendchecker.core.categorize

import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.PaymentMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.exp
import kotlin.math.log10

/** One labelled payment the learner trains on: a user's fix, or public pretraining data. */
@Serializable
data class LearnExample(
    val display: String,
    val mode: PaymentMode,
    val upiHandle: String? = null,
    val amountPaise: Long,
    val categoryId: String,
)

/** What the learner needs to know about a payment, besides its shop name. */
data class LearnContext(val mode: PaymentMode, val upiHandle: String?, val amountPaise: Long)

/**
 * Small multinomial logistic regression over: shop-name embedding + payment mode + UPI handle (hashed)
 * + amount band. About (384 + 32) x 15 floats (~25 KB). Trains from zero weights, so the same examples
 * always give the same weights. Not thread-safe while training.
 */
class LearnedHead(private val dimension: Int, private val classes: List<String> = DefaultCategories.ALL.map { it.id }) {
    private val size = dimension + MODES + HANDLE_BUCKETS + AMOUNT_BANDS + 1
    private val w = Array(classes.size) { FloatArray(size) }

    private fun features(v: FloatArray, c: LearnContext): FloatArray {
        val f = FloatArray(size)
        v.copyInto(f)
        var o = dimension
        f[o + c.mode.ordinal] = 1f; o += MODES
        c.upiHandle?.let { f[o + Math.floorMod(it.hashCode(), HANDLE_BUCKETS)] = 1f }; o += HANDLE_BUCKETS
        f[o + amountBand(c.amountPaise)] = 1f; o += AMOUNT_BANDS
        f[o] = 1f
        return f
    }

    private fun probs(x: FloatArray): DoubleArray {
        val z = DoubleArray(classes.size) { k -> var s = 0.0; val wk = w[k]; for (j in x.indices) s += wk[j] * x[j]; s }
        val m = z.max()
        val e = DoubleArray(z.size) { exp(z[it] - m) }
        val sum = e.sum()
        return DoubleArray(z.size) { e[it] / sum }
    }

    /** [data] = (normalised embedding, example). */
    fun train(data: List<Pair<FloatArray, LearnExample>>, epochs: Int = EPOCHS, lr: Float = 0.5f, l2: Float = 1e-3f) {
        val xs = data.map { (v, e) -> features(v, LearnContext(e.mode, e.upiHandle, e.amountPaise)) }
        val ys = data.map { classes.indexOf(it.second.categoryId) }
        repeat(epochs) {
            for (n in xs.indices) {
                if (ys[n] < 0) continue
                val x = xs[n]; val p = probs(x)
                for (k in classes.indices) {
                    val g = (p[k] - if (k == ys[n]) 1.0 else 0.0).toFloat()
                    val wk = w[k]
                    for (j in wk.indices) wk[j] -= lr * (g * x[j] + l2 * wk[j])
                }
            }
        }
    }

    fun predict(v: FloatArray, c: LearnContext): Pair<String, Float> {
        val p = probs(features(v, c))
        val best = p.indices.maxBy { p[it] }
        return classes[best] to p[best].toFloat()
    }

    companion object {
        const val EPOCHS = 40
        private val MODES = PaymentMode.entries.size
        private const val HANDLE_BUCKETS = 16
        private const val AMOUNT_BANDS = 7
        /** ₹1–9, ₹10–99, … ₹10 lakh+. */
        fun amountBand(paise: Long) = log10((paise / 100.0).coerceAtLeast(1.0)).toInt().coerceIn(0, AMOUNT_BANDS - 1)
    }
}

/**
 * Learns from the user's fixes, on the phone, beyond the exact payee that was fixed:
 *  1. memory: a new shop whose name is close (cosine >= [tau]) to a shop the user fixed takes that category
 *  2. head: otherwise the [LearnedHead], trained on public examples + the user's fixes, if confident (>= [gate])
 * Built fresh from the current fixes each time (training takes well under a second).
 * Settings and the measured gain come from `./gradlew :eval:run --args=--learn-sim` (TRAIN split only).
 */
class PersonalLearner(
    private val embed: (String) -> FloatArray,
    dimension: Int,
    publicExamples: List<LearnExample>,
    fixes: List<LearnExample>,
    private val tau: Float = DEFAULT_TAU,
    private val gate: Float = DEFAULT_GATE,
) {
    private val memory = fixes.map { embed(it.display) to it.categoryId }
    /** Only built when it can answer (gate <= 1); some models ship memory only. */
    private val head = if (gate > 1f) null else LearnedHead(dimension).apply { train((publicExamples + fixes).map { embed(it.display) to it }) }

    fun suggest(display: String, context: LearnContext): CategoryResult? {
        val v = embed(display)
        memory.maxByOrNull { VectorMath.cosine(v, it.first) }?.let { (mv, cat) ->
            val sim = VectorMath.cosine(v, mv)
            if (sim >= tau) return CategoryResult(cat, CategorySource.LEARNED, sim)
        }
        val (cat, p) = head?.predict(v, context) ?: return null
        return if (p >= gate) CategoryResult(cat, CategorySource.LEARNED, p) else null
    }

    companion object {
        const val DEFAULT_TAU = 0.40f
        const val DEFAULT_GATE = 0.4f

        /** Shops the learner may decide: debits with a shop name (QR-only and unknown payees can't be matched). */
        fun learnable(merchantKey: String, direction: Direction) =
            direction == Direction.DEBIT && !Categorizer.isNameless(merchantKey) && merchantKey != "unknown"

        /** "abc@okaxis" -> "okaxis": the UPI app/bank tells shops (@paytm QR) from people (@okaxis) a bit. */
        fun upiHandle(payeeId: String?): String? = payeeId?.takeIf { '@' in it }?.substringAfter('@')?.lowercase()

        /**
         * Public pretraining data only (nothing from any user's SMS): each built-in dictionary brand as a
         * pretend payment, plus the invented examples in `learn_pretrain.json` (exported from the synthetic
         * eval set by `./gradlew :eval:run --args=--export-pretrain`).
         */
        fun publicExamples(dictionary: MerchantDictionary): List<LearnExample> {
            val brands = dictionary.all().map { (key, cat) ->
                LearnExample(key.split(' ').joinToString(" ") { w -> w.replaceFirstChar(Char::uppercase) }, PaymentMode.OTHER, null, 50_000, cat)
            }
            val text = PersonalLearner::class.java.getResource("/$PRETRAIN_FILE")?.readText() ?: return brands
            return brands + Json.decodeFromString<List<LearnExample>>(text)
        }

        const val PRETRAIN_FILE = "learn_pretrain.json"
    }
}
