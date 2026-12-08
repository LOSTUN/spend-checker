package com.spendchecker.core.parsing

import com.spendchecker.core.model.RawSms
import java.time.OffsetDateTime

/** One labelled sample from `sms/synthetic_sms.txt`. */
data class SmsFixture(val id: String, val sms: RawSms, val expect: Map<String, String>) {
    val isTxn: Boolean get() = expect["txn"] == "true"
    override fun toString() = id // JUnit display name; never print bodies
}

object SmsFixtures {
    fun load(resource: String = "/sms/synthetic_sms.txt"): List<SmsFixture> {
        val text = requireNotNull(SmsFixtures::class.java.getResource(resource)) { "missing $resource" }.readText()
        return text.split(Regex("""(?m)^=== """)).drop(1).map { block ->
            val lines = block.trimEnd().lines()
            val id = lines.first().trim()
            val headers = mutableMapOf<String, String>()
            var i = 1
            while (i < lines.size && Regex("""^(sender|received|expect):""").containsMatchIn(lines[i])) {
                val (k, v) = lines[i].split(":", limit = 2)
                headers[k.trim()] = v.trim()
                i++
            }
            val body = lines.drop(i).joinToString("\n").trim()
            val expect = headers.getValue("expect").split(Regex("""\s+(?=\w+=)""")).associate {
                val (k, v) = it.split("=", limit = 2)
                k to v
            }
            SmsFixture(
                id = id,
                sms = RawSms(
                    sender = headers.getValue("sender"),
                    body = body,
                    receivedAtMillis = OffsetDateTime.parse(headers.getValue("received")).toInstant().toEpochMilli(),
                ),
                expect = expect,
            )
        }
    }
}
