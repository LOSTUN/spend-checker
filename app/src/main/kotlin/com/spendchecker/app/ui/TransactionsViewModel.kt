package com.spendchecker.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import com.spendchecker.app.work.CategorizeWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import androidx.lifecycle.viewModelScope
import com.spendchecker.app.work.ScanStatus
import com.spendchecker.app.work.ScanStatusSource
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.data.CategoryEntity
import com.spendchecker.core.data.FixUndo
import com.spendchecker.core.data.ListFilter
import com.spendchecker.core.data.ModeSpend
import com.spendchecker.core.data.MonthSummary
import com.spendchecker.core.data.TransactionEntity
import com.spendchecker.core.data.TransactionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth
import javax.inject.Inject

data class MonthUiState(
    val month: String = "",
    val months: List<String> = emptyList(),
    val summary: MonthSummary = MonthSummary.EMPTY,
    /** "Spent via": Money out by payment mode. */
    val byMode: List<ModeSpend> = emptyList(),
    /** null = all transactions; otherwise what the list is narrowed to. */
    val filter: ListFilter? = null,
    val transactions: List<TransactionEntity> = emptyList(),
    val categories: Map<String, CategoryEntity> = emptyMap(),
    /** Money out in the month before, for "₹2,340 less than Nov"; null when there is nothing to compare. */
    val previousOutPaise: Long? = null,
    /** "Needs a category": sorted biggest payee first, so the list is not grouped by day. */
    val byImpact: Boolean = false,
)

private val UNCATEGORISED_FILTER = ListFilter.Category(DefaultCategories.UNCATEGORISED)

/** A fix that the snackbar can undo. */
data class FixDone(val message: String, val undo: FixUndo)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TransactionsViewModel @Inject constructor(
    private val repository: TransactionRepository,
    scanStatusSource: ScanStatusSource,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    /** Loading screen on the first scan; "Updated 4:21 PM · 3 new payments" afterwards. */
    val scanStatus: StateFlow<ScanStatus?> = scanStatusSource.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val selectedMonth = MutableStateFlow(repository.yearMonth(System.currentTimeMillis()))
    private val filter = MutableStateFlow<ListFilter?>(null)
    private val fixes = Channel<FixDone>(Channel.BUFFERED)
    val fixEvents = fixes.receiveAsFlow()

    init { viewModelScope.launch { repository.seedCategories() } }

    val state: StateFlow<MonthUiState> = selectedMonth.flatMapLatest { month ->
        combine(
            repository.observeMonth(month),
            repository.observeMonthlyTotals(month),
            repository.observeMonths(),
            repository.observeCategories(),
            combine(filter, repository.observeMonthlyTotals(previousMonth(month))) { f, prev -> f to prev },
        ) { txns, totals, months, cats, (f, prevTotals) ->
            MonthUiState(
                month = month,
                months = (months + month).distinct().sortedDescending(),
                summary = MonthSummary.from(totals, cats),
                byMode = ListFilter.spendingByMode(txns, cats),
                filter = f,
                transactions = ListFilter.apply(f, txns, cats).let {
                    if (f == UNCATEGORISED_FILTER) ListFilter.sortByImpact(it) else it
                },
                byImpact = f == UNCATEGORISED_FILTER,
                categories = cats.associateBy { it.id },
                previousOutPaise = MonthSummary.from(prevTotals, cats).moneyOutPaise.takeIf { it > 0 },
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MonthUiState())

    private fun previousMonth(month: String) =
        runCatching { YearMonth.parse(month).minusMonths(1).toString() }.getOrDefault(month)

    fun selectMonth(month: String) { selectedMonth.value = month; filter.value = null }

    /** Tapping the same card, bar or chip again (or null) shows everything. */
    fun setFilter(f: ListFilter?) { filter.value = if (filter.value == f) null else f }

    fun showUncategorised() { filter.value = UNCATEGORISED_FILTER }

    fun canApplyToShop(txn: TransactionEntity) = TransactionRepository.canApplyToShop(txn.merchantKey)

    fun fixCategory(txn: TransactionEntity, categoryId: String, allFromShop: Boolean) {
        viewModelScope.launch {
            val undo = repository.fixCategory(txn, categoryId, allFromShop)
            val name = state.value.categories[categoryId]?.name ?: categoryId
            val message = if (allFromShop) "${payeeName(txn).replaceFirstChar(Char::uppercase)}: always $name" else "Moved to $name"
            fixes.send(FixDone(message, undo))
            CategorizeWorker.enqueue(appContext, relearn = true)
        }
    }

    fun undo(fix: FixDone) {
        viewModelScope.launch { repository.undoFix(fix.undo); CategorizeWorker.enqueue(appContext, relearn = true) }
    }

    fun setExcluded(txn: TransactionEntity, excluded: Boolean) {
        viewModelScope.launch { repository.setExcluded(txn.id, excluded) }
    }
}
