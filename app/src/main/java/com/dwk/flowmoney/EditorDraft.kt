package com.dwk.flowmoney

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlin.math.absoluteValue

internal data class EditorDraft(
    val id: String?,
    val occurredAtEpochMillis: Long,
    val merchant: String,
    val amount: String,
    val isExpense: Boolean,
    val category: String,
    val note: String,
    val recurringIntervalName: String,
    val source: String,
    val accountKey: String?,
    val accountName: String?,
    val reviewedAtEpochMillis: Long?,
    val providerDescription: String?,
    val merchantOverride: String?,
    val providerMerchant: String?,
    val flowKind: FlowKind,
    val flowKindOverride: FlowKind?,
    val transactedAtEpochMillis: Long? = null,
    /** The stored category of an unreviewed bank row, kept when it is saved without a choice. */
    val pendingCategory: String? = null,
) {
    val effectiveFlowKind: FlowKind
        get() = flowKindOverride ?: flowKind
}

internal val EditorDraftSaver =
    androidx.compose.runtime.saveable.listSaver<EditorDraft, Any>(
        save = { draft -> saveEditorDraft(draft) },
        restore = ::restoreEditorDraft,
    )

internal fun saveEditorDraft(draft: EditorDraft): List<Any> =
    listOf(
        draft.id.orEmpty(),
        draft.occurredAtEpochMillis,
        draft.merchant,
        draft.amount,
        draft.isExpense,
        draft.category,
        draft.note,
        draft.recurringIntervalName,
        draft.source,
        draft.accountKey.orEmpty(),
        draft.accountName.orEmpty(),
        draft.reviewedAtEpochMillis ?: Long.MIN_VALUE,
        draft.providerDescription != null,
        draft.providerDescription.orEmpty(),
        draft.merchantOverride != null,
        draft.merchantOverride.orEmpty(),
        draft.providerMerchant != null,
        draft.providerMerchant.orEmpty(),
        draft.flowKind.name,
        draft.flowKindOverride?.name.orEmpty(),
        draft.transactedAtEpochMillis ?: Long.MIN_VALUE,
    ) + listOfNotNull(draft.pendingCategory)

/** Size-checked restoration keeps process state written by older app versions valid. */
internal fun restoreEditorDraft(values: List<Any>): EditorDraft {
    val fallback = newEditorDraft()
    val source = values.getOrNull(8) as? String ?: fallback.source
    val merchant = values.getOrNull(2) as? String ?: fallback.merchant
    val providerDescriptionPresent = values.getOrNull(12) as? Boolean ?: false
    val merchantOverridePresent = values.getOrNull(14) as? Boolean ?: false
    val providerMerchantPresent = values.getOrNull(16) as? Boolean ?: false
    return EditorDraft(
        id = (values.getOrNull(0) as? String)?.ifBlank { null },
        occurredAtEpochMillis = values.getOrNull(1) as? Long ?: fallback.occurredAtEpochMillis,
        merchant = merchant,
        amount = values.getOrNull(3) as? String ?: fallback.amount,
        isExpense = values.getOrNull(4) as? Boolean ?: fallback.isExpense,
        category = values.getOrNull(5) as? String ?: fallback.category,
        note = values.getOrNull(6) as? String ?: fallback.note,
        recurringIntervalName = values.getOrNull(7) as? String ?: fallback.recurringIntervalName,
        source = source,
        accountKey = (values.getOrNull(9) as? String)?.ifBlank { null },
        accountName = (values.getOrNull(10) as? String)?.ifBlank { null },
        reviewedAtEpochMillis =
            (values.getOrNull(11) as? Long)
                ?.takeUnless { it == Long.MIN_VALUE },
        providerDescription =
            (values.getOrNull(13) as? String)
                ?.takeIf { providerDescriptionPresent },
        merchantOverride =
            (values.getOrNull(15) as? String)
                ?.takeIf { merchantOverridePresent },
        providerMerchant =
            (values.getOrNull(17) as? String)
                ?.takeIf { providerMerchantPresent }
                ?: merchant.takeIf { source == "simplefin" && values.size <= 11 },
        flowKind =
            (values.getOrNull(18) as? String)
                ?.let { saved -> FlowKind.entries.firstOrNull { it.name == saved } }
                ?: fallback.flowKind,
        flowKindOverride =
            (values.getOrNull(19) as? String)
                ?.let { saved -> FlowKind.entries.firstOrNull { it.name == saved } },
        transactedAtEpochMillis =
            (values.getOrNull(20) as? Long)?.takeUnless { it == Long.MIN_VALUE },
        pendingCategory = (values.getOrNull(21) as? String)?.ifBlank { null },
    )
}

internal fun newEditorDraft(): EditorDraft =
    EditorDraft(
        id = null,
        occurredAtEpochMillis = LocalDateTime.now().toEpochMillis(),
        merchant = "",
        amount = "",
        isExpense = true,
        category = CategoryCatalog.categoriesFor(true).first(),
        note = "",
        recurringIntervalName = "",
        source = "local",
        accountKey = null,
        accountName = null,
        reviewedAtEpochMillis = null,
        providerDescription = null,
        merchantOverride = null,
        providerMerchant = null,
        flowKind = FlowKind.NORMAL,
        flowKindOverride = null,
        transactedAtEpochMillis = null,
    )

internal fun widgetQuickAddDraft(suggestionHistory: TransactionSuggestionHistory): EditorDraft {
    val learnedExpenseCategory = suggestionHistory.expenseCategories.firstOrNull { it.isUsed }?.label
    return newEditorDraft().copy(
        merchant = "",
        amount = "",
        isExpense = true,
        category = learnedExpenseCategory ?: CategoryCatalog.categoriesFor(isExpense = true).first(),
    )
}

internal fun Transaction.toEditorDraft() =
    EditorDraft(
        id = id,
        occurredAtEpochMillis = occurredAtEpochMillis,
        merchant = merchant,
        amount = MoneyFormatter.formatAmountText(cents),
        isExpense = cents < 0,
        category = category,
        note = note,
        recurringIntervalName = recurringInterval?.name.orEmpty(),
        source = source,
        accountKey = accountKey,
        accountName = accountName,
        reviewedAtEpochMillis = reviewedAtEpochMillis,
        providerDescription = providerDescription,
        merchantOverride = merchantOverride,
        providerMerchant = providerMerchant,
        flowKind = flowKind,
        flowKindOverride = flowKindOverride,
        transactedAtEpochMillis = transactedAtEpochMillis,
    )

/** An unreviewed bank row opens with no category chosen, and may be saved that way to stay in Review. */
internal fun EditorDraft.awaitingCategory(): EditorDraft =
    if (source == "simplefin" && reviewedAtEpochMillis == null && effectiveFlowKind == FlowKind.NORMAL) {
        copy(category = "", pendingCategory = category)
    } else {
        this
    }

internal fun EditorDraft.prepareForEditorSave(
    candidateId: String,
    nowEpochMillis: Long = System.currentTimeMillis(),
): EditorDraft =
    copy(
        id = candidateId,
        reviewedAtEpochMillis =
            if (id != null && source == "simplefin" && (category.isNotBlank() || effectiveFlowKind == FlowKind.TRANSFER)) {
                reviewedAtEpochMillis ?: nowEpochMillis
            } else {
                reviewedAtEpochMillis
            },
    )

/** The save of an existing row that the editor opened as [original]. */
internal fun EditorDraft.editOf(original: EditorDraft): TransactionEdit =
    TransactionEdit(
        original = original.toTransaction(),
        edited = toTransaction(),
        categoryChosen = category != original.category || pendingCategory != original.pendingCategory,
    )

internal fun EditorDraft.toTransaction(): Transaction {
    val parsedAmount = MoneyFormatter.parseAmountToCents(amount).absoluteValue
    val savedCategory =
        category.ifBlank { pendingCategory ?: if (effectiveFlowKind == FlowKind.TRANSFER) "Transfer" else "" }
    val effectiveMerchant = merchant.trim().ifBlank { savedCategory }
    val rawProviderMerchant = providerMerchant ?: effectiveMerchant
    val originalEffectiveMerchant = merchantOverride ?: rawProviderMerchant
    val updatedOverride =
        if (source != "simplefin") {
            null
        } else if (effectiveMerchant == originalEffectiveMerchant) {
            merchantOverride
        } else {
            effectiveMerchant.takeUnless { it == rawProviderMerchant }
        }
    return Transaction(
        id = id ?: UUID.randomUUID().toString(),
        occurredAtEpochMillis = occurredAtEpochMillis,
        merchant = effectiveMerchant,
        category = savedCategory,
        note = note.trim(),
        cents = TransactionSuggestions.signedCents(parsedAmount, isExpense),
        recurringInterval = recurringIntervalName.toRecurrenceIntervalOrNull(),
        source = source,
        accountKey = accountKey,
        accountName = accountName,
        reviewedAtEpochMillis = reviewedAtEpochMillis,
        providerDescription = providerDescription,
        merchantOverride = updatedOverride,
        providerMerchant = rawProviderMerchant.takeIf { source == "simplefin" },
        flowKind = flowKind,
        flowKindOverride = flowKindOverride,
        transactedAtEpochMillis = transactedAtEpochMillis,
    )
}

internal fun EditorDraft.occurredAtDateTime(): LocalDateTime =
    Instant
        .ofEpochMilli(occurredAtEpochMillis)
        .atZone(ZoneId.systemDefault())
        .toLocalDateTime()

internal fun LocalDateTime.toEpochMillis(): Long = atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
