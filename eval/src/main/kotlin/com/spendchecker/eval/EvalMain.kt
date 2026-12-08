package com.spendchecker.eval

import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.MerchantDictionary
import com.spendchecker.core.embedding.MiniLmEmbeddingProvider
import com.spendchecker.core.parsing.SmsPipeline
import java.io.File
import kotlin.system.exitProcess

/**
 * ./gradlew :eval:run                    -> train + locked-test metrics
 * ./gradlew :eval:run --args=--relock    -> re-lock the test set (only after ADDING labelled data)
 * ./gradlew :eval:run --args=--tune      -> grid-search model thresholds on TRAIN only
 * ./gradlew :eval:run --args=--details   -> list TRAIN misses (test misses are never printed)
 */
fun main(args: Array<String>) {
    val dataFile = File("eval/data/labelled.csv")
    val lockFile = File("eval/data/test_set.lock")
    val rows = Csv.parseWithHeader(dataFile.readText()).map(LabelledSms::from)
    val (test, train) = rows.partition { Split.isTest(it.id) }

    val fingerprint = Split.fingerprint(test)
    if ("--relock" in args || !lockFile.exists()) {
        lockFile.writeText("$fingerprint\n# ${test.size} test rows locked. Do not tune rules or prompts against them.\n")
        println("Locked test set: ${test.size} rows")
    } else if (lockFile.readLines().first().trim() != fingerprint) {
        System.err.println("Locked test set has changed! Someone edited test rows. Revert, or --relock if you only added data.")
        exitProcess(1)
    }

    val dictionary = MerchantDictionary.loadDefault()
    val modelDir = File("models/minilm")
    val provider = if (File(modelDir, MiniLmEmbeddingProvider.MODEL_FILE).exists()) MiniLmEmbeddingProvider.fromDirectory(modelDir) else null
    if (provider == null) println("(model not found — run scripts/fetch_model.sh; model columns will be n/a)\n")

    if ("--tune" in args) {
        requireNotNull(provider) { "--tune needs the model" }
        val anchors = EmbeddingCategorizer(provider).anchors
        println("Tuning on TRAIN only (${train.size} rows). minScore x minMargin -> end-to-end accuracy")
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

    val model = provider?.let { EmbeddingCategorizer(it) }
    val evaluator = Evaluator(SmsPipeline(), Categorizer(dictionary), model?.let { Categorizer(dictionary, it) }, model)
    evaluator.run(train) // warm-up so timings aren't dominated by class loading
    val trainReport = evaluator.run(train)
    println(trainReport.format("TRAIN"))
    if ("--details" in args) trainReport.misses.forEach { println("  miss $it") }
    println()
    println(evaluator.run(test).format("TEST (locked)"))
    provider?.let {
        val start = System.nanoTime(); repeat(200) { i -> it.embed(listOf("Merchant $i")) }
        println("\nModel latency (laptop JVM): %.2f ms per merchant".format((System.nanoTime() - start) / 1e6 / 200))
    }
    if (rows.any { it.synthetic }) {
        println("\nNOTE: dataset contains synthetic rows — numbers are not resume-ready until real masked SMS are labelled.")
    }
}
