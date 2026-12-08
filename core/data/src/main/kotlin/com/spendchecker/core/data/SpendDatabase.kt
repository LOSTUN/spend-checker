package com.spendchecker.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        CategoryEntity::class, TransactionEntity::class, CategoryOverrideEntity::class,
        MerchantCategoryCacheEntity::class, CategoryAnchorEntity::class, ScanStateEntity::class,
    ],
    views = [MonthlyTotal::class],
    version = 1,
    exportSchema = true,
)
abstract class SpendDatabase : RoomDatabase() {
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun overrideDao(): OverrideDao
    abstract fun modelCacheDao(): ModelCacheDao
    abstract fun anchorDao(): AnchorDao
    abstract fun scanStateDao(): ScanStateDao

    companion object {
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
