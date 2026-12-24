package com.dwk.flowmoney

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun GeminiSettings(
    state: GeminiSettingsState,
    enabled: Boolean,
    onSaveKey: (String) -> Unit,
    onRemoveKey: () -> Unit,
    onLoadModels: () -> Unit,
    onSelectModel: (GeminiModel) -> Unit,
    onSwitchBack: (GeminiModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val keySaved = state.keySaved
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().testTag("gemini_key_card")) {
        PennySectionHeader("Auto-categorize")
        PennyGroup {
            GroupItem {
                Text(
                    when (keySaved) {
                        null -> "Checking auto-categorize status…"
                        true -> "Auto-categorize on · key saved"
                        false -> "Auto-categorize off · no key saved"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight(620),
                    modifier = Modifier.testTag("gemini_key_status"),
                )
                if (keySaved == true) LastRun(state)
            }
            GroupItem { KeyField(state, enabled, onSaveKey, onRemoveKey) }
            if (keySaved == true) {
                PennyRow(
                    title = "Model",
                    supporting = state.selection.current.name,
                    onClick = {
                        pickerOpen = true
                        onLoadModels()
                    },
                    enabled = enabled,
                    trailing = {
                        Icon(PennyIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    testTag = "gemini_model_row",
                )
            }
        }
        if (keySaved == true) {
            state.switchBackModels.forEach { model ->
                PennyButton(
                    "Switch back to ${model.name}",
                    { onSwitchBack(model) },
                    Modifier.fillMaxWidth(),
                    style = PennyButtonStyle.Text,
                    small = true,
                    enabled = enabled,
                )
            }
            if (!pickerOpen) CandidateStatus(state.candidate)
        }
        Footnote(
            "Paste a Google AI Studio key. After each sync, up to $GEMINI_CATEGORIZE_CHUNK_SIZE uncategorized " +
                "transactions are labelled and marked reviewed automatically. Transactions you already reviewed and " +
                "merchant-rule categories are never changed. Anything Gemini can't label stays in Review.",
        )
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
private fun GroupItem(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

@Composable
private fun LastRun(state: GeminiSettingsState) {
    val status = state.lastRun
    Text(
        geminiLastRunLine(status, System.currentTimeMillis()),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.testTag("gemini_key_run_status"),
    )
    val failure = status.failure ?: return
    val model =
        listOfNotNull(state.selection.current, state.selection.previous, DEFAULT_GEMINI_MODEL)
            .firstOrNull { it.id == status.modelId }
            ?: status.modelId?.let { GeminiModel(it, it) }
    Text(failure.message(model), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyField(
    state: GeminiSettingsState,
    enabled: Boolean,
    onSaveKey: (String) -> Unit,
    onRemoveKey: () -> Unit,
) {
    // Deliberately not saveable: the key must never reach saved instance state.
    var apiKey by remember { mutableStateOf("") }
    SecretField(
        value = apiKey,
        onValueChange = { apiKey = it },
        label = "Gemini API key",
        enabled = enabled,
        testTag = "gemini_key_field",
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PennyButton(
            "Save",
            {
                onSaveKey(apiKey)
                apiKey = ""
            },
            style = PennyButtonStyle.Primary,
            small = true,
            enabled = enabled && apiKey.isNotBlank(),
            testTag = "gemini_key_save_button",
        )
        if (state.keySaved == true) {
            PennyButton(
                "Remove",
                onRemoveKey,
                style = PennyButtonStyle.Danger,
                small = true,
                enabled = enabled,
                testTag = "gemini_key_clear_button",
            )
        }
    }
    state.keyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun CandidateStatus(candidate: GeminiCandidate?) {
    val announced =
        Modifier
            .padding(horizontal = 4.dp, vertical = 8.dp)
            .testTag("gemini_model_status")
            .semantics { liveRegion = LiveRegionMode.Polite }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelPicker(
    state: GeminiSettingsState,
    enabled: Boolean,
    onLoadModels: () -> Unit,
    onSelectModel: (GeminiModel) -> Unit,
    onDismiss: () -> Unit,
) {
    PennyBottomSheet(onDismiss = onDismiss, title = "Gemini model", testTag = "gemini_model_sheet") {
        Text(
            "Penny tests a new model with a made-up purchase before switching to it.",
            Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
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
                    PennyGroup(Modifier.selectableGroup().testTag("gemini_model_list")) {
                        list.models.forEach { model ->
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
        FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            PennyButton("Refresh", onLoadModels, style = PennyButtonStyle.Text, enabled = state.models != GeminiModelList.Loading)
            PennyButton("Close", onDismiss)
        }
    }
}

@Composable
private fun ModelOption(
    model: GeminiModel,
    current: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    SelectableRow(
        selected = current,
        enabled = enabled && !current,
        first = false,
        last = false,
        onSelect = onSelect,
        modifier = Modifier.testTag("gemini_model_${model.id}"),
    ) {
        Column {
            Text(model.name, style = MaterialTheme.typography.bodyLarge)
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
