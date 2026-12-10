package com.spendchecker.core.llm

import java.io.File

/**
 * Fetched candidate models that have golden files (golden/<name>/). Tests run for each one present and
 * are skipped for the rest, so `./gradlew test` works on a machine with none, one or all models fetched.
 */
object Models {
    private val root = File(System.getProperty("llm.root"))
    val golden = File(System.getProperty("golden.dir"))

    fun present(file: String): List<LlmModel> = LlmModel.CANDIDATES
        .map { File(root, it) }
        .filter { File(it, "config.json").exists() && File(golden, "${it.name}/$file").exists() }
        .map(::LlmModel)
        .filter { it.exists }
}
