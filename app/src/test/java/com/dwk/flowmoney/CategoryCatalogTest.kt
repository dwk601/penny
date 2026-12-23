package com.dwk.flowmoney

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CategoryCatalogTest {
    @Test fun rankedCategoriesPutFrequentlyUsedRecentCategoriesFirst() {
        val transactions = listOf(
            transaction(id = "1", category = "Travel", occurredAtEpochMillis = 1_000),
            transaction(id = "2", category = "Travel", occurredAtEpochMillis = 2_000),
            transaction(id = "3", category = "Coffee", occurredAtEpochMillis = 5_000),
            transaction(id = "4", category = "Groceries", occurredAtEpochMillis = 4_000),
            transaction(id = "5", category = "Groceries", occurredAtEpochMillis = 6_000),
        )

        val ranked = CategoryCatalog.rankedCategories(transactions, isExpense = true)

        assertThat(ranked.take(3).map { it.label }).containsExactly("Groceries", "Travel", "Coffee").inOrder()
        assertThat(ranked.first().usageCount).isEqualTo(2)
    }

    private fun transaction(
        id: String,
        category: String,
        occurredAtEpochMillis: Long,
        cents: Int = -100,
    ): Transaction {
        return Transaction(
            id = id,
            occurredAtEpochMillis = occurredAtEpochMillis,
            merchant = category,
            category = category,
            note = "",
            cents = cents,
        )
    }
}
