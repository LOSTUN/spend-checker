package com.spendchecker.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun PermissionScreen(showRestrictedGuide: Boolean, onGrant: () -> Unit, onOpenSettings: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Spend Checker", style = MaterialTheme.typography.headlineMedium)
            Text("Learn about your finances in 60 seconds.", style = MaterialTheme.typography.titleMedium)
            Text(
                "Spend Checker reads your bank, card and UPI SMS on this phone to build your monthly " +
                    "money-in / money-out view. It has no internet permission — your data cannot leave the phone. " +
                    "Only amounts, dates, merchants and the last 4 digits of accounts are kept; SMS text is never stored.",
            )
            Button(onClick = onGrant) { Text("Allow SMS access") }

            if (showRestrictedGuide) {
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Android blocked the request", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Apps installed from an APK need one extra step for SMS access:\n" +
                                "1. Tap \"Open app settings\" below.\n" +
                                "2. Tap the ⋮ menu (top-right) → \"Allow restricted settings\" and confirm.\n" +
                                "3. Go to Permissions → SMS → Allow.\n" +
                                "4. Come back to Spend Checker.",
                        )
                        Spacer(Modifier.height(4.dp))
                        OutlinedButton(onClick = onOpenSettings) { Text("Open app settings") }
                    }
                }
            }
        }
    }
}
