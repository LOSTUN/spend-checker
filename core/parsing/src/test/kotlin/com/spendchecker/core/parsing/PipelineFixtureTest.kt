package com.spendchecker.core.parsing

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.time.Instant
import java.time.ZoneId

/** Runs every labelled fixture (synthetic + format-only copies of real layouts) through filter -> parser -> normaliser. */
class PipelineFixtureTest {

    private val pipeline = SmsPipeline()
    private val zone = ZoneId.of("Asia/Kolkata")

    @ParameterizedTest(name = "{0}")
    @MethodSource("transactions")
    fun `extracts every field from transaction sms`(fx: SmsFixture) {
        val result = pipeline.process(fx.sms)
        assertWithMessage("${fx.id} result").that(result).isInstanceOf(PipelineResult.Extracted::class.java)
        result as PipelineResult.Extracted
        val e = fx.expect
        assertWithMessage("${fx.id} amount").that(result.txn.amountPaise).isEqualTo(e.getValue("amount").toLong())
        assertWithMessage("${fx.id} direction").that(result.txn.direction.name).isEqualTo(e["direction"])
        assertWithMessage("${fx.id} instrument").that(result.txn.instrument.name).isEqualTo(e["instrument"])
        assertWithMessage("${fx.id} last4").that(result.txn.accountLast4 ?: "").isEqualTo(e["last4"])
        assertWithMessage("${fx.id} merchant").that(result.merchant.display).isEqualTo(e["merchant"])
        val date = Instant.ofEpochMilli(result.txn.occurredAtMillis).atZone(zone).toLocalDate().toString()
        assertWithMessage("${fx.id} date").that(date).isEqualTo(e["date"])
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("nonTransactions")
    fun `drops non-transaction sms with the right reason`(fx: SmsFixture) {
        val result = pipeline.process(fx.sms)
        assertWithMessage(fx.id).that(result).isEqualTo(PipelineResult.Dropped(FilterDecision.valueOf(fx.expect.getValue("reason"))))
    }

    @Test
    fun `fixture set covers all 8 banks with debit and credit`() {
        val parsed = transactions().map { (pipeline.process(it.sms) as PipelineResult.Extracted).txn }
        assertThat(parsed.map { it.bankCode }.toSet()).containsAtLeast("HDFC", "ICICI", "SBI", "AXIS", "KOTAK", "IDFC", "YES", "INDUSIND")
        assertThat(parsed.map { it.direction }.toSet()).hasSize(2)
    }

    @Test
    fun `bank-specific templates are used for known layouts`() {
        val ids = transactions().filterNot { it.id.contains("unknown_layout") }
            .map { (pipeline.process(it.sms) as PipelineResult.Extracted).templateId }
        assertThat(ids.filter { it.startsWith("generic") }).isEmpty()
    }

    @Test
    fun `extracted results never contain the sms body`() {
        transactions().forEach { fx ->
            val text = pipeline.process(fx.sms).toString()
            assertWithMessage(fx.id).that(text).doesNotContain(fx.sms.body)
            assertWithMessage(fx.id).that(text).doesNotContain("Avl")
        }
    }

    companion object {
        private val all = SmsFixtures.load() + SmsFixtures.load("/sms/real_formats.txt")

        @JvmStatic fun transactions() = all.filter { it.isTxn }
        @JvmStatic fun nonTransactions() = all.filterNot { it.isTxn }
    }
}
