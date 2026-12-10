package com.spendchecker.core.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Each update keeps every payment, fix and exclusion: v1 (0.2.0) -> v2 (0.3.0) -> v3 (0.4.0). */
@RunWith(RobolectricTestRunner::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), SpendDatabase::class.java)

    @Test
    fun `v1 to v2 keeps data, guesses mode from instrument, and resets the scan cursor once`() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL("INSERT INTO categories VALUES ('groceries','Groceries','EXPENSE','i','#000000',1,1,'d')")
            db.execSQL("INSERT INTO categories VALUES ('uncategorised','Uncategorised','EXPENSE','i','#000000',2,1,'d')")
            db.execSQL(
                """INSERT INTO transactions (id, dedupe_hash, amount_paise, direction, instrument, account_last4, bank_code,
                   sender_id, merchant_key, merchant_display, occurred_at, received_at, year_month, category_id,
                   category_source, category_confidence, is_excluded, categorized_at, created_at, updated_at)
                   VALUES (1,'h1',12300,'DEBIT','CARD','1234','HDFC','AX-HDFCBK','shop','Shop',1,1,'2026-12',
                   'groceries','USER',1.0,1,5,1,1),
                   (2,'h2',500,'DEBIT','UPI','1234','HDFC','AX-HDFCBK','upi payment','UPI payment',1,2,'2026-12',
                   'uncategorised','NONE',0.0,0,5,1,1)""",
            )
            db.execSQL("INSERT INTO category_overrides VALUES ('shop','groceries',1)")
            db.execSQL("INSERT INTO scan_state VALUES ('${SpendDatabase.SCAN_CURSOR_KEY}','999'), ('last_scan_at','42')")
        }

        helper.runMigrationsAndValidate(DB, 2, true).use { db ->
            db.query("SELECT id, category_id, category_source, is_excluded, payment_mode, payee_id FROM transactions ORDER BY id").use { c ->
                c.moveToFirst()
                assertThat(c.getString(1)).isEqualTo("groceries")
                assertThat(c.getString(2)).isEqualTo("USER")
                assertThat(c.getInt(3)).isEqualTo(1)
                assertThat(c.getString(4)).isEqualTo("CARD")
                assertThat(c.isNull(5)).isTrue()
                c.moveToNext()
                assertThat(c.getString(4)).isEqualTo("UPI")
            }
            db.query("SELECT COUNT(*) FROM category_overrides").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
            db.query("SELECT key FROM scan_state").use { c ->
                val keys = buildList { while (c.moveToNext()) add(c.getString(0)) }
                assertThat(keys).containsExactly("last_scan_at")  // cursor gone: next scan catches up once
            }
        }
    }

    @Test
    fun `v2 to v3 adds the AI summary table and keeps everything else`() {
        helper.createDatabase(DB, 2).use { db ->
            db.execSQL("INSERT INTO category_overrides VALUES ('shop','groceries',1)")
            db.execSQL("INSERT INTO scan_state VALUES ('last_scan_at','42')")
        }
        helper.runMigrationsAndValidate(DB, 3, true).use { db ->
            db.query("SELECT COUNT(*) FROM category_overrides").use { c -> c.moveToFirst(); assertThat(c.getInt(0)).isEqualTo(1) }
            db.query("SELECT value FROM scan_state").use { c -> c.moveToFirst(); assertThat(c.getString(0)).isEqualTo("42") }
            db.execSQL("INSERT INTO month_insight VALUES ('2026-12','h','qwen3-0.6b-int8','s','t1\nt2',1)")
            db.query("SELECT tips FROM month_insight").use { c -> c.moveToFirst(); assertThat(c.getString(0)).isEqualTo("t1\nt2") }
        }
    }

    private companion object { const val DB = "migration-test" }
}
