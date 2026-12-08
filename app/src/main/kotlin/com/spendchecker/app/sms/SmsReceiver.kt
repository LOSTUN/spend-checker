package com.spendchecker.app.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.spendchecker.app.work.CategorizeWorker
import com.spendchecker.core.model.RawSms
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/** New SMS arrive here; multipart messages are joined, processed in memory and only extracted fields stored. */
@AndroidEntryPoint
class SmsReceiver : BroadcastReceiver() {
    @Inject lateinit var ingestor: SmsIngestor

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val messages = parts.groupBy { it.originatingAddress.orEmpty() }.map { (sender, pdus) ->
            RawSms(
                sender = sender,
                body = pdus.joinToString("") { it.messageBody.orEmpty() },
                receivedAtMillis = pdus.first().timestampMillis, // SMS-centre time == inbox date_sent
            )
        }
        val pending = goAsync()
        scope.launch {
            try {
                if (ingestor.ingest(messages.asSequence()).stored > 0) CategorizeWorker.enqueue(context)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object { val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO) }
}
