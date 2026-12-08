package com.spendchecker.core.categorize

/**
 * Minimal BERT-style uncased WordPiece tokenizer (what MiniLM-L6 expects).
 * Pure Kotlin so it is unit-tested on the JVM and shared by the Android model wrapper.
 */
class WordPieceTokenizer(
    vocab: List<String>,
    private val maxLength: Int = 32,
    private val maxCharsPerWord: Int = 100,
) {
    data class Encoded(val inputIds: IntArray, val attentionMask: IntArray, val tokenTypeIds: IntArray)

    private val ids: Map<String, Int> = vocab.withIndex().associate { (i, t) -> t to i }
    private val unk = id("[UNK]")
    private val cls = id("[CLS]")
    private val sep = id("[SEP]")
    private val pad = id("[PAD]")

    private fun id(token: String) = requireNotNull(ids[token]) { "vocab missing $token" }

    /** Splits on whitespace and punctuation, lowercases, strips accents. */
    fun basicTokens(text: String): List<String> {
        val normalized = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("""\p{Mn}+"""), "")
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        fun flush() { if (sb.isNotEmpty()) { out += sb.toString(); sb.clear() } }
        for (ch in normalized) {
            when {
                ch.isWhitespace() -> flush()
                isPunctuation(ch) -> { flush(); out += ch.toString() }
                else -> sb.append(ch)
            }
        }
        flush()
        return out
    }

    fun wordPieces(word: String): List<String> {
        if (word.length > maxCharsPerWord) return listOf("[UNK]")
        val pieces = mutableListOf<String>()
        var start = 0
        while (start < word.length) {
            var end = word.length
            var found: String? = null
            while (start < end) {
                val sub = (if (start > 0) "##" else "") + word.substring(start, end)
                if (sub in ids) { found = sub; break }
                end--
            }
            if (found == null) return listOf("[UNK]")
            pieces += found
            start = end
        }
        return pieces
    }

    fun encode(text: String): Encoded {
        val tokens = basicTokens(text).flatMap(::wordPieces).take(maxLength - 2)
        val tokenIds = listOf(cls) + tokens.map { ids[it] ?: unk } + listOf(sep)
        val inputIds = IntArray(maxLength) { if (it < tokenIds.size) tokenIds[it] else pad }
        val mask = IntArray(maxLength) { if (it < tokenIds.size) 1 else 0 }
        return Encoded(inputIds, mask, IntArray(maxLength))
    }

    private fun isPunctuation(ch: Char): Boolean {
        val c = ch.code
        if (c in 33..47 || c in 58..64 || c in 91..96 || c in 123..126) return true
        return Character.getType(ch).let {
            it == Character.CONNECTOR_PUNCTUATION.toInt() || it == Character.DASH_PUNCTUATION.toInt() ||
                it == Character.START_PUNCTUATION.toInt() || it == Character.END_PUNCTUATION.toInt() ||
                it == Character.INITIAL_QUOTE_PUNCTUATION.toInt() || it == Character.FINAL_QUOTE_PUNCTUATION.toInt() ||
                it == Character.OTHER_PUNCTUATION.toInt()
        }
    }
}
