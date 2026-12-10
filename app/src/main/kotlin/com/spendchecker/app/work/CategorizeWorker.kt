package com.spendchecker.app.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.spendchecker.app.SafeLog
import com.spendchecker.app.ml.ModelHolder
import com.spendchecker.core.data.TransactionRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Stage 4 in the background: categorises pending transactions in batches. */
@HiltWorker
class CategorizeWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: TransactionRepository,
    private val modelHolder: ModelHolder,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val loaded = modelHolder.get()
        if (inputData.getBoolean(KEY_RELEARN, false)) repository.requeueGuesses()
        val fixes = repository.learnExamples()
        val start = System.nanoTime()
        val learner = modelHolder.learner(fixes)
        SafeLog.d("learner built from ${fixes.size} fixed shops in ${(System.nanoTime() - start) / 1_000_000} ms")
        var total = 0
        while (true) {
            val n = repository.categorizePending(loaded.categorizer, loaded.modelVersion, learner = learner)
            if (n == 0) break
            total += n
        }
        SafeLog.d("categorised $total transactions (model=${loaded.modelVersion ?: "none"})")
        return Result.success()
    }

    companion object {
        private const val KEY_RELEARN = "relearn"

        /** [relearn] = after a fix or undo: re-check every guessed payment with what the fix taught. */
        fun enqueue(context: Context, relearn: Boolean = false) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "categorize", ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<CategorizeWorker>().setInputData(workDataOf(KEY_RELEARN to relearn)).build(),
            )
        }
    }
}
