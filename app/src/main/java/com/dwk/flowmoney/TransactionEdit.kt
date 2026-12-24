package com.dwk.flowmoney

/**
 * One editor save: [original] is the row as the editor opened it and [edited] is what the user saved.
 * Only the differences are written, so a sync or review that ran meanwhile keeps its values.
 */
data class TransactionEdit(
    val original: Transaction,
    val edited: Transaction,
    /** True also when the user confirmed the category the row already had. */
    val categoryChosen: Boolean = original.category != edited.category,
) {
    init {
        require(original.id == edited.id) { "An edit must keep the transaction id" }
    }
}

/** The edit cannot be applied to the current row; [message] is shown in the editor. */
class TransactionEditRejectedException(
    override val message: String,
) : IllegalStateException(message)

/** Applies what the user changed. Bank rows reject an amount or date that the bank changed too. */
internal fun TransactionEntity.applying(
    edit: TransactionEdit,
    reviewedAtEpochMillis: Long,
): TransactionEntity {
    val original = edit.original
    val edited = edit.edited
    val synced = source == "simplefin"

    fun <T> bankValue(
        current: T,
        before: T,
        after: T,
    ): T {
        if (after == before) return current
        if (synced && current != before && current != after) {
            throw TransactionEditRejectedException(
                "Your bank changed the amount or date while you were editing. Reopen this transaction to see the new details.",
            )
        }
        return after
    }

    fun <T> userValue(
        current: T,
        before: T,
        after: T,
    ): T = if (after == before) current else after

    return copy(
        occurredAtEpochMillis = bankValue(occurredAtEpochMillis, original.occurredAtEpochMillis, edited.occurredAtEpochMillis),
        cents = bankValue(cents, original.cents, edited.cents),
        merchant = if (synced) merchant else userValue(merchant, original.merchant, edited.merchant),
        merchantOverride = if (synced) userValue(merchantOverride, original.merchantOverride, edited.merchantOverride) else null,
        category = if (edit.categoryChosen) edited.category else category,
        note = userValue(note, original.note, edited.note),
        recurringInterval = userValue(recurringInterval, original.recurringInterval?.name, edited.recurringInterval?.name),
        flowKindOverride =
            if (edited.effectiveFlowKind == original.effectiveFlowKind) {
                flowKindOverride
            } else {
                edited.effectiveFlowKind.takeUnless { it == flowKind }
            },
        reviewedAtEpochMillis =
            this.reviewedAtEpochMillis
                ?: reviewedAtEpochMillis.takeIf { !synced || edited.reviewedAtEpochMillis != original.reviewedAtEpochMillis },
    )
}
