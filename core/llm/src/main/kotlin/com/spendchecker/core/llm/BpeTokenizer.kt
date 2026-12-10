package com.spendchecker.core.llm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.Normalizer
import java.util.regex.Pattern

/**
 * Byte-level BPE tokenizer (GPT-2 / Qwen2 style), read from a Hugging Face `tokenizer.json`:
 * 1. special tokens (`<|im_start|>`, ...) are cut out first and map straight to their ids;
 * 2. the rest is NFC-normalised and split with the pre-tokenizer regex from the file;
 * 3. each piece's UTF-8 bytes are mapped to printable characters and merged by rank.
 * Golden-tested against the reference `tokenizers` library (see BpeTokenizerTest).
 */
class BpeTokenizer private constructor(
    private val vocab: Map<String, Int>,
    private val ranks: Map<String, Int>,
    private val special: Map<String, Int>,
    private val split: Pattern,
    private val nfc: Boolean,
    private val individualDigits: Boolean = false,
) {
    private val idToToken: Array<String?> = arrayOfNulls<String>((vocab.values + special.values).max() + 1).also { a ->
        vocab.forEach { (t, i) -> a[i] = t }
        special.forEach { (t, i) -> a[i] = t }
    }
    private val specialIds = special.values.toSet()
    private val specialSplit: Pattern? = special.keys.takeIf { it.isNotEmpty() }
        ?.sortedByDescending { it.length }?.joinToString("|") { Pattern.quote(it) }?.let(Pattern::compile)
    private val cache = HashMap<String, IntArray>()

    fun id(specialToken: String): Int = special[specialToken] ?: error("no special token $specialToken")
    fun idOrNull(specialToken: String): Int? = special[specialToken]

    fun encode(text: String): IntArray {
        val out = ArrayList<Int>(text.length / 3 + 4)
        var start = 0
        val m = specialSplit?.matcher(text)
        while (m != null && m.find()) {
            encodeOrdinary(text.substring(start, m.start()), out)
            out += special.getValue(m.group())
            start = m.end()
        }
        encodeOrdinary(text.substring(start), out)
        return out.toIntArray()
    }

    /** Text for [ids]; special tokens are left out unless [keepSpecial]. Bytes split across tokens join back up. */
    fun decode(ids: IntArray, keepSpecial: Boolean = false): String {
        val bytes = ByteArrayOutputStream()
        for (id in ids) {
            val tok = idToToken.getOrNull(id) ?: continue
            if (id in specialIds) { if (keepSpecial) bytes.write(tok.toByteArray()); continue }
            for (ch in tok) bytes.write(UNICODE_TO_BYTE[ch] ?: continue)
        }
        return bytes.toString(Charsets.UTF_8)
    }

    private fun encodeOrdinary(text: String, out: MutableList<Int>) {
        if (text.isEmpty()) return
        val t = if (nfc) Normalizer.normalize(text, Normalizer.Form.NFC) else text
        // SmolLM2-style "Digits(individual)" runs first: every digit becomes its own piece.
        if (individualDigits) {
            val d = DIGIT_RUNS.matcher(t)
            while (d.find()) splitAndMerge(d.group(), out)
        } else splitAndMerge(t, out)
    }

    private fun splitAndMerge(t: String, out: MutableList<Int>) {
        val m = split.matcher(t)
        while (m.find()) {
            val piece = m.group()
            val ids = cache.getOrPut(piece) { bpe(piece.toByteArray(Charsets.UTF_8).map { BYTE_TO_UNICODE[it.toInt() and 0xFF] }) }
            ids.forEach { out += it }
        }
    }

    /** Standard BPE: repeatedly merge the adjacent pair with the lowest rank. */
    private fun bpe(symbols: List<Char>): IntArray {
        val parts = symbols.mapTo(ArrayList()) { it.toString() }
        while (parts.size > 1) {
            var best = -1
            var bestRank = Int.MAX_VALUE
            for (i in 0 until parts.size - 1) {
                val r = ranks[parts[i] + " " + parts[i + 1]] ?: continue
                if (r < bestRank) { bestRank = r; best = i }
            }
            if (best < 0) break
            parts[best] = parts[best] + parts[best + 1]
            parts.removeAt(best + 1)
        }
        return IntArray(parts.size) { vocab[parts[it]] ?: error("token not in vocab") }
    }

    companion object {
        fun fromFile(file: File): BpeTokenizer = fromJson(file.readText())

        fun fromJson(json: String): BpeTokenizer {
            val root = Json.parseToJsonElement(json).jsonObject
            val model = root.getValue("model").jsonObject
            require(model["type"]?.jsonPrimitive?.content == "BPE") { "not a BPE tokenizer" }
            val vocab = model.getValue("vocab").jsonObject.mapValues { it.value.jsonPrimitive.int }
            val ranks = HashMap<String, Int>()
            model.getValue("merges").jsonArray.forEachIndexed { i, e ->
                // Older files store "a b", newer ones ["a", "b"].
                val key = if (e is JsonArray) e[0].jsonPrimitive.content + " " + e[1].jsonPrimitive.content else e.jsonPrimitive.content
                ranks.putIfAbsent(key, i)
            }
            val special = root["added_tokens"]?.jsonArray.orEmpty()
                .map { it.jsonObject }
                .associate { it.getValue("content").jsonPrimitive.content to it.getValue("id").jsonPrimitive.int }
            return BpeTokenizer(vocab, ranks, special, Pattern.compile(splitRegex(root)), usesNfc(root), individualDigits(root))
        }

        /** The pre-tokenizer's Split regex (Qwen2 keeps it inside a Sequence with ByteLevel). */
        private fun splitRegex(root: JsonObject): String {
            fun find(o: JsonObject?): String? {
                if (o == null) return null
                if (o["type"]?.jsonPrimitive?.content == "Split") return o["pattern"]?.jsonObject?.get("Regex")?.jsonPrimitive?.content
                return o["pretokenizers"]?.jsonArray?.firstNotNullOfOrNull { find(it.jsonObject) }
            }
            return find(root["pre_tokenizer"] as? JsonObject) ?: GPT2_SPLIT
        }

        private fun individualDigits(root: JsonObject): Boolean {
            fun find(o: JsonObject?): Boolean {
                if (o == null) return false
                if (o["type"]?.jsonPrimitive?.content == "Digits") return o["individual_digits"]?.jsonPrimitive?.content == "true"
                return o["pretokenizers"]?.jsonArray?.any { find(it.jsonObject) } == true
            }
            return find(root["pre_tokenizer"] as? JsonObject)
        }

        private val DIGIT_RUNS: Pattern = Pattern.compile("\\p{N}|[^\\p{N}]+")

        private fun usesNfc(root: JsonObject): Boolean {
            val n = root["normalizer"] as? JsonObject ?: return false
            if (n["type"]?.jsonPrimitive?.content == "NFC") return true
            return n["normalizers"]?.jsonArray?.any { (it as? JsonObject)?.get("type")?.jsonPrimitive?.content == "NFC" } == true
        }

        private const val GPT2_SPLIT = "'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^\\s\\p{L}\\p{N}]+|\\s+(?!\\S)|\\s+"

        /** GPT-2's reversible byte -> printable-character table. */
        private val BYTE_TO_UNICODE: CharArray = CharArray(256).also { t ->
            val direct = (33..126) + (161..172) + (174..255)
            var n = 0
            for (b in 0 until 256) t[b] = if (b in direct) b.toChar() else (256 + n++).toChar()
        }
        private val UNICODE_TO_BYTE: Map<Char, Int> = BYTE_TO_UNICODE.withIndex().associate { (b, c) -> c to b }
    }
}

