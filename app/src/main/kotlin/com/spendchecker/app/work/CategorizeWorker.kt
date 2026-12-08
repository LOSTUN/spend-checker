package com.spendchecker.app.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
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
        val (categorizer, modelVersion) = modelHolder.get()
        var total = 0
        while (true) {
            val n = repository.categorizePending(categorizer, modelVersion)
            if (n == 0) break
            total += n
        }
        SafeLog.d("categorised $total transactions (model=${modelVersion ?: "none"})")
        return Result.success()
    }

    companion object {
        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "categorize", ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<CategorizeWorker>().build(),
            )
        }
    }
}
