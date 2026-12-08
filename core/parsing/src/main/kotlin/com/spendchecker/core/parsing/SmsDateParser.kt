package com.spendchecker.core.parsing

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.DateTimeParseException
import java.util.Locale

/** Parses the date fragments banks print ("05-Jan-25", "05Jan25", "05/01/25", "2025-01-05"). */
class SmsDateParser(private val zone: ZoneId = ZoneId.of("Asia/Kolkata")) {

    // 2-digit-year patterns first: a "yy" pattern fails on "2025", but "yyyy" would accept "25" as year 25.
    private val formatters: List<DateTimeFormatter> = listOf(
        "dd/MM/yy", "dd-MM-yy", "dd-MMM-yy", "ddMMMyy", "dd MMM yy", "dd/MMM/yy",
        "dd/MM/yyyy", "dd-MM-yyyy", "dd-MMM-yyyy", "ddMMMyyyy", "dd MMM yyyy", "dd/MMM/yyyy", "yyyy-MM-dd",
    ).map {
        DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(it).toFormatter(Locale.ENGLISH)
    }

    fun parseDate(text: String): LocalDate? {
        val t = text.trim()
        for (f in formatters) {
            try {
                return LocalDate.parse(t, f)
            } catch (_: DateTimeParseException) {
                // try next
            }
        }
        return null
    }

    /**
     * Returns the transaction time: the receive time if the SMS date is the same day (keeps the clock time),
     * the start of the printed day if it is a plausible earlier date, else the receive time.
     */
    fun occurredAt(dateText: String?, receivedAtMillis: Long): Long {
        val date = dateText?.let(::parseDate) ?: return receivedAtMillis
        val receivedDate = Instant.ofEpochMilli(receivedAtMillis).atZone(zone).toLocalDate()
        return when {
            date == receivedDate -> receivedAtMillis
            date.isAfter(receivedDate) -> receivedAtMillis           // future date = misparse
            date.isBefore(receivedDate.minusDays(45)) -> receivedAtMillis
            else -> date.atStartOfDay(zone).toInstant().toEpochMilli()
        }
    }
}
