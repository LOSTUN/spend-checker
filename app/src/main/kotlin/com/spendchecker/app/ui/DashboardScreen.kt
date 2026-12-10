package com.spendchecker.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.data.CategoryEntity
import com.spendchecker.core.data.ListFilter
import com.spendchecker.core.data.ModeSpend
import com.spendchecker.core.data.MonthSummary
import com.spendchecker.core.data.TransactionEntity
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Money
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val MONEY_IN = Color(0xFF2E7D32)
private val MONEY_OUT = Color(0xFFC62828)

@Composable
fun DashboardScreen(onReady: () -> Unit = {}, vm: TransactionsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val scan by vm.scanStatus.collectAsStateWithLifecycle()
    // The first inbox read gets its own screen; if it fails, fall through to the (empty) dashboard.
    // Opening the encrypted database takes a moment: the splash covers the first 0.6 s, this screen the rest.
    if (scan == null) { LoadingScreen(null); return }
    LaunchedEffect(Unit) { onReady() }
    // Once the dashboard is up it stays up (a later scan only changes the "Updated" line).
    var dashboardShown by rememberSaveable { mutableStateOf(false) }
    if (!dashboardShown && scan!!.firstRun && scan!!.running) { LoadingScreen(scan); return }
    LaunchedEffect(Unit) { dashboardShown = true }
    val snackbar = remember { SnackbarHostState() }
    var editing by remember { mutableStateOf<TransactionEntity?>(null) }

    LaunchedEffect(vm) {
        vm.fixEvents.collect { fix ->
            val r = snackbar.showSnackbar(fix.message, actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) vm.undo(fix)
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).testTag("dashboard_list"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(Modifier.padding(top = 8.dp)) {
                    Text("Spend Checker", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        scanLine(scan!!), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("scan_status"),
                    )
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(s.months) { m -> FilterChip(selected = m == s.month, onClick = { vm.selectMonth(m) }, label = { Text(monthLabel(m)) }) }
                }
            }
            item { SummaryCards(s.summary, s.filter, vm::setFilter) }
            if (s.summary.uncategorisedCount > 0) {
                item { FixBanner(s.summary.uncategorisedCount, onClick = vm::showUncategorised) }
            }
            if (s.summary.spendingByCategory.isNotEmpty()) {
                item { Text("Where it went", style = MaterialTheme.typography.titleMedium) }
                items(s.summary.spendingByCategory, key = { "bar_" + it.categoryId }) { c ->
                    CategoryBar(c, s.categories[c.categoryId], selected = s.filter == ListFilter.Category(c.categoryId)) {
                        vm.setFilter(ListFilter.Category(c.categoryId))
                    }
                }
            }
            if (s.byMode.isNotEmpty()) {
                item { Text("Spent via", style = MaterialTheme.typography.titleMedium) }
                items(s.byMode, key = { "mode_" + it.mode }) { m ->
                    ModeBar(m, selected = s.filter == ListFilter.Mode(m.mode)) { vm.setFilter(ListFilter.Mode(m.mode)) }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Transactions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    s.filter?.let { f ->
                        AssistChip(onClick = { vm.setFilter(null) }, label = { Text("${filterLabel(f, s.categories)} ✕") }, modifier = Modifier.testTag("clear_filter"))
                    }
                }
            }
            if (s.transactions.isEmpty()) {
                item {
                    Text(
                        if (s.filter == null) "No transactions yet for ${monthLabel(s.month)}. New bank SMS will appear here automatically."
                        else "Nothing left here. Nice work.",
                        Modifier.testTag("empty"),
                    )
                }
            }
            items(s.transactions, key = { it.id }) { t ->
                TransactionRow(t, s.categories[t.categoryId]?.name ?: "Uncategorised") { editing = t }
                HorizontalDivider()
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    editing?.let { t ->
        PaymentDetailsSheet(
            txn = t,
            categories = s.categories.values.sortedBy { it.sortOrder },
            canApplyToShop = vm.canApplyToShop(t),
            onFix = { cat, all -> vm.fixCategory(t, cat, all); editing = null },
            onExclude = { vm.setExcluded(t, it) },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun SummaryCards(s: MonthSummary, filter: ListFilter?, onFilter: (ListFilter) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AmountCard("Money in", s.moneyInPaise, MONEY_IN, filter == ListFilter.MoneyIn, Modifier.weight(1f).testTag("money_in")) { onFilter(ListFilter.MoneyIn) }
            AmountCard("Money out", s.moneyOutPaise, MONEY_OUT, filter == ListFilter.MoneyOut, Modifier.weight(1f).testTag("money_out")) { onFilter(ListFilter.MoneyOut) }
        }
        if (s.transfersOutPaise > 0 || s.transfersInPaise > 0) {
            Text(
                "Transfers & investments (not counted above): ${Money.format(s.transfersOutPaise)} out · ${Money.format(s.transfersInPaise)} in",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { onFilter(ListFilter.Transfers) }
                    .padding(vertical = 4.dp).testTag("transfers"),
            )
        }
    }
}

@Composable
private fun AmountCard(label: String, paise: Long, color: Color, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = modifier,
        colors = if (selected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("$label ›", style = MaterialTheme.typography.labelLarge)
            Text(Money.format(paise), style = MaterialTheme.typography.titleLarge, color = color)
        }
    }
}

@Composable
private fun FixBanner(count: Int, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        modifier = Modifier.fillMaxWidth().testTag("fix_banner"),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                if (count == 1) "1 payment needs a category" else "$count payments need a category",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "Tap to sort them. A fix for a shop also covers its future payments.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun CategoryBar(c: MonthSummary.CategorySpend, cat: CategoryEntity?, selected: Boolean, onClick: () -> Unit) {
    val color = cat?.let { parseColor(it.colorHex) } ?: MaterialTheme.colorScheme.outline
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .padding(vertical = 4.dp, horizontal = 4.dp)
            .testTag("bar_${c.categoryId}"),
    ) {
        Row {
            Text(cat?.name ?: c.categoryId, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text("${Money.format(c.totalPaise)} · ${percent(c.share)}", style = MaterialTheme.typography.bodyMedium)
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(Modifier.fillMaxWidth(c.share.coerceIn(0.01f, 1f)).height(8.dp).clip(RoundedCornerShape(4.dp)).background(color))
        }
    }
}

@Composable
private fun ModeBar(m: ModeSpend, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .padding(4.dp).testTag("mode_${m.mode}"),
    ) {
        Row {
            Text(m.mode.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text("${Money.format(m.totalPaise)} · ${m.txnCount} · ${percent(m.share)}", style = MaterialTheme.typography.bodyMedium)
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(Modifier.fillMaxWidth(m.share.coerceIn(0.01f, 1f)).height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.primary))
        }
    }
}

/** "Updated 4:21 PM · 3 new payments": shows the app picked up where it left off instead of re-reading everything. */
internal fun scanLine(scan: com.spendchecker.app.work.ScanStatus): String {
    if (scan.running) return "Checking for new bank messages…"
    val at = scan.lastScanAt ?: return "Not updated yet"
    val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val today = java.time.LocalDate.now(ZoneId.systemDefault())
    val whenText = if (time.toLocalDate() == today) TIME.format(time) else DATE.format(time) + ", " + TIME.format(time)
    val news = when (scan.lastNew) { null -> ""; 0 -> " · no new payments"; 1 -> " · 1 new payment"; else -> " · ${scan.lastNew} new payments" }
    return "Updated $whenText$news"
}

internal fun filterLabel(f: ListFilter, categories: Map<String, CategoryEntity>): String = when (f) {
    is ListFilter.Category -> categories[f.id]?.name ?: f.id
    ListFilter.MoneyIn -> "Money in"
    ListFilter.MoneyOut -> "Money out"
    ListFilter.Transfers -> "Transfers"
    is ListFilter.Mode -> f.mode.label
}

@Composable
private fun TransactionRow(t: TransactionEntity, categoryName: String, onClick: () -> Unit) {
    val sign = if (t.direction == Direction.CREDIT) "+" else "−"
    val needsFix = t.categoryId == DefaultCategories.UNCATEGORISED && t.direction == Direction.DEBIT
    ListItem(
        modifier = Modifier.clickable(onClick = onClick).alpha(if (t.isExcluded) 0.45f else 1f).testTag("txn_${t.id}"),
        headlineContent = { Text(t.merchantDisplay, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            val excluded = if (t.isExcluded) " · not counted" else ""
            Column {
                // A payee with no shop name ("UPI payment") still has an id the user can recognise.
                if (t.payeeId != null && t.merchantDisplay.lowercase() in NAMELESS) {
                    Text(
                        "${if (t.direction == Direction.CREDIT) "from" else "to"} ${t.payeeId}",
                        style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("payee_${t.id}"),
                    )
                }
                Text(
                    "$categoryName · ${t.paymentMode.label} · ${DATE.format(Instant.ofEpochMilli(t.occurredAt).atZone(ZoneId.systemDefault()))}$excluded",
                    color = if (needsFix) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        trailingContent = {
            Text(
                sign + Money.format(t.amountPaise),
                color = if (t.direction == Direction.CREDIT) MONEY_IN else MaterialTheme.colorScheme.onSurface,
            )
        },
        colors = ListItemDefaults.colors(),
    )
}

private fun percent(share: Float): String = if (share > 0f && share < 0.01f) "<1%" else "${(share * 100).toInt()}%"

internal fun parseColor(hex: String): Color =
    runCatching { Color(hex.toColorInt()) }.getOrDefault(Color.Gray)

private fun monthLabel(yearMonth: String): String =
    runCatching { MONTH.format(YearMonth.parse(yearMonth)) }.getOrDefault(yearMonth)

private val DATE = DateTimeFormatter.ofPattern("d MMM")
private val TIME = DateTimeFormatter.ofPattern("h:mm a")
private val NAMELESS = setOf("upi payment", "upi transfer", "unknown", "bank transfer")
private val MONTH = DateTimeFormatter.ofPattern("MMM yyyy")
