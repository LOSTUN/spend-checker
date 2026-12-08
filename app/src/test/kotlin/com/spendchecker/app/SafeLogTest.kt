package com.spendchecker.app

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SafeLogTest {
    @Test
    fun scrubsPhoneNumbersVpasAndAccountNumbers() {
        val out = SafeLog.format("from 9876543210 via abc.d@okhdfc acct 50100123456789")
        assertThat(out).doesNotContain("9876543210")
        assertThat(out).doesNotContain("abc.d@")
        assertThat(out).doesNotContain("50100123456789")
    }

    @Test
    fun truncatesLongMessages() {
        assertThat(SafeLog.format("a".repeat(1000))).hasLength(300)
    }
}
