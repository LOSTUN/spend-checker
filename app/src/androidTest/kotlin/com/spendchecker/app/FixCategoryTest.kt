package com.spendchecker.app

import android.Manifest
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasTestTag
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.spendchecker.core.model.Direction
import com.spendchecker.core.model.Instrument
import com.spendchecker.core.model.NormalizedMerchant
import com.spendchecker.core.model.ParsedTxn
import com.spendchecker.app.di.DebugEntryPoints
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/** Tap a transaction, pick a category for just this one, see it change, undo is offered. */
@RunWith(AndroidJUnit4::class)
class FixCategoryTest {

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS))
        .around(compose)

    @Test
    fun fixJustThisOneShowsNewCategoryAndOffersUndo() {
        val repo = EntryPointAccessors.fromApplication(ApplicationProvider.getApplicationContext(), DebugEntryPoints::class.java).repository()
        val now = System.currentTimeMillis()
        val id = runBlocking {
            repo.seedCategories()
            repo.record(
                ParsedTxn(12_300, Direction.DEBIT, Instrument.UPI, "1234", "HDFC", "AX-HDFCBK", "QWERTY TEST SHOP", now, now),
                NormalizedMerchant("upi payment", "UPI payment"),
            )!!
        }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag("tab_payments").performClick() }.isSuccess }
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithTag("dashboard_list").performScrollToNode(hasTestTag("txn_$id")) }.isSuccess
        }
        compose.onNodeWithTag("txn_$id").performClick()

        // A payee with no name or id: only "just this one" is possible, so no scope buttons.
        compose.onNodeWithTag("fix_sheet").assertExists()
        compose.onNodeWithTag("scope_shop").assertDoesNotExist()
        compose.onNodeWithTag("save_fix").assertIsNotEnabled()
        compose.onNodeWithTag("cat_health").performClick()
        compose.onNodeWithTag("save_fix").performClick()

        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("fix_sheet")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Undo").assertExists()
        compose.waitUntil(5_000) { runBlocking { repo.transaction(id)?.categoryId } == "health" }
        runBlocking { repo.setExcluded(id, true) }  // keep the test row out of the user's totals on this device
    }
}
