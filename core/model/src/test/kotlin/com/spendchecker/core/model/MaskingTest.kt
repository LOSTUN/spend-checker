package com.spendchecker.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class MaskingTest {

    @Test
    fun `last4 keeps only last four digits`() {
        assertThat(Masking.last4("XX1234")).isEqualTo("1234")
        assertThat(Masking.last4("A/c 50100123456789")).isEqualTo("6789")
        assertThat(Masking.last4("**12")).isEqualTo("12")
        assertThat(Masking.last4("no digits")).isNull()
        assertThat(Masking.last4(null)).isNull()
    }

    @Test
    fun `maskDigits hides long digit runs but keeps short ones`() {
        assertThat(Masking.maskDigits("Ref 412345678901 on 05")).isEqualTo("Ref XXXXXXXXXXXX on 05")
        assertThat(Masking.maskDigits("A/c XX1234")).isEqualTo("A/c XX1234")
    }

    @Test
    fun `maskVpa hides user part of upi id`() {
        assertThat(Masking.maskVpa("paid to rahul.k@okhdfc")).isEqualTo("paid to ***@okhdfc")
        assertThat(Masking.maskVpa("9876543210@ybl")).isEqualTo("***@ybl")
    }

    @Test
    fun `scrub removes phone numbers vpas and account numbers`() {
        val scrubbed = Masking.scrub("Call +91 9876543210, VPA abc@ybl, A/c 50100123456789")
        assertThat(scrubbed).doesNotContain("9876543210")
        assertThat(scrubbed).doesNotContain("abc@")
        assertThat(scrubbed).doesNotContain("50100123456789")
    }

    @Test
    fun `RawSms toString never exposes the body`() {
        val sms = RawSms("AX-HDFCBK", "Rs 500 debited from A/c XX1234", 0L)
        assertThat(sms.toString()).doesNotContain("debited")
        assertThat(sms.toString()).contains("bodyLength=")
    }

    @Test
    fun `ParsedTxn refuses full account numbers and non-positive amounts`() {
        assertThrows<IllegalArgumentException> { txn(accountLast4 = "123456") }
        assertThrows<IllegalArgumentException> { txn(amount = 0) }
    }

    private fun txn(amount: Long = 100, accountLast4: String? = "1234") = ParsedTxn(
        amountPaise = amount, direction = Direction.DEBIT, instrument = Instrument.ACCOUNT,
        accountLast4 = accountLast4, bankCode = "HDFC", senderId = "AX-HDFCBK", rawMerchant = null,
        occurredAtMillis = 0, receivedAtMillis = 0,
    )
}
