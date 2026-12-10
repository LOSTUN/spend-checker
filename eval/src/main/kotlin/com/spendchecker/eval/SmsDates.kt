package com.spendchecker.eval

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.util.Locale

/**
 * Eval only: the date a bank SMS states in its text. The app uses the phone's SMS receive time instead,
 * which the labelled CSV doesn't have, so month-level evals (--insights) read the date from the text.
 * Returns null when no plausible date is found; those rows are left out.
 */
object SmsDates {
    private fun fmt(p: String) = DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(p).toFormatter(Locale.ENGLISH)
    private val patterns: List<Pair<Regex, DateTimeFormatter>> = listOf(
        Regex("\\b(\\d{4}-\\d{2}-\\d{2})\\b") to fmt("yyyy-MM-dd"),
        Regex("\\b(\\d{1,2}-[A-Za-z]{3}-\\d{4})\\b") to fmt("d-MMM-yyyy"),
        Regex("\\b(\\d{1,2}-[A-Za-z]{3}-\\d{2})\\b") to fmt("d-MMM-yy"),
        Regex("\\b(\\d{1,2}[A-Za-z]{3}\\d{2})\\b") to fmt("dMMMyy"),
        Regex("\\b(\\d{1,2} [A-Za-z]{3} \\d{4})\\b") to fmt("d MMM yyyy"),
        Regex("\\b(\\d{1,2}/\\d{1,2}/\\d{4})\\b") to fmt("d/M/yyyy"),
        Regex("\\b(\\d{1,2}/\\d{1,2}/\\d{2})\\b") to fmt("d/M/yy"),
        Regex("\\b(\\d{1,2}-\\d{1,2}-\\d{4})\\b") to fmt("d-M-yyyy"),
        Regex("\\b(\\d{1,2}-\\d{1,2}-\\d{2})\\b") to fmt("d-M-yy"),
    )

    fun find(text: String): LocalDate? {
        for ((re, f) in patterns) for (m in re.findAll(text)) {
            val d = runCatching { LocalDate.parse(m.groupValues[1], f) }.getOrNull() ?: continue
            if (d.year in 2020..2030) return d
        }
        return null
    }
}
