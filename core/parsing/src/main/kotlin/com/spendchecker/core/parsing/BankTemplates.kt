package com.spendchecker.core.parsing

import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Instrument

/**
 * One SMS layout for one bank. The pattern uses named groups:
 * `amt` (required), `acct`, `merchant`, `date` (optional).
 * [fixedMerchant] names the payee for layouts that never print one ("ATM withdrawal", "Bank transfer").
 *
 * Patterns are written with placeholder tokens (see [T]) to keep them readable.
 *
 * Templates marked "(real)" were written from masked real SMS (train split); the others from public
 * bank formats. Format-only examples of each real layout live in core/parsing/src/test/resources/sms/real_formats.txt.
 */
data class BankTemplate(
    val id: String,
    val bankCode: String,
    val direction: Direction,
    val instrument: Instrument,
    val pattern: Regex,
    val fixedMerchant: String? = null,
)

internal object T {
    const val AMT = """(?:Rs\.?|INR|₹)\s*(?<amt>[\d,]+(?:\.\d{1,2})?)"""
    const val BARE_AMT = """(?:Rs\.?\s*|INR\s*|₹\s*)?(?<amt>[\d,]+(?:\.\d{1,2})?)"""
    const val ACCT = """(?<acct>[Xx*]*\d{2,6})"""
    // ISO first, otherwise "2025-01-05" would be half-matched as "20 25-01".
    const val DATE = """(?<date>\d{4}-\d{2}-\d{2}|\d{1,2}[-/ ]?(?:[A-Za-z]{3}|\d{1,2})[-/ ]?\d{2,4})"""
    const val MERCHANT = """(?<merchant>[^\n.;]+?)"""
    const val S = """\s+"""

    fun build(vararg parts: String): Regex =
        Regex(parts.joinToString(""), setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
}

object BankTemplates {
    private val D = Direction.DEBIT
    private val C = Direction.CREDIT
    private fun t(id: String, bank: String, dir: Direction, inst: Instrument, vararg parts: String) =
        BankTemplate(id, bank, dir, inst, T.build(*parts))

    /** A layout that never names the payee: [payee] becomes the raw merchant. */
    private fun f(id: String, bank: String, dir: Direction, inst: Instrument, payee: String, vararg parts: String) =
        BankTemplate(id, bank, dir, inst, T.build(*parts), fixedMerchant = payee)

    // Payee labels shared with MerchantNormalizer / Categorizer rules.
    const val BANK_TRANSFER = "Bank transfer"
    const val CARD_BILL_PAYMENT = "Card bill payment"
    const val CASH_DEPOSIT = "Cash deposit"
    const val ATM_WITHDRAWAL = "ATM withdrawal"
    const val UPI_PAYMENT = "UPI payment"

    val ALL: List<BankTemplate> = listOf(
        // ---------------- HDFC ----------------
        t("hdfc_upi_sent", "HDFC", D, Instrument.UPI,
            """Sent\s+""", T.AMT, """\s*From HDFC Bank A/C\s*""", T.ACCT, """\s*To\s+""", T.MERCHANT,
            """\s*\n\s*On\s+""", T.DATE),
        t("hdfc_card_spent", "HDFC", D, Instrument.CARD,
            """Spent\s+""", T.AMT, """\s+On HDFC Bank Card\s+""", T.ACCT, """\s+At\s+""", T.MERCHANT,
            """\s+On\s+""", T.DATE),
        t("hdfc_deposit", "HDFC", C, Instrument.ACCOUNT,
            T.AMT, """\s+deposited in HDFC Bank A/c\s+""", T.ACCT, """\s+on\s+""", T.DATE,
            """\s+for\s+""", T.MERCHANT, """\.\s*Avl"""),
        t("hdfc_upi_received", "HDFC", C, Instrument.UPI,
            """Received\s+""", T.AMT, """\s+in your HDFC Bank A/c\s+""", T.ACCT, """\s+from\s+""",
            """(?<merchant>\S+)""", """\s+on\s+""", T.DATE),

        // (real) card spends: "Spent Rs.X On HDFC Bank Card 1234 At SHOP On 2026-01-05:14:22:10" is above;
        // these are the other wordings seen on credit and debit cards
        t("hdfc_card_spent_lower", "HDFC", D, Instrument.CARD,
            T.AMT, """\s+spent on HDFC Bank Card\s+""", T.ACCT, """\s+at\s+""", T.MERCHANT, """\s+on\s+""", T.DATE),
        t("hdfc_debit_card_spent", "HDFC", D, Instrument.CARD,
            """Spent\s+""", T.AMT, """\s+From HDFC Bank Card\s+""", T.ACCT, """\s+At\s+""", T.MERCHANT, """\s+On\s+""", T.DATE),
        t("hdfc_emandate", "HDFC", D, Instrument.CARD,
            """AutoPay \(E-mandate\) Success!\s*For\s+""", T.MERCHANT, """\s*\n\s*Txn Amt:\s*""", T.AMT,
            """\s*\n\s*Dt:\s*""", T.DATE, """[\s\S]*?Via:\s*HDFC Bank CC\s+""", T.ACCT),
        t("hdfc_card_refund", "HDFC", C, Instrument.CARD,
            T.AMT, """\s+refunded by\s+""", T.MERCHANT, """\s+on\s+""", T.DATE, """\s*&\s*adjusted against HDFC Bank Credit Card\s+""", T.ACCT),
        t("hdfc_card_reversed", "HDFC", C, Instrument.CARD,
            """Transaction Reversed!\s*On HDFC Bank CREDIT Card\s+""", T.ACCT, """\s+Amt:\s*""", T.AMT,
            """\s+By\s+""", T.MERCHANT, """\s+On\s+""", T.DATE),
        f("hdfc_card_payment_received", "HDFC", C, Instrument.CARD, CARD_BILL_PAYMENT,
            """PAYMENT OF\s+""", T.AMT, """\s+RECEIVED TOWARDS YOUR CREDIT CARD ENDING WITH\s+""", T.ACCT, """\s+ON\s+""", T.DATE),
        f("hdfc_card_payment_credited", "HDFC", C, Instrument.CARD, CARD_BILL_PAYMENT,
            """Payment of\s+""", T.AMT, """(?:\s+vide Ref#\s*\S+)?\s+was credited to your card ending\s+""", T.ACCT,
            """\s+on\s+""", T.DATE),
        f("hdfc_paid_card_bill", "HDFC", D, Instrument.ACCOUNT, CARD_BILL_PAYMENT,
            """Paid\s+""", T.AMT, """\s*\n?\s*For: Credit Card payment\s*\n?\s*From HDFC Bank A/c\s+""", T.ACCT),
        f("hdfc_amt_deducted", "HDFC", D, Instrument.ACCOUNT, BANK_TRANSFER,
            """Amt Deducted!\s*""", T.AMT, """\s+from your HDFC Bank A/c\s+""", T.ACCT,
            """\s+for\s+(?:NEFT|RTGS|IMPS|Money Transfer)"""),
        f("hdfc_imps_sent", "HDFC", D, Instrument.ACCOUNT, BANK_TRANSFER,
            """IMPS\s+""", T.AMT, """\s*\n?\s*sent from HDFC Bank A/c\s+""", T.ACCT, """\s+on\s+""", T.DATE),
        t("hdfc_credit_alert", "HDFC", C, Instrument.UPI,
            """Credit Alert!\s*""", T.AMT, """\s+credited to HDFC Bank A/c\s+""", T.ACCT, """\s+on\s+""", T.DATE,
            """\s+from VPA\s+(?<merchant>\S+)"""),

        // ---------------- BANK OF BARODA (real) ----------------
        t("bob_upi_dr_cr", "BOB", D, Instrument.UPI,
            T.AMT, """\s+Dr\. from A/C\s+""", T.ACCT, """\s+and Cr\. to\s+(?<merchant>\S+?)\.?\s+Ref"""),
        t("bob_upi_debited_credited", "BOB", D, Instrument.UPI,
            T.AMT, """\s+debited from A/C\s+""", T.ACCT, """\s+and (?:credited|trf) to\s+(?<merchant>\S+?)\.?\s+(?:UPI\s+)?Ref"""),
        f("bob_upi_credit", "BOB", C, Instrument.UPI, UPI_PAYMENT,
            """Your account is credited with\s+""", T.BARE_AMT, """\s+on\s+""", T.DATE, """[^\n]*?\s+by UPI Ref"""),
        f("bob_upi_reversal", "BOB", C, Instrument.UPI, "Reversal",
            """a/c no\.\s*""", T.ACCT, """\s+is credited with\s+""", T.BARE_AMT, """\s+on\s+""", T.DATE,
            """[^\n]*?for reversal of transaction"""),
        f("bobtxn_upi_out", "BOB", D, Instrument.UPI, UPI_PAYMENT,
            T.AMT, """\s+transferred from A/c\s+\.*""", T.ACCT, """\s+to:UPI/"""),
        f("bobtxn_card_charges", "BOB", D, Instrument.ACCOUNT, "Debit card charges",
            T.AMT, """\s+transferred from A/c\s+\.*""", T.ACCT, """\s+to:DCCHG"""),
        t("bobtxn_credit", "BOB", C, Instrument.ACCOUNT,
            T.AMT, """\s+Credited to A/c\s+\.*""", T.ACCT, """\s+thru\s+(?:NEFT|IMPS|RTGS|UPI)\S*(?:\s+UTR\s+\S+)?\s+by\s+""",
            """(?<merchant>[^\n]+?)\.\s*Total Bal"""),
        f("bobtxn_cash_deposit", "BOB", C, Instrument.ACCOUNT, CASH_DEPOSIT,
            T.AMT, """\s+Credited to A/c\s+\.*""", T.ACCT, """\s+AT ATM"""),
        f("bobtxn_credit_other", "BOB", C, Instrument.ACCOUNT, BANK_TRANSFER,
            T.AMT, """\s+Credited to A/c\s+\.*""", T.ACCT, """\s+from:"""),
        f("bob_imps_credit", "BOB", C, Instrument.ACCOUNT, BANK_TRANSFER,
            T.AMT, """\s+credited to A/C\s+""", T.ACCT, """\s+on\s+""", T.DATE, """[^\n]*?from A/C\s+\S+?\.\s*IMPS"""),
        f("bob_atm", "BOB", D, Instrument.ACCOUNT, ATM_WITHDRAWAL,
            T.AMT, """\s+withdrawn (?:from A/c\s+\.*""", T.ACCT, """|using Card ending with\s+\d+)\s+at ATM"""),
        t("bobcard_spent", "BOB", D, Instrument.CARD,
            T.AMT, """\s+is spent on your BOBCARD ending\s+""", T.ACCT, """\s+at\s+""", T.MERCHANT, """\s+on\s+""", T.DATE),
        f("bobcard_payment", "BOB", C, Instrument.CARD, CARD_BILL_PAYMENT,
            """Payment of\s+""", T.AMT, """\s+received for your BOBCARD ending\s+""", T.ACCT, """\s+on\s+""", T.DATE),

        // ---------------- ICICI ----------------
        t("icici_acct_debit", "ICICI", D, Instrument.UPI,
            """Acct\s+""", T.ACCT, """\s+debited for\s+""", T.AMT, """\s+on\s+""", T.DATE, """;\s*""",
            T.MERCHANT, """\s+credited"""),
        t("icici_card_spent", "ICICI", D, Instrument.CARD,
            T.AMT, """\s+spent using ICICI Bank Card\s+""", T.ACCT, """\s+on\s+""", T.DATE, """\s+on\s+""",
            T.MERCHANT, """\.\s*Avl"""),
        t("icici_acct_credit", "ICICI", C, Instrument.UPI,
            """Acct\s+""", T.ACCT, """\s+is credited with\s+""", T.AMT, """\s+on\s+""", T.DATE,
            """\s+from\s+""", T.MERCHANT, """\.\s*UPI"""),

        // ---------------- SBI ----------------
        t("sbi_upi_debit", "SBI", D, Instrument.UPI,
            """A/C\s+""", T.ACCT, """\s+debited by\s+""", T.BARE_AMT, """\s+on date\s+""", T.DATE,
            """\s+trf to\s+""", T.MERCHANT, """\s+Ref"""),
        t("sbi_credit", "SBI", C, Instrument.ACCOUNT,
            """A/c\s+""", T.ACCT, """-?\s*credited by\s+""", T.BARE_AMT, """\s+on\s+""", T.DATE,
            """\s+transfer from\s+""", T.MERCHANT, """\s+Ref"""),
        t("sbi_atm", "SBI", D, Instrument.ACCOUNT,
            T.AMT, """\s+withdrawn at\s+(?<merchant>SBI ATM)\s+\S+\s+from\s+A/c\s*""", T.ACCT,
            """\s+on\s+""", T.DATE),

        f("sbi_fastag_debit", "SBI", D, Instrument.CARD, "FASTag",
            """FASTag Acc ending with\s+\S+[\s\S]*?debited\s+""", T.AMT, """\s+(?:Toll|Parking) Charges at\s+[\s\S]*?\s+on\s+""", T.DATE),
        f("sbi_fastag_recharge", "SBI", C, Instrument.CARD, "FASTag recharge",
            """FASTag Customer, your wallet\s+[\s\S]*?recharged with\s+""", T.AMT),

        // ---------------- AXIS ----------------
        t("axis_upi_debit", "AXIS", D, Instrument.UPI,
            T.AMT, """\s+debited\s+A/c no\.\s*""", T.ACCT, """\s+""", T.DATE, """[^\n]*\n\s*UPI/P2[MA]/\d+/""",
            T.MERCHANT, """\s*\n"""),
        t("axis_card_spent", "AXIS", D, Instrument.CARD,
            """Spent\s+Card no\.\s*""", T.ACCT, """\s+""", T.AMT, """\s+""", T.DATE, """[^\n]*\n\s*""",
            T.MERCHANT, """\s*\n"""),
        t("axis_upi_credit", "AXIS", C, Instrument.UPI,
            T.AMT, """\s+credited\s+A/c no\.\s*""", T.ACCT, """\s+""", T.DATE, """[^\n]*\n\s*UPI/P2[MA]/\d+/""",
            T.MERCHANT, """\s*(?:\n|$)"""),

        // ---------------- KOTAK ----------------
        t("kotak_upi_sent", "KOTAK", D, Instrument.UPI,
            """Sent\s+""", T.AMT, """\s+from Kotak Bank AC\s+""", T.ACCT, """\s+to\s+(?<merchant>\S+)\s+on\s+""",
            T.DATE),
        t("kotak_upi_received", "KOTAK", C, Instrument.UPI,
            """Received\s+""", T.AMT, """\s+in your Kotak Bank AC\s+""", T.ACCT,
            """\s+from\s+(?<merchant>\S+)\s+on\s+""", T.DATE),

        // ---------------- IDFC FIRST ----------------
        t("idfc_debit", "IDFC", D, Instrument.UPI,
            """A/C\s+""", T.ACCT, """\s+is debited by\s+""", T.AMT, """\s+on\s+""", T.DATE,
            """.*?UPI to\s+""", T.MERCHANT, """\.\s"""),
        t("idfc_credit", "IDFC", C, Instrument.ACCOUNT,
            """A/C\s+""", T.ACCT, """\s+has been credited with\s+""", T.AMT, """\s+on\s+""", T.DATE,
            """\s+from\s+""", T.MERCHANT, """\.\s*New Bal"""),

        // ---------------- YES BANK ----------------
        t("yes_card_spent", "YES", D, Instrument.CARD,
            T.AMT, """\s+spent on YES BANK Card\s+""", T.ACCT, """\s+@\s+""", T.MERCHANT, """\s+""", T.DATE),
        t("yes_upi_debit", "YES", D, Instrument.UPI,
            """A/c\s+""", T.ACCT, """\s+debited\s+""", T.AMT, """\s+on\s+""", T.DATE,
            """\s+Info:\s*UPI/\d+/""", T.MERCHANT, """\.\s*Avl"""),

        // ---------------- INDUSIND ----------------
        t("indusind_debit", "INDUSIND", D, Instrument.UPI,
            """A/C\s+""", T.ACCT, """\s+has been debited with\s+""", T.AMT, """\s+towards\s+UPI/\d+/""",
            T.MERCHANT, """\s+on\s+""", T.DATE),
        t("indusind_credit", "INDUSIND", C, Instrument.ACCOUNT,
            T.AMT, """\s+credited to your A/c\s+""", T.ACCT, """\s+on\s+""", T.DATE,
            """\s+by\s+(?:IMPS|NEFT|RTGS|UPI)\s+from\s+""", T.MERCHANT, """\.\s*Avl"""),
    )

    /**
     * Bank-agnostic fallbacks for supported banks with an unseen layout. Lower confidence:
     * merchant is often missing. Order matters — debit wording is checked first.
     */
    val GENERIC: List<BankTemplate> = listOf(
        t("generic_debit", "GENERIC", D, Instrument.ACCOUNT,
            """(?:""", T.AMT, """.{0,40}?\b(?:debited|spent|paid|sent|withdrawn)\b""", """|""",
            """\b(?:debited|spent|paid|sent|withdrawn)\b.{0,40}?""",
            """(?:Rs\.?|INR|₹)\s*(?<amt2>[\d,]+(?:\.\d{1,2})?))"""),
        t("generic_credit", "GENERIC", C, Instrument.ACCOUNT,
            """(?:""", T.AMT, """.{0,40}?\b(?:credited|received|deposited)\b""", """|""",
            """\b(?:credited|received|deposited)\b.{0,40}?""",
            """(?:Rs\.?|INR|₹)\s*(?<amt2>[\d,]+(?:\.\d{1,2})?))"""),
    )
}
