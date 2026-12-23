package com.dwk.flowmoney

import androidx.compose.runtime.saveable.listSaver
import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

private val DIACRITIC_MARKS = Regex("\\p{Mn}+")
private val WHITESPACE = Regex("\\s+")

enum class TransactionTimeFilter(
    val label: String,
) {
    All("All"),
    Week("Week"),
    Month("Month"),
}

enum class TransactionTypeFilter(
    val label: String,
) {
    All("All"),
    Expense("Expenses"),
    Income("Income"),
}

enum class TransactionSourceFilter(
    val label: String,
) {
    All("All"),
    Synced("Synced"),
    Manual("Manual"),
}

data class TransactionFilter(
    val time: TransactionTimeFilter = TransactionTimeFilter.All,
    val category: String? = null,
    val where: String = "",
    val source: TransactionSourceFilter = TransactionSourceFilter.All,
    val accountKey: String? = null,
    val unreviewedOnly: Boolean = false,
    val city: String? = null,
    val state: String? = null,
    val country: String? = null,
    val type: TransactionTypeFilter = TransactionTypeFilter.All,
    val month: YearMonth? = null,
    /** Unreviewed synced spending, as reported; [category] never matches those rows. */
    val uncategorized: Boolean = false,
) {
    internal companion object {
        val Saver =
            listSaver<TransactionFilter, String?>(
                save = {
                    listOf(it.time.name, it.category, it.where, it.source.name, it.accountKey,
                        it.unreviewedOnly.toString(), it.city, it.state, it.country, it.type.name,
                        it.month?.toString(), it.uncategorized.toString())
                },
                restore = {
                    TransactionFilter(
                        time = TransactionTimeFilter.valueOf(checkNotNull(it[0])),
                        category = it[1],
                        where = it[2].orEmpty(),
                        source = TransactionSourceFilter.valueOf(checkNotNull(it[3])),
                        accountKey = it[4],
                        unreviewedOnly = it[5].toBoolean(),
                        city = it[6],
                        state = it[7],
                        country = it[8],
                        type = TransactionTypeFilter.valueOf(checkNotNull(it[9])),
                        month = it[10]?.let(YearMonth::parse),
                        uncategorized = it[11].toBoolean(),
                    )
                },
            )
    }
}

data class TransactionAccountOption(
    val accountKey: String,
    val accountName: String,
    val institutionName: String?,
    val label: String,
)

data class TransactionCityOption(
    val city: String,
    val state: String?,
    val country: String?,
    val label: String,
)

enum class TransactionViewMode(
    val label: String,
) {
    List("List"),
    Map("Map"),
}

object TransactionFilters {
    fun apply(
        transactions: List<Transaction>,
        filter: TransactionFilter,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<Transaction> {
        val query = filter.where.searchKey()
        val category = filter.category?.toCategoryLabel()
        val city = filter.city?.searchKey()
        val state = filter.state?.searchKey()
        val country = filter.country?.searchKey()
        return transactions.filter { transaction ->
            transaction.matchesTime(filter.time, today, zoneId) &&
                (filter.month == null || YearMonth.from(transaction.localDate(zoneId)) == filter.month) &&
                transaction.matchesSource(filter.source) &&
                transaction.matchesType(filter.type) &&
                (category == null || transaction.namedCategoryLabel() == category) &&
                (!filter.uncategorized || transaction.reportingSpendingCategory() == CategoryKey.Uncategorized) &&
                (filter.accountKey == null || transaction.accountKey == filter.accountKey) &&
                (!filter.unreviewedOnly || transaction.isUnreviewed) &&
                (city == null || transaction.locationCity.searchKey() == city) &&
                (state == null || transaction.locationState.searchKey() == state) &&
                (country == null || transaction.locationCountry.searchKey() == country) &&
                (query.isBlank() || transaction.matchesWhere(query))
        }
    }

    fun categories(transactions: List<Transaction>): List<String> =
        transactions.mapNotNull { it.namedCategoryLabel() }.distinct()

    /** [categories], most used first. */
    fun rankedCategories(transactions: List<Transaction>): List<String> {
        val uses = transactions.groupBy { it.namedCategoryLabel() }
        return categories(transactions).sortedWith(
            compareByDescending<String> { uses.getValue(it).size }
                .thenByDescending { label -> uses.getValue(label).maxOf { it.occurredAtEpochMillis } },
        )
    }

    fun accountOptions(simpleFinAccounts: List<SimpleFinAccountEntity>): List<TransactionAccountOption> =
        accountOptionsFrom(
            simpleFinAccounts.distinctBy { it.accountId }.map { account ->
                AccountOptionData(
                    accountKey = account.accountId,
                    accountName = account.name.accountNameOr(account.accountId),
                    institutionName = account.institutionName.cleanedOrNull(),
                )
            },
        )

    fun cityOptions(transactions: List<Transaction>): List<TransactionCityOption> {
        val places =
            transactions.mapNotNull { transaction ->
                val city = transaction.locationCity.cleanedOrNull() ?: return@mapNotNull null
                CityPlace(
                    city = city,
                    state = transaction.locationState.cleanedOrNull(),
                    country = transaction.locationCountry.cleanedOrNull(),
                )
            }.distinctBy { Triple(it.city.searchKey(), it.state.searchKey(), it.country.searchKey()) }
        val cityNameCounts = places.groupingBy { it.city.searchKey() }.eachCount()
        return places.map { place ->
            val duplicateName = cityNameCounts.getValue(place.city.searchKey()) > 1
            TransactionCityOption(
                city = place.city,
                state = place.state,
                country = place.country,
                label =
                    if (duplicateName) {
                        listOfNotNull(place.city, place.state, place.country).joinToString(", ")
                    } else {
                        place.city
                    },
            )
        }
    }

    fun stateOptions(transactions: List<Transaction>): List<String> =
        transactions.mapNotNull { it.locationState.cleanedOrNull() }.distinctBy { it.searchKey() }

    fun countryOptions(transactions: List<Transaction>): List<String> =
        transactions.mapNotNull { it.locationCountry.cleanedOrNull() }.distinctBy { it.searchKey() }
}

private fun Transaction.matchesTime(
    filter: TransactionTimeFilter,
    today: LocalDate,
    zoneId: ZoneId,
): Boolean {
    val date = localDate(zoneId)
    return when (filter) {
        TransactionTimeFilter.All -> true
        TransactionTimeFilter.Week -> !date.isBefore(today.minusDays(6)) && !date.isAfter(today)
        TransactionTimeFilter.Month -> date.year == today.year && date.month == today.month
    }
}

private fun Transaction.matchesType(filter: TransactionTypeFilter): Boolean =
    when (filter) {
        TransactionTypeFilter.All -> true
        TransactionTypeFilter.Expense -> cents < 0
        TransactionTypeFilter.Income -> cents > 0
    }

private fun Transaction.matchesSource(filter: TransactionSourceFilter): Boolean =
    when (filter) {
        TransactionSourceFilter.All -> true
        TransactionSourceFilter.Synced -> source == SIMPLEFIN_SOURCE
        TransactionSourceFilter.Manual -> source != SIMPLEFIN_SOURCE
    }

/** Null for unreviewed spending, which reports as [CategoryKey.Uncategorized] instead. */
private fun Transaction.namedCategoryLabel(): String? =
    storedCategoryLabel().takeIf { reportingSpendingCategory() != CategoryKey.Uncategorized }

private fun Transaction.matchesWhere(query: String): Boolean =
    matchesAmount(query) ||
        (if (effectiveFlowKind == FlowKind.TRANSFER) "Transfer" else namedCategoryLabel() ?: CategoryKey.Uncategorized.label)
            .searchKey().contains(query) ||
        merchant.searchKey().contains(query) ||
        note.searchKey().contains(query) ||
        accountName.orEmpty().searchKey().contains(query) ||
        locationCity.searchKey().contains(query) ||
        locationState.searchKey().contains(query)

/** Matches "$1,234.50" as displayed and "1234.50" as typed. */
private fun Transaction.matchesAmount(query: String): Boolean {
    val absolute = kotlin.math.abs(cents.toLong())
    val typed = "${absolute / 100}.${(absolute % 100).toString().padStart(2, '0')}"
    return MoneyFormatter.formatUsd(cents).lowercase(Locale.US).contains(query) || typed.contains(query)
}

private data class AccountOptionData(
    val accountKey: String,
    val accountName: String,
    val institutionName: String?,
)

private data class CityPlace(
    val city: String,
    val state: String?,
    val country: String?,
)

private fun accountOptionsFrom(options: List<AccountOptionData>): List<TransactionAccountOption> {
    val accountNameCounts = options.groupingBy { it.accountName.searchKey() }.eachCount()
    return options.map { option ->
        val hasDuplicateName = accountNameCounts.getValue(option.accountName.searchKey()) > 1
        TransactionAccountOption(
            accountKey = option.accountKey,
            accountName = option.accountName,
            institutionName = option.institutionName,
            label =
                if (hasDuplicateName && option.institutionName != null) {
                    "${option.accountName} (${option.institutionName})"
                } else {
                    option.accountName
                },
        )
    }
}

private fun String?.accountNameOr(fallback: String): String = cleanedOrNull() ?: fallback

private fun String?.cleanedOrNull(): String? = this?.trim()?.takeIf { it.isNotBlank() }

private fun String?.searchKey(): String {
    if (this == null) return ""

    val normalized =
        Normalizer
            .normalize(this, Normalizer.Form.NFD)
            .replace(DIACRITIC_MARKS, "")
    return normalized.trim().lowercase(Locale.US).replace(WHITESPACE, " ")
}

private const val SIMPLEFIN_SOURCE = "simplefin"
