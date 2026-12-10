package com.spendchecker.core.data

import androidx.room.withTransaction
import com.spendchecker.core.categorize.CategoryResult
import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.LearnExample
import com.spendchecker.core.categorize.LearnContext
import com.spendchecker.core.categorize.PersonalLearner
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.EmbeddingProvider
import com.spendchecker.core.categorize.VectorCodec
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Masking
import com.spendchecker.core.model.NormalizedMerchant
import com.spendchecker.core.model.ParsedTxn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
     * Returns the row id, or null if this SMS was already recorded (then only its payment mode and payee
     * are refreshed, which is how rows saved by an older version get them).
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
            paymentMode = txn.mode,
            payeeId = txn.payeeId,
            createdAt = now,
            updatedAt = now,
        )
        val id = txns.insert(entity)
        if (id == -1L) {
            txns.fillDetails(entity.dedupeHash, txn.mode, txn.payeeId)
            return null
        }
        return id
    }

    /** Categorises up to [batchSize] pending transactions. Returns how many were processed. */
    suspend fun categorizePending(
        categorizer: Categorizer,
        modelVersion: String?,
        batchSize: Int = 200,
        learner: PersonalLearner? = null,
    ): Int {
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
                    learned = { key, display ->
                        if (learner == null || !PersonalLearner.learnable(key, t.direction)) null
                        else learner.suggest(display, LearnContext(t.paymentMode, PersonalLearner.upiHandle(t.payeeId), t.amountPaise))
                    },
                )
                txns.updateCategory(t.id, r.categoryId, r.source, r.confidence, now)
                if (r.source == CategorySource.MODEL && modelVersion != null && t.merchantKey !in cache) {
                    db.modelCacheDao().upsert(MerchantCategoryCacheEntity(t.merchantKey, r.categoryId, r.confidence, modelVersion))
                }
            }
        }
        return pending.size
    }

    /** One example per fixed shop (its latest fix), for PersonalLearner. Only shops the learner can match on. */
    suspend fun learnExamples(): List<LearnExample> =
        txns.userCategorised()
            .filter { PersonalLearner.learnable(it.merchantKey, it.direction) }
            .distinctBy { it.merchantKey }
            .map { LearnExample(it.merchantDisplay, it.paymentMode, PersonalLearner.upiHandle(it.payeeId), it.amountPaise, it.categoryId) }

    /** After a fix or undo: re-check every guessed row so what the fix taught reaches similar shops. */
    suspend fun requeueGuesses(): Int = txns.requeueGuesses()

    /**
     * Category anchor vectors for [provider], from the DB when present for this anchor version,
     * otherwise computed once and stored. Each category's phrases are stored back-to-back in one BLOB.
     * When the version changes (new model or phrases), old model-cache rows are deleted and every guess
     * (model, learned, none) is re-queued, so the new model re-decides them. User fixes and dictionary
     * answers are untouched.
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
            txns.requeueGuesses()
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

    /**
     * Fix-a-category from the app. [allFromShop] = remember it for this shop (every past and future payment to
     * it); otherwise only this transaction changes. Returns what's needed to undo it.
     */
    suspend fun fixCategory(txn: TransactionEntity, categoryId: String, allFromShop: Boolean): FixUndo {
        require(!allFromShop || canApplyToShop(txn.merchantKey)) { "this payee has no name or id to remember" }
        val now = clock.millis()
        return db.withTransaction {
            val rows = if (allFromShop) txns.byMerchant(txn.merchantKey) else listOfNotNull(txns.get(txn.id))
            val undo = FixUndo(
                merchantKey = txn.merchantKey.takeIf { allFromShop },
                previousOverride = if (allFromShop) db.overrideDao().get(txn.merchantKey) else null,
                previousRows = rows.map { FixUndo.Row(it.id, it.categoryId, it.categorySource, it.categoryConfidence, it.categorizedAt) },
            )
            if (allFromShop) {
                db.overrideDao().upsert(CategoryOverrideEntity(txn.merchantKey, categoryId, now))
                txns.applyOverride(txn.merchantKey, categoryId, now)
            } else {
                txns.updateCategory(txn.id, categoryId, CategorySource.USER, 1f, now)
            }
            undo
        }
    }

    suspend fun undoFix(undo: FixUndo) {
        val now = clock.millis()
        db.withTransaction {
            undo.merchantKey?.let { key ->
                undo.previousOverride?.let { db.overrideDao().upsert(it) } ?: db.overrideDao().delete(key)
            }
            undo.previousRows.forEach { r -> txns.restoreCategory(r.id, r.categoryId, r.source, r.confidence, r.categorizedAt, now) }
        }
    }

    suspend fun transaction(id: Long): TransactionEntity? = txns.get(id)

    /** "Don't count this": excluded rows stay in the list but leave every total. */
    suspend fun setExcluded(id: Long, excluded: Boolean) = txns.setExcluded(id, excluded, clock.millis())

    fun observeMonth(yearMonth: String): Flow<List<TransactionEntity>> = txns.observeMonth(yearMonth)
    fun observeRecent(limit: Int = 200): Flow<List<TransactionEntity>> = txns.observeRecent(limit)
    fun observeMonths(): Flow<List<String>> = txns.observeMonths()
    fun observeMonthlyTotals(yearMonth: String): Flow<List<MonthlyTotal>> = txns.observeMonthlyTotals(yearMonth)
    fun observeTotalsBetween(from: String, to: String): Flow<List<MonthlyTotal>> = txns.observeTotalsBetween(from, to)
    fun observeMerchantKeysBefore(yearMonth: String): Flow<List<String>> = txns.observeMerchantKeysBefore(yearMonth)
    fun observeCategories(): Flow<List<CategoryEntity>> = db.categoryDao().observeAll()
    /** Scan cursors and stats ("last_scan_at", "last_scan_new"), for the "updated" line on the dashboard. */
    fun observeScanState(): Flow<Map<String, String>> =
        db.scanStateDao().observeAll().map { rows -> rows.associate { it.key to it.value } }

    fun yearMonth(epochMillis: Long): String = YEAR_MONTH.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    /** The same comparison the Insights tab shows, read once (for the AI summary worker). */
    suspend fun monthComparison(month: String): MonthComparison {
        val prev = java.time.YearMonth.parse(month).minusMonths(1).toString()
        return MonthComparison.from(
            month, txns.observeMonth(month).first(), txns.observeMonth(prev).first(), db.categoryDao().observeAll().first(),
            txns.observeMerchantKeysBefore(month).first().toSet(), java.time.LocalDate.now(clock.withZone(zone)), zone,
        )
    }

    fun observeInsight(yearMonth: String): Flow<MonthInsightEntity?> = db.monthInsightDao().observe(yearMonth)
    suspend fun insight(yearMonth: String): MonthInsightEntity? = db.monthInsightDao().get(yearMonth)
    suspend fun saveInsight(insight: MonthInsightEntity) = db.monthInsightDao().put(insight)
    /** When the AI model is removed: its summaries go with it. */
    suspend fun clearInsights() = db.monthInsightDao().clear()

    companion object {
        /**
         * Payee labels shared by many unrelated payees (no shop name, QR id or person id in the SMS): a fix
         * on one of these can't be remembered for "the shop", only for that one transaction.
         */
        private val GENERIC_KEYS = setOf("upi payment", "upi transfer", "bank transfer", "unknown")

        fun canApplyToShop(merchantKey: String) = merchantKey !in GENERIC_KEYS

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

/** Everything a fix-a-category changed, so the Undo button can put it back exactly. */
data class FixUndo(val merchantKey: String?, val previousOverride: CategoryOverrideEntity?, val previousRows: List<Row>) {
    data class Row(val id: Long, val categoryId: String, val source: CategorySource, val confidence: Float, val categorizedAt: Long?)
}
