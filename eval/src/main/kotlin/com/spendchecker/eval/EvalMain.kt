package com.spendchecker.eval

import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.llm.LlmModel

import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.MerchantDictionary
import com.spendchecker.core.categorize.VectorMath
import com.spendchecker.core.categorize.PersonalLearner
import com.spendchecker.core.embedding.EmbeddingModel
import com.spendchecker.core.embedding.OnnxEmbeddingProvider
import com.spendchecker.core.parsing.SmsPipeline
import java.io.File
import kotlin.system.exitProcess

/** One labelled CSV with its own locked 20% test split. */
data class Dataset(val name: String, val dataFile: File, val lockFile: File) {
    lateinit var train: List<LabelledSms>
    lateinit var test: List<LabelledSms>
    val present get() = dataFile.exists()

    /** Loads rows and checks the test-set lock. Returns false if the lock is broken. */
    fun load(relock: Boolean): Boolean {
        val rows = Csv.parseWithHeader(dataFile.readText()).map(LabelledSms::from)
        val (te, tr) = rows.partition { Split.isTest(it.id) }
        test = te; train = tr
        val fingerprint = Split.fingerprint(test)
        if (relock || !lockFile.exists()) {
            lockFile.writeText("$fingerprint\n# ${test.size} test rows locked. Do not tune rules or prompts against them.\n")
            println("[$name] locked test set: ${test.size} rows")
        } else if (lockFile.readLines().first().trim() != fingerprint) {
            System.err.println("[$name] locked test set has changed! Someone edited test rows. Revert, or --relock if you only added data.")
            return false
        }
        return true
    }
}

/**
 * ./gradlew :eval:run                    -> REAL (headline, if eval/data/real/ exists) + SYNTHETIC, train + locked test
 * ./gradlew :eval:run --args=--relock    -> re-lock the test sets (only after ADDING labelled data)
 * ./gradlew :eval:run --args=--tune      -> grid-search model thresholds on TRAIN only
 * ./gradlew :eval:run --args=--learn-sim -> replay REAL in date order: fixes vs memory vs learned head
 * ./gradlew :eval:run --args=--export-pretrain -> write the public pretraining examples for the app
 * ./gradlew :eval:run --args=--details   -> list TRAIN misses (test misses are never printed)
 * ./gradlew :eval:run --args="--insights [--llm qwen1.5b] [--variant A|B|C|D] [--limit N] [--with-test]"
 *                                       -> AI month summary (model 2) fed by model 1, TRAIN outputs printed
 * ./gradlew :eval:run --args="--llm-bakeoff [--variant B,D] [--with-test]" -> every fetched summary model × hand-off
 *                                          variant: score, file size, time, memory (docs/LLM_BAKEOFF.md)
 * ./gradlew :eval:run --args="--llm-golden <name>" -> lock core/llm's generator golden for a model Python can't run
 *
 * Real SMS live in eval/data/real/ (git-ignored, see eval/data/README.md); without them only SYNTHETIC runs.
 */
fun main(args: Array<String>) {
    args.indexOf("--llm-golden").takeIf { it >= 0 }?.let { LlmGolden.write(args[it + 1]); return }
    val datasets = listOf(
        Dataset("REAL", File("eval/data/real/labelled_real.csv"), File("eval/data/real/test_set.lock")),
        Dataset("SYNTHETIC", File("eval/data/labelled.csv"), File("eval/data/test_set.lock")),
    ).filter { it.present }
    if (!datasets.all { it.load(relock = "--relock" in args) }) exitProcess(1)

    val dictionary = MerchantDictionary.loadDefault()
    // --model minilm runs the previous model, for before/after comparisons; default = the one the app ships.
    val which = args.indexOf("--model").takeIf { it >= 0 }?.let { EmbeddingModel.valueOf(args[it + 1].uppercase().replace('-', '_')) }
        ?: EmbeddingModel.SHIPPED
    val modelDir = File("models/${which.dir}")
    val provider = if (File(modelDir, OnnxEmbeddingProvider.MODEL_FILE).exists()) OnnxEmbeddingProvider.fromDirectory(which, File("models")) else null
    println("Embedding model: ${which.version}\n")
    if (provider == null) println("(model not found — run scripts/fetch_model.sh; model columns will be n/a)\n")

    if ("--tune" in args) {
        requireNotNull(provider) { "--tune needs the model" }
        val train = datasets.flatMap { it.train }
        val anchors = EmbeddingCategorizer(provider).anchors
        println("Tuning on TRAIN only (${train.size} rows from ${datasets.joinToString { it.name }}). minScore x minMargin -> end-to-end accuracy")
        val results = buildList {
            for (score in (0..12).map { it * 0.05f }) for (margin in listOf(0f, 0.01f, 0.02f, 0.03f, 0.05f)) {
                val m = EmbeddingCategorizer(provider, minScore = score, minMargin = margin, precomputedAnchors = anchors)
                val r = Evaluator(SmsPipeline(), Categorizer(dictionary), Categorizer(dictionary, m), m).run(train)
                add(Triple(score, margin, r.categoryEndToEnd))
            }
        }
        // Best accuracy; ties go to the stricter (higher) thresholds, which leave doubtful merchants uncategorised.
        results.sortedWith(compareByDescending<Triple<Float, Float, Ratio>> { it.third.hit }.thenByDescending { it.first }.thenByDescending { it.second })
            .take(10).forEach { (s, mg, r) -> println("minScore=%.2f minMargin=%.2f -> %s".format(s, mg, r)) }
        return
    }

    if ("--export-pretrain" in args) {
        requireNotNull(provider) { "--export-pretrain needs the model" }
        // Synthetic TRAIN rows only: invented data, and the locked test rows stay out of anything shipped.
        exportPretrain(LearnSim(dictionary, provider, which.categorizer(provider)), datasets.first { it.name == "SYNTHETIC" }.train)
        return
    }
    if ("--insights" in args || "--llm-bakeoff" in args) {
        val real = requireNotNull(datasets.firstOrNull { it.name == "REAL" }) { "the AI summary eval needs the real set" }
        requireNotNull(provider) { "the AI summary eval needs model 1 (scripts/fetch_model.sh)" }
        // Model 1 exactly as the eval's end-to-end column: dictionary + bge-small.
        val setup = InsightsEval.Setup(Categorizer(dictionary, which.categorizer(provider)), provider)
        val variants = args.indexOf("--variant").takeIf { it >= 0 }?.let { args[it + 1].split(',').map(InsightsEval.Variant::valueOf) }
        if ("--llm-bakeoff" in args) {
            InsightsEval.bakeoff(setup, real.train, real.test, variants ?: InsightsEval.Variant.entries, withTest = "--with-test" in args)
        } else {
            val limit = args.indexOf("--limit").takeIf { it >= 0 }?.let { args[it + 1].toInt() } ?: Int.MAX_VALUE
            val llm = args.indexOf("--llm").takeIf { it >= 0 }?.let { args[it + 1] } ?: "qwen0.5b"
            InsightsEval.run(setup, real.train, real.test, LlmModel(File("models/llm/$llm")), variants?.single() ?: InsightsEval.Variant.D,
                limit, withTest = "--with-test" in args)
        }
        return
    }
    if ("--learn-sim" in args) {
        requireNotNull(provider) { "--learn-sim needs the model" }
        val real = requireNotNull(datasets.firstOrNull { it.name == "REAL" }) { "--learn-sim needs the real set" }
        runLearnSim(LearnSim(dictionary, provider, which.categorizer(provider)), dictionary, real.train, real.test, which.learnTau, which.learnGate)
        return
    }

    val model = provider?.let { which.categorizer(it) }
    val dayOne = provider?.let { p ->
        PersonalLearner(
            { VectorMath.l2Normalize(p.embed(listOf(it)).single()) }, p.dimension, PersonalLearner.publicExamples(dictionary), emptyList(),
            tau = which.learnTau, gate = which.learnGate,
        )
    }
    val evaluator = Evaluator(SmsPipeline(), Categorizer(dictionary), model?.let { Categorizer(dictionary, it) }, model, dayOne)
    evaluator.run(datasets.first().train) // warm-up so timings aren't dominated by class loading
    val dumpUnknown = args.indexOf("--dump-unknown").takeIf { it >= 0 }?.let { File(args[it + 1]) }
    val dumped = mutableListOf<String>()
    for (d in datasets) {
        val trainReport = evaluator.run(d.train)
        println(trainReport.format("${d.name} — TRAIN"))
        if ("--details" in args) trainReport.misses.forEach { println("  miss $it") }
        println()
        val testReport = evaluator.run(d.test)
        println(testReport.format("${d.name} — TEST (locked)"))
        for ((split, r) in listOf("train" to trainReport, "test" to testReport)) r.unknownShops.forEach { u ->
            dumped += listOf(d.name, split, u.id, u.display, u.gold, u.miniLm, u.endToEnd).joinToString("\t")
        }
        println()
    }
    dumpUnknown?.let { f ->
        f.parentFile?.mkdirs()
        f.writeText((listOf("dataset\tsplit\tid\tdisplay\tgold\tminilm\te2e") + dumped).joinToString("\n", postfix = "\n"))
        println("Wrote ${dumped.size} unknown-shop rows to $f (local only: it holds real shop names)")
    }
    provider?.let {
        val start = System.nanoTime(); repeat(200) { i -> it.embed(listOf("Merchant $i")) }
        println("Model latency (laptop JVM): %.2f ms per merchant".format((System.nanoTime() - start) / 1e6 / 200))
    }
    if (datasets.none { it.name == "REAL" }) {
        println("\nNOTE: no real data found (eval/data/real/labelled_real.csv) — synthetic numbers only, not resume-ready.")
    }
}
