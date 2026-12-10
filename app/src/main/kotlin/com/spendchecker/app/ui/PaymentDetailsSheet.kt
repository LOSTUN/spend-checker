package com.spendchecker.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.spendchecker.core.categorize.DefaultCategories
import com.spendchecker.core.data.CategoryEntity
import com.spendchecker.core.data.TransactionEntity
import com.spendchecker.core.model.CategorySource
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Money
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Fix a transaction's category, for this shop (default: also every future payment) or just this one, and
 * choose whether it counts in the totals at all.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PaymentDetailsSheet(
    txn: TransactionEntity,
    categories: List<CategoryEntity>,
    canApplyToShop: Boolean,
    onFix: (categoryId: String, allFromShop: Boolean) -> Unit,
    onExclude: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var chosen by remember(txn.id) { mutableStateOf(txn.categoryId) }
    var allFromShop by remember(txn.id) { mutableStateOf(canApplyToShop) }
    var excluded by remember(txn.id) { mutableStateOf(txn.isExcluded) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, modifier = Modifier.testTag("fix_sheet")) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val credit = txn.direction == Direction.CREDIT
            Text(txn.merchantDisplay, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "${if (credit) "+" else "−"}${Money.format(txn.amountPaise)}",
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
                color = if (credit) MoneyColors.moneyIn else MaterialTheme.colorScheme.onSurface,
            )
            PaymentDetails(txn, categories.firstOrNull { it.id == txn.categoryId }?.name ?: "Uncategorised")
            HorizontalDivider()

            Text("Category", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.filter { it.id != DefaultCategories.UNCATEGORISED }.forEach { c ->
                    FilterChip(
                        selected = c.id == chosen,
                        onClick = { chosen = c.id },
                        label = { Text(c.name) },
                        leadingIcon = { Icon(categoryIcon(c.icon), null, Modifier.size(FilterChipDefaults.IconSize), tint = categoryTint(parseColor(c.colorHex))) },
                        modifier = Modifier.testTag("cat_${c.id}"),
                    )
                }
            }

            if (canApplyToShop) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = allFromShop, onClick = { allFromShop = true },
                        shape = SegmentedButtonDefaults.itemShape(0, 2), modifier = Modifier.testTag("scope_shop"),
                    ) { Text("All from this payee") }
                    SegmentedButton(
                        selected = !allFromShop, onClick = { allFromShop = false },
                        shape = SegmentedButtonDefaults.itemShape(1, 2), modifier = Modifier.testTag("scope_one"),
                    ) { Text("Just this one") }
                }
                if (allFromShop) {
                    Text(
                        "Past and future payments to ${payeeName(txn)} will use this category.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Text(
                    "This SMS doesn't name the payee, so the fix applies to this payment only.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Button(
                onClick = { onFix(chosen, allFromShop && canApplyToShop) },
                enabled = chosen != DefaultCategories.UNCATEGORISED && (chosen != txn.categoryId || allFromShop),
                modifier = Modifier.fillMaxWidth().testTag("save_fix"),
            ) { Text("Save") }

            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Count this in my totals", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Turn off for money you'll get back or that isn't really yours.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = !excluded,
                    onCheckedChange = { counted -> excluded = !counted; onExclude(!counted) },
                    modifier = Modifier.testTag("count_switch"),
                )
            }
        }
    }
}

private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy")

/** How to name the payee in a sentence: QR codes and people have no shop name of their own. */
internal fun payeeName(txn: TransactionEntity): String = when {
    txn.merchantKey.startsWith("upi:") -> "this QR code"
    txn.merchantKey.startsWith("p2p:") -> "this person"
    else -> txn.merchantDisplay
}

/** Everything the app kept about this payment: the extracted fields only, never the SMS text. */
@Composable
private fun PaymentDetails(txn: TransactionEntity, categoryName: String) {
    val zoned = Instant.ofEpochMilli(txn.occurredAt).atZone(ZoneId.systemDefault())
    val rows = buildList {
        add((if (txn.direction == Direction.CREDIT) "Received from" else "Paid to") to (txn.payeeId ?: "Not named in the SMS"))
        add("Paid with" to txn.paymentMode.label)
        add("Account" to "${txn.bankCode}${txn.accountLast4?.let { " ••$it" } ?: ""}")
        add("When" to DATE_TIME.format(zoned))
        add("SMS from" to txn.senderId)
        add("Category" to "$categoryName · ${sourceLabel(txn.categorySource)}")
    }
    Column(Modifier.fillMaxWidth().testTag("payment_details"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { (label, value) ->
            Row {
                Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.38f))
                Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.62f))
            }
        }
    }
}

private fun sourceLabel(source: CategorySource) = when (source) {
    CategorySource.USER -> "set by you"
    CategorySource.DICTIONARY -> "known shop"
    CategorySource.MODEL -> "guessed by the on-device model"
    CategorySource.NONE -> "not decided yet"
    CategorySource.LEARNED -> "learned from similar shops"
}

private val DATE_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a")
