package com.spendchecker.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.LabelImportant
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.spendchecker.app.work.ScanStatus
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.data.CategoryEntity
import com.spendchecker.core.data.ListFilter
import com.spendchecker.core.data.ModeSpend
import com.spendchecker.core.data.MonthSummary
import com.spendchecker.core.data.TransactionEntity
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Money
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun DashboardScreen(onReady: () -> Unit = {}, vm: TransactionsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val scan by vm.scanStatus.collectAsStateWithLifecycle()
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

    // Normally grouped by day; the "needs a category" list is one group, biggest payee first.
    val days: Map<String, List<TransactionEntity>> = remember(s.transactions, s.byImpact) {
        if (s.byImpact) mapOf("Biggest first: one fix covers every payment to that payee" to s.transactions)
        else s.transactions.groupBy { dayLabel(localDate(it.occurredAt)) }
    }

    // Picking a filter (a card, bar or the banner) scrolls to the payments it shows.
    val listState = rememberLazyListState()
    val headerIndex = 2 + listOf(s.summary.uncategorisedCount > 0, s.summary.spendingByCategory.isNotEmpty(), s.byMode.isNotEmpty()).count { it }
    LaunchedEffect(s.filter) { if (s.filter != null) listState.animateScrollToItem(headerIndex) }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding).testTag("dashboard_list"),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item { Header(scan!!, s.month, s.months, vm::selectMonth) }
            item { HeroCard(s.summary, s.month, s.previousOutPaise, s.filter, vm::setFilter) }
            if (s.summary.uncategorisedCount > 0) {
                item { FixBanner(s.summary.uncategorisedCount, onClick = vm::showUncategorised) }
            }
            if (s.summary.spendingByCategory.isNotEmpty()) {
                item {
                    Section("Where it went") {
                        s.summary.spendingByCategory.forEach { c ->
                            CategoryRow(c, s.categories[c.categoryId], selected = s.filter == ListFilter.Category(c.categoryId)) {
                                vm.setFilter(ListFilter.Category(c.categoryId))
                            }
                        }
                    }
                }
            }
            if (s.byMode.isNotEmpty()) {
                item { Section("Spent via") { SpentVia(s.byMode, s.filter, vm::setFilter) } }
            }
            item {
                Row(Modifier.padding(horizontal = 20.dp).height(40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Transactions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    s.filter?.let { f ->
                        InputChip(
                            selected = true, onClick = { vm.setFilter(null) },
                            label = { Text(filterLabel(f, s.categories)) },
                            trailingIcon = { Icon(Icons.Outlined.Close, "Show all", Modifier.size(InputChipDefaults.IconSize)) },
                            modifier = Modifier.testTag("clear_filter"),
                        )
                    }
                }
            }
            if (s.transactions.isEmpty()) {
                item { EmptyState(if (s.filter == null) "No payments yet for ${monthLabel(s.month)}.\nNew bank SMS show up here by themselves." else "Nothing left here. Nice work.") }
            }
            days.forEach { (day, txns) ->
                item(key = "day_$day") {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Text(
                            day, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                        )
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                            txns.forEachIndexed { i, t ->
                                if (i > 0) HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)
                                TransactionRow(t, s.categories[t.categoryId]) { editing = t }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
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
private fun Header(scan: ScanStatus, month: String, months: List<String>, onMonth: (String) -> Unit) {
    // months is newest first: "older" is further along the list.
    val i = months.indexOf(month)
    val older = months.getOrNull(i + 1)
    val newer = if (i > 0) months[i - 1] else null
    Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp)) {
        Text("Spend Checker", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(
            scanLine(scan), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("scan_status"),
        )
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(monthLabel(month, long = true), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).testTag("month"))
            IconButton(onClick = { older?.let(onMonth) }, enabled = older != null, modifier = Modifier.testTag("month_prev")) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = "Previous month")
            }
            IconButton(onClick = { newer?.let(onMonth) }, enabled = newer != null, modifier = Modifier.testTag("month_next")) {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "Next month")
            }
        }
    }
}

/** The one number people open the app for, then money in and transfers underneath. */
@Composable
private fun HeroCard(s: MonthSummary, month: String, previousOut: Long?, filter: ListFilter?, onFilter: (ListFilter) -> Unit) {
    val onHero = MaterialTheme.colorScheme.onPrimary
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(
            onClick = { onFilter(ListFilter.MoneyOut) },
            modifier = Modifier.fillMaxWidth().testTag("money_out"),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = onHero),
        ) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Spent in ${monthLabel(month, long = true).substringBefore(' ')}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    if (filter == ListFilter.MoneyOut) SelectedPill("Showing", onHero)
                }
                Text(Money.format(s.moneyOutPaise), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                previousOut?.let { prev ->
                    val diff = s.moneyOutPaise - prev
                    val prevName = runCatching { MONTH_SHORT.format(YearMonth.parse(month).minusMonths(1)) }.getOrDefault("last month")
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (diff > 0) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "${Money.format(kotlin.math.abs(diff))} ${if (diff > 0) "more" else "less"} than $prevName",
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("vs_last_month"),
                        )
                    }
                }
                Text("Tap to see these payments", style = MaterialTheme.typography.bodySmall, modifier = Modifier.alpha(0.75f).padding(top = 12.dp))
            }
        }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniTotal(
                "Money in", Money.format(s.moneyInPaise), MoneyColors.moneyIn, filter == ListFilter.MoneyIn,
                Modifier.weight(1f).fillMaxHeight().testTag("money_in"),
            ) { onFilter(ListFilter.MoneyIn) }
            if (s.transfersOutPaise > 0 || s.transfersInPaise > 0) {
                MiniTotal(
                    "Transfers & investing", Money.format(s.transfersOutPaise), MaterialTheme.colorScheme.onSurface,
                    filter == ListFilter.Transfers, Modifier.weight(1f).fillMaxHeight().testTag("transfers"),
                    hint = "not counted as spent",
                ) { onFilter(ListFilter.Transfers) }
            }
        }
    }
}

@Composable
private fun SelectedPill(text: String, color: Color) {
    Text(
        text, style = MaterialTheme.typography.labelSmall, color = color,
        modifier = Modifier.clip(CircleShape).background(color.copy(alpha = 0.18f)).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun MiniTotal(label: String, amount: String, color: Color, selected: Boolean, modifier: Modifier, hint: String? = null, onClick: () -> Unit) {
    Card(
        onClick = onClick, modifier = modifier, shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLowest,
        ),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag("fix_banner"),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.LabelImportant, null, tint = MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (count == 1) "1 payment needs a category" else "$count payments need a category", style = MaterialTheme.typography.titleSmall)
                Text("Tap to sort them. Fixing a shop also covers its future payments.", style = MaterialTheme.typography.bodySmall)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(vertical = 8.dp)) { content() }
        }
    }
}

@Composable
private fun IconBadge(icon: ImageVector, color: Color, size: Int = 40) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = color, modifier = Modifier.size((size * 0.55).dp))
    }
}

@Composable
private fun CategoryRow(c: MonthSummary.CategorySpend, cat: CategoryEntity?, selected: Boolean, onClick: () -> Unit) {
    val color = cat?.let { categoryTint(parseColor(it.colorHex)) } ?: MaterialTheme.colorScheme.outline
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 10.dp).testTag("bar_${c.categoryId}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(categoryIcon(cat?.icon), color)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(cat?.name ?: c.categoryId, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Money.format(c.totalPaise), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Bar(c.share, color, Modifier.weight(1f))
                Text(
                    "${percent(c.share)} · ${c.txnCount}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun Bar(share: Float, color: Color, modifier: Modifier) {
    Box(modifier.height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0.02f, 1f)).height(6.dp).clip(CircleShape).background(color))
    }
}

private val MODE_COLORS = listOf(Color(0xFF1E88E5), Color(0xFF8E24AA), Color(0xFF00897B), Color(0xFFF4511E), Color(0xFF6D4C41), Color(0xFF546E7A), Color(0xFFC0CA33), Color(0xFF3949AB))

/** One stacked bar shows the split at a glance; the rows under it are the legend and the tap targets. */
@Composable
private fun SpentVia(modes: List<ModeSpend>, filter: ListFilter?, onFilter: (ListFilter) -> Unit) {
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().height(12.dp).clip(CircleShape)
            .semantics { contentDescription = modes.joinToString { "${it.mode.label} ${percent(it.share)}" } },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        modes.forEachIndexed { i, m ->
            Box(Modifier.weight(m.share.coerceAtLeast(0.01f)).height(12.dp).background(MODE_COLORS[i % MODE_COLORS.size]))
        }
    }
    modes.forEachIndexed { i, m ->
        val selected = filter == ListFilter.Mode(m.mode)
        Row(
            Modifier.fillMaxWidth().clickable { onFilter(ListFilter.Mode(m.mode)) }
                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .padding(horizontal = 16.dp, vertical = 10.dp).testTag("mode_${m.mode}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(modeIcon(m.mode), MODE_COLORS[i % MODE_COLORS.size], size = 36)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(m.mode.label, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "${m.txnCount} ${if (m.txnCount == 1) "payment" else "payments"} · ${percent(m.share)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(Money.format(m.totalPaise), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun EmptyState(text: String) {
    Column(Modifier.fillMaxWidth().padding(32.dp).testTag("empty"), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.Inbox, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** "Updated 4:21 PM · 3 new payments": shows the app picked up where it left off instead of re-reading everything. */
internal fun scanLine(scan: ScanStatus): String {
    if (scan.running) return "Checking for new bank messages…"
    val at = scan.lastScanAt ?: return "Not updated yet"
    val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val today = LocalDate.now(ZoneId.systemDefault())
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
private fun TransactionRow(t: TransactionEntity, cat: CategoryEntity?, onClick: () -> Unit) {
    val credit = t.direction == Direction.CREDIT
    val needsFix = t.categoryId == DefaultCategories.UNCATEGORISED && !credit
    val color = cat?.let { categoryTint(parseColor(it.colorHex)) } ?: MaterialTheme.colorScheme.outline
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).alpha(if (t.isExcluded) 0.5f else 1f)
            .padding(horizontal = 16.dp, vertical = 12.dp).testTag("txn_${t.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(categoryIcon(cat?.icon), color)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(t.merchantDisplay, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // A payee with no shop name ("UPI payment") still has an id the user can recognise.
            if (t.payeeId != null && t.merchantDisplay.lowercase() in NAMELESS) {
                Text(
                    "${if (credit) "from" else "to"} ${t.payeeId}",
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("payee_${t.id}"),
                )
            }
            Text(
                buildString {
                    append(if (needsFix) "Needs a category" else cat?.name ?: "Uncategorised")
                    append(" · ").append(t.paymentMode.label)
                    if (t.isExcluded) append(" · not counted")
                },
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (needsFix) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            (if (credit) "+" else "−") + Money.format(t.amountPaise),
            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
            color = if (credit) MoneyColors.moneyIn else MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun localDate(epochMillis: Long): LocalDate = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate()

private fun dayLabel(d: LocalDate): String {
    val today = LocalDate.now(ZoneId.systemDefault())
    return when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> DAY.format(d)
    }
}

private fun percent(share: Float): String = if (share > 0f && share < 0.01f) "<1%" else "${(share * 100).toInt()}%"

internal fun parseColor(hex: String): Color =
    runCatching { Color(hex.toColorInt()) }.getOrDefault(Color.Gray)

private fun monthLabel(yearMonth: String, long: Boolean = false): String =
    runCatching { (if (long) MONTH_LONG else MONTH).format(YearMonth.parse(yearMonth)) }.getOrDefault(yearMonth)

private val DATE = DateTimeFormatter.ofPattern("d MMM")
private val DAY = DateTimeFormatter.ofPattern("EEE, d MMM")
private val TIME = DateTimeFormatter.ofPattern("h:mm a")
private val NAMELESS = setOf("upi payment", "upi transfer", "unknown", "bank transfer")
private val MONTH = DateTimeFormatter.ofPattern("MMM yyyy")
private val MONTH_LONG = DateTimeFormatter.ofPattern("MMMM yyyy")
private val MONTH_SHORT = DateTimeFormatter.ofPattern("MMM")
