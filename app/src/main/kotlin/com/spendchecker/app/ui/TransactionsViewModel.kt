package com.spendchecker.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.data.CategoryEntity
import com.spendchecker.core.data.FixUndo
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
import javax.inject.Inject

data class MonthUiState(
    val month: String = "",
    val months: List<String> = emptyList(),
    val summary: MonthSummary = MonthSummary.EMPTY,
    /** null = all transactions; otherwise the list shows only this category. */
    val categoryFilter: String? = null,
    val transactions: List<TransactionEntity> = emptyList(),
    val categories: Map<String, CategoryEntity> = emptyMap(),
)

/** A fix that the snackbar can undo. */
data class FixDone(val message: String, val undo: FixUndo)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TransactionsViewModel @Inject constructor(private val repository: TransactionRepository) : ViewModel() {

    private val selectedMonth = MutableStateFlow(repository.yearMonth(System.currentTimeMillis()))
    private val categoryFilter = MutableStateFlow<String?>(null)
    private val fixes = Channel<FixDone>(Channel.BUFFERED)
    val fixEvents = fixes.receiveAsFlow()

    init { viewModelScope.launch { repository.seedCategories() } }

    val state: StateFlow<MonthUiState> = selectedMonth.flatMapLatest { month ->
        combine(
            repository.observeMonth(month),
            repository.observeMonthlyTotals(month),
            repository.observeMonths(),
            repository.observeCategories(),
            categoryFilter,
        ) { txns, totals, months, cats, filter ->
            MonthUiState(
                month = month,
                months = (months + month).distinct().sortedDescending(),
                summary = MonthSummary.from(totals, cats),
                categoryFilter = filter,
                transactions = if (filter == null) txns else txns.filter { it.categoryId == filter },
                categories = cats.associateBy { it.id },
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MonthUiState())

    fun selectMonth(month: String) { selectedMonth.value = month; categoryFilter.value = null }

    /** Tapping the same category again (or null) shows everything. */
    fun filterCategory(categoryId: String?) {
        categoryFilter.value = if (categoryFilter.value == categoryId) null else categoryId
    }

    fun showUncategorised() { categoryFilter.value = DefaultCategories.UNCATEGORISED }

    fun canApplyToShop(txn: TransactionEntity) = TransactionRepository.canApplyToShop(txn.merchantKey)

    fun fixCategory(txn: TransactionEntity, categoryId: String, allFromShop: Boolean) {
        viewModelScope.launch {
            val undo = repository.fixCategory(txn, categoryId, allFromShop)
            val name = state.value.categories[categoryId]?.name ?: categoryId
            val message = if (allFromShop) "${payeeName(txn).replaceFirstChar(Char::uppercase)}: always $name" else "Moved to $name"
            fixes.send(FixDone(message, undo))
        }
    }

    fun undo(fix: FixDone) { viewModelScope.launch { repository.undoFix(fix.undo) } }

    fun setExcluded(txn: TransactionEntity, excluded: Boolean) {
        viewModelScope.launch { repository.setExcluded(txn.id, excluded) }
    }
}
