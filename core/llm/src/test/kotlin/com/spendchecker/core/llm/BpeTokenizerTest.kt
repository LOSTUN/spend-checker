package com.spendchecker.core.llm

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import java.io.File

/**
 * Our Kotlin tokenizer must give exactly the ids the reference Hugging Face `tokenizers` library gives
 * (golden/tokenizer_golden.tsv, generated from the same pinned tokenizer.json). Skipped when the model
 * has not been fetched (`scripts/fetch_llm.sh`).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BpeTokenizerTest {
    private lateinit var tok: BpeTokenizer
    private val golden = File(System.getProperty("golden.dir"), "tokenizer_golden.tsv").readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line ->
            val (text, ids) = line.split('\t')
            Json.parseToJsonElement(text).jsonPrimitive.content to ids.split(' ').map(String::toInt)
        }

    @BeforeAll
    fun load() {
        val f = File(System.getProperty("llm.dir"), "tokenizer.json")
        assumeTrue(f.exists(), "run scripts/fetch_llm.sh first")
        tok = BpeTokenizer.fromFile(f)
    }

    @Test
    fun `matches the reference tokenizer on every golden text`() {
        assertThat(golden).hasSize(11)
        golden.forEach { (text, ids) -> assertWithMessage(text).that(tok.encode(text).toList()).isEqualTo(ids) }
    }

    @Test
    fun `decode gives back the text, special tokens only on request`() {
        golden.forEach { (text, ids) ->
            val clean = text.replace(Regex("<\\|im_(start|end)\\|>"), "")
            assertThat(tok.decode(ids.toIntArray())).isEqualTo(clean)
            assertThat(tok.decode(ids.toIntArray(), keepSpecial = true)).isEqualTo(text)
        }
    }

    @Test
    fun `chat special tokens have their fixed ids`() {
        assertThat(tok.id("<|im_start|>")).isEqualTo(151644)
        assertThat(tok.id("<|im_end|>")).isEqualTo(151645)
        assertThat(tok.id("<|endoftext|>")).isEqualTo(151643)
    }
}
