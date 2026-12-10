package com.spendchecker.app

import android.Manifest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS))
        .around(compose)

    @Test
    fun showsMonthlySummaryWhenSmsPermissionGranted() {
        compose.onNodeWithText("Spend Checker").assertExists()
        compose.onNodeWithTag("money_in").assertExists()
        compose.onNodeWithTag("money_out").assertExists()
    }

    /** Tapping a total on Home opens Payments narrowed to it; the month stays the same across tabs. */
    @Test
    fun homeTotalOpensPaymentsFilteredAndTabsKeepTheMonth() {
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("money_in")).fetchSemanticsNodes().isNotEmpty() }
        val month = compose.onNodeWithTag("month").fetchSemanticsNode().config[SemanticsProperties.Text].joinToString()
        compose.onNodeWithTag("money_in").performClick()
        compose.onNodeWithTag("dashboard_list").assertExists()
        compose.onNodeWithTag("chip_money_in").assertIsSelected()
        compose.onNodeWithTag("tab_insights").performClick()
        compose.onNodeWithTag("insights_list").assertExists()
        compose.onNodeWithTag("month").assertTextEquals(month)
        compose.onNodeWithTag("trend").assertExists()
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("highlight")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("tab_payments").performClick()
        compose.onNodeWithTag("chip_money_in").assertIsSelected()
        compose.onNodeWithTag("chip_all").performClick()
        compose.onNodeWithTag("chip_all").assertIsSelected()
    }

    /** Without the AI model, Insights explains how to add it; nothing else depends on it. */
    @Test
    fun insightsOffersTheOptionalAiModel() {
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("money_in")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("tab_insights").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("ai_card")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("ai_add").assertExists()
        compose.onNodeWithText("Add AI model").assertExists()
    }
}
