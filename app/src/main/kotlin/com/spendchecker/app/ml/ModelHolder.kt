package com.spendchecker.app.ml

import android.content.Context
import com.spendchecker.app.SafeLog
import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.MerchantDictionary
import com.spendchecker.core.data.TransactionRepository
import com.spendchecker.core.embedding.MiniLmEmbeddingProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Loads MiniLM lazily, the first time the background categoriser needs it (never at app start).
 * If the model can't load on some device, categorisation carries on with dictionary + rules.
 */
@Singleton
class ModelHolder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: TransactionRepository,
    private val dictionary: MerchantDictionary,
) {
    data class Loaded(val categorizer: Categorizer, val modelVersion: String?)

    private val mutex = Mutex()
    private var loaded: Loaded? = null

    suspend fun get(): Loaded = mutex.withLock {
        loaded ?: load().also { loaded = it }
    }

    private suspend fun load(): Loaded = withContext(Dispatchers.Default) {
        try {
            val start = System.nanoTime()
            val provider = loadProvider(context)
            val anchors = repository.loadOrComputeAnchors(provider)
            val model = EmbeddingCategorizer(provider, precomputedAnchors = anchors)
            SafeLog.d("model ready in ${(System.nanoTime() - start) / 1_000_000} ms")
            Loaded(Categorizer(dictionary, model), provider.modelVersion)
        } catch (t: Throwable) {
            SafeLog.d("model unavailable (${t.javaClass.simpleName}); dictionary only")
            Loaded(Categorizer(dictionary), null)
        }
    }

    companion object {
        fun loadProvider(context: Context): MiniLmEmbeddingProvider {
            val model = context.assets.open("minilm/${MiniLmEmbeddingProvider.MODEL_FILE}").use { it.readBytes() }
            val vocab = context.assets.open("minilm/${MiniLmEmbeddingProvider.VOCAB_FILE}").bufferedReader().use { it.readLines() }
            return MiniLmEmbeddingProvider(model, vocab)
        }
    }
}
