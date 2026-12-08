package com.spendchecker.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.spendchecker.core.data.CategoryEntity
import com.spendchecker.core.data.TransactionEntity
import com.spendchecker.core.data.TransactionRepository
import com.spendchecker.core.model.Direction
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MonthUiState(
    val month: String = "",
    val months: List<String> = emptyList(),
    val moneyInPaise: Long = 0,
    val moneyOutPaise: Long = 0,
    val transactions: List<TransactionEntity> = emptyList(),
    val categories: Map<String, CategoryEntity> = emptyMap(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TransactionsViewModel @Inject constructor(private val repository: TransactionRepository) : ViewModel() {

    private val selectedMonth = MutableStateFlow(repository.yearMonth(System.currentTimeMillis()))

    init { viewModelScope.launch { repository.seedCategories() } }

    val state: StateFlow<MonthUiState> = selectedMonth.flatMapLatest { month ->
        combine(
            repository.observeMonth(month),
            repository.observeMonthlyTotals(month),
            repository.observeMonths(),
            repository.observeCategories(),
        ) { txns, totals, months, cats ->
            MonthUiState(
                month = month,
                months = (months + month).distinct().sortedDescending(),
                moneyInPaise = totals.filter { it.direction == Direction.CREDIT }.sumOf { it.totalPaise },
                moneyOutPaise = totals.filter { it.direction == Direction.DEBIT }.sumOf { it.totalPaise },
                transactions = txns,
                categories = cats.associateBy { it.id },
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MonthUiState())

    fun selectMonth(month: String) { selectedMonth.value = month }
}
