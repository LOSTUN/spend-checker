package com.spendchecker.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.spendchecker.app.R
import com.spendchecker.app.work.ScanStatus
import java.text.NumberFormat

/**
 * First launch only: the inbox is read once (up to 6 months), which can take a little while on a busy phone.
 * Later launches skip this and pick up from the last message read.
 */
@Composable
fun LoadingScreen(status: ScanStatus?) {
    val n = NumberFormat.getIntegerInstance()
    Column(
        Modifier.fillMaxSize().padding(32.dp).testTag("loading"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painterResource(R.drawable.ic_launcher_foreground), contentDescription = null,
            modifier = Modifier.size(96.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.primary),
        )
        Spacer(Modifier.height(24.dp))
        Text(if (status == null) "Opening your data" else "Reading your bank SMS", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        val total = status?.total ?: 0
        if (total > 0) {
            LinearProgressIndicator(
                progress = { (status!!.checked.toFloat() / total).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "${n.format(status!!.checked)} of ${n.format(total)} messages checked · ${n.format(status.found)} payments found",
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                modifier = Modifier.testTag("loading_count"),
            )
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
        }
        Spacer(Modifier.height(32.dp))
        if (status != null) Text(
            "Only bank, card and UPI messages are read. Nothing leaves your phone, and the SMS text itself is never saved.\n" +
                "This happens once; after that the app only reads new messages.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}
