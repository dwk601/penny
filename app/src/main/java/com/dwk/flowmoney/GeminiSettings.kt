package com.dwk.flowmoney

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

private fun geminiRunRelativeTime(fromEpochMillis: Long, nowEpochMillis: Long): String {
    val elapsed = (nowEpochMillis - fromEpochMillis).coerceAtLeast(0L)
    val minutes = elapsed / 60_000L
    val hours = elapsed / 3_600_000L
    val days = elapsed / 86_400_000L
    return when {
        minutes < 1L -> "just now"
        minutes < 60L -> "$minutes min ago"
        hours < 24L -> "$hours hr ago"
        days == 1L -> "1 day ago"
        else -> "$days days ago"
    }
}

private fun geminiRunStatusLine(status: GeminiRunStatus, nowEpochMillis: Long = System.currentTimeMillis()): String {
    if (status.lastFailed) return "Last run failed · retries after the next sync"
    val lastRun = status.lastRunAtEpochMillis ?: return "Runs after the next sync"
    val relative = geminiRunRelativeTime(lastRun, nowEpochMillis)
    return if (status.lastQueueEmpty) {
        "Last run $relative · nothing to categorize"
    } else {
        "Last run $relative · ${status.lastLabeled} categorized and confirmed"
    }
}

@Composable
internal fun GeminiCategorizeCard(
    keySaved: Boolean,
    status: GeminiRunStatus,
    enabled: Boolean,
    onSaveKey: (String) -> Unit,
    onClearKey: () -> Unit,
) {
    var apiKey by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DataSheetSectionHeader("Auto-categorize")
        DataCard(modifier = Modifier.testTag("gemini_key_card")) {
            Text(
                "Paste a Google AI Studio key. After each sync, up to $GEMINI_CATEGORIZE_CHUNK_SIZE uncategorized transactions are labelled and marked reviewed automatically. Transactions you already reviewed and merchant-rule categories are never changed. Anything Gemini can't label stays in Review.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                if (keySaved) "Auto-categorize on · key saved" else "Auto-categorize off · no key saved",
                modifier = Modifier.testTag("gemini_key_status"),
            )
            if (keySaved) {
                Text(
                    geminiRunStatusLine(status),
                    modifier = Modifier.testTag("gemini_key_run_status"),
                )
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                enabled = enabled,
                colors = flowTextFieldColors(),
                shape = MaterialTheme.shapes.medium,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("gemini_key_field"),
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    val key = apiKey
                    apiKey = ""
                    onSaveKey(key)
                },
                enabled = enabled && apiKey.isNotBlank(),
                colors = ButtonDefaults.buttonColors(),
                shape = MaterialTheme.shapes.large,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("gemini_key_save_button"),
            ) { Text("Save") }
            if (keySaved) {
                TextButton(
                    onClick = onClearKey,
                    enabled = enabled,
                    modifier = Modifier.testTag("gemini_key_clear_button"),
                ) { Text("Remove") }
            }
        }
    }
}
