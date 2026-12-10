package com.spendchecker.core.llm

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.io.File

/**
 * For every fetched model, our Kotlin tokenizer must give exactly the ids the reference Hugging Face
 * `tokenizers` library gives (golden/<model>/tokenizer_golden.tsv, from eval/tools/llm_tokenizer_golden.py).
 */
class BpeTokenizerTest {
    private fun golden(m: LlmModel) = File(Models.golden, "${m.name}/tokenizer_golden.tsv").readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line ->
            val (text, ids) = line.split('\t')
            Json.parseToJsonElement(text).jsonPrimitive.content to ids.split(' ').map(String::toInt)
        }

    @ParameterizedTest(name = "{0}") @MethodSource("models")
    fun `matches the reference tokenizer on every golden text`(m: LlmModel) {
        val tok = BpeTokenizer.fromFile(m.tokenizerFile)
        val golden = golden(m)
        assertThat(golden).hasSize(11)
        golden.forEach { (text, ids) -> assertWithMessage("${m.name}: $text").that(tok.encode(text).toList()).isEqualTo(ids) }
    }

    @ParameterizedTest(name = "{0}") @MethodSource("models")
    fun `decode gives back the text, special tokens only on request`(m: LlmModel) {
        val tok = BpeTokenizer.fromFile(m.tokenizerFile)
        golden(m).forEach { (text, ids) ->
            val clean = text.replace(Regex("<\\|im_(start|end)\\|>"), "")
            assertThat(tok.decode(ids.toIntArray())).isEqualTo(clean)
            assertThat(tok.decode(ids.toIntArray(), keepSpecial = true)).isEqualTo(text)
        }
    }

    @ParameterizedTest(name = "{0}") @MethodSource("models")
    fun `chat special tokens exist`(m: LlmModel) {
        val tok = BpeTokenizer.fromFile(m.tokenizerFile)
        assertThat(tok.idOrNull("<|im_start|>")).isNotNull()
        assertThat(tok.idOrNull("<|im_end|>")).isNotNull()
        if (m.name.startsWith("qwen")) assertThat(tok.id("<|im_end|>")).isEqualTo(151645)
    }

    companion object {
        @JvmStatic fun models(): List<LlmModel> = Models.present("tokenizer_golden.tsv").also {
            assumeTrue(it.isNotEmpty(), "run scripts/fetch_llm.sh first")
        }
    }
}
