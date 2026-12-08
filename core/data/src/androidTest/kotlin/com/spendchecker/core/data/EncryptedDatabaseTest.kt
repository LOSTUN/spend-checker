package com.spendchecker.core.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on a device/emulator: real SQLCipher + real Android Keystore. */
@RunWith(AndroidJUnit4::class)
class EncryptedDatabaseTest {

    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun keyManagerReturnsSameKeyEveryTime() {
        val km = DatabaseKeyManager(ctx)
        val k1 = km.getOrCreatePassphrase()
        val k2 = DatabaseKeyManager(ctx).getOrCreatePassphrase()
        assertThat(k1).hasLength(32)
        assertThat(k1).isEqualTo(k2)
    }

    @Test
    fun databaseFileIsUnreadableWithoutKey() = runTest {
        ctx.deleteDatabase(SpendDatabase.FILE_NAME)
        val db = SpendDatabase.openEncrypted(ctx, DatabaseKeyManager(ctx).getOrCreatePassphrase())
        TransactionRepository(db).seedCategories()
        assertThat(db.categoryDao().getAll()).isNotEmpty()
        db.close()

        val file = ctx.getDatabasePath(SpendDatabase.FILE_NAME)
        assertThat(file.exists()).isTrue()
        // Plain SQLite must not be able to read it.
        assertThrows(Exception::class.java) {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use {
                it.rawQuery("SELECT count(*) FROM sqlite_master", null).use { c -> c.moveToFirst() }
            }
        }
        // Header must not be the plaintext SQLite magic.
        val header = file.inputStream().use { it.readNBytes(16) }
        assertThat(String(header, Charsets.US_ASCII)).isNotEqualTo("SQLite format 3\u0000")
        ctx.deleteDatabase(SpendDatabase.FILE_NAME)
    }
}
