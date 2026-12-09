package com.spendchecker.core.parsing

import com.google.common.truth.Truth.assertThat
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Instrument
import com.spendchecker.core.model.RawSms
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class StageUnitTest {

    @Nested
    inner class SenderIds {
        @Test
        fun `parses dlt sender ids`() {
            assertThat(SenderId.parse("AX-HDFCBK")).isEqualTo(SenderId("AX", "HDFCBK", null))
            assertThat(SenderId.parse("vm-sbiupi-s")).isEqualTo(SenderId("VM", "SBIUPI", "S"))
            assertThat(SenderId.parse("VM-HDFCBK-P")!!.isPromotional).isTrue()
        }

        @Test
        fun `rejects phone numbers and short codes`() {
            assertThat(SenderId.parse("+919876543210")).isNull()
            assertThat(SenderId.parse("56767")).isNull()
            assertThat(SenderId.parse("HDFCBK")).isNull()
        }

        @Test
        fun `maps headers to banks`() {
            assertThat(BankRegistry.bankCodeFor("ICICIT")).isEqualTo("ICICI")
            assertThat(BankRegistry.bankCodeFor("FOOBAR")).isNull()
            assertThat(BankRegistry.bankCodeFor("BOBTXN")).isEqualTo("BOB")
            assertThat(BankRegistry.supportedBanks).hasSize(9)
        }
    }

    @Nested
    inner class Dates {
        private val zone = ZoneId.of("Asia/Kolkata")
        private val parser = SmsDateParser(zone)

        @ParameterizedTest
        @CsvSource("05/01/25", "05-01-25", "05-Jan-25", "05-JAN-25", "05Jan25", "05 Jan 25", "05-01-2025", "05/01/2025", "05-Jan-2025", "2025-01-05")
        fun `parses common bank date formats`(text: String) {
            assertThat(parser.parseDate(text)).isEqualTo(LocalDate.of(2025, 1, 5))
        }

        @Test
        fun `returns null for garbage`() {
            assertThat(parser.parseDate("yesterday")).isNull()
            assertThat(parser.parseDate("32-13-25")).isNull()
        }

        @Test
        fun `same day keeps receive time, earlier day uses start of day, future or ancient falls back`() {
            val received = ZonedDateTime.of(2025, 1, 5, 13, 30, 0, 0, zone).toInstant().toEpochMilli()
            assertThat(parser.occurredAt("05-01-25", received)).isEqualTo(received)
            assertThat(parser.occurredAt("03-01-25", received))
                .isEqualTo(LocalDate.of(2025, 1, 3).atStartOfDay(zone).toInstant().toEpochMilli())
            assertThat(parser.occurredAt("09-01-25", received)).isEqualTo(received)
            assertThat(parser.occurredAt("05-01-20", received)).isEqualTo(received)
            assertThat(parser.occurredAt(null, received)).isEqualTo(received)
        }
    }

    @Nested
    inner class Normalizer {
        private val n = MerchantNormalizer()

        @ParameterizedTest
        @CsvSource(
            "UPI-SWIGGY-9876@ybl, swiggy, Swiggy",
            "SWIGGY INSTAMART, instamart, Instamart",
            "UPI/P2M/412345678907/NETFLIX, netflix, Netflix",
            "AMAZON PAY INDIA, amazon, Amazon",
            "AMZN Mktp IN, amazon, Amazon",
            "blinkit@hdfcbank, blinkit, Blinkit",
            "NEFT Cr-ACME TECH PVT LTD, acme tech, Acme Tech",
            "q123456789@ybl, upi:q123456789@ybl, UPI payment",
            "paytmqr1a2b3c4d@paytm, upi:paytmqr1a2b3c4d@paytm, UPI payment",
            "vyapar.171234567890@hdfcbank, upi:vyapar.171234567890@hdfcbank, UPI payment",
            "123456789012@ybl, upi:123456789012@ybl, UPI payment",
            "sunnybakery.12345678@hdfcbank, sunny bakery, Sunny Bakery",
            "paytm-blinkit@ptybl, blinkit, Blinkit",
            "cred.club@axisb, cred, CRED",
            "playstore@axisbank, google play, Google Play",
            "RAZ*Swiggy             Bangalore     IND, swiggy, Swiggy",
            "PYU*Swiggy Food, swiggy, Swiggy",
            "GOLDEN LEAF CAFE PR, golden leaf cafe, Golden Leaf Cafe",
            "XXXXXX7777, bank transfer, Bank transfer",
            "Card bill payment, card bill payment, Card bill payment",
            "OLA, ola, Ola",
            "Olafsson Bakery, olafsson bakery, Olafsson Bakery",
            "SBI ATM, atm withdrawal, ATM withdrawal",
            "M S TULSI FOODS PV, tulsi foods, Tulsi Foods",
            "rajumedicalstores@ybl, raju medical stores, Raju Medical Stores",
            "cf.moonbeamaccessories2@cashfreensdlpb, moonbeam accessories, Moonbeam Accessories",
            "mybmtcdqr@ybl, bmtc, BMTC",
            "ncrtcesbz@yesbank, namo bharat, Namo Bharat",
            "bobcreditcards.rzp@hdfcbank, card bill payment, Card bill payment",
            "upgovt.treasury.sbiepaylite@sbi, up govt treasury, UP Govt treasury",
        )
        fun `normalises merchants`(raw: String, key: String, display: String) {
            val m = n.normalize(raw)
            assertThat(m.key).isEqualTo(key)
            assertThat(m.display).isEqualTo(display)
        }

        @Test
        fun `each person gets their own hashed key so one fix sticks to them only`() {
            val a = n.normalize("9876543210@ybl")
            val b = n.normalize("rahul.k92@okhdfcbank")
            assertThat(a.display).isEqualTo("UPI transfer")
            assertThat(b.display).isEqualTo("UPI transfer")
            assertThat(a.key).startsWith(MerchantNormalizer.P2P_KEY_PREFIX)
            assertThat(a.key).doesNotContain("9876543210")
            assertThat(a.key).isNotEqualTo(b.key)
            assertThat(n.normalize("9876543210@ybl").key).isEqualTo(a.key)
            assertThat(n.normalize("9876543210_ybl").key).isEqualTo(a.key)
        }

        @Test
        fun `credits from a person's name are per-person transfers, from a company they are not`() {
            val friend = n.normalize("R VIJAY KUMAR", Direction.CREDIT, Instrument.ACCOUNT)
            assertThat(friend.key).startsWith(MerchantNormalizer.P2P_KEY_PREFIX)
            assertThat(friend.display).isEqualTo("R Vijay Kumar")
            assertThat(n.normalize("ACME LABS PVT LTD", Direction.CREDIT, Instrument.ACCOUNT).key).isEqualTo("acme labs")
            // card credits are shop refunds; debits to a bare name may be a shop
            assertThat(n.normalize("MOONLIGHT KITCHEN", Direction.CREDIT, Instrument.CARD).key).isEqualTo("moonlight kitchen")
            assertThat(n.normalize("Sunshine Diagnostics", Direction.DEBIT, Instrument.UPI).key).isEqualTo("sunshine diagnostics")
            // an app's payer id (digits, underscore) is not a person, so its cashback stays income
            assertThat(n.normalize("coolapp7_axb", Direction.CREDIT, Instrument.UPI).key)
                .doesNotContain(MerchantNormalizer.P2P_KEY_PREFIX)
        }

        @Test
        fun `a company's UPI id on a personal handle is not a person, so salary stays income`() {
            val salary = n.normalize("acme.payroll@icici", Direction.CREDIT, Instrument.UPI)
            assertThat(salary.key).isEqualTo("acme payroll")
            assertThat(salary.display).isEqualTo("Acme Payroll")
            for (id in listOf("examplesoft.salary@okaxis", "shopkart.refund@ybl", "walletco.cashback@paytm", "fundhouse.dividend@icici")) {
                assertThat(n.normalize(id, Direction.CREDIT, Instrument.UPI).key).doesNotContain(MerchantNormalizer.P2P_KEY_PREFIX)
            }
            // a friend's id on the same handle is still one person
            assertThat(n.normalize("ravi.k92@icici", Direction.CREDIT, Instrument.UPI).key).startsWith(MerchantNormalizer.P2P_KEY_PREFIX)
        }

        @Test
        fun `squashed ids are split into words only when known words cover most of them`() {
            assertThat(WordSplitter.split("fantompubbrewerykitc")).isEqualTo("fantom pub brewery kitc")
            assertThat(WordSplitter.split("lotuswineshop")).isEqualTo("lotus wine shop")
            assertThat(WordSplitter.split("lotuswinesggn")).isEqualTo("lotuswinesggn")  // only 5 of 13 letters are known words
            assertThat(WordSplitter.split("hospitality")).isEqualTo("hospitality")  // one known word + leftovers: a real word
            assertThat(WordSplitter.split("tanjorehospitality")).isEqualTo("tanjore hospitality")
            assertThat(WordSplitter.split("bookmyshow")).isEqualTo("bookmyshow")  // a brand: mostly unknown letters
            assertThat(WordSplitter.split("shortname")).isEqualTo("shortname")    // under 10 letters
            assertThat(WordSplitter.split("abc123storeshop")).isEqualTo("abc123storeshop")
        }

        @Test
        fun `blank or null is unknown`() {
            assertThat(n.normalize(null)).isEqualTo(MerchantNormalizer.UNKNOWN)
            assertThat(n.normalize("  ")).isEqualTo(MerchantNormalizer.UNKNOWN)
        }

        @Test
        fun `keys never contain digits`() {
            assertThat(n.normalize("PAYU*SOMESHOP 123456").key).doesNotContainMatch("""\d""")
        }
    }

    @Nested
    inner class Filter {
        private val f = SmsFilter()
        private fun sms(body: String, sender: String = "AX-HDFCBK") = RawSms(sender, body, 0)

        @Test
        fun `otp wins even when amount and debit words are present`() {
            assertThat(f.classify(sms("OTP 1234 for Rs 500 debited"))).isEqualTo(FilterDecision.OTP)
        }

        @Test
        fun `plain debit is a transaction`() {
            assertThat(f.isTransaction(sms("Rs 500 debited from A/c XX1234"))).isTrue()
        }

        @Test
        fun `amount without movement word is not a transaction`() {
            assertThat(f.classify(sms("Your balance is INR 500"))).isEqualTo(FilterDecision.NO_TRANSACTION_SIGNAL)
        }
    }

    @Nested
    inner class Parser {
        private val p = SmsParser()

        @Test
        fun `unsupported bank returns null even for transaction wording`() {
            assertThat(p.parse(RawSms("AX-FOOBNK", "Rs 500 debited from A/c XX1234", 0))).isNull()
        }

        @Test
        fun `generic fallback handles amount after keyword`() {
            val t = p.parse(RawSms("AX-KOTAKB", "Your account was credited with INR 1,250.50 today", 0))!!
            assertThat(t.amountPaise).isEqualTo(125050)
            assertThat(t.direction).isEqualTo(Direction.CREDIT)
            assertThat(t.accountLast4).isNull()
        }
    }
}
