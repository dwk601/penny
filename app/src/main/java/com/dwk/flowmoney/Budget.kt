package com.dwk.flowmoney

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

internal const val MAX_BUDGET_LIMIT_CENTS = 99_999_999_999L

enum class BudgetScope {
    OVERALL,
    CATEGORY,
}

@Entity(tableName = "budget_limits", primaryKeys = ["scope", "category"])
data class BudgetLimitEntity(
    val scope: BudgetScope,
    /** Reporting category label; empty for [BudgetScope.OVERALL]. */
    val category: String,
    val limitCents: Long,
)

sealed interface BudgetTarget {
    data object Overall : BudgetTarget

    data class Category(val name: String) : BudgetTarget {
        init {
            require(name.isNotBlank()) { "Category must not be blank" }
        }
    }
}

private val BudgetTarget.scope: BudgetScope
    get() = if (this is BudgetTarget.Category) BudgetScope.CATEGORY else BudgetScope.OVERALL

/** Unique per target: a category label is never empty. */
internal val BudgetTarget.category: String
    get() = if (this is BudgetTarget.Category) name.toCategoryLabel() else ""

class BudgetUndoToken internal constructor(
    internal val target: BudgetTarget,
    internal val previousCents: Long?,
    internal val appliedCents: Long?,
)

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budget_limits ORDER BY scope, category")
    fun observeLimits(): Flow<List<BudgetLimitEntity>>

    @Query("SELECT * FROM budget_limits ORDER BY scope, category")
    suspend fun limits(): List<BudgetLimitEntity>

    @Query("SELECT limitCents FROM budget_limits WHERE scope = :scope AND category = :category")
    suspend fun limitCents(scope: BudgetScope, category: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putLimit(limit: BudgetLimitEntity)

    @Query("DELETE FROM budget_limits WHERE scope = :scope AND category = :category")
    suspend fun deleteLimit(scope: BudgetScope, category: String)

    @Query("SELECT MIN(occurredAtEpochMillis) FROM transactions")
    suspend fun earliestTransactionEpochMillis(): Long?

    /** Sets the limit, or removes it when [limitCents] is null. */
    @Transaction
    suspend fun changeLimit(target: BudgetTarget, limitCents: Long?): BudgetUndoToken {
        require(limitCents == null || limitCents in 1..MAX_BUDGET_LIMIT_CENTS) { "Budget limit is out of range" }
        val previous = limitCents(target.scope, target.category)
        writeLimit(target, limitCents)
        return BudgetUndoToken(target, previous, limitCents)
    }

    /** The caller must reject superseded tokens: this only sees that the stored value still matches. */
    @Transaction
    suspend fun restoreLimit(token: BudgetUndoToken) {
        check(limitCents(token.target.scope, token.target.category) == token.appliedCents) {
            "Budget limit changed since it was saved"
        }
        writeLimit(token.target, token.previousCents)
    }

    private suspend fun writeLimit(target: BudgetTarget, limitCents: Long?) {
        if (limitCents == null) {
            deleteLimit(target.scope, target.category)
        } else {
            putLimit(BudgetLimitEntity(target.scope, target.category, limitCents))
        }
    }
}
