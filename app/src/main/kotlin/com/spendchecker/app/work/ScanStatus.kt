package com.spendchecker.app.work

import android.content.Context
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.spendchecker.core.data.TransactionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

/** Where the inbox scan is: running now (with a live count) or when it last finished and what it found. */
data class ScanStatus(
    val running: Boolean = false,
    val checked: Int = 0,
    val total: Int = 0,
    val found: Int = 0,
    val lastScanAt: Long? = null,
    val lastNew: Int? = null,
) {
    /** Never scanned yet (first launch after granting SMS access). */
    val firstRun get() = lastScanAt == null
}

@Singleton
class ScanStatusSource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: TransactionRepository,
) {
    fun observe(): Flow<ScanStatus> = combine(
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(InboxScanWorker.UNIQUE_NAME),
        repository.observeScanState(),
    ) { infos, state ->
        val active = infos.firstOrNull { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
        val p = active?.progress
        ScanStatus(
            running = active != null,
            checked = p?.getInt(InboxScanWorker.PROGRESS_CHECKED, 0) ?: 0,
            total = p?.getInt(InboxScanWorker.PROGRESS_TOTAL, 0) ?: 0,
            found = p?.getInt(InboxScanWorker.PROGRESS_FOUND, 0) ?: 0,
            lastScanAt = state[InboxScanWorker.KEY_LAST_SCAN]?.toLongOrNull(),
            lastNew = state[InboxScanWorker.KEY_LAST_NEW]?.toIntOrNull(),
        )
    }
}
