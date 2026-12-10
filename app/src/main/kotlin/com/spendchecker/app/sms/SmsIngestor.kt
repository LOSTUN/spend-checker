package com.spendchecker.app.sms

import com.spendchecker.app.SafeLog
import com.spendchecker.core.data.TransactionRepository
import com.spendchecker.core.model.RawSms
import com.spendchecker.core.parsing.PipelineResult
import com.spendchecker.core.parsing.SmsPipeline
import javax.inject.Inject
import javax.inject.Singleton

/** Shared by the live receiver and the inbox scan: stages 1–3, then store. Raw SMS is discarded here. */
@Singleton
class SmsIngestor @Inject constructor(
    private val pipeline: SmsPipeline,
    private val repository: TransactionRepository,
) {
    data class Stats(var seen: Int = 0, var stored: Int = 0, var duplicates: Int = 0, var dropped: Int = 0, var unparsed: Int = 0)

    /** [onProgress] is called every [PROGRESS_EVERY] messages so the first-run screen can show a live count. */
    suspend fun ingest(messages: Sequence<RawSms>, onProgress: suspend (Stats) -> Unit = {}): Stats {
        repository.seedCategories()
        val stats = Stats()
        for (sms in messages) {
            stats.seen++
            if (stats.seen % PROGRESS_EVERY == 0) onProgress(stats)
            when (val r = pipeline.process(sms)) {
                is PipelineResult.Extracted ->
                    if (repository.record(r.txn, r.merchant) != null) stats.stored++ else stats.duplicates++
                is PipelineResult.Dropped -> stats.dropped++
                PipelineResult.Unparsed -> stats.unparsed++
            }
        }
        SafeLog.d("ingest: $stats")
        return stats
    }

    private companion object { const val PROGRESS_EVERY = 20 }
}
