package com.dwk.flowmoney

import android.content.Context
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.ZoneId

private const val SHORTCUT_COUNT = 3

internal data class PennyWidgetSnapshot(
    val budget: BudgetSnapshot,
    /** The app's whole review queue. */
    val reviewCount: Int,
    /** Expense categories offered as Add shortcuts. */
    val shortcuts: List<String>,
) {
    companion object {
        suspend fun load(
            context: Context,
            today: LocalDate = LocalDate.now(),
            zoneId: ZoneId = ZoneId.systemDefault(),
        ): PennyWidgetSnapshot {
            val database = FlowMoneyDatabase.get(context)
            val dao = database.transactionDao()
            val frequent = dao.frequentExpenseCategories(SHORTCUT_COUNT)
            return PennyWidgetSnapshot(
                budget = BudgetAnalytics.load(database, today, zoneId),
                reviewCount = dao.observeUnreviewedCount().first(),
                shortcuts = (frequent + CategoryCatalog.expenseCategories).distinct().take(SHORTCUT_COUNT),
            )
        }
    }
}
