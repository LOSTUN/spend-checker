package com.spendchecker.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/** Month-on-month comparison, what changed, and the written summary. Filled in by the next steps. */
@Composable
internal fun InsightsTab(s: MonthUiState, padding: PaddingValues) {
    LazyColumn(Modifier.fillMaxSize().padding(padding).testTag("insights_list")) {
        item { EmptyState("Month-on-month comparison for ${monthLabel(s.month)} is on its way.") }
    }
}
