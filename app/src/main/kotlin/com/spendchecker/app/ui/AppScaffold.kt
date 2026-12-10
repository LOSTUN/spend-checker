package com.spendchecker.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.spendchecker.app.work.ScanStatus
import com.spendchecker.core.data.TransactionEntity

private enum class Tab(val label: String, val icon: ImageVector, val tag: String) {
    HOME("Home", Icons.Outlined.Home, "tab_home"),
    PAYMENTS("Payments", Icons.AutoMirrored.Outlined.ReceiptLong, "tab_payments"),
    INSIGHTS("Insights", Icons.Outlined.AutoAwesome, "tab_insights"),
}

/**
 * The app once SMS access is granted: a month header shared by all tabs, the three tabs, and the
 * payment details sheet. One view model, so the month and filter stay the same when switching tabs.
 */
@Composable
fun MainScreen(onReady: () -> Unit = {}, vm: TransactionsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val scan by vm.scanStatus.collectAsStateWithLifecycle()
    val insights by vm.insights.collectAsStateWithLifecycle()
    val ai by vm.aiCard.collectAsStateWithLifecycle()
    val aiActions = remember(vm) { AiActions(vm::importModel, vm::writeSummary, vm::stopSummary, vm::removeModel, vm::dismissModelError) }
    // Opening the encrypted database takes a moment: the splash covers the first 0.6 s, this screen the rest.
    if (scan == null) { LoadingScreen(null); return }
    LaunchedEffect(Unit) { onReady() }
    // Once the app is up it stays up (a later scan only changes the "Updated" line).
    var shown by rememberSaveable { mutableStateOf(false) }
    if (!shown && scan!!.firstRun && scan!!.running) { LoadingScreen(scan); return }
    LaunchedEffect(Unit) { shown = true }

    var tab by rememberSaveable { mutableIntStateOf(Tab.HOME.ordinal) }
    val snackbar = remember { SnackbarHostState() }
    var editing by remember { mutableStateOf<TransactionEntity?>(null) }

    LaunchedEffect(vm) {
        vm.fixEvents.collect { fix ->
            val r = snackbar.showSnackbar(fix.message, actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) vm.undo(fix)
        }
    }
    // Back from Payments or Insights goes Home rather than closing the app.
    BackHandler(enabled = tab != Tab.HOME.ordinal) { tab = Tab.HOME.ordinal }

    Scaffold(
        topBar = { Header(scan!!, s.month, s.months, vm::selectMonth) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t.ordinal, onClick = { tab = t.ordinal },
                        icon = { Icon(t.icon, null) }, label = { Text(t.label) },
                        modifier = Modifier.testTag(t.tag),
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when (Tab.entries[tab]) {
            Tab.HOME -> HomeTab(
                s, insights.comparison, padding,
                onOpen = { vm.showFilter(it); tab = Tab.PAYMENTS.ordinal },
                onFixList = { vm.showUncategorised(); tab = Tab.PAYMENTS.ordinal },
            )
            Tab.PAYMENTS -> PaymentsTab(s, padding, onFilter = vm::showFilter, onOpen = { editing = it })
            Tab.INSIGHTS -> InsightsTab(
                s.month, insights, ai, aiActions, padding,
                onMonth = vm::selectMonth,
                onOpen = { vm.showFilter(it); tab = Tab.PAYMENTS.ordinal },
            )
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
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.statusBarsPadding().padding(start = 20.dp, end = Spacing.small, top = 12.dp)) {
            Text("Spend Checker", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(
                scanLine(scan), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("scan_status"),
            )
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
}
