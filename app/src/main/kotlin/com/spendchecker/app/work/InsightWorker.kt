package com.spendchecker.app.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.spendchecker.app.SafeLog
import com.spendchecker.app.ml.LlmStore
import com.spendchecker.core.data.MonthFactsMapper
import com.spendchecker.core.data.MonthInsightEntity
import com.spendchecker.core.data.TransactionRepository
import com.spendchecker.core.llm.InsightPrompt
import com.spendchecker.core.llm.InsightWriter
import com.spendchecker.core.llm.MonthFacts
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.security.MessageDigest

/**
 * Writes the AI summary for one month on the phone, when the user asks for it. Loads the model, writes,
 * and closes it again (it needs ~1 GB of memory while it runs). The result, or an empty summary when the
 * model's answer failed the checks (the card then shows the app's own tips), is stored in month_insight.
 * Only counts and timings are logged, never the facts or the summary.
 */
@HiltWorker
class InsightWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: TransactionRepository,
    private val store: LlmStore,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val month = inputData.getString(KEY_MONTH) ?: return Result.failure()
        val installed = store.installed() ?: return Result.success()
        val facts = MonthFactsMapper.from(repository.monthComparison(month))
        if (facts.outPaise == 0L) return Result.success()
        return try {
            installed.open().use { gen ->
                val hash = factsHash(facts, installed.id)
                val start = System.nanoTime()
                var tokens = 0
                val o = InsightWriter(gen).write(facts, onText = {
                    tokens++
                    if (tokens % 8 == 0) setProgressAsync(workDataOf(KEY_TOKENS to tokens))
                }, cancelled = { isStopped })
                if (isStopped) return Result.success()
                val w = o.insight
                repository.saveInsight(
                    MonthInsightEntity(month, hash, installed.id, w?.summary.orEmpty(), w?.tips.orEmpty().joinToString("\n"), System.currentTimeMillis()),
                )
                SafeLog.d("AI summary: ${o.generation.newTokens} tokens in ${(System.nanoTime() - start) / 1_000_000} ms, usable=${w != null}")
                Result.success()
            }
        } catch (t: Throwable) {
            // Out of memory or a model that won't load: the card falls back to the written tips.
            SafeLog.d("AI summary failed (${t.javaClass.simpleName})")
            Result.failure()
        }
    }

    companion object {
        private const val KEY_MONTH = "month"
        const val KEY_TOKENS = "tokens"
        private fun name(month: String) = "insight-$month"

        fun enqueue(context: Context, month: String) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                name(month), ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<InsightWorker>().setInputData(workDataOf(KEY_MONTH to month)).build(),
            )
        }

        fun cancel(context: Context, month: String) = WorkManager.getInstance(context).cancelUniqueWork(name(month))

        /** null = not running; otherwise tokens written so far. */
        fun observeRunning(context: Context, month: String): Flow<Int?> =
            WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(name(month)).map { infos ->
                infos.firstOrNull { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
                    ?.let { it.progress.getInt(KEY_TOKENS, 0) }
            }

        /** Changes whenever the prompt would change (a fix, a new payment) or another model is installed. */
        fun factsHash(facts: MonthFacts, modelId: String): String =
            MessageDigest.getInstance("SHA-256").digest((modelId + "\n" + InsightPrompt.user(facts)).toByteArray())
                .take(12).joinToString("") { "%02x".format(it) }
    }
}
