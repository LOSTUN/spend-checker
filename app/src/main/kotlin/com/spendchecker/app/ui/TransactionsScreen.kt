package com.spendchecker.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.spendchecker.core.data.TransactionEntity
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Money
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun TransactionsScreen(vm: TransactionsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Spend Checker", style = MaterialTheme.typography.headlineSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(s.months) { m -> FilterChip(selected = m == s.month, onClick = { vm.selectMonth(m) }, label = { Text(m) }) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SummaryCard("Money in", s.moneyInPaise, Color(0xFF2E7D32), Modifier.weight(1f).testTag("money_in"))
                SummaryCard("Money out", s.moneyOutPaise, Color(0xFFC62828), Modifier.weight(1f).testTag("money_out"))
            }
            if (s.transactions.isEmpty()) {
                Text("No transactions yet for ${s.month}. New bank SMS will appear here automatically.", Modifier.testTag("empty"))
            }
            LazyColumn(Modifier.fillMaxWidth()) {
                items(s.transactions, key = { it.id }) { t ->
                    TransactionRow(t, s.categories[t.categoryId]?.name ?: "Uncategorised")
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(label: String, paise: Long, color: Color, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(Money.format(paise), style = MaterialTheme.typography.titleLarge, color = color)
        }
    }
}

@Composable
private fun TransactionRow(t: TransactionEntity, categoryName: String) {
    val sign = if (t.direction == Direction.CREDIT) "+" else "−"
    ListItem(
        headlineContent = { Text(t.merchantDisplay) },
        supportingContent = { Text("$categoryName · ${t.bankCode}${t.accountLast4?.let { " ••$it" } ?: ""} · ${DATE.format(Instant.ofEpochMilli(t.occurredAt).atZone(ZoneId.systemDefault()))}") },
        trailingContent = {
            Text(
                sign + Money.format(t.amountPaise),
                color = if (t.direction == Direction.CREDIT) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurface,
            )
        },
    )
}

private val DATE = DateTimeFormatter.ofPattern("d MMM")
