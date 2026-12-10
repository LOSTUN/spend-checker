package com.spendchecker.eval

import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.EmbeddingProvider
import com.spendchecker.core.categorize.LearnContext
import com.spendchecker.core.categorize.LearnExample
import com.spendchecker.core.categorize.MerchantDictionary
import com.spendchecker.core.categorize.PersonalLearner
import com.spendchecker.core.categorize.VectorMath
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.RawSms
import com.spendchecker.core.parsing.PipelineResult
import com.spendchecker.core.parsing.SmsPipeline
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * `--learn-sim`: does learning from the user's fixes beat today's exact-payee fixes?
 *
 * Replays a split's transactions in date order. Each payment is predicted BEFORE the simulated user sees it
 * (so a fix can only help later payments); when the prediction is wrong, the user fixes it ("all from this
 * payee" where the app allows it). Uses the app's own Categorizer and PersonalLearner, rebuilt after every
 * fix exactly as the app does.
 *
 *  - today   : dictionary + rules + MiniLM, plus exact-payee overrides from fixes (what 0.2 ships)
 *  - +memory : PersonalLearner memory only (head gate 2 = never fires)
 *  - +head   : memory + learned head, no pretraining
 *  - +public : memory + head pretrained on public data (dictionary brands + synthetic SMS) — what ships
 *
 * tau and the head gate are chosen on TRAIN; the locked test split is replayed once.
 */
class LearnSim(private val dictionary: MerchantDictionary, private val provider: EmbeddingProvider) {

    data class SimRow(val id: String, val key: String, val display: String, val dir: Direction, val ex: LearnExample, val at: Long, val order: Int)

    private val categorizer = Categorizer(dictionary, EmbeddingCategorizer(provider))
    private val vectors = HashMap<String, FloatArray>()
    private val embed: (String) -> FloatArray = { t -> vectors.getOrPut(t) { VectorMath.l2Normalize(provider.embed(listOf(t)).single()) } }

    fun rows(labelled: List<LabelledSms>): List<SimRow> {
        val pipeline = SmsPipeline()
        return labelled.withIndex().mapNotNull { (i, r) ->
            if (!r.isTxn || r.category == null) return@mapNotNull null
            val e = pipeline.process(RawSms(r.sender, r.text, 0L)) as? PipelineResult.Extracted ?: return@mapNotNull null
            val ex = LearnExample(e.merchant.display, e.txn.mode, PersonalLearner.upiHandle(e.txn.payeeId), e.txn.amountPaise, r.category)
            SimRow(r.id, e.merchant.key, e.merchant.display, e.txn.direction, ex, e.txn.occurredAtMillis, i)
        }.sortedWith(compareBy({ it.at }, { it.order }))
    }

    /** null tau/gate = that part is off. */
    data class Setup(val tau: Float?, val gate: Float?, val pretrain: List<LearnExample> = emptyList())

    data class Result(val all: Ratio, val unknown: Ratio, val fixes: Int)

    fun replay(stream: List<SimRow>, setup: Setup): Result {
        val overrides = HashMap<String, String>()
        val fixes = ArrayList<LearnExample>()
        var learner: PersonalLearner? = null
        val dictOnly = Categorizer(dictionary)
        var hit = 0; var unkHit = 0; var unkTotal = 0; var fixCount = 0
        for (r in stream) {
            val l = learner
            val got = categorizer.categorize(
                r.key, r.display, r.dir, overrides = { overrides[it] },
                learned = { key, display ->
                    if (l == null || !PersonalLearner.learnable(key, r.dir)) null
                    else l.suggest(display, LearnContext(r.ex.mode, r.ex.upiHandle, r.ex.amountPaise))
                },
            ).categoryId
            val ok = got == r.ex.categoryId
            if (ok) hit++
            if (PersonalLearner.learnable(r.key, r.dir) && dictOnly.categorize(r.key, r.display, r.dir).source == CategorySource.NONE) {
                unkTotal++; if (ok) unkHit++
            }
            if (!ok) {
                fixCount++
                if (r.key !in GENERIC_KEYS) overrides[r.key] = r.ex.categoryId
                if (PersonalLearner.learnable(r.key, r.dir)) fixes += r.ex
            }
            if (learner == null || !ok) learner = build(setup, fixes)
        }
        return Result(Ratio(hit, stream.size), Ratio(unkHit, unkTotal), fixCount)
    }

    private fun build(s: Setup, fixes: List<LearnExample>): PersonalLearner? {
        if (s.tau == null && s.gate == null) return null
        if (fixes.isEmpty() && s.pretrain.isEmpty()) return null
        return PersonalLearner(embed, provider.dimension, s.pretrain, fixes, tau = s.tau ?: 2f, gate = s.gate ?: 2f)
    }

    /** Invented examples only (the synthetic eval set): safe to ship in the APK as pretraining data. */
    fun syntheticExamples(synthetic: List<LabelledSms>): List<LearnExample> =
        rows(synthetic).filter { PersonalLearner.learnable(it.key, it.dir) }.map { it.ex }

    companion object {
        /** Same as TransactionRepository.canApplyToShop: these keys can't take an "all from this payee" fix. */
        val GENERIC_KEYS = setOf("upi payment", "upi transfer", "bank transfer", "unknown")
    }
}

/** `--export-pretrain`: writes the synthetic pretraining examples into core/categorize's resources. */
fun exportPretrain(sim: LearnSim, synthetic: List<LabelledSms>) {
    val out = File("core/categorize/src/main/resources/${PersonalLearner.PRETRAIN_FILE}")
    val examples = sim.syntheticExamples(synthetic)
    out.writeText(Json { prettyPrint = true }.encodeToString(examples) + "\n")
    println("Wrote ${examples.size} synthetic pretraining examples to $out")
}

fun runLearnSim(sim: LearnSim, dictionary: MerchantDictionary, train: List<LabelledSms>, test: List<LabelledSms>) {
    val tr = sim.rows(train); val te = sim.rows(test)
    val pub = PersonalLearner.publicExamples(dictionary)
    println("Learning-layer simulation: payments replayed in date order; a wrong guess is fixed once by the user.")
    println("TRAIN ${tr.size} payments, TEST ${te.size} payments. Public pretraining: ${pub.size} examples. Settings chosen on TRAIN.\n")

    val taus = (6..18).map { it * 0.05f }
    val bestTau = taus.maxBy { sim.replay(tr, LearnSim.Setup(it, null)).all.hit }
    val gates = listOf(0.3f, 0.4f, 0.5f, 0.6f, 0.7f, 0.8f, 0.9f)
    val bestGate = gates.maxBy { sim.replay(tr, LearnSim.Setup(bestTau, it, pub)).all.hit }
    println("Chosen on TRAIN: memory tau = %.2f, head gate = %.1f (app defaults: %.2f, %.1f)\n"
        .format(bestTau, bestGate, PersonalLearner.DEFAULT_TAU, PersonalLearner.DEFAULT_GATE))

    val setups = listOf(
        "today (exact-payee fixes)" to LearnSim.Setup(null, null),
        "+ memory of similar shops" to LearnSim.Setup(PersonalLearner.DEFAULT_TAU, null),
        "+ memory + head" to LearnSim.Setup(PersonalLearner.DEFAULT_TAU, PersonalLearner.DEFAULT_GATE),
        "+ memory + head, public pre" to LearnSim.Setup(PersonalLearner.DEFAULT_TAU, PersonalLearner.DEFAULT_GATE, pub),
    )
    println("%-30s | %-18s %-18s %5s | %-18s %-18s %5s".format("", "TRAIN all", "unknown shops", "fixes", "TEST all", "unknown shops", "fixes"))
    for ((name, s) in setups) {
        val t = sim.replay(tr, s); val r = sim.replay(te, s)
        println("%-30s | %-18s %-18s %5d | %-18s %-18s %5d".format(name, t.all, t.unknown, t.fixes, r.all, r.unknown, r.fixes))
    }
    println("\n'all' = every categorised payment, predicted before its fix. Rows use the app defaults above.")
}
