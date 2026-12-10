package com.spendchecker.app.ml

import android.content.Context
import com.spendchecker.app.SafeLog
import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.LearnExample
import com.spendchecker.core.categorize.MerchantDictionary
import com.spendchecker.core.categorize.PersonalLearner
import com.spendchecker.core.categorize.VectorMath
import com.spendchecker.core.data.TransactionRepository
import com.spendchecker.core.embedding.EmbeddingModel
import com.spendchecker.core.embedding.OnnxEmbeddingProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Loads the embedding model (bge-small) lazily, the first time the background categoriser needs it (never at app start).
 * If the model can't load on some device, categorisation carries on with dictionary + rules.
 */
@Singleton
class ModelHolder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: TransactionRepository,
    private val dictionary: MerchantDictionary,
) {
    /** [embed] is null when the model couldn't load; then nothing is learned (rules + dictionary only). */
    data class Loaded(
        val categorizer: Categorizer,
        val modelVersion: String?,
        val embed: ((String) -> FloatArray)? = null,
        val dimension: Int = 0,
    )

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
            val model = EmbeddingModel.SHIPPED.categorizer(provider, anchors)
            SafeLog.d("model ready in ${(System.nanoTime() - start) / 1_000_000} ms")
            // Shop-name vectors, kept for the process lifetime: public examples and fixed shops are re-used
            // every time the learner is rebuilt. Bounded so a long-running process can't grow it forever.
            val vectors = object : LinkedHashMap<String, FloatArray>(256, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > 2_000
            }
            val embed: (String) -> FloatArray = { text ->
                synchronized(vectors) { vectors[text] } ?: VectorMath.l2Normalize(provider.embed(listOf(text)).single())
                    .also { synchronized(vectors) { vectors[text] = it } }
            }
            Loaded(Categorizer(dictionary, model), provider.modelVersion, embed, provider.dimension)
        } catch (t: Throwable) {
            SafeLog.d("model unavailable (${t.javaClass.simpleName}); dictionary only")
            Loaded(Categorizer(dictionary), null)
        }
    }

    private val publicExamples by lazy { PersonalLearner.publicExamples(dictionary) }

    /** A learner built from the user's current fixes (public pretraining + fixes); null without the model. */
    suspend fun learner(fixes: List<LearnExample>): PersonalLearner? {
        val l = get()
        val embed = l.embed ?: return null
        return withContext(Dispatchers.Default) {
            val m = EmbeddingModel.SHIPPED
            runCatching { PersonalLearner(embed, l.dimension, publicExamples, fixes, tau = m.learnTau, gate = m.learnGate) }
                .onFailure { SafeLog.d("learner unavailable (${it.javaClass.simpleName})") }
                .getOrNull()
        }
    }

    companion object {
        fun loadProvider(context: Context): OnnxEmbeddingProvider {
            val model = context.assets.open("model/${OnnxEmbeddingProvider.MODEL_FILE}").use { it.readBytes() }
            val vocab = context.assets.open("model/${OnnxEmbeddingProvider.VOCAB_FILE}").bufferedReader().use { it.readLines() }
            return OnnxEmbeddingProvider(EmbeddingModel.SHIPPED, model, vocab)
        }
    }
}
