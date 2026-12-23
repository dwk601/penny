package com.dwk.flowmoney

data class CategoryOption(
    val label: String,
    val usageCount: Int,
    val lastUsedEpochMillis: Long?,
) {
    val isUsed: Boolean = usageCount > 0
}

object CategoryCatalog {
    val expenseCategories = listOf(
        "Food",
        "Groceries",
        "Restaurants",
        "Coffee",
        "Transit",
        "Gas",
        "Ride share",
        "Car",
        "Parking",
        "Rent",
        "Mortgage",
        "Utilities",
        "Phone",
        "Internet",
        "Insurance",
        "Healthcare",
        "Pharmacy",
        "Fitness",
        "Shopping",
        "Clothing",
        "Home",
        "Pets",
        "Kids",
        "Entertainment",
        "Travel",
        "Subscriptions",
        "Education",
        "Gifts",
        "Charity",
        "Taxes",
        "Fees",
        "Debt",
        "Other",
    )

    val incomeCategories = listOf(
        "Salary",
        "Bonus",
        "Freelance",
        "Business",
        "Interest",
        "Dividends",
        "Investments",
        "Rental",
        "Refund",
        "Reimbursement",
        "Transfer",
        "Gift",
        "Sale",
        "Other",
    )

    fun categoriesFor(isExpense: Boolean): List<String> {
        return if (isExpense) expenseCategories else incomeCategories
    }

    fun rankedCategories(
        transactions: List<Transaction>,
        isExpense: Boolean,
    ): List<CategoryOption> {
        val baseCategories = categoriesFor(isExpense)
        val baseOrder = baseCategories.withIndex().associate { (index, category) -> category to index }
        val labels = LinkedHashSet(baseCategories)

        val usageByLabel = mutableMapOf<String, CategoryUsage>()
        transactions
            .asSequence()
            .filter { transaction -> if (isExpense) transaction.cents < 0 else transaction.cents > 0 }
            .forEach { transaction ->
                val label = transaction.storedCategoryLabel()
                labels.add(label)
                if (
                    transaction.category.isNotBlank() &&
                    transaction.effectiveFlowKind == FlowKind.NORMAL &&
                    !transaction.isUnreviewed
                ) {
                    usageByLabel.getOrPut(label) { CategoryUsage() }.record(transaction.occurredAtEpochMillis)
                }
            }

        return labels.map { label ->
            val usage = usageByLabel[label]
            CategoryOption(
                label = label,
                usageCount = usage?.count ?: 0,
                lastUsedEpochMillis = usage?.lastUsedEpochMillis,
            )
        }.sortedWith(
            compareByDescending<CategoryOption> { it.isUsed }
                .thenByDescending { it.usageCount }
                .thenByDescending { it.lastUsedEpochMillis ?: Long.MIN_VALUE }
                .thenBy { baseOrder[it.label] ?: Int.MAX_VALUE }
                .thenBy { it.label },
        )
    }

    private data class CategoryUsage(
        var count: Int = 0,
        var lastUsedEpochMillis: Long = Long.MIN_VALUE,
    ) {
        fun record(occurredAtEpochMillis: Long) {
            count += 1
            if (occurredAtEpochMillis > lastUsedEpochMillis) {
                lastUsedEpochMillis = occurredAtEpochMillis
            }
        }
    }
}
