package com.dwk.flowmoney

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
internal fun GeminiSettings(
    state: GeminiSettingsState,
    enabled: Boolean,
    onSaveKey: (String) -> Unit,
    onRemoveKey: () -> Unit,
    onLoadModels: () -> Unit,
    onSelectModel: (GeminiModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val keySaved = state.keySaved
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    Card(modifier = modifier.fillMaxWidth().testTag("gemini_key_card")) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Auto-categorize", style = MaterialTheme.typography.titleMedium)
            Text(
                "Paste a Google AI Studio key. After each sync, up to $GEMINI_CATEGORIZE_CHUNK_SIZE uncategorized transactions are labelled and marked reviewed automatically. Transactions you already reviewed and merchant-rule categories are never changed. Anything Gemini can't label stays in Review.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                when (keySaved) {
                    null -> "Checking auto-categorize status…"
                    true -> "Auto-categorize on · key saved"
                    false -> "Auto-categorize off · no key saved"
                },
                modifier = Modifier.testTag("gemini_key_status"),
            )
            if (keySaved == true) LastRun(state)
            KeyField(state, enabled, onSaveKey, onRemoveKey)
            if (keySaved == true) {
                val current = state.selection.current
                Text("Model: ${current.name}")
                OutlinedButton(
                    onClick = {
                        pickerOpen = true
                        onLoadModels()
                    },
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().testTag("gemini_model_row"),
                ) { Text("Change model") }
                val previous = state.selection.previous
                previous?.let { SwitchButton("Switch back to ${it.name}", it, enabled, onSelectModel) }
                if (current.id != DEFAULT_GEMINI_MODEL.id && previous?.id != DEFAULT_GEMINI_MODEL.id) {
                    SwitchButton("Use default ${DEFAULT_GEMINI_MODEL.name}", DEFAULT_GEMINI_MODEL, enabled, onSelectModel)
                }
                if (!pickerOpen) CandidateStatus(state.candidate)
            }
        }
    }
    if (pickerOpen && keySaved == true) {
        ModelPicker(
            state = state,
            enabled = enabled,
            onLoadModels = onLoadModels,
            onSelectModel = onSelectModel,
            onDismiss = { pickerOpen = false },
        )
    }
}

@Composable
private fun LastRun(state: GeminiSettingsState) {
    val status = state.lastRun
    Text(geminiLastRunLine(status, System.currentTimeMillis()), modifier = Modifier.testTag("gemini_key_run_status"))
    val failure = status.failure ?: return
    val model =
        listOfNotNull(state.selection.current, state.selection.previous, DEFAULT_GEMINI_MODEL)
            .firstOrNull { it.id == status.modelId }
            ?: status.modelId?.let { GeminiModel(it, it) }
    Text(failure.message(model), color = MaterialTheme.colorScheme.error)
}

private fun geminiLastRunLine(
    status: GeminiRunStatus,
    nowEpochMillis: Long,
): String {
    if (status.lastFailed) return "Last run failed · retries after the next sync"
    val lastRun = status.lastRunAtEpochMillis ?: return "Runs after the next sync"
    val elapsed = (nowEpochMillis - lastRun).coerceAtLeast(0L)
    val minutes = elapsed / 60_000L
    val hours = elapsed / 3_600_000L
    val days = elapsed / 86_400_000L
    val relative =
        when {
            minutes < 1L -> "just now"
            minutes < 60L -> "$minutes min ago"
            hours < 24L -> "$hours hr ago"
            days == 1L -> "1 day ago"
            else -> "$days days ago"
        }
    return if (status.lastQueueEmpty) {
        "Last run $relative · nothing to categorize"
    } else {
        "Last run $relative · ${status.lastLabeled} categorized and confirmed"
    }
}

@Composable
private fun KeyField(
    state: GeminiSettingsState,
    enabled: Boolean,
    onSaveKey: (String) -> Unit,
    onRemoveKey: () -> Unit,
) {
    // Deliberately not saveable: the key must never reach saved instance state.
    var apiKey by remember { mutableStateOf("") }
    OutlinedTextField(
        value = apiKey,
        onValueChange = { apiKey = it },
        label = { Text("Gemini API key") },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag("gemini_key_field"),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = {
                onSaveKey(apiKey)
                apiKey = ""
            },
            enabled = enabled && apiKey.isNotBlank(),
            modifier = Modifier.testTag("gemini_key_save_button"),
        ) { Text("Save") }
        if (state.keySaved == true) {
            TextButton(
                onClick = onRemoveKey,
                enabled = enabled,
                modifier = Modifier.testTag("gemini_key_clear_button"),
            ) { Text("Remove") }
        }
    }
    state.keyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun SwitchButton(
    label: String,
    model: GeminiModel,
    enabled: Boolean,
    onSelectModel: (GeminiModel) -> Unit,
) {
    TextButton(onClick = { onSelectModel(model) }, enabled = enabled) { Text(label) }
}

@Composable
private fun CandidateStatus(candidate: GeminiCandidate?) {
    val announced = Modifier.testTag("gemini_model_status").semantics { liveRegion = LiveRegionMode.Polite }
    when (candidate) {
        null -> Unit
        is GeminiCandidate.Testing -> {
            Text("Testing ${candidate.model.name}…", modifier = announced)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        is GeminiCandidate.Failed ->
            Text(
                candidate.failure.message(candidate.model),
                color = MaterialTheme.colorScheme.error,
                modifier = announced,
            )
        is GeminiCandidate.Saved -> Text("Now using ${candidate.model.name}.", modifier = announced)
    }
}

@Composable
private fun ModelPicker(
    state: GeminiSettingsState,
    enabled: Boolean,
    onLoadModels: () -> Unit,
    onSelectModel: (GeminiModel) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Gemini model") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Penny tests a model with a made-up purchase before switching to it.")
                CandidateStatus(state.candidate)
                when (val list = state.models) {
                    GeminiModelList.NotLoaded -> Unit
                    GeminiModelList.Loading -> {
                        Text("Loading models…")
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is GeminiModelList.Failed ->
                        Text(list.failure.message(null), color = MaterialTheme.colorScheme.error)
                    is GeminiModelList.Loaded ->
                        if (list.models.isEmpty()) {
                            Text("Google listed no text models for this key.")
                        } else {
                            LazyColumn(modifier = Modifier.heightIn(max = 320.dp).testTag("gemini_model_list")) {
                                items(list.models, key = { it.id }) { model ->
                                    ModelOption(
                                        model = model,
                                        current = model.id == state.selection.current.id,
                                        enabled = enabled && state.candidate !is GeminiCandidate.Testing,
                                        onSelect = { onSelectModel(model) },
                                    )
                                }
                            }
                        }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            TextButton(onClick = onLoadModels, enabled = state.models != GeminiModelList.Loading) { Text("Refresh") }
        },
    )
}

@Composable
private fun ModelOption(
    model: GeminiModel,
    current: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .selectable(selected = current, enabled = enabled && !current, role = Role.RadioButton, onClick = onSelect)
                .padding(vertical = 6.dp)
                .testTag("gemini_model_${model.id}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = current, onClick = null, enabled = enabled)
        Column {
            Text(model.name)
            Text(model.id, style = MaterialTheme.typography.bodySmall)
            val markers =
                listOfNotNull(
                    "Current".takeIf { current },
                    "Default".takeIf { model.id == DEFAULT_GEMINI_MODEL.id },
                )
            if (markers.isNotEmpty()) {
                Text(markers.joinToString(" · "), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
