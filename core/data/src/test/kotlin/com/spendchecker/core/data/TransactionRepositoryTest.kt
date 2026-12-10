package com.spendchecker.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.spendchecker.core.categorize.CategoryDef
import com.spendchecker.core.categorize.CategoryKind
import com.spendchecker.core.categorize.Categorizer
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.categorize.EmbeddingCategorizer
import com.spendchecker.core.categorize.EmbeddingProvider
import com.spendchecker.core.categorize.MerchantDictionary
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Instrument
import com.spendchecker.core.model.NormalizedMerchant
import com.spendchecker.core.model.ParsedTxn
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
class TransactionRepositoryTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val clock = Clock.fixed(Instant.parse("2025-02-01T00:00:00Z"), zone)
    private lateinit var db: SpendDatabase
    private lateinit var repo: TransactionRepository

    @Before
    fun setUp() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, SpendDatabase::class.java)
            .addCallback(SpendDatabase.ENABLE_FOREIGN_KEYS)
            .allowMainThreadQueries()
            .build()
        repo = TransactionRepository(db, clock, zone)
        repo.seedCategories()
    }

    @After fun tearDown() = db.close()

    private var seq = 0L
    private fun millis(y: Int, m: Int, d: Int, h: Int = 12) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun txn(
        amount: Long = 50_000, direction: Direction = Direction.DEBIT, at: Long = millis(2025, 1, 5),
        received: Long = at + (seq++), last4: String? = "1234",
    ) = ParsedTxn(amount, direction, Instrument.UPI, last4, "HDFC", "AX-HDFCBK", "SWIGGY", at, received)

    private val swiggy = NormalizedMerchant("swiggy", "Swiggy")

    @Test
    fun `seeing an SMS again refreshes only its payment mode and payee, keeping the user's fix`() = runTest {
        val old = txn()  // as saved by v0.2: no mode, no payee
        val id = repo.record(old, swiggy)!!
        repo.fixCategory(db.transactionDao().get(id)!!, "groceries", allFromShop = false)
        repo.setExcluded(id, true)

        val again = old.copy(mode = com.spendchecker.core.model.PaymentMode.CREDIT_CARD, payeeId = "swiggy@icici")
        assertThat(repo.record(again, swiggy)).isNull()  // still a duplicate, nothing new stored

        val row = db.transactionDao().get(id)!!
        assertThat(row.paymentMode).isEqualTo(com.spendchecker.core.model.PaymentMode.CREDIT_CARD)
        assertThat(row.payeeId).isEqualTo("swiggy@icici")
        assertThat(row.categoryId).isEqualTo("groceries")
        assertThat(row.isExcluded).isTrue()
    }

    @Test
    fun `seeding is idempotent and creates all default categories`() = runTest {
        repo.seedCategories()
        assertThat(db.categoryDao().getAll().map { it.id }).containsExactlyElementsIn(DefaultCategories.ALL.map { it.id })
    }

    @Test
    fun `record stores extracted fields as uncategorised`() = runTest {
        val id = repo.record(txn(), swiggy)!!
        val row = db.transactionDao().get(id)!!
        assertThat(row.amountPaise).isEqualTo(50_000)
        assertThat(row.accountLast4).isEqualTo("1234")
        assertThat(row.merchantKey).isEqualTo("swiggy")
        assertThat(row.yearMonth).isEqualTo("2025-01")
        assertThat(row.categoryId).isEqualTo("uncategorised")
        assertThat(row.categorySource).isEqualTo(CategorySource.NONE)
        assertThat(row.categorizedAt).isNull()
    }

    @Test
    fun `same sms recorded twice is stored once`() = runTest {
        val t = txn()
        assertThat(repo.record(t, swiggy)).isNotNull()
        assertThat(repo.record(t, swiggy)).isNull()
        assertThat(db.transactionDao().count()).isEqualTo(1)
    }

    @Test
    fun `merchant text is scrubbed of phone numbers and long digit runs`() = runTest {
        val id = repo.record(txn(), NormalizedMerchant("pay 9876543210", "Pay 9876543210"))!!
        val row = db.transactionDao().get(id)!!
        assertThat(row.merchantKey).doesNotContain("9876543210")
        assertThat(row.merchantDisplay).doesNotContain("9876543210")
    }

    @Test
    fun `year month uses the device zone not UTC`() = runTest {
        // 2025-02-01 01:00 IST is still 2025-01-31 in UTC -> must be February.
        val id = repo.record(txn(at = millis(2025, 2, 1, 1)), swiggy)!!
        assertThat(db.transactionDao().get(id)!!.yearMonth).isEqualTo("2025-02")
    }

    @Test
    fun `monthly totals split by direction and category and ignore excluded rows`() = runTest {
        repo.record(txn(amount = 10_000), swiggy)
        repo.record(txn(amount = 20_000), swiggy)
        val excluded = repo.record(txn(amount = 99_999), swiggy)!!
        repo.record(txn(amount = 500_000, direction = Direction.CREDIT), NormalizedMerchant("acme", "Acme"))
        repo.record(txn(amount = 7_000, at = millis(2025, 2, 3)), swiggy) // other month
        db.transactionDao().setExcluded(excluded, true, 0)

        val totals = db.transactionDao().monthlyTotals("2025-01")
        val debit = totals.single { it.direction == Direction.DEBIT }
        val credit = totals.single { it.direction == Direction.CREDIT }
        assertThat(debit.totalPaise).isEqualTo(30_000)
        assertThat(debit.txnCount).isEqualTo(2)
        assertThat(credit.totalPaise).isEqualTo(500_000)
    }

    @Test
    fun `a fix teaches similar shops after the guesses are re-checked`() = runTest {
        val gupta = repo.record(txn(), NormalizedMerchant("gupta kirana store", "Gupta Kirana Store"))!!
        val sharma = repo.record(txn(), NormalizedMerchant("sharma kirana store", "Sharma Kirana Store"))!!
        val categorizer = Categorizer(MerchantDictionary.loadDefault())
        repo.categorizePending(categorizer, null)
        assertThat(db.transactionDao().get(sharma)!!.categoryId).isEqualTo("uncategorised")

        repo.fixCategory(db.transactionDao().get(gupta)!!, "groceries", allFromShop = true)
        val fixes = repo.learnExamples()
        assertThat(fixes.map { it.display }).containsExactly("Gupta Kirana Store")
        val provider = com.spendchecker.core.categorize.FakeEmbeddingProviderForData()
        val learner = com.spendchecker.core.categorize.PersonalLearner(
            { com.spendchecker.core.categorize.VectorMath.l2Normalize(provider.embed(listOf(it)).single()) },
            provider.dimension, emptyList(), fixes,
        )
        assertThat(repo.requeueGuesses()).isEqualTo(1)  // only the guess, never the user's fix
        repo.categorizePending(categorizer, null, learner = learner)

        val row = db.transactionDao().get(sharma)!!
        assertThat(row.categoryId).isEqualTo("groceries")
        assertThat(row.categorySource).isEqualTo(CategorySource.LEARNED)
        assertThat(db.transactionDao().get(gupta)!!.categorySource).isEqualTo(CategorySource.USER)
    }

    @Test
    fun `categorizePending uses dictionary and marks rows done even when nothing matches`() = runTest {
        val a = repo.record(txn(), swiggy)!!
        val b = repo.record(txn(), NormalizedMerchant("qwerty", "Qwerty"))!!
        val c = repo.record(txn(direction = Direction.CREDIT), NormalizedMerchant("acme", "Acme"))!!
        val categorizer = Categorizer(MerchantDictionary.loadDefault())

        assertThat(repo.categorizePending(categorizer, modelVersion = null)).isEqualTo(3)
        assertThat(repo.categorizePending(categorizer, modelVersion = null)).isEqualTo(0) // no infinite re-processing

        val dao = db.transactionDao()
        assertThat(dao.get(a)!!.categoryId).isEqualTo("food")
        assertThat(dao.get(a)!!.categorySource).isEqualTo(CategorySource.DICTIONARY)
        assertThat(dao.get(b)!!.categoryId).isEqualTo("uncategorised")
        assertThat(dao.get(b)!!.categorizedAt).isNotNull()
        assertThat(dao.get(c)!!.categoryId).isEqualTo("income")

        assertThat(dao.requeueUncategorised()).isEqualTo(1)
        assertThat(dao.pendingCategorisation(10).map { it.id }).containsExactly(b)
    }

    @Test
    fun `model results are cached per merchant and model version`() = runTest {
        val provider = object : EmbeddingProvider {
            override val modelVersion = "test-v1"
            override val dimension = 2
            var calls = 0
            override fun embed(texts: List<String>) = texts.map {
                calls++
                if (it.contains("Travel") || it.contains("Hotel")) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f)
            }
        }
        val cats = listOf(
            CategoryDef("travel", "Travel", CategoryKind.EXPENSE, "", "", "hotels"),
            CategoryDef("food", "Food", CategoryKind.EXPENSE, "", "", "food"),
        )
        val categorizer = Categorizer(MerchantDictionary.loadDefault(), EmbeddingCategorizer(provider, cats))
        val hotel = NormalizedMerchant("grand hotel", "Grand Hotel")
        val first = repo.record(txn(), hotel)!!
        repo.categorizePending(categorizer, "test-v1")
        assertThat(db.transactionDao().get(first)!!.categoryId).isEqualTo("travel")
        assertThat(db.modelCacheDao().getAll("test-v1").single().merchantKey).isEqualTo("grand hotel")

        val callsBefore = provider.calls
        val second = repo.record(txn(), hotel)!!
        repo.categorizePending(categorizer, "test-v1")
        assertThat(provider.calls).isEqualTo(callsBefore) // served from cache
        assertThat(db.transactionDao().get(second)!!.categorySource).isEqualTo(CategorySource.MODEL)
    }

    @Test
    fun `fixing a category updates past rows and wins for future rows`() = runTest {
        val categorizer = Categorizer(MerchantDictionary.loadDefault())
        val old1 = repo.record(txn(), swiggy)!!
        val old2 = repo.record(txn(), swiggy)!!
        repo.categorizePending(categorizer, null)

        assertThat(repo.setCategoryForMerchant("swiggy", "groceries")).isEqualTo(2)
        listOf(old1, old2).forEach {
            val row = db.transactionDao().get(it)!!
            assertThat(row.categoryId).isEqualTo("groceries")
            assertThat(row.categorySource).isEqualTo(CategorySource.USER)
        }

        val fresh = repo.record(txn(), swiggy)!!
        repo.categorizePending(categorizer, null)
        assertThat(db.transactionDao().get(fresh)!!.categoryId).isEqualTo("groceries")
    }

    @Test
    fun `fix just this one changes only that row and is not remembered`() = runTest {
        val categorizer = Categorizer(MerchantDictionary.loadDefault())
        val a = repo.record(txn(), swiggy)!!
        val b = repo.record(txn(), swiggy)!!
        repo.categorizePending(categorizer, null)
        repo.fixCategory(db.transactionDao().get(a)!!, "groceries", allFromShop = false)
        assertThat(db.transactionDao().get(a)!!.categoryId).isEqualTo("groceries")
        assertThat(db.transactionDao().get(a)!!.categorySource).isEqualTo(CategorySource.USER)
        assertThat(db.transactionDao().get(b)!!.categoryId).isEqualTo("food")
        assertThat(db.overrideDao().getAll()).isEmpty()
    }

    @Test
    fun `undo puts back every row and the previous override exactly`() = runTest {
        val categorizer = Categorizer(MerchantDictionary.loadDefault())
        val a = repo.record(txn(), swiggy)!!
        repo.categorizePending(categorizer, null)
        val pending = repo.record(txn(), swiggy)!!                // not categorised yet
        repo.setCategoryForMerchant("swiggy", "shopping")         // an older fix
        repo.fixCategory(db.transactionDao().get(pending)!!, "food", allFromShop = false)
        val before = listOf(a, pending).map { db.transactionDao().get(it)!! }

        val undo = repo.fixCategory(db.transactionDao().get(a)!!, "groceries", allFromShop = true)
        assertThat(db.overrideDao().get("swiggy")!!.categoryId).isEqualTo("groceries")
        repo.undoFix(undo)

        assertThat(db.overrideDao().get("swiggy")!!.categoryId).isEqualTo("shopping")
        listOf(a, pending).zip(before).forEach { (id, old) ->
            val row = db.transactionDao().get(id)!!
            assertThat(row.categoryId).isEqualTo(old.categoryId)
            assertThat(row.categorySource).isEqualTo(old.categorySource)
            assertThat(row.categorizedAt).isEqualTo(old.categorizedAt)
        }
    }

    @Test
    fun `undo of a first fix removes the remembered choice`() = runTest {
        val a = repo.record(txn(), swiggy)!!
        val undo = repo.fixCategory(db.transactionDao().get(a)!!, "groceries", allFromShop = true)
        repo.undoFix(undo)
        assertThat(db.overrideDao().getAll()).isEmpty()
        assertThat(db.transactionDao().get(a)!!.categorizedAt).isNull()  // goes back to the categoriser queue
    }

    @Test
    fun `payees without a name or id can only be fixed one at a time`() = runTest {
        val qr = repo.record(txn(), NormalizedMerchant("upi:q123456789@ybl", "UPI payment"))!!
        val generic = repo.record(txn(), NormalizedMerchant("upi payment", "UPI payment"))!!
        assertThat(TransactionRepository.canApplyToShop("upi:q123456789@ybl")).isTrue()
        assertThat(TransactionRepository.canApplyToShop("upi payment")).isFalse()
        assertThat(TransactionRepository.canApplyToShop("bank transfer")).isFalse()
        repo.fixCategory(db.transactionDao().get(qr)!!, "food", allFromShop = true)
        val failure = runCatching { repo.fixCategory(db.transactionDao().get(generic)!!, "food", allFromShop = true) }
        assertThat(failure.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `excluded transactions leave the monthly totals`() = runTest {
        val a = repo.record(txn(amount = 10_000), swiggy)!!
        repo.record(txn(amount = 2_000), swiggy)
        repo.setExcluded(a, true)
        assertThat(db.transactionDao().monthlyTotals("2025-01").single().totalPaise).isEqualTo(2_000)
        repo.setExcluded(a, false)
        assertThat(db.transactionDao().monthlyTotals("2025-01").single().totalPaise).isEqualTo(12_000)
    }

    @Test
    fun `deleting a custom category moves its transactions to uncategorised`() = runTest {
        db.categoryDao().upsertAll(listOf(CategoryEntity("pets", "Pets", "EXPENSE", "pets", "#000000", 99, false, "pet food")))
        val id = repo.record(txn(), NormalizedMerchant("supertails", "Supertails"))!!
        repo.setCategoryForMerchant("supertails", "pets")
        assertThat(db.categoryDao().deleteCustom("pets")).isEqualTo(1)
        assertThat(db.transactionDao().get(id)!!.categoryId).isEqualTo("uncategorised")
        assertThat(db.overrideDao().getAll()).isEmpty() // cascade
    }

    @Test
    fun `system categories cannot be deleted`() = runTest {
        assertThat(db.categoryDao().deleteCustom("food")).isEqualTo(0)
    }

    @Test
    fun `monthly totals flow emits on insert`() = runTest {
        repo.observeMonthlyTotals("2025-01").test {
            assertThat(awaitItem()).isEmpty()
            repo.record(txn(amount = 12_300), swiggy)
            assertThat(awaitItem().single().totalPaise).isEqualTo(12_300)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `scan state round trips`() = runTest {
        db.scanStateDao().put(ScanStateEntity("last_sms_id", "42"))
        assertThat(db.scanStateDao().get("last_sms_id")).isEqualTo("42")
        assertThat(db.scanStateDao().get("missing")).isNull()
    }

    @Test
    fun `dedupe hash is stable and does not contain raw values`() {
        val t = txn(received = 1_000)
        val h = TransactionRepository.dedupeHash(t)
        assertThat(h).hasLength(64)
        assertThat(h).isEqualTo(TransactionRepository.dedupeHash(t))
        assertThat(h).doesNotContain("HDFC")
    }
}

@RunWith(RobolectricTestRunner::class)
class AnchorStorageTest {
    private lateinit var db: SpendDatabase
    private lateinit var repo: TransactionRepository

    private class CountingProvider(override val modelVersion: String = "fake-v1") : EmbeddingProvider {
        override val dimension = 4
        var calls = 0
        override fun embed(texts: List<String>) = texts.map { t ->
            calls++
            floatArrayOf(t.length.toFloat(), t.count { it == 'a' }.toFloat(), 1f, t.hashCode() % 7f)
        }
    }

    @Before
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), SpendDatabase::class.java)
            .addCallback(SpendDatabase.ENABLE_FOREIGN_KEYS).allowMainThreadQueries().build()
        repo = TransactionRepository(db)
        repo.seedCategories()
    }

    @After fun tearDown() = db.close()

    @Test
    fun `anchors are computed once then loaded from the db identically`() = runTest {
        val p = CountingProvider()
        val first = repo.loadOrComputeAnchors(p)
        val callsAfterFirst = p.calls
        val second = repo.loadOrComputeAnchors(p)
        assertThat(p.calls).isEqualTo(callsAfterFirst) // no recompute
        assertThat(second.keys).isEqualTo(first.keys)
        first.forEach { (id, vs) ->
            assertThat(second.getValue(id).size).isEqualTo(vs.size)
            vs.zip(second.getValue(id)).forEach { (a, b) -> assertThat(b.toList()).isEqualTo(a.toList()) }
        }
        assertThat(first.getValue("food").size).isGreaterThan(5) // one vector per phrase
    }

    @Test
    fun `new model version recomputes, clears old cache and requeues uncategorised`() = runTest {
        repo.loadOrComputeAnchors(CountingProvider("fake-v1"))
        db.modelCacheDao().upsert(MerchantCategoryCacheEntity("x", "food", 0.9f, "fake-v1"))
        val id = repo.record(
            ParsedTxn(100, Direction.DEBIT, Instrument.UPI, "1", "HDFC", "AX-HDFCBK", null, 1, 1),
            NormalizedMerchant("qwerty", "Qwerty"),
        )!!
        repo.categorizePending(Categorizer(MerchantDictionary.loadDefault()), null)
        assertThat(db.transactionDao().pendingCategorisation(10)).isEmpty()

        val p2 = CountingProvider("fake-v2")
        repo.loadOrComputeAnchors(p2)
        assertThat(p2.calls).isGreaterThan(0)
        assertThat(db.modelCacheDao().getAll("fake-v1")).isEmpty()
        assertThat(db.transactionDao().pendingCategorisation(10).map { it.id }).containsExactly(id)
    }
}
