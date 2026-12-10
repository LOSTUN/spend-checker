package com.spendchecker.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.spendchecker.app.ml.LlmStore

/** What the AI card can ask the ViewModel to do. */
internal class AiActions(
    val import: (android.net.Uri) -> Unit,
    val write: () -> Unit,
    val stop: () -> Unit,
    val remove: () -> Unit,
    val dismissError: () -> Unit,
)

/**
 * "AI summary": a short summary of the month and ways to save, written on the phone by the optional model.
 * Without the model it explains how to add one; the rule-based "Ways to save" below works either way.
 */
@Composable
internal fun AiSummaryCard(s: AiCardState, actions: AiActions) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(actions.import) }
    var confirmRemove by remember { mutableStateOf(false) }
    Section("AI summary", Modifier.testTag("ai_card")) {
        Column(Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val m = s.model) {
                LlmStore.Status.None -> {
                    Body("Add the AI model to get a short written summary of your month and ideas to spend less. " +
                        "It runs on this phone; nothing leaves it.")
                    Hint("The model is a separate file (about 640 MB). Copy spendchecker-llm-qwen3-0.6b.zip to the phone, then pick it here.")
                    Button(onClick = { pick.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) },
                        modifier = Modifier.testTag("ai_add")) { Text("Add AI model") }
                }
                is LlmStore.Status.Importing -> {
                    Body("Checking and adding the AI model… ${m.percent}%")
                    LinearProgressIndicator(progress = { m.percent / 100f }, modifier = Modifier.fillMaxWidth())
                }
                is LlmStore.Status.Failed -> {
                    Body(m.message)
                    TextButton(onClick = actions.dismissError) { Text("OK") }
                }
                is LlmStore.Status.Ready -> Ready(s, actions) { confirmRemove = true }
            }
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove the AI model?") },
            text = { Text("This frees about 640 MB and deletes the AI summaries. Your payments and the app's own tips stay.") },
            confirmButton = { TextButton(onClick = { confirmRemove = false; actions.remove() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Ready(s: AiCardState, actions: AiActions, onRemove: () -> Unit) {
    val insight = s.insight
    when {
        s.writing != null -> {
            Body("Writing your summary on this phone… This can take up to a minute.")
            LinearProgressIndicator(Modifier.fillMaxWidth().testTag("ai_writing"))
            TextButton(onClick = actions.stop) { Text("Stop") }
            return
        }
        !s.hasSpending -> { Hint("No spending this month yet, so there's nothing to summarise."); Remove(onRemove); return }
        insight == null -> {
            Body("Get a short summary of this month and ideas to spend less, written by the AI model on this phone.")
            Button(onClick = actions.write, modifier = Modifier.testTag("ai_write")) { Text("Write summary") }
        }
        insight.summary.isEmpty() -> {
            Body("The AI's answer didn't pass the number checks this time, so it isn't shown. The ideas under Ways to save are worked out from your numbers.")
            OutlinedButton(onClick = actions.write) { Text("Try again") }
        }
        else -> {
            Text(insight.summary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("ai_summary"))
            insight.tips.lines().filter { it.isNotBlank() }.forEach { tip ->
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(18.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(tip, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).testTag("ai_tip"))
                }
            }
            Hint("Written on your phone by an AI model. Check the numbers.")
            if (s.stale) {
                Text("Your numbers changed since this was written.", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                OutlinedButton(onClick = actions.write, modifier = Modifier.testTag("ai_rewrite")) { Text("Rewrite") }
            }
        }
    }
    Remove(onRemove)
}

@Composable private fun Remove(onRemove: () -> Unit) =
    TextButton(onClick = onRemove, modifier = Modifier.testTag("ai_remove")) { Text("Remove AI model") }

@Composable private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
