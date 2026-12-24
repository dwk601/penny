package com.dwk.flowmoney

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private enum class SettingsSheet { SyncFrequency, Accounts, MerchantRules, ResetDays, FontLicense }

@Composable
internal fun SettingsScreen(
    state: SettingsState,
    actions: SettingsActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    modifier: Modifier = Modifier,
) {
    val profile = state.simpleFin.profile
    val isBusy = state.operation != null
    // A recount or reselection closes the sheet, so that the message explaining it is not hidden.
    var sheet by rememberSaveable(
        profile?.connectionId,
        profile?.isPaused,
        state.resetDaysRecountRequest,
        state.resetDaysReselectRequest,
    ) { mutableStateOf<SettingsSheet?>(null) }
    var showSyncTimePicker by rememberSaveable(profile?.connectionId, profile?.isPaused) { mutableStateOf(false) }
    var resetDays by rememberSaveable(state.resetDaysReselectRequest) { mutableStateOf<Pair<Long, Long>?>(null) }
    var ruleToDelete by remember { mutableStateOf<MerchantRuleEntity?>(null) }

    // A running data operation keeps Settings open so its result is seen.
    BackHandler(enabled = isBusy) {}

    Column(
        modifier = modifier.padding(contentPadding).imePadding().testTag("settings_screen").fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 632.dp).fillMaxWidth()) {
            PennyScreenHeader("Settings", onBack = actions.back, backEnabled = !isBusy)
            state.operation?.let {
                Text(
                    text = "${it.label}…",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier =
                        Modifier
                            .padding(horizontal = 16.dp)
                            .semantics {
                                liveRegion = LiveRegionMode.Polite
                                stateDescription = it.label
                            }.testTag("data_operation_status"),
                )
            }
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .testTag("settings_list"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.widthIn(max = 632.dp).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            ) {
                AppearanceSettings(state, actions)
                PennySectionHeader("Bank sync")
                BankSync(
                    state = state,
                    actions = actions,
                    onChangeFrequency = { sheet = SettingsSheet.SyncFrequency },
                    onChangeTime = { showSyncTimePicker = true },
                    onShowAccounts = { sheet = SettingsSheet.Accounts },
                )
                GeminiSettings(
                    state = state.gemini,
                    enabled = !isBusy,
                    onSaveKey = actions.gemini.saveKey,
                    onRemoveKey = actions.gemini.removeKey,
                    onLoadModels = actions.gemini.loadModels,
                    onSelectModel = actions.gemini.selectModel,
                    onSwitchBack = actions.gemini.switchBack,
                )
                PennySectionHeader("Merchant rules")
                PennyGroup {
                    PennyRow(
                        title = "Saved rules",
                        supporting = merchantRuleCount(state.merchantRules),
                        onClick = { sheet = SettingsSheet.MerchantRules },
                        trailing = { NextIcon() },
                        testTag = "merchant_rules_card",
                    )
                }
                PennySectionHeader("Your data")
                PennyGroup(Modifier.testTag("local_data_card")) {
                    PennyRow(
                        title = "Import CSV",
                        supporting = "Add transactions from a file",
                        onClick = actions.importCsv,
                        enabled = !isBusy,
                        testTag = "csv_import_button",
                    )
                    PennyRow(
                        title = "Export CSV",
                        supporting = "Save a portable copy",
                        onClick = actions.exportCsv,
                        enabled = !isBusy,
                        testTag = "csv_export_button",
                    )
                    PennyRow(
                        title = "Reset days",
                        supporting = "Remove a range of days from Penny",
                        supportingColor = MaterialTheme.colorScheme.error,
                        onClick = { sheet = SettingsSheet.ResetDays },
                        trailing = { NextIcon() },
                        testTag = "settings_reset_days",
                    )
                }
                PennyGroup(Modifier.padding(top = 16.dp)) {
                    PennyRow(
                        title = "Font license",
                        onClick = { sheet = SettingsSheet.FontLicense },
                        trailing = { NextIcon() },
                        testTag = "settings_font_license",
                    )
                }
            }
        }
    }

    when (sheet) {
        null -> Unit
        SettingsSheet.SyncFrequency ->
            SyncFrequencySheet(
                selected = profile?.automaticSyncsPerDay,
                enabled = !isBusy,
                onSelect = {
                    sheet = null
                    actions.changeSyncsPerDay(it)
                },
                onDismiss = { sheet = null },
            )
        SettingsSheet.Accounts -> AccountsSheet(state.simpleFin.accounts, onDismiss = { sheet = null })
        SettingsSheet.MerchantRules ->
            MerchantRulesSheet(
                rules = state.merchantRules,
                enabled = !isBusy,
                onDelete = { ruleToDelete = it },
                onDismiss = { sheet = null },
            )
        SettingsSheet.ResetDays ->
            PennyBottomSheet(onDismiss = { sheet = null }, title = "Reset days", testTag = "reset_days_sheet") {
                ResetDays(
                    selectedRange =
                        resetDays?.let { (start, end) ->
                            PennyLocalDateRange(LocalDate.ofEpochDay(start), LocalDate.ofEpochDay(end))
                        },
                    onSelectRange = { resetDays = it.startInclusive.toEpochDay() to it.endExclusive.toEpochDay() },
                    operation = state.operation,
                    onCountResetDays = actions.countResetDays,
                    onResetDays = actions.resetDays,
                    clock = state.resetDaysClock,
                    zoneId = state.resetDaysZoneId,
                    rangeResetPending = state.rangeResetPending,
                )
            }
        SettingsSheet.FontLicense -> FontLicenseSheet(onDismiss = { sheet = null })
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
                        // The result is announced in a snackbar, which an open sheet would cover.
                        sheet = null
                        actions.deleteMerchantRule(rule.normalizedProviderMerchant)
                    },
                    enabled = !isBusy,
                    modifier = Modifier.testTag("confirm_delete_merchant_rule"),
                ) { Text("Delete rule", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { ruleToDelete = null }, enabled = !isBusy) { Text("Cancel") }
            },
        )
    }

    if (showSyncTimePicker) {
        val preferredSyncTime = state.simpleFin.preferredSyncTime
        PennyRichTimePickerDialog(
            initialHour = preferredSyncTime?.hour ?: LocalTime.now().hour,
            initialMinute = preferredSyncTime?.minute ?: LocalTime.now().minute,
            onDismiss = { showSyncTimePicker = false },
            onConfirm = { hour, minute ->
                showSyncTimePicker = false
                actions.changeSyncTime(LocalTime.of(hour, minute))
            },
        )
    }
}

@Composable
private fun AppearanceSettings(
    state: SettingsState,
    actions: SettingsActions,
) {
    PennySectionHeader("Theme")
    PennySegmentedControl(
        options = PennyThemeMode.entries.map { it.name },
        selectedIndex = state.themeMode.ordinal,
        onSelect = { actions.chooseTheme(PennyThemeMode.entries[it]) },
        testTag = "settings_theme",
    )
    PennySectionHeader("Widgets")
    PennyGroup {
        PennySwitchRow(
            title = "Hide amounts",
            supporting = "On home screen widgets",
            checked = state.hideWidgetAmounts,
            onCheckedChange = actions.setHideWidgetAmounts,
            testTag = "settings_hide_amounts",
        )
        if (state.canAddWidget) {
            PennyRow(
                title = "Add widget",
                supporting = "To your home screen",
                onClick = actions.addWidget,
                trailing = { NextIcon() },
                testTag = "settings_add_widget",
            )
        }
    }
}

@Composable
private fun NextIcon() {
    // Large text stacks trailing content, where a lone chevron would only add a line.
    if (pennyLargeText()) return
    Icon(PennyIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun BankSync(
    state: SettingsState,
    actions: SettingsActions,
    onChangeFrequency: () -> Unit,
    onChangeTime: () -> Unit,
    onShowAccounts: () -> Unit,
) {
    val profile = state.simpleFin.profile
    val enabled = state.operation == null
    val connection =
        when {
            profile == null -> "Not connected"
            profile.isPaused -> "Reconnect required"
            else -> "Connected"
        }
    val status =
        Modifier.semantics(mergeDescendants = true) { stateDescription = connection }
    when {
        state.simpleFin.isConnectionPending -> {
            PennyStrip(
                title = "Connection pending",
                supporting = "The first sync did not finish",
                modifier = status,
                testTag = "simplefin_connection_status",
            )
            Column(Modifier.testTag("simplefin_pending_card")) {
                Footnote("Your setup token was accepted. Retry without entering another token.")
                PennyButton(
                    "Retry connection",
                    actions.retryConnection,
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    style = PennyButtonStyle.Primary,
                    enabled = enabled,
                    testTag = "simplefin_retry_connection_button",
                )
                PennyButton(
                    "Cancel and start over",
                    actions.cancelPendingConnection,
                    Modifier.fillMaxWidth(),
                    style = PennyButtonStyle.Danger,
                    enabled = enabled,
                    testTag = "simplefin_cancel_pending_button",
                )
            }
        }
        profile == null -> {
            PennyGroup {
                PennyRow(
                    title = connection,
                    supporting = "Sync transactions from your bank with SimpleFIN",
                    modifier = status,
                    testTag = "simplefin_connection_status",
                )
            }
            Column(Modifier.testTag("simplefin_setup_card")) {
                SetupToken(
                    label = "Setup token",
                    action = "Connect",
                    enabled = enabled,
                    onOpenSetup = actions.openSetup,
                    onSubmit = actions.connect,
                )
            }
        }
        profile.isPaused -> {
            PennyStrip(
                title = connection,
                supporting = "Last sync ${profile.lastSuccessfulSyncAtEpochMillis.toSyncTime()}",
                error = true,
                modifier = status,
                testTag = "simplefin_connection_status",
            )
            Column(Modifier.testTag("simplefin_setup_card")) {
                Footnote(
                    "Reconnect to resume bank sync. Your Penny data and CSV tools stay available.",
                    Modifier.testTag("simplefin_reconnect_message"),
                )
                SetupToken(
                    label = "New setup token",
                    action = "Reconnect",
                    enabled = enabled,
                    onOpenSetup = actions.openSetup,
                    onSubmit = actions.connect,
                )
                DisconnectButton(enabled, actions.disconnect)
            }
        }
        else -> {
            val preferredSyncTime = state.simpleFin.preferredSyncTime
            val health = syncHealthUiState(state.simpleFin, state.operation, System.currentTimeMillis()).kind
            val lastSync = profile.lastSuccessfulSyncAtEpochMillis
            val failed = health == SyncHealthKind.Error
            Column(Modifier.testTag("bank_sync_card")) {
                PennyGroup {
                    PennyRow(
                        title =
                            when {
                                health == SyncHealthKind.Syncing -> "Syncing"
                                failed -> "Last sync failed"
                                lastSync == null -> "Not synced yet"
                                else -> "Up to date"
                            },
                        supporting =
                            when {
                                health == SyncHealthKind.Syncing -> "Checking for new transactions"
                                lastSync == null -> "No successful sync so far"
                                failed -> "Last updated ${lastSync.toSyncTime()}. Totals may be behind."
                                else -> "Last updated ${lastSync.toSyncTime()}"
                            },
                        supportingColor =
                            if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = status,
                        trailing = {
                            PennyButton(
                                if (failed) "Retry" else "Sync",
                                actions.syncNow,
                                small = true,
                                enabled = enabled,
                                icon = PennyIcons.Sync,
                                testTag = "simplefin_sync_button",
                            )
                        },
                        testTag = "simplefin_connection_status",
                    )
                    PennyRow(
                        title = "Automatic syncs",
                        supporting = automaticSyncFrequencyLabel(profile.automaticSyncsPerDay),
                        onClick = onChangeFrequency,
                        enabled = enabled,
                        trailing = { NextIcon() },
                        testTag = "simplefin_auto_sync_frequency_action",
                    )
                    PennyRow(
                        title = "Sync time",
                        supporting = preferredSyncTime?.format(TimeFormatter) ?: "Any time",
                        onClick = onChangeTime,
                        enabled = enabled,
                        trailing = {
                            if (preferredSyncTime == null) {
                                NextIcon()
                            } else {
                                PennyButton(
                                    "Clear",
                                    { actions.changeSyncTime(null) },
                                    style = PennyButtonStyle.Text,
                                    small = true,
                                    enabled = enabled,
                                    testTag = "simplefin_sync_time_clear",
                                )
                            }
                        },
                        testTag = "simplefin_sync_time_action",
                    )
                    val accounts = state.simpleFin.accounts.size
                    PennyRow(
                        title = "Accounts",
                        supporting =
                            when (accounts) {
                                0 -> "No accounts synced yet"
                                1 -> "1 account"
                                else -> "$accounts accounts"
                            },
                        onClick = onShowAccounts,
                        trailing = { NextIcon() },
                        testTag = "connected_accounts_card",
                    )
                }
                Footnote(
                    "The first daily sync is scheduled at the sync time; later runs follow the interval. " +
                        "Timing is approximate and cannot guarantee SimpleFIN's 24-request daily limit.",
                )
                DisconnectButton(enabled, actions.disconnect)
            }
        }
    }
}

@Composable
private fun SetupToken(
    label: String,
    action: String,
    enabled: Boolean,
    onOpenSetup: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    // Deliberately not saveable: the token must never reach saved instance state.
    var token by remember { mutableStateOf("") }

    fun submit() {
        val value = token.trim()
        if (value.isNotBlank()) {
            token = ""
            onSubmit(value)
        }
    }
    Footnote("Open SimpleFIN, copy a setup token and paste it below.")
    PennyButton(
        "Open setup",
        onOpenSetup,
        Modifier.padding(vertical = 8.dp),
        small = true,
        enabled = enabled,
    )
    SecretField(
        value = token,
        onValueChange = { token = it },
        label = label,
        enabled = enabled,
        testTag = "simplefin_setup_token",
        trailing = {
            TextButton(onClick = ::submit, enabled = enabled && token.isNotBlank()) { Text(action) }
        },
    )
}

/** A masked field, so that a key or token is never shown or read aloud. */
@Composable
internal fun SecretField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    testTag: String,
    trailing: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = trailing,
        colors = flowTextFieldColors(),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag(testTag),
    )
}

@Composable
private fun DisconnectButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    PennyButton(
        "Disconnect",
        onClick,
        Modifier.fillMaxWidth().padding(top = 4.dp),
        style = PennyButtonStyle.Danger,
        enabled = enabled,
        testTag = "simplefin_disconnect_button",
    )
}

/** The explanation under a group of rows. */
@Composable
internal fun Footnote(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** One choice in a single-selection group of rows. */
@Composable
internal fun SelectableRow(
    selected: Boolean,
    enabled: Boolean,
    first: Boolean,
    last: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(pennyRowShape(interactionSource, first, last))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .selectable(
                    selected = selected,
                    interactionSource = interactionSource,
                    indication = ripple(),
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = onSelect,
                ).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        content()
    }
}

@Composable
private fun SyncFrequencySheet(
    selected: Int?,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    PennyBottomSheet(onDismiss = onDismiss, title = "Automatic syncs", testTag = "simplefin_auto_sync_frequency_menu") {
        PennyGroup(Modifier.selectableGroup()) {
            (1..12).forEach { count ->
                val label = automaticSyncFrequencyLabel(count)
                SelectableRow(
                    selected = count == selected,
                    enabled = enabled,
                    first = false,
                    last = false,
                    onSelect = { onSelect(count) },
                    modifier =
                        Modifier
                            .testTag("simplefin_auto_sync_frequency_option_$count")
                            .semantics { contentDescription = "Set automatic sync frequency to $label" },
                ) { Text(label, style = MaterialTheme.typography.bodyLarge) }
            }
        }
    }
}

@Composable
private fun AccountsSheet(
    accounts: List<SimpleFinAccountEntity>,
    onDismiss: () -> Unit,
) {
    PennyBottomSheet(onDismiss = onDismiss, title = "Accounts", testTag = "accounts_sheet") {
        if (accounts.isEmpty()) {
            Footnote("No accounts synced yet")
        }
        PennyGroup {
            accounts.forEach { account ->
                PennyRow(
                    title = account.name,
                    supporting = account.institutionName ?: account.currency,
                    trailing = { AccountBalance(account) },
                )
            }
        }
    }
}

@Composable
private fun AccountBalance(account: SimpleFinAccountEntity) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(horizontalAlignment = if (pennyLargeText()) Alignment.Start else Alignment.End) {
        account.balanceAmount?.let {
            Text(MoneyFormatter.formatUsd(MoneyFormatter.parseAmountToCents(it)), style = MaterialTheme.typography.titleMedium)
        }
        account.availableBalanceAmount?.takeIf { it != account.balanceAmount }?.let {
            Text(
                "Available ${MoneyFormatter.formatUsd(MoneyFormatter.parseAmountToCents(it))}",
                color = secondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        account.balanceDateEpochSeconds?.let { seconds ->
            val date = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDateTime()
            Text("as of ${date.format(ListDateFormatter)}", color = secondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun MerchantRulesSheet(
    rules: List<MerchantRuleEntity>?,
    enabled: Boolean,
    onDelete: (MerchantRuleEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    PennyBottomSheet(onDismiss = onDismiss, title = "Merchant rules", testTag = "merchant_rules_sheet") {
        if (rules.isNullOrEmpty()) {
            Footnote(merchantRuleCount(rules))
        }
        PennyGroup {
            rules.orEmpty().forEachIndexed { index, rule ->
                PennyRow(
                    title = rule.normalizedProviderMerchant,
                    supporting = rule.category + rule.merchantOverride?.let { ", shown as $it" }.orEmpty(),
                    trailing = {
                        PennyIconButton(
                            PennyIcons.Delete,
                            "Delete rule ${rule.normalizedProviderMerchant}",
                            { onDelete(rule) },
                            enabled = enabled,
                            testTag = "delete_merchant_rule_$index",
                        )
                    },
                    testTag = "merchant_rule_$index",
                )
            }
        }
        Footnote("Deleting a rule does not rewrite historical transactions.")
    }
}

@Composable
private fun FontLicenseSheet(onDismiss: () -> Unit) {
    val assets = LocalContext.current.assets
    val text =
        remember(assets) {
            listOf("RobotoFlex-SOURCE.txt", "RobotoFlex-OFL.txt").joinToString("\n\n") { name ->
                assets.open("licenses/$name").bufferedReader().use { it.readText() }
            }
        }
    PennyBottomSheet(onDismiss = onDismiss, title = "Font license", testTag = "font_license_sheet") {
        Text(text, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall)
    }
}

private fun merchantRuleCount(rules: List<MerchantRuleEntity>?): String =
    when (rules?.size) {
        null -> "Loading saved rules…"
        0 -> "No saved merchant rules"
        1 -> "1 rule"
        else -> "${rules.size} rules"
    }

private fun automaticSyncFrequencyLabel(count: Int): String = "$count ${if (count == 1) "sync" else "syncs"} per day"

internal const val SimpleFinCreateUrl = "https://bridge.simplefin.org/simplefin/create"
