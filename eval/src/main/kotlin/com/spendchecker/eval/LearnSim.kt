package com.spendchecker.eval

import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.EmbeddingProvider
import com.spendchecker.core.categorize.MerchantDictionary
import com.spendchecker.core.categorize.VectorMath
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.PaymentMode
import com.spendchecker.core.model.RawSms
import com.spendchecker.core.parsing.PipelineResult
import com.spendchecker.core.parsing.SmsPipeline
import kotlin.math.exp
import kotlin.math.log10

/**
 * `--learn-sim`: does a layer that learns from the user's fixes beat today's exact-payee fixes?
 *
 * Replays a split's transactions in date order. Each payment is predicted BEFORE the simulated user sees it
 * (so a fix can only help later payments); when the prediction is wrong, the user fixes it ("all from this
 * payee" where the app allows it). Accuracy is over every categorised transaction.
 *
 *  - today   : dictionary + rules + MiniLM, plus exact-payee overrides from fixes (what 0.2 ships)
 *  - +memory : also remembers each fixed shop's embedding; a new shop close enough (cosine >= tau) to a
 *              fixed one takes its category ("Gupta Kirana" fixed -> "Sharma Kirana" follows)
 *  - +head   : also a small logistic layer over embedding + payment mode + UPI handle + amount band,
 *              retrained on the fixes; used when memory has no close match and the head is confident
 *  - +head, pretrained : the head starts from the train split's labels (test only; train uses 2-fold)
 *
 * tau and the head's confidence gate are chosen on TRAIN; the locked test split is replayed once.
 */
class LearnSim(private val dictionary: MerchantDictionary, private val provider: EmbeddingProvider) {

    data class SimRow(
        val id: String, val key: String, val display: String, val dir: Direction, val mode: PaymentMode,
        val handle: String?, val amountPaise: Long, val at: Long, val order: Int, val gold: String,
    )

    private val model = EmbeddingCategorizer(provider)
    private val categorizer = Categorizer(dictionary, model)
    private val vectors = HashMap<String, FloatArray>()
    private fun vec(text: String) = vectors.getOrPut(text) { VectorMath.l2Normalize(provider.embed(listOf(text)).single()) }

    fun rows(labelled: List<LabelledSms>): List<SimRow> {
        val pipeline = SmsPipeline()
        return labelled.withIndex().mapNotNull { (i, r) ->
            if (!r.isTxn || r.category == null) return@mapNotNull null
            val e = pipeline.process(RawSms(r.sender, r.text, 0L)) as? PipelineResult.Extracted ?: return@mapNotNull null
            SimRow(
                r.id, e.merchant.key, e.merchant.display, e.txn.direction, e.txn.mode,
                e.txn.payeeId?.takeIf { '@' in it }?.substringAfter('@')?.lowercase(),
                e.txn.amountPaise, e.txn.occurredAtMillis, i, r.category,
            )
        }.sortedWith(compareBy({ it.at }, { it.order }))
    }

    /** A shop the dictionary and rules can't place: the model's (and the learning layer's) job. */
    private fun learnable(r: SimRow) = r.dir == Direction.DEBIT && !Categorizer.isNameless(r.key) && r.key != "unknown"

    inner class Learner(private val tau: Float?, private val headGate: Float?, pretrain: List<SimRow> = emptyList(), private val online: Boolean = true,
        /** Public pretraining data (dictionary names) is used whole; personal train rows only where rules don't decide. */
        pretrainAll: Boolean = false,
    ) {
        private val overrides = HashMap<String, String>()
        private val memory = ArrayList<Pair<FloatArray, String>>()
        private val head = headGate?.let { Head() }
        private val examples = ArrayList<SimRow>()

        init {
            if (head != null && pretrain.isNotEmpty()) {
                examples += if (pretrainAll) pretrain else pretrain.filter { learnable(it) && base(it).source != CategorySource.DICTIONARY }
                head.train(examples, epochs = 40)
            }
        }

        private fun base(r: SimRow) = categorizer.categorize(r.key, r.display, r.dir, overrides = { overrides[it] })

        fun predict(r: SimRow): String {
            val b = base(r)
            if (b.source == CategorySource.USER || b.source == CategorySource.DICTIONARY || !learnable(r)) return b.categoryId
            if (tau != null && memory.isNotEmpty()) {
                val v = vec(r.display)
                val (best, label) = memory.maxBy { VectorMath.cosine(v, it.first) }.let { VectorMath.cosine(v, it.first) to it.second }
                if (best >= tau) return label
            }
            if (head != null && headGate != null && examples.isNotEmpty()) {
                val (label, p) = head.predict(r)
                if (p >= headGate) return label
            }
            return b.categoryId
        }

        fun learn(r: SimRow) {
            if (r.key !in GENERIC_KEYS) overrides[r.key] = r.gold
            if (learnable(r) && online) {
                memory += vec(r.display) to r.gold
                if (head != null && online) { examples += r; head.train(examples, epochs = 8) }
            }
        }
    }

    /** Public data only: each dictionary brand as a pretend payment, plus the synthetic (invented) labelled SMS. */
    fun publicPretrain(synthetic: List<LabelledSms>): List<SimRow> =
        dictionary.all().entries.mapIndexed { i, (k, cat) ->
            SimRow("dict_$i", k, k.split(' ').joinToString(" ") { w -> w.replaceFirstChar(Char::uppercase) }, Direction.DEBIT,
                PaymentMode.OTHER, null, 50_000, 0, i, cat)
        } + rows(synthetic).filter { learnable(it) }

    data class Result(val all: Ratio, val unknown: Ratio, val fixes: Int, val firstHalf: Ratio, val secondHalf: Ratio)

    fun replay(stream: List<SimRow>, learner: Learner): Result {
        var hit = 0; var unkHit = 0; var unkTotal = 0; var fixes = 0
        var h1 = 0; var h2 = 0
        val half = stream.size / 2
        val dictOnly = Categorizer(dictionary)
        stream.forEachIndexed { i, r ->
            val ok = learner.predict(r) == r.gold
            if (ok) { hit++; if (i < half) h1++ else h2++ }
            if (r.dir == Direction.DEBIT && dictOnly.categorize(r.key, r.display, r.dir).source == CategorySource.NONE && learnable(r)) {
                unkTotal++; if (ok) unkHit++
            }
            if (!ok) { fixes++; learner.learn(r) }
        }
        return Result(Ratio(hit, stream.size), Ratio(unkHit, unkTotal), fixes, Ratio(h1, half), Ratio(h2, stream.size - half))
    }

    /** Multinomial logistic regression, plain SGD. Tiny: (384 + 33) x 15 weights, about 25 KB as floats. */
    inner class Head {
        private val classes = DefaultCategories.ALL.map { it.id }
        private val dim = provider.dimension + MODES.size + HANDLE_BUCKETS + AMOUNT_BANDS + 1
        private val w = Array(classes.size) { FloatArray(dim) }

        private fun features(r: SimRow): FloatArray {
            val f = FloatArray(dim)
            vec(r.display).copyInto(f)
            var o = provider.dimension
            f[o + r.mode.ordinal] = 1f; o += MODES.size
            r.handle?.let { f[o + Math.floorMod(it.hashCode(), HANDLE_BUCKETS)] = 1f }; o += HANDLE_BUCKETS
            val band = (log10((r.amountPaise / 100.0).coerceAtLeast(1.0)).toInt()).coerceIn(0, AMOUNT_BANDS - 1)
            f[o + band] = 1f; o += AMOUNT_BANDS
            f[o] = 1f
            return f
        }

        private fun probs(x: FloatArray): DoubleArray {
            val z = DoubleArray(classes.size) { c -> var s = 0.0; for (j in x.indices) s += w[c][j] * x[j]; s }
            val m = z.max(); val e = z.map { exp(it - m) }; val sum = e.sum()
            return DoubleArray(z.size) { e[it] / sum }
        }

        fun train(rows: List<SimRow>, epochs: Int, lr: Float = 0.5f, l2: Float = 1e-3f) {
            val xs = rows.map { features(it) }; val ys = rows.map { classes.indexOf(it.gold) }
            repeat(epochs) {
                for (n in xs.indices) {
                    if (ys[n] < 0) continue
                    val p = probs(xs[n])
                    for (c in classes.indices) {
                        val g = (p[c] - if (c == ys[n]) 1.0 else 0.0).toFloat()
                        val wc = w[c]
                        for (j in wc.indices) wc[j] -= lr * (g * xs[n][j] + l2 * wc[j])
                    }
                }
            }
        }

        fun predict(r: SimRow): Pair<String, Float> {
            val p = probs(features(r)); val best = p.indices.maxBy { p[it] }
            return classes[best] to p[best].toFloat()
        }
    }

    companion object {
        /** Same as TransactionRepository.canApplyToShop: these keys can't take an "all from this payee" fix. */
        val GENERIC_KEYS = setOf("upi payment", "upi transfer", "bank transfer", "unknown")
        private val MODES = PaymentMode.entries
        private const val HANDLE_BUCKETS = 16
        private const val AMOUNT_BANDS = 7
    }
}

/** Runs the comparison and prints it; called from main with `--learn-sim`. */
fun runLearnSim(sim: LearnSim, train: List<LabelledSms>, test: List<LabelledSms>, syntheticTrain: List<LabelledSms>) {
    val tr = sim.rows(train); val te = sim.rows(test)
    println("Learning-layer simulation: payments replayed in date order; a wrong guess is fixed once by the user.")
    println("TRAIN ${tr.size} payments, TEST ${te.size} payments. Settings chosen on TRAIN.\n")

    val taus = (6..18).map { it * 0.05f }
    val bestTau = taus.maxBy { sim.replay(tr, sim.Learner(it, null)).all.hit }
    val gates = listOf(0.3f, 0.4f, 0.5f, 0.6f, 0.7f, 0.8f, 0.9f)
    val bestGate = gates.maxBy { sim.replay(tr, sim.Learner(bestTau, it)).all.hit }
    println("Chosen on TRAIN: memory tau = %.2f, head gate = %.1f\n".format(bestTau, bestGate))

    // Pretrained head on train: 2-fold (pretrain on one half, replay the other) so no row predicts itself.
    val (a, b) = tr.partition { Split.isTest(it.id + "#fold") }
    fun twoFold(): LearnSim.Result {
        val r1 = sim.replay(b, sim.Learner(bestTau, bestGate, pretrain = a)); val r2 = sim.replay(a, sim.Learner(bestTau, bestGate, pretrain = b))
        fun add(x: Ratio, y: Ratio) = Ratio(x.hit + y.hit, x.total + y.total)
        return LearnSim.Result(add(r1.all, r2.all), add(r1.unknown, r2.unknown), r1.fixes + r2.fixes, add(r1.firstHalf, r2.firstHalf), add(r1.secondHalf, r2.secondHalf))
    }
    val pub = sim.publicPretrain(syntheticTrain)
    val publicTrain = sim.replay(tr, sim.Learner(bestTau, bestGate, pretrain = pub, pretrainAll = true))
    val publicTest = sim.replay(te, sim.Learner(bestTau, bestGate, pretrain = pub, pretrainAll = true))
    val frozen = sim.replay(te, sim.Learner(null, bestGate, pretrain = tr, online = false))
    val rows = listOf(
        "today (exact-payee fixes)" to (sim.replay(tr, sim.Learner(null, null)) to sim.replay(te, sim.Learner(null, null))),
        "+ memory of similar shops" to (sim.replay(tr, sim.Learner(bestTau, null)) to sim.replay(te, sim.Learner(bestTau, null))),
        "+ memory + learned head" to (sim.replay(tr, sim.Learner(bestTau, bestGate)) to sim.replay(te, sim.Learner(bestTau, bestGate))),
        "+ memory + head pretrained" to (twoFold() to sim.replay(te, sim.Learner(bestTau, bestGate, pretrain = tr))),
    )
    println("Pretrained head, frozen (fixes only as exact-payee overrides): TEST %s, unknown shops %s\n".format(frozen.all, frozen.unknown))
    println("%-28s | %-18s %-18s %5s | %-18s %-18s %5s %s".format("", "TRAIN all", "unknown shops", "fixes", "TEST all", "unknown shops", "fixes", "(2nd half of test)"))
    for ((name, r) in rows) {
        val (t, s) = r
        println("%-28s | %-18s %-18s %5d | %-18s %-18s %5d %s".format(name, t.all, t.unknown, t.fixes, s.all, s.unknown, s.fixes, s.secondHalf))
    }
    println("%-28s | %-18s %-18s %5d | %-18s %-18s %5d %s".format("+ memory + head, PUBLIC pretrain", publicTrain.all, publicTrain.unknown, publicTrain.fixes, publicTest.all, publicTest.unknown, publicTest.fixes, publicTest.secondHalf))
    println("  (PUBLIC = ${pub.size} rows: built-in dictionary brands + synthetic SMS; nothing from the user's own messages)")
    println("\n'all' = every categorised payment, predicted before its fix. Train for the pretrained row is 2-fold.")
}
