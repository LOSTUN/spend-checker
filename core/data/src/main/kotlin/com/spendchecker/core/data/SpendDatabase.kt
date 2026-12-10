package com.spendchecker.core.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.migration.AutoMigrationSpec
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        CategoryEntity::class, TransactionEntity::class, CategoryOverrideEntity::class,
        MerchantCategoryCacheEntity::class, CategoryAnchorEntity::class, ScanStateEntity::class,
        MonthInsightEntity::class,
    ],
    views = [MonthlyTotal::class],
    version = 3,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2, spec = SpendDatabase.V1ToV2::class),
        AutoMigration(from = 2, to = 3), // v3 (0.4.0): month_insight, a new table only
    ],
)
abstract class SpendDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun overrideDao(): OverrideDao
    abstract fun modelCacheDao(): ModelCacheDao
    abstract fun anchorDao(): AnchorDao
    abstract fun scanStateDao(): ScanStateDao
    abstract fun monthInsightDao(): MonthInsightDao

    /**
     * v2 adds payment_mode and payee_id. Old rows get a first-guess mode from their instrument, and the inbox
     * scan cursor is reset once so the next scan re-reads the last 180 days and fills in the real mode and payee
     * (matched by dedupe hash: categories, fixes and exclusions are not touched). Raw SMS is still never stored.
     */
    class V1ToV2 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """UPDATE transactions SET payment_mode = CASE instrument
                   WHEN 'UPI' THEN 'UPI' WHEN 'CARD' THEN 'CARD' ELSE 'OTHER' END""",
            )
            db.execSQL("DELETE FROM scan_state WHERE key = '$SCAN_CURSOR_KEY'")
        }
    }

    companion object {
        /** The inbox scan's "last SMS id read" cursor (see InboxScanWorker). */
        const val SCAN_CURSOR_KEY = "last_sms_id"
        const val FILE_NAME = "spendchecker.db"

        /** Foreign keys are off by default in SQLite; turn them on for every connection. */
        val ENABLE_FOREIGN_KEYS = object : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                db.execSQL("PRAGMA foreign_keys = ON")
            }
        }

        /** Opens the encrypted on-disk database. [passphrase] comes from [DatabaseKeyManager]. */
        fun openEncrypted(context: Context, passphrase: ByteArray): SpendDatabase {
            System.loadLibrary("sqlcipher")
            return Room.databaseBuilder(context, SpendDatabase::class.java, FILE_NAME)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .addCallback(ENABLE_FOREIGN_KEYS)
                .build()
        }
    }
}
