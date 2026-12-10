package com.spendchecker.core.data

import androidx.room.ColumnInfo
import androidx.room.DatabaseView
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Instrument
import com.spendchecker.core.model.PaymentMode

@Entity(tableName = "categories", indices = [Index(value = ["name"], unique = true)])
data class CategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    val icon: String,
    @ColumnInfo(name = "color_hex") val colorHex: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "is_system") val isSystem: Boolean,
    val description: String,
)

/**
 * One extracted transaction. Holds ONLY extracted fields — never the SMS text.
 * [yearMonth] ("2025-01") is computed at insert time in the device zone so month grouping is cheap.
 */
@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.SET_DEFAULT,
        ),
    ],
    indices = [
        Index(value = ["dedupe_hash"], unique = true),
        Index("occurred_at"), Index("year_month"), Index("category_id"), Index("merchant_key"),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "dedupe_hash") val dedupeHash: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val direction: Direction,
    val instrument: Instrument,
    @ColumnInfo(name = "account_last4") val accountLast4: String?,
    @ColumnInfo(name = "bank_code") val bankCode: String,
    @ColumnInfo(name = "sender_id") val senderId: String,
    @ColumnInfo(name = "merchant_key") val merchantKey: String,
    @ColumnInfo(name = "merchant_display") val merchantDisplay: String,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    @ColumnInfo(name = "year_month") val yearMonth: String,
    @ColumnInfo(name = "category_id", defaultValue = "'uncategorised'") val categoryId: String,
    @ColumnInfo(name = "category_source") val categorySource: CategorySource,
    @ColumnInfo(name = "category_confidence") val categoryConfidence: Float,
    @ColumnInfo(name = "is_excluded") val isExcluded: Boolean = false,
    /** v2: how the money moved (credit card, UPI, ...). Rows from v1 start from [instrument], then the catch-up scan refines them. */
    @ColumnInfo(name = "payment_mode", defaultValue = "'OTHER'") val paymentMode: PaymentMode = PaymentMode.OTHER,
    /** v2: the payee as the bank wrote it (full UPI id or card merchant text, ref numbers masked). Null if the SMS names none. */
    @ColumnInfo(name = "payee_id") val payeeId: String? = null,
    /** Null until the categoriser has looked at this row (even if it found nothing). */
    @ColumnInfo(name = "categorized_at") val categorizedAt: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** User "fix-a-category" choice; wins over every other categoriser stage. */
@Entity(
    tableName = "category_overrides",
    foreignKeys = [ForeignKey(CategoryEntity::class, ["id"], ["category_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("category_id")],
)
data class CategoryOverrideEntity(
    @PrimaryKey @ColumnInfo(name = "merchant_key") val merchantKey: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Embedding-model result per merchant, so the model runs once per merchant per model version. */
@Entity(
    tableName = "merchant_category_cache",
    foreignKeys = [ForeignKey(CategoryEntity::class, ["id"], ["category_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("category_id")],
)
data class MerchantCategoryCacheEntity(
    @PrimaryKey @ColumnInfo(name = "merchant_key") val merchantKey: String,
    @ColumnInfo(name = "category_id") val categoryId: String,
    val confidence: Float,
    @ColumnInfo(name = "model_version") val modelVersion: String,
)

/**
 * Precomputed category anchor vectors: one 384-float vector per phrase, concatenated float32 little-endian.
 * [modelVersion] holds the anchor version (model + phrase hash), see EmbeddingCategorizer.anchorVersion.
 */
@Entity(
    tableName = "category_anchor_embeddings",
    foreignKeys = [ForeignKey(CategoryEntity::class, ["id"], ["category_id"], onDelete = ForeignKey.CASCADE)],
)
data class CategoryAnchorEntity(
    @PrimaryKey @ColumnInfo(name = "category_id") val categoryId: String,
    @ColumnInfo(name = "model_version") val modelVersion: String,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val vector: ByteArray,
) {
    override fun equals(other: Any?) = other is CategoryAnchorEntity && other.categoryId == categoryId &&
        other.modelVersion == modelVersion && other.vector.contentEquals(vector)
    override fun hashCode() = categoryId.hashCode()
}

/**
 * The AI summary written for a month (v3). Rewritten only when the facts change ([factsHash]: a hash of the
 * exact prompt, so a category fix or a new payment makes it stale) or a different model is installed.
 * Derived text only, never SMS; lives in the same encrypted database.
 */
@Entity(tableName = "month_insight")
data class MonthInsightEntity(
    @PrimaryKey @ColumnInfo(name = "year_month") val yearMonth: String,
    @ColumnInfo(name = "facts_hash") val factsHash: String,
    @ColumnInfo(name = "model_id") val modelId: String,
    val summary: String,
    /** One tip per line. */
    val tips: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/** Small key/value table for scan cursors and versions. */
@Entity(tableName = "scan_state")
data class ScanStateEntity(@PrimaryKey val key: String, val value: String)

@DatabaseView(
    viewName = "monthly_totals",
    value = """
        SELECT year_month, direction, category_id, SUM(amount_paise) AS total_paise, COUNT(*) AS txn_count
        FROM transactions
        WHERE is_excluded = 0
        GROUP BY year_month, direction, category_id
    """,
)
data class MonthlyTotal(
    @ColumnInfo(name = "year_month") val yearMonth: String,
    val direction: Direction,
    @ColumnInfo(name = "category_id") val categoryId: String,
    @ColumnInfo(name = "total_paise") val totalPaise: Long,
    @ColumnInfo(name = "txn_count") val txnCount: Int,
)
