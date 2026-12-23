package com.dwk.flowmoney

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

@Composable
internal fun SettingsScreen(
    state: SettingsState,
    actions: SettingsActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    // A running data operation keeps Settings open so its result is seen.
    BackHandler(enabled = state.operation != null) {}
    DataSheet(
        simpleFin = state.simpleFin,
        operation = state.operation,
        merchantRules = state.merchantRules.orEmpty(),
        merchantRulesLoading = state.merchantRules == null,
        onDeleteMerchantRule = actions.deleteMerchantRule,
        onOpenSetup = actions.openSetup,
        onConnect = actions.connect,
        onSync = actions.syncNow,
        onAutomaticSyncsPerDayChange = actions.changeSyncsPerDay,
        onAutomaticSyncTimeChange = actions.changeSyncTime,
        onCountResetDays = actions.countResetDays,
        onResetDays = actions.resetDays,
        resetDaysClock = state.resetDaysClock,
        resetDaysZoneId = state.resetDaysZoneId,
        rangeResetPending = state.rangeResetPending,
        resetDaysRecountRequest = state.resetDaysRecountRequest,
        resetDaysReselectRequest = state.resetDaysReselectRequest,
        onImport = actions.importCsv,
        onExport = actions.exportCsv,
        onDisconnect = actions.disconnect,
        onClose = actions.back,
        onRetryConnection = actions.retryConnection,
        onCancelPendingConnection = actions.cancelPendingConnection,
        geminiKeySaved = { state.gemini.keySaved },
        geminiStatus = { state.gemini.status },
        onSaveGeminiKey = actions.gemini.saveKey,
        onClearGeminiKey = actions.gemini.clearKey,
        preferences = { AppearanceSettings(state, actions) },
        modifier = modifier.padding(contentPadding).imePadding().testTag("settings_screen"),
    )
}

@Composable
private fun AppearanceSettings(
    state: SettingsState,
    actions: SettingsActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DataSheetSectionHeader("Theme")
        PennySegmentedControl(
            options = PennyThemeMode.entries.map { it.name },
            selectedIndex = state.themeMode.ordinal,
            onSelect = { actions.chooseTheme(PennyThemeMode.entries[it]) },
            testTag = "settings_theme",
        )
        DataSheetSectionHeader("Widgets")
        PennyGroup {
            PennySwitchRow(
                title = "Hide amounts",
                supporting = "On home screen widgets",
                checked = state.hideWidgetAmounts,
                onCheckedChange = actions.setHideWidgetAmounts,
                testTag = "settings_hide_amounts",
            )
            if (state.canAddWidget) {
                PennyRow(title = "Add widget to home screen", onClick = actions.addWidget, testTag = "settings_add_widget")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DataSheet(
    simpleFin: SimpleFinUiState,
    operation: DataOperation?,
    merchantRules: List<MerchantRuleEntity> = emptyList(),
    merchantRulesLoading: Boolean = false,
    onDeleteMerchantRule: (String) -> Unit = {},
    onOpenSetup: () -> Unit,
    onConnect: (String) -> Unit,
    onSync: () -> Unit,
    onAutomaticSyncsPerDayChange: (Int) -> Unit = {},
    onAutomaticSyncTimeChange: (LocalTime?) -> Unit = {},
    onCountResetDays: suspend (PennyLocalDateRange, ZoneId) -> TransactionRangeCount = { _, _ ->
        TransactionRangeCount(transactionCount = 0, tombstoneCount = 0)
    },
    onResetDays: (PennyLocalDateRange, ZoneId, TransactionRangeCount) -> Unit = { _, _, _ -> },
    resetDaysClock: Clock = Clock.systemDefaultZone(),
    resetDaysZoneId: ZoneId = ZoneId.systemDefault(),
    rangeResetPending: Boolean = false,
    resetDaysRecountRequest: Int = 0,
    resetDaysReselectRequest: Int = 0,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onDisconnect: () -> Unit,
    onClose: () -> Unit,
    onRetryConnection: () -> Unit,
    onCancelPendingConnection: () -> Unit,
    geminiKeySaved: () -> Boolean? = { false },
    geminiStatus: () -> GeminiRunStatus = { GeminiRunStatus() },
    onSaveGeminiKey: (String) -> Unit = {},
    onClearGeminiKey: () -> Unit = {},
    preferences: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val profile = simpleFin.profile
    val preferredSyncTime = simpleFin.preferredSyncTime
    var setupToken by remember { mutableStateOf("") }
    var automaticSyncsExpanded by rememberSaveable(profile?.connectionId, profile?.isPaused) { mutableStateOf(false) }
    var showSyncTimePicker by rememberSaveable(profile?.connectionId, profile?.isPaused) { mutableStateOf(false) }
    var ruleToDelete by remember { mutableStateOf<MerchantRuleEntity?>(null) }
    val isBusy = operation != null

    fun submitSetupToken() {
        val token = setupToken.trim()
        if (token.isNotBlank()) {
            setupToken = ""
            onConnect(token)
        }
    }
    val localDataSection: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DataSheetSectionHeader("Import & export")
            DataCard(modifier = Modifier.testTag("local_data_card")) {
                Text(
                    "Import transactions or export a portable CSV copy.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Button(
                        onClick = onImport,
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(),
                        shape = MaterialTheme.shapes.large,
                        modifier =
                            Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("csv_import_button"),
                    ) { Text("Import CSV") }
                    Button(
                        onClick = onExport,
                        enabled = !isBusy,
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ),
                        shape = MaterialTheme.shapes.large,
                        modifier =
                            Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("csv_export_button"),
                    ) { Text("Export CSV") }
                }
            }
        }
    }
    val bankSyncSectionHeader: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DataSheetSectionHeader("Bank sync")
            SimpleFinConnectionStatus(simpleFin = simpleFin)
        }
    }
    val resetDaysCard: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DataSheetSectionHeader("Cleanup")
            SimpleFinResetDaysCard(
                operation = operation,
                onCountResetDays = onCountResetDays,
                onResetDays = onResetDays,
                clock = resetDaysClock,
                zoneId = resetDaysZoneId,
                rangeResetPending = rangeResetPending,
                externalRecountRequest = resetDaysRecountRequest,
                selectionGeneration = resetDaysReselectRequest,
            )
        }
    }

    Box(
        modifier =
            modifier
                .fillMaxSize(),
    ) {
        Column(
            modifier =
                Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            PennyScreenHeader("Settings", onBack = onClose, backEnabled = !isBusy)

            operation?.let {
                Text(
                    text = "${it.label}…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier =
                        Modifier
                            .padding(top = 4.dp)
                            .semantics {
                                liveRegion = LiveRegionMode.Polite
                                stateDescription = it.label
                            }.testTag("data_operation_status"),
                )
            }

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 20.dp),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("data_sheet_list"),
            ) {
                item { preferences() }
                when {
                    simpleFin.isConnectionPending -> {
                        item { bankSyncSectionHeader() }
                        item {
                            DataCard(
                                modifier = Modifier.testTag("simplefin_pending_card"),
                                backgroundColor = MaterialTheme.colorScheme.tertiaryContainer,
                            ) {
                                Text("Connection pending", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Your setup token was accepted, but the first sync did not finish. " +
                                        "Retry without entering another token.",
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Spacer(Modifier.height(12.dp))
                                Button(
                                    onClick = onRetryConnection,
                                    enabled = !isBusy,
                                    colors = ButtonDefaults.buttonColors(),
                                    shape = MaterialTheme.shapes.large,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .testTag("simplefin_retry_connection_button"),
                                ) { Text("Retry connection") }
                                TextButton(
                                    onClick = onCancelPendingConnection,
                                    enabled = !isBusy,
                                    modifier = Modifier.testTag("simplefin_cancel_pending_button"),
                                ) {
                                    Text("Cancel and start over", color = LocalFinanceColors.current.expense)
                                }
                            }
                        }
                        item { localDataSection() }
                        item { resetDaysCard() }
                    }

                    profile == null -> {
                        item { localDataSection() }
                        item { bankSyncSectionHeader() }
                        item {
                            DataCard(modifier = Modifier.testTag("simplefin_setup_card")) {
                                Text("Connect SimpleFIN", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Open SimpleFIN and copy a setup token.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                TextButton(onClick = onOpenSetup, enabled = !isBusy) { Text("Open setup") }
                                Text(
                                    "Paste the token below, then connect.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = setupToken,
                                    onValueChange = { setupToken = it },
                                    label = { Text("Setup token") },
                                    singleLine = true,
                                    enabled = !isBusy,
                                    trailingIcon = {
                                        TextButton(
                                            onClick = ::submitSetupToken,
                                            enabled = !isBusy && setupToken.isNotBlank(),
                                        ) { Text("Connect") }
                                    },
                                    colors = flowTextFieldColors(),
                                    shape = MaterialTheme.shapes.medium,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .testTag("simplefin_setup_token"),
                                )
                            }
                        }
                        item { resetDaysCard() }
                    }

                    profile.isPaused -> {
                        item { bankSyncSectionHeader() }
                        item {
                            DataCard(
                                modifier = Modifier.testTag("simplefin_setup_card"),
                                backgroundColor = MaterialTheme.colorScheme.errorContainer,
                            ) {
                                Text("Reconnect SimpleFIN", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "Reconnect to resume bank sync. Your Penny data and CSV tools stay available.",
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.testTag("simplefin_reconnect_message"),
                                )
                                Spacer(Modifier.height(10.dp))
                                StatusLine("Last sync", profile.lastSuccessfulSyncAtEpochMillis.toSyncTime())
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    "Open SimpleFIN and copy a new setup token.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 13.sp,
                                )
                                TextButton(onClick = onOpenSetup, enabled = !isBusy) { Text("Open setup") }
                                Text(
                                    "Paste the token below, then reconnect.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 13.sp,
                                )
                                OutlinedTextField(
                                    value = setupToken,
                                    onValueChange = { setupToken = it },
                                    label = { Text("New setup token") },
                                    singleLine = true,
                                    enabled = !isBusy,
                                    trailingIcon = {
                                        TextButton(
                                            onClick = ::submitSetupToken,
                                            enabled = !isBusy && setupToken.isNotBlank(),
                                        ) { Text("Reconnect") }
                                    },
                                    colors = flowTextFieldColors(),
                                    shape = MaterialTheme.shapes.medium,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .testTag("simplefin_setup_token"),
                                )
                                TextButton(
                                    onClick = onDisconnect,
                                    enabled = !isBusy,
                                    modifier = Modifier.testTag("simplefin_disconnect_button"),
                                ) {
                                    Text("Disconnect", color = LocalFinanceColors.current.expense)
                                }
                            }
                        }
                        item { localDataSection() }
                        item { resetDaysCard() }
                    }

                    else -> {
                        item { bankSyncSectionHeader() }
                        item {
                            DataCard(modifier = Modifier.testTag("bank_sync_card")) {
                                Text("Status", fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(6.dp))
                                StatusLine("Last sync", profile.lastSuccessfulSyncAtEpochMillis.toSyncTime())
                                StatusLine("Last error", if (profile.lastError.isNullOrBlank()) "None" else "Sync needs attention")
                                Spacer(Modifier.height(10.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Spacer(Modifier.height(10.dp))
                                Text("Schedule", fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .semantics {
                                                contentDescription = "Automatic sync frequency"
                                                stateDescription = automaticSyncFrequencyLabel(profile.automaticSyncsPerDay)
                                            }.testTag("simplefin_auto_sync_frequency_control"),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Automatic syncs", fontWeight = FontWeight.SemiBold)
                                        Text(
                                            automaticSyncFrequencyLabel(profile.automaticSyncsPerDay),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.testTag("simplefin_auto_sync_frequency_value"),
                                        )
                                    }
                                    Box {
                                        TextButton(
                                            onClick = { automaticSyncsExpanded = true },
                                            enabled = !isBusy,
                                            modifier =
                                                Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("simplefin_auto_sync_frequency_action")
                                                    .semantics {
                                                        contentDescription = "Change automatic sync frequency"
                                                        stateDescription = automaticSyncFrequencyLabel(profile.automaticSyncsPerDay)
                                                    },
                                        ) { Text("Change") }
                                        DropdownMenu(
                                            expanded = automaticSyncsExpanded,
                                            onDismissRequest = { automaticSyncsExpanded = false },
                                            modifier = Modifier.testTag("simplefin_auto_sync_frequency_menu"),
                                        ) {
                                            (1..12).forEach { count ->
                                                DropdownMenuItem(
                                                    text = { Text(automaticSyncFrequencyLabel(count)) },
                                                    onClick = {
                                                        automaticSyncsExpanded = false
                                                        onAutomaticSyncsPerDayChange(count)
                                                    },
                                                    enabled = !isBusy,
                                                    modifier =
                                                        Modifier
                                                            .testTag("simplefin_auto_sync_frequency_option_$count")
                                                            .semantics {
                                                                contentDescription =
                                                                    "Set automatic sync frequency to ${automaticSyncFrequencyLabel(count)}"
                                                            },
                                                )
                                            }
                                        }
                                    }
                                }
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .semantics {
                                                contentDescription = "Automatic sync time"
                                                stateDescription = preferredSyncTime?.format(TimeFormatter) ?: "Any time"
                                            }.testTag("simplefin_sync_time_control"),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Sync time", fontWeight = FontWeight.SemiBold)
                                        Text(
                                            preferredSyncTime?.format(TimeFormatter) ?: "Any time",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.testTag("simplefin_sync_time_value"),
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (preferredSyncTime != null) {
                                            TextButton(
                                                onClick = { onAutomaticSyncTimeChange(null) },
                                                enabled = !isBusy,
                                                modifier =
                                                    Modifier
                                                        .heightIn(min = 48.dp)
                                                        .testTag("simplefin_sync_time_clear"),
                                            ) { Text("Clear") }
                                        }
                                        TextButton(
                                            onClick = { showSyncTimePicker = true },
                                            enabled = !isBusy,
                                            modifier =
                                                Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("simplefin_sync_time_action"),
                                        ) { Text("Change") }
                                    }
                                }
                                Text(
                                    "The first daily sync is scheduled at this time; later runs follow the interval. Timing is approximate and cannot guarantee SimpleFIN's 24-request daily limit.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                                Spacer(Modifier.height(10.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Spacer(Modifier.height(10.dp))
                                Text("Actions", fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(6.dp))
                                Button(
                                    onClick = onSync,
                                    enabled = !isBusy,
                                    colors = ButtonDefaults.buttonColors(),
                                    shape = MaterialTheme.shapes.large,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .testTag("simplefin_sync_button"),
                                ) { Text("Sync now") }
                                TextButton(
                                    onClick = onDisconnect,
                                    enabled = !isBusy,
                                    modifier = Modifier.testTag("simplefin_disconnect_button"),
                                ) {
                                    Text("Disconnect", color = LocalFinanceColors.current.expense)
                                }
                            }
                        }
                        item {
                            DataCard(modifier = Modifier.testTag("connected_accounts_card")) {
                                Text("Connected accounts", style = MaterialTheme.typography.titleMedium)
                                Spacer(Modifier.height(8.dp))
                                if (simpleFin.accounts.isEmpty()) {
                                    Text("No accounts synced yet", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                                } else {
                                    simpleFin.accounts.forEach { account ->
                                        Text(account.name, fontWeight = FontWeight.SemiBold)
                                        account.balanceAmount?.let { balance ->
                                            Text(
                                                MoneyFormatter.formatUsd(
                                                    MoneyFormatter.parseAmountToCents(balance),
                                                ),
                                            )
                                        }
                                        Text(
                                            account.institutionName ?: account.currency.orEmpty(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 13.sp,
                                        )
                                        if (account.availableBalanceAmount != null &&
                                            account.availableBalanceAmount != account.balanceAmount
                                        ) {
                                            Text(
                                                "Available ${
                                                    MoneyFormatter.formatUsd(
                                                        MoneyFormatter.parseAmountToCents(
                                                            account.availableBalanceAmount,
                                                        ),
                                                    )
                                                }",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 13.sp,
                                            )
                                        }
                                        account.balanceDateEpochSeconds?.let { seconds ->
                                            Text(
                                                "as of ${
                                                    Instant
                                                        .ofEpochMilli(seconds * 1000L)
                                                        .atZone(ZoneId.systemDefault())
                                                        .toLocalDateTime()
                                                        .format(ListDateFormatter)
                                                }",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 13.sp,
                                            )
                                        }
                                        Spacer(Modifier.height(8.dp))
                                    }
                                }
                            }
                        }
                        item { localDataSection() }
                        item { resetDaysCard() }
                    }
                }
                item {
                    val saved = geminiKeySaved()
                    if (saved == null) Text("Checking auto-categorize status…")
                    else GeminiCategorizeCard(
                        keySaved = saved,
                        status = geminiStatus(),
                        enabled = !isBusy,
                        onSaveKey = onSaveGeminiKey,
                        onClearKey = onClearGeminiKey,
                    )
                }
                item {
                    MerchantRulesCard(
                        rules = merchantRules,
                        loading = merchantRulesLoading,
                        enabled = !isBusy,
                        onDelete = { ruleToDelete = it },
                    )
                }
            }
        }
    }

    ruleToDelete?.let { rule ->
        AlertDialog(
            onDismissRequest = { if (!isBusy) ruleToDelete = null },
            title = { Text("Delete merchant rule?") },
            text = {
                Text(
                    "Delete rule “${rule.normalizedProviderMerchant}” (${rule.category})? " +
                        "Existing transactions will not be rewritten.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        ruleToDelete = null
                        onDeleteMerchantRule(rule.normalizedProviderMerchant)
                    },
                    enabled = !isBusy,
                    modifier = Modifier.testTag("confirm_delete_merchant_rule"),
                ) { Text("Delete rule", color = LocalFinanceColors.current.expense) }
            },
            dismissButton = {
                TextButton(onClick = { ruleToDelete = null }, enabled = !isBusy) { Text("Cancel") }
            },
        )
    }

    if (showSyncTimePicker) {
        PennyRichTimePickerDialog(
            initialHour = preferredSyncTime?.hour ?: LocalTime.now().hour,
            initialMinute = preferredSyncTime?.minute ?: LocalTime.now().minute,
            is24Hour = true,
            onDismiss = { showSyncTimePicker = false },
            onConfirm = { hour, minute ->
                showSyncTimePicker = false
                onAutomaticSyncTimeChange(LocalTime.of(hour, minute))
            },
        )
    }
}

@Composable
private fun MerchantRulesCard(
    rules: List<MerchantRuleEntity>,
    loading: Boolean,
    enabled: Boolean,
    onDelete: (MerchantRuleEntity) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DataSheetSectionHeader("Merchant rules")
        DataCard(modifier = Modifier.testTag("merchant_rules_card")) {
            when {
                loading -> {
                    Text("Loading saved rules…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                rules.isEmpty() -> {
                    Text("No saved merchant rules", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                else -> {
                    rules.forEachIndexed { index, rule ->
                        Row(
                            modifier = Modifier.fillMaxWidth().testTag("merchant_rule_$index"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rule.normalizedProviderMerchant, fontWeight = FontWeight.SemiBold)
                                Text(
                                    buildString {
                                        append(rule.category)
                                        rule.merchantOverride?.let { append(" · Display: $it") }
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            TextButton(
                                onClick = { onDelete(rule) },
                                enabled = enabled,
                                modifier =
                                    Modifier
                                        .heightIn(min = 48.dp)
                                        .semantics { contentDescription = "Delete rule ${rule.normalizedProviderMerchant}" }
                                        .testTag("delete_merchant_rule_$index"),
                            ) { Text("Delete") }
                        }
                        if (index < rules.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "Deleting a rule does not rewrite historical transactions.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
internal fun DataSheetSectionHeader(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}

@Composable
private fun SimpleFinConnectionStatus(
    simpleFin: SimpleFinUiState,
    modifier: Modifier = Modifier,
) {
    val status =
        when {
            simpleFin.profile == null -> "Not connected"
            simpleFin.profile.isPaused -> "Reconnect required"
            else -> "Connected"
        }
    val statusColor =
        when {
            simpleFin.profile == null -> MaterialTheme.colorScheme.onSurfaceVariant
            simpleFin.profile.isPaused -> LocalFinanceColors.current.expense
            else -> MaterialTheme.colorScheme.secondary
        }
    DataCard(
        modifier =
            modifier
                .testTag("simplefin_connection_status")
                .semantics(mergeDescendants = true) {
                    contentDescription = "SimpleFIN connection status"
                    stateDescription = status
                },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "SimpleFIN",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                status,
                color = statusColor,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
internal fun DataCard(
    modifier: Modifier = Modifier,
    backgroundColor: Color? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors =
            CardDefaults.cardColors(
                containerColor = backgroundColor ?: MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) { content() }
    }
}

@Composable
internal fun StatusLine(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(0.38f),
        )
        Text(
            value,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(0.62f),
            textAlign = TextAlign.End,
        )
    }
}

private fun automaticSyncFrequencyLabel(count: Int): String = "$count ${if (count == 1) "sync" else "syncs"} per day"

internal const val SimpleFinCreateUrl = "https://bridge.simplefin.org/simplefin/create"
