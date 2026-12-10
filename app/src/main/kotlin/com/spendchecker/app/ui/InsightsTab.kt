package com.spendchecker.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.FiberNew
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.spendchecker.core.data.Highlight
import com.spendchecker.core.data.Insights
import com.spendchecker.core.data.ListFilter
import com.spendchecker.core.data.MonthPoint
import com.spendchecker.core.data.Tip
import com.spendchecker.core.model.Money

/**
 * How this month compares: six months of spending at a glance, what changed from last month, and ways to save.
 * Every number here comes from [com.spendchecker.core.data.MonthComparison]; tapping a line opens its payments.
 */
@Composable
internal fun InsightsTab(
    month: String, s: InsightsUiState, ai: AiCardState, aiActions: AiActions,
    padding: PaddingValues, onMonth: (String) -> Unit, onOpen: (ListFilter) -> Unit,
) {
    val c = s.comparison?.takeIf { it.month == month }
    LazyColumn(
        Modifier.fillMaxSize().testTag("insights_list"),
        contentPadding = PaddingValues(top = padding.calculateTopPadding() + Spacing.small, bottom = padding.calculateBottomPadding() + Spacing.large),
        verticalArrangement = Arrangement.spacedBy(Spacing.large),
    ) {
        if (s.trend.isNotEmpty()) {
            item { Section("Last ${s.trend.size} months") { TrendChart(s.trend, month, onMonth) } }
        }
        if (c == null) return@LazyColumn
        item { AiSummaryCard(ai, aiActions) }
        item {
            Section("What changed vs ${Insights.monthName(c.previousMonth)}") {
                s.highlights.forEach { h -> HighlightRow(h, onOpen) }
            }
        }
        item {
            Section("Ways to save") {
                if (s.tips.isEmpty()) {
                    Text(
                        "Nothing stands out this month. Spending looks steady.",
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(Spacing.medium),
                    )
                }
                s.tips.forEach { TipRow(it) }
                Text(
                    "Worked out from your numbers on this phone.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
                )
            }
        }
    }
}

/**
 * One bar per month; the chosen month is full teal, the rest a muted step of it. Tapping a bar picks that
 * month for every tab. Plain composables rather than a canvas, so each bar is a real, labelled tap target.
 */
@Composable
private fun TrendChart(points: List<MonthPoint>, chosen: String, onMonth: (String) -> Unit) {
    val max = points.maxOf { it.outPaise }.coerceAtLeast(1)
    Row(
        Modifier.fillMaxWidth().height(180.dp).padding(horizontal = Spacing.small, vertical = Spacing.small).testTag("trend"),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        points.forEach { p ->
            val isSelected = p.month == chosen
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).clickable { onMonth(p.month) }
                    .semantics { selected = isSelected; contentDescription = "${monthLabel(p.month)}: ${Money.formatRupees(p.outPaise)}" }
                    .testTag("trend_${p.month}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom,
            ) {
                Text(
                    compact(p.outPaise), style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isSelected) FontWeight.SemiBold else null,
                    color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Box(Modifier.weight(1f).fillMaxWidth(0.6f), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight((p.outPaise.toFloat() / max).coerceAtLeast(0.02f))
                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                            .background(if (isSelected) MaterialTheme.colorScheme.primary else accentStep(3)),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    monthShort(p.month), style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else null,
                )
            }
        }
    }
}

@Composable
private fun HighlightRow(h: Highlight, onOpen: (ListFilter) -> Unit) {
    val icon = when (h.kind) {
        Highlight.Kind.UP -> Icons.Outlined.ArrowUpward
        Highlight.Kind.DOWN -> Icons.Outlined.ArrowDownward
        Highlight.Kind.NEW -> Icons.Outlined.FiberNew
        Highlight.Kind.INFO -> Icons.Outlined.Info
    }
    Row(
        Modifier.fillMaxWidth().let { m -> h.filter?.let { f -> m.clickable { onOpen(f) } } ?: m }
            .padding(horizontal = Spacing.medium, vertical = 10.dp).testTag("highlight"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, size = 32)
        Spacer(Modifier.width(12.dp))
        Text(h.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (h.filter != null) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Show these payments", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TipRow(t: Tip) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.medium, vertical = 10.dp).testTag("tip"), verticalAlignment = Alignment.Top) {
        Icon(Icons.Outlined.Lightbulb, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Text(t.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/** "₹43.9k" / "₹1.2L": short enough to sit above a narrow bar. */
private fun compact(paise: Long): String {
    val r = paise / 100.0
    return when {
        r >= 1_00_000 -> "₹%.1fL".format(r / 1_00_000)
        r >= 1_000 -> "₹%.1fk".format(r / 1_000)
        else -> "₹%.0f".format(r)
    }
}
