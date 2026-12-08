package com.spendchecker.eval

import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.MerchantDictionary
import com.spendchecker.core.parsing.SmsPipeline
import java.io.File
import kotlin.system.exitProcess

/**
 * ./gradlew :eval:run            -> prints train + locked-test metrics
 * ./gradlew :eval:run --args=--relock  -> re-locks the test set (only when you ADD labelled data, never to tune)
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

    // The embedding model joins here in Weekend 3 (ONNX Runtime on the JVM, same MiniLM weights).
    val evaluator = Evaluator(SmsPipeline(), Categorizer(MerchantDictionary.loadDefault()), withModel = null)
    evaluator.run(train) // warm-up so timings aren't dominated by class loading
    println(evaluator.run(train).format("TRAIN"))
    println()
    println(evaluator.run(test).format("TEST (locked)"))
    if (rows.any { it.synthetic }) {
        println("\nNOTE: dataset contains synthetic rows — numbers are not resume-ready until real masked SMS are labelled.")
    }
}
