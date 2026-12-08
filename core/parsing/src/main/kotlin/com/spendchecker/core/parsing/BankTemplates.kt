package com.spendchecker.core.parsing

import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Instrument

/**
 * One SMS layout for one bank. The pattern uses named groups:
 * `amt` (required), `acct`, `merchant`, `date` (optional).
 *
 * Patterns are written with placeholder tokens (see [T]) to keep them readable.
 *
 * NOTE: the current templates were written against SYNTHETIC samples modelled on public
 * bank formats. Re-check every template against masked real SMS before locking the eval set.
 */
data class BankTemplate(
    val id: String,
    val bankCode: String,
    val direction: Direction,
    val instrument: Instrument,
    val pattern: Regex,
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
