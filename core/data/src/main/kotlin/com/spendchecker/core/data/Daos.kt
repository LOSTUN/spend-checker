package com.spendchecker.core.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.spendchecker.core.model.PaymentMode
import androidx.room.Upsert
import com.spendchecker.core.model.CategorySource
import kotlinx.coroutines.flow.Flow

@Dao
interface CategoryDao {
    @Upsert suspend fun upsertAll(categories: List<CategoryEntity>)
    @Query("SELECT * FROM categories ORDER BY sort_order") fun observeAll(): Flow<List<CategoryEntity>>
    @Query("SELECT * FROM categories ORDER BY sort_order") suspend fun getAll(): List<CategoryEntity>
    @Query("DELETE FROM categories WHERE id = :id AND is_system = 0") suspend fun deleteCustom(id: String): Int
}

@Dao
interface TransactionDao {
    /** Returns the new row id, or -1 if the dedupe hash already exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insert(txn: TransactionEntity): Long

    @Query("SELECT * FROM transactions WHERE id = :id") suspend fun get(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE year_month = :yearMonth ORDER BY occurred_at DESC")
    fun observeMonth(yearMonth: String): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY occurred_at DESC LIMIT :limit")
    fun observeRecent(limit: Int = 200): Flow<List<TransactionEntity>>

    @Query("SELECT DISTINCT year_month FROM transactions ORDER BY year_month DESC")
    fun observeMonths(): Flow<List<String>>

    @Query("SELECT * FROM transactions WHERE categorized_at IS NULL ORDER BY id LIMIT :limit")
    suspend fun pendingCategorisation(limit: Int): List<TransactionEntity>

    @Query(
        """UPDATE transactions SET category_id = :categoryId, category_source = :source,
           category_confidence = :confidence, categorized_at = :now, updated_at = :now WHERE id = :id""",
    )
    suspend fun updateCategory(id: Long, categoryId: String, source: CategorySource, confidence: Float, now: Long)

    @Query(
        """UPDATE transactions SET category_id = :categoryId, category_source = 'USER',
           category_confidence = 1.0, categorized_at = :now, updated_at = :now WHERE merchant_key = :merchantKey""",
    )
    suspend fun applyOverride(merchantKey: String, categoryId: String, now: Long): Int

    /** Catch-up after an upgrade: fills the v2 fields of a row that is already stored. Nothing else changes. */
    @Query("UPDATE transactions SET payment_mode = :mode, payee_id = :payeeId WHERE dedupe_hash = :hash")
    suspend fun fillDetails(hash: String, mode: PaymentMode, payeeId: String?): Int

    @Query("SELECT * FROM transactions WHERE merchant_key = :merchantKey")
    suspend fun byMerchant(merchantKey: String): List<TransactionEntity>

    /** Puts back a row's category exactly as it was (undo), including "not yet categorised". */
    @Query(
        """UPDATE transactions SET category_id = :categoryId, category_source = :source,
           category_confidence = :confidence, categorized_at = :categorizedAt, updated_at = :now WHERE id = :id""",
    )
    suspend fun restoreCategory(id: Long, categoryId: String, source: CategorySource, confidence: Float, categorizedAt: Long?, now: Long)

    @Query("UPDATE transactions SET is_excluded = :excluded, updated_at = :now WHERE id = :id")
    suspend fun setExcluded(id: Long, excluded: Boolean, now: Long)

    @Query("SELECT * FROM monthly_totals WHERE year_month = :yearMonth")
    fun observeMonthlyTotals(yearMonth: String): Flow<List<MonthlyTotal>>

    @Query("SELECT * FROM monthly_totals WHERE year_month = :yearMonth")
    suspend fun monthlyTotals(yearMonth: String): List<MonthlyTotal>

    /** Totals for a range of months ("2026-07".."2026-12"), for the trend chart. */
    @Query("SELECT * FROM monthly_totals WHERE year_month BETWEEN :from AND :to")
    fun observeTotalsBetween(from: String, to: String): Flow<List<MonthlyTotal>>

    /** Every payee paid before [yearMonth]: who is new this month. */
    @Query("SELECT DISTINCT merchant_key FROM transactions WHERE year_month < :yearMonth")
    fun observeMerchantKeysBefore(yearMonth: String): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM transactions") suspend fun count(): Int

    /** Re-queue rows the model could not place, e.g. after a better model ships. */
    @Query("UPDATE transactions SET categorized_at = NULL WHERE category_source = 'NONE'")
    suspend fun requeueUncategorised(): Int

    /** After a fix: every guess (model, learned, or none) gets another look with what the fix taught. */
    @Query("UPDATE transactions SET categorized_at = NULL WHERE category_source IN ('MODEL', 'LEARNED', 'NONE')")
    suspend fun requeueGuesses(): Int

    /** Payments the user categorised themselves: what the learner learns from. Newest first. */
    @Query("SELECT * FROM transactions WHERE category_source = 'USER' ORDER BY updated_at DESC")
    suspend fun userCategorised(): List<TransactionEntity>
}

@Dao
interface OverrideDao {
    @Upsert suspend fun upsert(o: CategoryOverrideEntity)
    @Query("SELECT * FROM category_overrides") suspend fun getAll(): List<CategoryOverrideEntity>
    @Query("SELECT * FROM category_overrides WHERE merchant_key = :merchantKey") suspend fun get(merchantKey: String): CategoryOverrideEntity?
    @Query("DELETE FROM category_overrides WHERE merchant_key = :merchantKey") suspend fun delete(merchantKey: String)
}

@Dao
interface ModelCacheDao {
    @Upsert suspend fun upsert(entry: MerchantCategoryCacheEntity)
    @Query("SELECT * FROM merchant_category_cache WHERE model_version = :modelVersion")
    suspend fun getAll(modelVersion: String): List<MerchantCategoryCacheEntity>
    @Query("DELETE FROM merchant_category_cache WHERE model_version != :modelVersion")
    suspend fun deleteOtherVersions(modelVersion: String): Int
}

@Dao
interface AnchorDao {
    @Upsert suspend fun upsertAll(anchors: List<CategoryAnchorEntity>)
    @Query("SELECT * FROM category_anchor_embeddings WHERE model_version = :modelVersion")
    suspend fun getAll(modelVersion: String): List<CategoryAnchorEntity>
    @Query("DELETE FROM category_anchor_embeddings") suspend fun deleteAll()
}

@Dao
interface MonthInsightDao {
    @Upsert suspend fun put(insight: MonthInsightEntity)
    @Query("SELECT * FROM month_insight WHERE year_month = :yearMonth") suspend fun get(yearMonth: String): MonthInsightEntity?
    @Query("SELECT * FROM month_insight WHERE year_month = :yearMonth") fun observe(yearMonth: String): Flow<MonthInsightEntity?>
    @Query("DELETE FROM month_insight") suspend fun clear()
}

@Dao
interface ScanStateDao {
    @Upsert suspend fun put(entry: ScanStateEntity)
    @Query("SELECT value FROM scan_state WHERE `key` = :key") suspend fun get(key: String): String?
    @Query("SELECT * FROM scan_state") fun observeAll(): Flow<List<ScanStateEntity>>
}
