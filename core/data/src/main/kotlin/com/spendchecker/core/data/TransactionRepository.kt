package com.spendchecker.core.data

import androidx.room.withTransaction
import com.spendchecker.core.categorize.CategoryResult
import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.EmbeddingProvider
import com.spendchecker.core.categorize.VectorCodec
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Masking
import com.spendchecker.core.model.NormalizedMerchant
import com.spendchecker.core.model.ParsedTxn
import kotlinx.coroutines.flow.Flow
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Stage 5: persists extracted fields only, and owns categorisation updates. */
class TransactionRepository(
    private val db: SpendDatabase,
    private val clock: Clock = Clock.systemUTC(),
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val txns = db.transactionDao()

    /** Inserts the built-in categories (idempotent; keeps user-created ones). */
    suspend fun seedCategories() {
        db.categoryDao().upsertAll(
            DefaultCategories.ALL.mapIndexed { i, c ->
                CategoryEntity(c.id, c.name, c.kind.name, c.icon, c.colorHex, i, isSystem = true, description = c.description)
            },
        )
    }

    /**
     * Saves one parsed transaction as UNCATEGORISED (the CategorizeWorker fills the category later).
     * Returns the row id, or null if this SMS was already recorded.
     */
    suspend fun record(txn: ParsedTxn, merchant: NormalizedMerchant): Long? {
        val now = clock.millis()
        val entity = TransactionEntity(
            dedupeHash = dedupeHash(txn),
            amountPaise = txn.amountPaise,
            direction = txn.direction,
            instrument = txn.instrument,
            accountLast4 = Masking.last4(txn.accountLast4),
            bankCode = txn.bankCode,
            senderId = txn.senderId,
            merchantKey = Masking.scrub(merchant.key),
            merchantDisplay = Masking.scrub(merchant.display),
            occurredAt = txn.occurredAtMillis,
            receivedAt = txn.receivedAtMillis,
            yearMonth = yearMonth(txn.occurredAtMillis),
            categoryId = DefaultCategories.UNCATEGORISED,
            categorySource = CategorySource.NONE,
            categoryConfidence = 0f,
            createdAt = now,
            updatedAt = now,
        )
        return txns.insert(entity).takeIf { it != -1L }
    }

    /** Categorises up to [batchSize] pending transactions. Returns how many were processed. */
    suspend fun categorizePending(categorizer: Categorizer, modelVersion: String?, batchSize: Int = 200): Int {
        val pending = txns.pendingCategorisation(batchSize)
        if (pending.isEmpty()) return 0
        val overrides = db.overrideDao().getAll().associate { it.merchantKey to it.categoryId }
        val cache = modelVersion?.let { v -> db.modelCacheDao().getAll(v).associateBy { it.merchantKey } } ?: emptyMap()
        val now = clock.millis()
        db.withTransaction {
            for (t in pending) {
                val r = categorizer.categorize(
                    t.merchantKey, t.merchantDisplay, t.direction,
                    overrides = { overrides[it] },
                    cache = { key, _ -> cache[key]?.let { CategoryResult(it.categoryId, CategorySource.MODEL, it.confidence) } },
                )
                txns.updateCategory(t.id, r.categoryId, r.source, r.confidence, now)
                if (r.source == CategorySource.MODEL && modelVersion != null && t.merchantKey !in cache) {
                    db.modelCacheDao().upsert(MerchantCategoryCacheEntity(t.merchantKey, r.categoryId, r.confidence, modelVersion))
                }
            }
        }
        return pending.size
    }

    /**
     * Category anchor vectors for [provider], from the DB when present for this anchor version,
     * otherwise computed once and stored. Each category's phrases are stored back-to-back in one BLOB.
     * When the version changes, old model-cache rows are deleted and categorised rows that ended up with
     * nothing are re-queued, so the new model gets a try.
     */
    suspend fun loadOrComputeAnchors(provider: EmbeddingProvider): Map<String, List<FloatArray>> {
        val version = EmbeddingCategorizer.anchorVersion(provider.modelVersion)
        val stored = db.anchorDao().getAll(version)
        val expected = DefaultCategories.MODEL_TARGETS.map { it.id }.toSet()
        if (stored.isNotEmpty() && stored.map { it.categoryId }.toSet() == expected) {
            return stored.associate { a -> a.categoryId to VectorCodec.decode(a.vector).toList().chunked(provider.dimension) { it.toFloatArray() } }
        }
        val anchors = EmbeddingCategorizer.computeAnchors(provider)
        db.withTransaction {
            db.anchorDao().deleteAll()
            db.anchorDao().upsertAll(anchors.map { (id, vs) -> CategoryAnchorEntity(id, version, VectorCodec.encode(vs.flatMap { it.toList() }.toFloatArray())) })
            db.modelCacheDao().deleteOtherVersions(provider.modelVersion)
            txns.requeueUncategorised()
        }
        return anchors
    }

    /** "Fix a category": remembers the choice and re-applies it to every past transaction of that merchant. */
    suspend fun setCategoryForMerchant(merchantKey: String, categoryId: String): Int {
        val now = clock.millis()
        return db.withTransaction {
            db.overrideDao().upsert(CategoryOverrideEntity(merchantKey, categoryId, now))
            txns.applyOverride(merchantKey, categoryId, now)
        }
    }

    fun observeMonth(yearMonth: String): Flow<List<TransactionEntity>> = txns.observeMonth(yearMonth)
    fun observeRecent(limit: Int = 200): Flow<List<TransactionEntity>> = txns.observeRecent(limit)
    fun observeMonths(): Flow<List<String>> = txns.observeMonths()
    fun observeMonthlyTotals(yearMonth: String): Flow<List<MonthlyTotal>> = txns.observeMonthlyTotals(yearMonth)
    fun observeCategories(): Flow<List<CategoryEntity>> = db.categoryDao().observeAll()

    fun yearMonth(epochMillis: Long): String = YEAR_MONTH.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    companion object {
        private val YEAR_MONTH = DateTimeFormatter.ofPattern("yyyy-MM")

        /**
         * Stable id for one SMS so inbox re-scans and the live receiver never double-count.
         * Uses the SMS-centre timestamp (same value in the inbox `date_sent` column and SmsMessage.timestampMillis).
         */
        fun dedupeHash(t: ParsedTxn): String {
            val key = "${t.senderId}|${t.receivedAtMillis}|${t.amountPaise}|${t.accountLast4}|${t.direction}"
            return MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
                .joinToString("") { "%02x".format(it) }
        }
    }
}
