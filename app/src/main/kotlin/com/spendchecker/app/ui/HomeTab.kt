package com.spendchecker.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.LabelImportant
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.spendchecker.core.data.ListFilter
import com.spendchecker.core.data.MonthComparison
import com.spendchecker.core.data.MonthSummary
import com.spendchecker.core.model.Money
import kotlin.math.abs

/**
 * The month at a glance: what you spent, what came in, where it went and how you paid.
 * Every tappable number opens the Payments tab narrowed to the payments behind it.
 */
@Composable
internal fun HomeTab(s: MonthUiState, cmp: MonthComparison?, padding: PaddingValues, onOpen: (ListFilter) -> Unit, onFixList: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize().testTag("home_list"),
        contentPadding = PaddingValues(top = padding.calculateTopPadding() + Spacing.small, bottom = padding.calculateBottomPadding() + Spacing.large),
        verticalArrangement = Arrangement.spacedBy(Spacing.large),
    ) {
        item { HeroCard(s.summary, s.month, cmp?.takeIf { it.month == s.month }, onOpen) }
        if (s.summary.uncategorisedCount > 0) {
            item { FixBanner(s.summary.uncategorisedCount, onFixList) }
        }
        if (s.summary.spendingByCategory.isNotEmpty()) {
            item {
                Section("Where it went") {
                    s.summary.spendingByCategory.forEach { c ->
                        CategoryRow(c, s.categories[c.categoryId]) { onOpen(ListFilter.Category(c.categoryId)) }
                    }
                }
            }
        }
        if (s.byMode.isNotEmpty()) {
            item { Section("Spent via") { SpentVia(s.byMode, onOpen) } }
        }
        if (s.summary.spendingByCategory.isEmpty() && s.summary.moneyInPaise == 0L) {
            item { EmptyState("No payments yet for ${monthLabel(s.month)}.\nNew bank SMS show up here by themselves.") }
        }
    }
}

/** The one number people open the app for, then money in and transfers underneath. */
@Composable
private fun HeroCard(s: MonthSummary, month: String, cmp: MonthComparison?, onOpen: (ListFilter) -> Unit) {
    Column(Modifier.padding(horizontal = Spacing.medium), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Card(
            onClick = { onOpen(ListFilter.MoneyOut) },
            modifier = Modifier.fillMaxWidth().testTag("money_out"),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
        ) {
            Column(Modifier.padding(20.dp)) {
                Text("Spent in ${monthLabel(month, long = true).substringBefore(' ')}", style = MaterialTheme.typography.labelLarge)
                Text(Money.format(s.moneyOutPaise), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                // Same days of last month while this month is still running ("than 1–11 Nov").
                cmp?.deltaPaise?.takeIf { it != 0L }?.let { diff ->
                    val prevName = monthShort(cmp.previousMonth).let { if (cmp.partial) "1–${cmp.throughDay} $it" else it }
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (diff > 0) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "${Money.format(abs(diff))} ${if (diff > 0) "more" else "less"} than $prevName",
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("vs_last_month"),
                        )
                    }
                }
                Text("Tap to see these payments", style = MaterialTheme.typography.bodySmall, modifier = Modifier.alpha(0.75f).padding(top = 12.dp))
            }
        }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            MiniTotal(
                "Money in", Money.format(s.moneyInPaise), MoneyColors.moneyIn,
                Modifier.weight(1f).fillMaxHeight().testTag("money_in"),
            ) { onOpen(ListFilter.MoneyIn) }
            if (s.transfersOutPaise > 0 || s.transfersInPaise > 0) {
                MiniTotal(
                    "Transfers & investing", Money.format(s.transfersOutPaise), MaterialTheme.colorScheme.onSurface,
                    Modifier.weight(1f).fillMaxHeight().testTag("transfers"), hint = "not counted as spent",
                ) { onOpen(ListFilter.Transfers) }
            }
        }
    }
}

@Composable
private fun MiniTotal(label: String, amount: String, color: Color, modifier: Modifier, hint: String? = null, onClick: () -> Unit) {
    Card(
        onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Column(Modifier.padding(horizontal = Spacing.medium, vertical = 12.dp)) {
            Text("$label ›", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(amount, style = MaterialTheme.typography.titleLarge, color = color, fontWeight = FontWeight.SemiBold)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun FixBanner(count: Int, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.padding(horizontal = Spacing.medium).fillMaxWidth().testTag("fix_banner"),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(Modifier.padding(Spacing.medium), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.LabelImportant, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (count == 1) "1 payment needs a category" else "$count payments need a category", style = MaterialTheme.typography.titleSmall)
                Text("Tap to sort them. Fixing a shop also covers its future payments.", style = MaterialTheme.typography.bodySmall)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
        }
    }
}
