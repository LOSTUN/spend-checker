package com.spendchecker.app.work

import android.content.Context
import android.provider.Telephony
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import androidx.work.WorkerParameters
import com.spendchecker.app.SafeLog
import com.spendchecker.app.sms.SmsIngestor
import com.spendchecker.core.data.ScanStateEntity
import com.spendchecker.core.data.SpendDatabase
import com.spendchecker.core.model.RawSms
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/** Back-fills the last 6 months of inbox SMS, then only messages newer than the stored cursor. */
@HiltWorker
class InboxScanWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val ingestor: SmsIngestor,
    private val db: SpendDatabase,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val state = db.scanStateDao()
        val lastId = state.get(KEY_LAST_ID)?.toLongOrNull() ?: 0L
        val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(BACKFILL_DAYS)
        var maxId = lastId

        val cursor = applicationContext.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE_SENT, Telephony.Sms.DATE),
            "${Telephony.Sms._ID} > ? AND ${Telephony.Sms.DATE} >= ?",
            arrayOf(lastId.toString(), since.toString()),
            "${Telephony.Sms._ID} ASC",
        ) ?: return Result.retry()

        val total = cursor.count
        setProgress(progress(0, total, 0))
        val stats = cursor.use { c ->
            val messages = sequence {
                while (c.moveToNext()) {
                    maxId = maxOf(maxId, c.getLong(0))
                    val sent = c.getLong(3)
                    yield(RawSms(c.getString(1).orEmpty(), c.getString(2).orEmpty(), if (sent > 0) sent else c.getLong(4)))
                }
            }
            ingestor.ingest(messages) { s -> setProgress(progress(s.seen, total, s.stored)) }
        }
        state.put(ScanStateEntity(KEY_LAST_ID, maxId.toString()))
        state.put(ScanStateEntity(KEY_LAST_SCAN, System.currentTimeMillis().toString()))
        state.put(ScanStateEntity(KEY_LAST_NEW, stats.stored.toString()))
        SafeLog.d("inbox scan done: seen=${stats.seen} stored=${stats.stored}")
        CategorizeWorker.enqueue(applicationContext)
        return Result.success()
    }

    companion object {
        private const val KEY_LAST_ID = SpendDatabase.SCAN_CURSOR_KEY
        const val KEY_LAST_SCAN = "last_scan_at"
        /** How many new payments the last scan stored: "3 new payments" on the dashboard. */
        const val KEY_LAST_NEW = "last_scan_new"
        const val UNIQUE_NAME = "inbox-scan"
        const val PROGRESS_CHECKED = "checked"
        const val PROGRESS_TOTAL = "total"
        const val PROGRESS_FOUND = "found"

        private fun progress(checked: Int, total: Int, found: Int) =
            workDataOf(PROGRESS_CHECKED to checked, PROGRESS_TOTAL to total, PROGRESS_FOUND to found)
        private const val BACKFILL_DAYS = 180L

        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_NAME, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<InboxScanWorker>().build(),
            )
        }
    }
}
