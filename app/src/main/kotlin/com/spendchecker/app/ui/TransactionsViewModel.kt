package com.spendchecker.app.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import android.net.Uri
import com.spendchecker.app.ml.LlmStore
import com.spendchecker.app.work.CategorizeWorker
import com.spendchecker.app.work.InsightWorker
import com.spendchecker.core.data.MonthFactsMapper
import com.spendchecker.core.data.MonthInsightEntity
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
import com.spendchecker.core.data.Highlight
import com.spendchecker.core.data.Insights
import com.spendchecker.core.data.MonthComparison
import com.spendchecker.core.data.MonthPoint
import com.spendchecker.core.data.MonthTrend
import com.spendchecker.core.data.Tip
import java.time.LocalDate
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
    /** "Needs a category": sorted biggest payee first, so the list is not grouped by day. */
    val byImpact: Boolean = false,
)

/** The Insights tab, and the "vs last month" line on Home: one comparison so the two never disagree. */
data class InsightsUiState(
    val comparison: MonthComparison? = null,
    /** Money out for the 6 months up to now (or up to the chosen month, if it is older), oldest first. */
    val trend: List<MonthPoint> = emptyList(),
    val highlights: List<Highlight> = emptyList(),
    val tips: List<Tip> = emptyList(),
)

/**
 * The AI summary card for the chosen month. [writing] = tokens written so far while the worker runs.
 * [stale] = a summary exists but the numbers changed since (a fix, a new payment): it can be rewritten.
 * An insight with an empty summary means the model's answer failed the checks; the card says so.
 */
data class AiCardState(
    val model: LlmStore.Status = LlmStore.Status.None,
    val insight: MonthInsightEntity? = null,
    val stale: Boolean = false,
    val writing: Int? = null,
    val hasSpending: Boolean = false,
)

private const val TREND_MONTHS = 6

internal val UNCATEGORISED_FILTER = ListFilter.Category(DefaultCategories.UNCATEGORISED)

/** A fix that the snackbar can undo. */
data class FixDone(val message: String, val undo: FixUndo)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TransactionsViewModel @Inject constructor(
    private val repository: TransactionRepository,
    scanStatusSource: ScanStatusSource,
    @ApplicationContext private val appContext: Context,
    private val llmStore: LlmStore,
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
            filter,
        ) { txns, totals, months, cats, f ->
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
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MonthUiState())

    val insights: StateFlow<InsightsUiState> = selectedMonth.flatMapLatest { month ->
        val current = YearMonth.parse(repository.yearMonth(System.currentTimeMillis()))
        val chosen = YearMonth.parse(month)
        // The chart stays put while you tap through recent months; it only moves for older ones.
        val end = if (chosen.isBefore(current.minusMonths(TREND_MONTHS - 1L))) chosen else current
        combine(
            repository.observeMonth(month),
            repository.observeMonth(previousMonth(month)),
            repository.observeCategories(),
            repository.observeMerchantKeysBefore(month),
            repository.observeTotalsBetween(end.minusMonths(TREND_MONTHS - 1L).toString(), end.toString()),
        ) { now, before, cats, seen, totals ->
            val c = MonthComparison.from(month, now, before, cats, seen.toSet(), LocalDate.now())
            InsightsUiState(c, MonthTrend.from(end.toString(), TREND_MONTHS, totals, cats), Insights.highlights(c), Insights.tips(c))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InsightsUiState())

    val aiCard: StateFlow<AiCardState> = selectedMonth.flatMapLatest { month ->
        combine(
            llmStore.status, repository.observeInsight(month), InsightWorker.observeRunning(appContext, month), insights,
        ) { model, insight, writing, ins ->
            val c = ins.comparison?.takeIf { it.month == month }
            val id = (model as? LlmStore.Status.Ready)?.id
            val current = if (c != null && id != null) InsightWorker.factsHash(MonthFactsMapper.from(c), id) else null
            AiCardState(model, insight, stale = insight != null && current != null && insight.factsHash != current, writing, hasSpending = (c?.outPaise ?: 0) > 0)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AiCardState())

    fun importModel(uri: Uri) { viewModelScope.launch { llmStore.import(uri) } }

    fun removeModel() {
        viewModelScope.launch { llmStore.remove(); repository.clearInsights() }
    }

    fun dismissModelError() = llmStore.dismissError()

    fun writeSummary() = InsightWorker.enqueue(appContext, selectedMonth.value)

    fun stopSummary() = InsightWorker.cancel(appContext, selectedMonth.value)

    private fun previousMonth(month: String) =
        runCatching { YearMonth.parse(month).minusMonths(1).toString() }.getOrDefault(month)

    fun selectMonth(month: String) { selectedMonth.value = month; filter.value = null }

    /** Shows exactly [f] (null = everything). Home always opens Payments on the view that was tapped. */
    fun showFilter(f: ListFilter?) { filter.value = f }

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
