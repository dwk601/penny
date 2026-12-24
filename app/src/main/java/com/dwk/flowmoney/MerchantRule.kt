package com.dwk.flowmoney

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "merchant_rules")
data class MerchantRuleEntity(
    @PrimaryKey val normalizedProviderMerchant: String,
    val category: String,
    val merchantOverride: String?,
) {
    init {
        require(normalizedProviderMerchant.isNotBlank()) { "Merchant rule key must not be blank" }
        require(normalizedProviderMerchant == normalizedProviderMerchantKey(normalizedProviderMerchant)) {
            "Merchant rule key must already be normalized"
        }
        require(category.isNotBlank()) { "Merchant rule category must not be blank" }
    }
}

internal data class TransactionReviewState(
    val id: String,
    val category: String,
    val reviewedAtEpochMillis: Long?,
    val merchantOverride: String?,
)

/** A category suggestion with the signed amount it was shown against. */
data class SeenSuggestion(
    val category: String,
    val cents: Int,
)

/** A row was removed, reviewed, or changed sign after its suggestion was shown; nothing was applied. */
class SuggestionsChangedException : IllegalStateException("Suggestions changed since they were shown")

/** Opaque state needed to undo a bulk review without replacing provider-owned columns. */
class ReviewUndoToken internal constructor(
    internal val transactionStates: List<TransactionReviewState>,
    internal val appliedCategories: Map<String, String>,
    internal val appliedAt: Long,
)

/** Opaque state needed to restore both the origin and the exact prior rule. */
class MerchantRuleUndoToken internal constructor(
    internal val transactionBeforeSave: TransactionEntity,
    internal val transactionAfterSave: TransactionEntity,
    internal val previousRule: MerchantRuleEntity?,
    internal val appliedRule: MerchantRuleEntity,
)

sealed interface MerchantRuleSaveResult {
    data class Applied(
        val rule: MerchantRuleEntity,
        val undoToken: MerchantRuleUndoToken,
    ) : MerchantRuleSaveResult

    data class Conflict(
        val existingRule: MerchantRuleEntity,
        val proposedRule: MerchantRuleEntity,
    ) : MerchantRuleSaveResult
}
