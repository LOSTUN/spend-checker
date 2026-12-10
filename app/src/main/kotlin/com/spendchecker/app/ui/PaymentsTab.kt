package com.spendchecker.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.spendchecker.core.data.ListFilter
import com.spendchecker.core.data.TransactionEntity

/** Every payment of the month, day by day, with quick filters on top. */
@Composable
internal fun PaymentsTab(s: MonthUiState, padding: PaddingValues, onFilter: (ListFilter?) -> Unit, onOpen: (TransactionEntity) -> Unit) {
    // Normally grouped by day; the "needs a category" list is one group, biggest payee first.
    val days: Map<String, List<TransactionEntity>> = remember(s.transactions, s.byImpact) {
        if (s.byImpact) mapOf("Biggest first: one fix covers every payment to that payee" to s.transactions)
        else s.transactions.groupBy { dayLabel(localDate(it.occurredAt)) }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(s.filter) { listState.scrollToItem(0) }

    LazyColumn(
        Modifier.fillMaxSize().testTag("dashboard_list"),
        state = listState,
        contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + Spacing.large),
        verticalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        item { FilterChips(s, onFilter) }
        if (s.transactions.isEmpty()) {
            item { EmptyState(if (s.filter == null) "No payments yet for ${monthLabel(s.month)}.\nNew bank SMS show up here by themselves." else "Nothing left here. Nice work.") }
        }
        days.forEach { (day, txns) ->
            item(key = "day_$day") {
                Column(Modifier.padding(horizontal = Spacing.medium)) {
                    Text(
                        day, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, bottom = Spacing.small),
                    )
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                        txns.forEachIndexed { i, t ->
                            if (i > 0) HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)
                            TransactionRow(t, s.categories[t.categoryId]) { onOpen(t) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The common views as chips, plus a chip for whatever Home opened (a category or payment mode),
 * which clears with its ✕. Tapping the selected chip again goes back to "All".
 */
@Composable
private fun FilterChips(s: MonthUiState, onFilter: (ListFilter?) -> Unit) {
    val fixed = listOf(ListFilter.MoneyOut, ListFilter.MoneyIn, UNCATEGORISED_FILTER)
    val extra = s.filter?.takeIf { it !in fixed }
    LazyRow(
        contentPadding = PaddingValues(horizontal = Spacing.medium),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        item {
            FilterChip(selected = s.filter == null, onClick = { onFilter(null) }, label = { Text("All") }, modifier = Modifier.testTag("chip_all"))
        }
        extra?.let { f ->
            item {
                FilterChip(
                    selected = true, onClick = { onFilter(null) }, label = { Text(filterLabel(f, s.categories)) },
                    trailingIcon = { Icon(Icons.Outlined.Close, "Show all", Modifier.size(FilterChipDefaults.IconSize)) },
                    modifier = Modifier.testTag("clear_filter"),
                )
            }
        }
        fixed.forEach { f ->
            item {
                FilterChip(
                    selected = s.filter == f, onClick = { onFilter(if (s.filter == f) null else f) },
                    label = { Text(filterLabel(f, s.categories)) }, modifier = Modifier.testTag("chip_${filterLabel(f, emptyMap()).lowercase().replace(' ', '_')}"),
                )
            }
        }
    }
}
