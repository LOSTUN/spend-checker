package com.spendchecker.core.parsing

import com.google.common.truth.Truth.assertThat
import com.spendchecker.core.model.PaymentMode
import com.spendchecker.core.model.RawSms
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.api.Test

/** Payment mode and payee id from real SMS layouts (format only: every value is invented). */
class PaymentModeTest {
    private val parser = SmsParser()
    private fun parse(sender: String, body: String) = parser.parse(RawSms(sender, body, 1_765_000_000_000))!!

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "hdfc card with BLOCK CC      | VM-HDFCBK  | Spent Rs.410 On HDFC Bank Card 2222 At PYU*Swiggy Food On 2026-03-11:21:00:00.Not You? To Block+Reissue Call 18002586161/SMS BLOCK CC 2222 to 7308080808 | CREDIT_CARD",
            "hdfc card with BLOCK DC      | VM-HDFCBK  | Spent Rs.1500 From HDFC Bank Card x3333 At SUNRISE TRADERS On 2026-03-12:10:00:00 Bal Rs.2000.00 Not You? Call 18002586161/SMS BLOCK DC 3333 to 7308080808 | DEBIT_CARD",
            "bob upi debit                | VM-BOBSMS-S | Rs.180.00 Dr. from A/C XXXXXX6666 and Cr. to q987654321@ybl. Ref:123456789011. AvlBal:Rs330.00(2026:12:09 10:00:00). Not you? Call 18005700/5000-BOB | UPI",
            "hdfc imps sent               | AX-HDFCBK  | IMPS Rs.5000.00 sent from HDFC Bank A/c 1234 on 05-01-26 | NET_BANKING",
        ],
    )
    fun `detects how the money moved`(@Suppress("UNUSED_PARAMETER") name: String, sender: String, body: String, mode: PaymentMode) {
        assertThat(parse(sender, body).mode).isEqualTo(mode)
    }

    @Test
    fun `credit limit wording marks a credit card even without the words credit card`() {
        assertThat(PaymentModeDetector.detect(com.spendchecker.core.model.Instrument.CARD,
            "Alert: INR 499.00 is spent on your Example card ending 1234 at SOME SHOP on 01-01-2026. Available credit limit is Rs 10,000.00"))
            .isEqualTo(PaymentMode.CREDIT_CARD)
        assertThat(PaymentModeDetector.detect(com.spendchecker.core.model.Instrument.CARD, "Spent Rs.99 on card 1234 at SHOP"))
            .isEqualTo(PaymentMode.CARD)
    }

    @Test
    fun `payee id keeps full UPI ids, masks ref numbers, and is null when the SMS names nobody`() {
        assertThat(parse("VM-BOBSMS-S", "Rs.95.00 Dr. from A/C XXXXXX6666 and Cr. to q987654321@ybl. Ref:123456789012. AvlBal:Rs235.00(2026:12:09 10:00:00). Not you? Call 18005700/5000-BOB").payeeId)
            .isEqualTo("q987654321@ybl")
        assertThat(PaymentModeDetector.payeeId("9876543210@ybl", fixed = false)).isEqualTo("9876543210@ybl")
        assertThat(PaymentModeDetector.payeeId("9876543210_ybl", fixed = false)).isEqualTo("9876543210@ybl")
        assertThat(PaymentModeDetector.payeeId("UPI/P2M/412345678907/NETFLIX", fixed = false)).isEqualTo("UPI/P2M/XXXXXXXXXXXX/NETFLIX")
        assertThat(PaymentModeDetector.payeeId("Bank transfer", fixed = true)).isNull()
        assertThat(parse("AX-HDFCBK", "IMPS Rs.5000.00 sent from HDFC Bank A/c 1234 on 05-01-26").payeeId).isNull()
    }
}
