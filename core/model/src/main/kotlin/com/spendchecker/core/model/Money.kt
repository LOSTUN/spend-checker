package com.spendchecker.core.model

import java.math.BigDecimal
import java.math.RoundingMode

/** Money helpers. All amounts are stored as whole paise (Long) to avoid floating-point error. */
object Money {

    /** Parses "1,23,456.78", "500", "500.5" into paise. Returns null for anything that isn't a plain amount. */
    fun parseToPaise(text: String): Long? {
        val cleaned = text.trim().replace(",", "")
        if (!AMOUNT.matches(cleaned)) return null
        return BigDecimal(cleaned).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()
            .takeIf { it > 0 }
    }

    /** Formats paise as Indian-grouped rupees, e.g. 12345678 -> "₹1,23,456.78". */
    fun format(paise: Long): String {
        val negative = paise < 0
        val abs = kotlin.math.abs(paise)
        val rupees = abs / 100
        val fraction = (abs % 100).toString().padStart(2, '0')
        return (if (negative) "-" else "") + "₹" + groupIndian(rupees.toString()) + "." + fraction
    }

    /** Whole rupees, rounded, for sentences: 12345678 -> "₹1,23,457". */
    fun formatRupees(paise: Long): String {
        val rupees = (kotlin.math.abs(paise) + 50) / 100
        return (if (paise < 0) "-" else "") + "₹" + groupIndian(rupees.toString())
    }

    private fun groupIndian(digits: String): String {
        if (digits.length <= 3) return digits
        val last3 = digits.takeLast(3)
        val rest = digits.dropLast(3)
        return rest.reversed().chunked(2).joinToString(",").reversed() + "," + last3
    }

    private val AMOUNT = Regex("""\d+(\.\d{1,2})?""")
}
