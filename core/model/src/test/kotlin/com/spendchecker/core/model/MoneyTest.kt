package com.spendchecker.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

class MoneyTest {

    @ParameterizedTest
    @CsvSource(
        "500, 50000",
        "500.5, 50050",
        "500.50, 50050",
        "'1,23,456.78', 12345678",
        "'12,000.00', 1200000",
        "0.01, 1",
    )
    fun `parses amounts to paise`(input: String, expected: Long) {
        assertThat(Money.parseToPaise(input)).isEqualTo(expected)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "abc", "0", "0.00", "12.345", "-5", "1.2.3"])
    fun `rejects invalid amounts`(input: String) {
        assertThat(Money.parseToPaise(input)).isNull()
    }

    @Test
    fun `formats with indian grouping`() {
        assertThat(Money.format(12345678)).isEqualTo("₹1,23,456.78")
        assertThat(Money.format(50000)).isEqualTo("₹500.00")
        assertThat(Money.format(1)).isEqualTo("₹0.01")
        assertThat(Money.format(10000000000)).isEqualTo("₹10,00,00,000.00")
        assertThat(Money.format(-2550)).isEqualTo("-₹25.50")
    }
}
