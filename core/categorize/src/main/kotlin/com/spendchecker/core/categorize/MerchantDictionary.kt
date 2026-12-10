package com.spendchecker.core.categorize

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Built-in merchant-key -> category map, bundled as `merchant_dictionary.json`. */
class MerchantDictionary(val version: Int, private val entries: Map<String, String>) {

    val size: Int get() = entries.size

    /** Every key and its category (e.g. to pretrain a model on public brand names). */
    fun all(): Map<String, String> = entries

    /** Exact key first, then the first word of the key ("amazon prime" -> "amazon"). */
    fun categoryFor(merchantKey: String): String? =
        entries[merchantKey] ?: entries[merchantKey.substringBefore(' ')]

    @Serializable
    private data class FileFormat(val version: Int, val entries: Map<String, String>)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String): MerchantDictionary {
            val parsed = json.decodeFromString(FileFormat.serializer(), text)
            val unknown = parsed.entries.values.toSet() - DefaultCategories.ALL.map { it.id }.toSet()
            require(unknown.isEmpty()) { "dictionary uses unknown categories: $unknown" }
            return MerchantDictionary(parsed.version, parsed.entries.mapKeys { it.key.lowercase() })
        }

        fun loadDefault(): MerchantDictionary {
            val text = requireNotNull(MerchantDictionary::class.java.getResource("/merchant_dictionary.json")) {
                "merchant_dictionary.json missing from resources"
            }.readText()
            return fromJson(text)
        }
    }
}
