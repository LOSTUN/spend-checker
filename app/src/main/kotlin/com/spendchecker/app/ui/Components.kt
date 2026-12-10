package com.spendchecker.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

/* Building blocks shared by the Home, Payments and Insights tabs. */

/** A titled card: every block on every tab uses this, so the tabs line up. */
@Composable
internal fun Section(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.padding(horizontal = Spacing.medium)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, bottom = Spacing.small))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(vertical = Spacing.small)) { content() }
        }
    }
}

/** Neutral circle with a category or payment-mode icon; told apart by shape, not colour. */
@Composable
internal fun IconBadge(icon: ImageVector, size: Int = 40) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size((size * 0.55).dp))
    }
}

@Composable
internal fun CategoryRow(c: MonthSummary.CategorySpend, cat: CategoryEntity?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = Spacing.medium, vertical = 10.dp).testTag("bar_${c.categoryId}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(categoryIcon(cat?.icon))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(cat?.name ?: c.categoryId, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Money.format(c.totalPaise), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Bar(c.share, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                Text(
                    "${percent(c.share)} · ${c.txnCount}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = Spacing.small),
                )
            }
        }
    }
}

@Composable
internal fun Bar(share: Float, color: Color, modifier: Modifier) {
    Box(modifier.height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0.02f, 1f)).height(6.dp).clip(CircleShape).background(color))
    }
}

/** One stacked bar shows the split at a glance; the rows under it are the legend and the tap targets. */
@Composable
internal fun SpentVia(modes: List<ModeSpend>, onFilter: (ListFilter) -> Unit) {
    Row(
        Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small).fillMaxWidth().height(12.dp).clip(CircleShape)
            .semantics { contentDescription = modes.joinToString { "${it.mode.label} ${percent(it.share)}" } },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        modes.forEachIndexed { i, m ->
            Box(Modifier.weight(m.share.coerceAtLeast(0.01f)).height(12.dp).background(accentStep(i)))
        }
    }
    modes.forEachIndexed { i, m ->
        Row(
            Modifier.fillMaxWidth().clickable { onFilter(ListFilter.Mode(m.mode)) }
                .padding(horizontal = Spacing.medium, vertical = 10.dp).testTag("mode_${m.mode}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The swatch ties the row to its piece of the bar above; the icon says what it is.
            Box(Modifier.size(10.dp).clip(CircleShape).background(accentStep(i)))
            Spacer(Modifier.width(10.dp))
            IconBadge(modeIcon(m.mode), size = 36)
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
internal fun EmptyState(text: String) {
    Column(Modifier.fillMaxWidth().padding(32.dp).testTag("empty"), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.Inbox, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(Spacing.small))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun TransactionRow(t: TransactionEntity, cat: CategoryEntity?, onClick: () -> Unit) {
    val credit = t.direction == Direction.CREDIT
    val needsFix = t.categoryId == DefaultCategories.UNCATEGORISED && !credit
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).alpha(if (t.isExcluded) 0.5f else 1f)
            .padding(horizontal = Spacing.medium, vertical = 12.dp).testTag("txn_${t.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(categoryIcon(cat?.icon))
        Spacer(Modifier.width(Spacing.medium))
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
                color = if (needsFix) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (needsFix) FontWeight.Medium else null,
            )
        }
        Spacer(Modifier.width(Spacing.small))
        Text(
            (if (credit) "+" else "−") + Money.format(t.amountPaise),
            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
            color = if (credit) MoneyColors.moneyIn else MaterialTheme.colorScheme.onSurface,
        )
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
    is ListFilter.Category -> if (f.id == DefaultCategories.UNCATEGORISED) "Needs a category" else categories[f.id]?.name ?: f.id
    ListFilter.MoneyIn -> "Money in"
    ListFilter.MoneyOut -> "Money out"
    ListFilter.Transfers -> "Transfers"
    is ListFilter.Mode -> f.mode.label
}

internal fun localDate(epochMillis: Long): LocalDate = Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate()

internal fun dayLabel(d: LocalDate): String {
    val today = LocalDate.now(ZoneId.systemDefault())
    return when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> DAY.format(d)
    }
}

internal fun percent(share: Float): String = if (share > 0f && share < 0.01f) "<1%" else "${(share * 100).toInt()}%"

internal fun monthLabel(yearMonth: String, long: Boolean = false): String =
    runCatching { (if (long) MONTH_LONG else MONTH).format(YearMonth.parse(yearMonth)) }.getOrDefault(yearMonth)

/** "Nov" for "2026-11"; "Dec" for "2026-12". */
internal fun monthShort(yearMonth: String): String =
    runCatching { MONTH_SHORT.format(YearMonth.parse(yearMonth)) }.getOrDefault(yearMonth)

private val DATE = DateTimeFormatter.ofPattern("d MMM")
private val DAY = DateTimeFormatter.ofPattern("EEE, d MMM")
private val TIME = DateTimeFormatter.ofPattern("h:mm a")
private val NAMELESS = setOf("upi payment", "upi transfer", "unknown", "bank transfer")
private val MONTH = DateTimeFormatter.ofPattern("MMM yyyy")
private val MONTH_LONG = DateTimeFormatter.ofPattern("MMMM yyyy")
private val MONTH_SHORT = DateTimeFormatter.ofPattern("MMM")
