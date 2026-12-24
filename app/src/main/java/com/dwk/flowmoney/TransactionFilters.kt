package com.dwk.flowmoney

import androidx.compose.runtime.saveable.listSaver
import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlin.math.absoluteValue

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

/** Every row's searchable text, built once so that each keystroke only compares strings. */
class TransactionSearchTexts(
    transactions: List<Transaction>,
) {
    private val texts by lazy { transactions.map { it.searchText() } }

    operator fun get(index: Int): String = texts[index]
}

object TransactionFilters {
    fun apply(
        transactions: List<Transaction>,
        filter: TransactionFilter,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        searchTexts: TransactionSearchTexts = TransactionSearchTexts(transactions),
    ): List<Transaction> {
        val instants =
            when (filter.time) {
                TransactionTimeFilter.All -> null
                TransactionTimeFilter.Week -> epochMillisBetween(today.minusDays(6), today.plusDays(1), zoneId)
                TransactionTimeFilter.Month -> YearMonth.from(today).instants(zoneId)
            }
        val month = filter.month?.instants(zoneId)
        val query = filter.where.searchKey()
        val category = filter.category?.toCategoryLabel()
        val city = filter.city?.searchKey()
        val state = filter.state?.searchKey()
        val country = filter.country?.searchKey()
        return transactions.filterIndexed { index, transaction ->
            (instants == null || transaction.occurredAtEpochMillis in instants) &&
                (month == null || transaction.occurredAtEpochMillis in month) &&
                transaction.matchesSource(filter.source) &&
                transaction.matchesType(filter.type) &&
                (category == null || transaction.namedCategoryLabel() == category) &&
                (!filter.uncategorized || transaction.reportingSpendingCategory() == CategoryKey.Uncategorized) &&
                (filter.accountKey == null || transaction.accountKey == filter.accountKey) &&
                (!filter.unreviewedOnly || transaction.isUnreviewed) &&
                (city == null || transaction.locationCity.searchKey() == city) &&
                (state == null || transaction.locationState.searchKey() == state) &&
                (country == null || transaction.locationCountry.searchKey() == country) &&
                (query.isBlank() || query in searchTexts[index])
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

private fun YearMonth.instants(zoneId: ZoneId): LongRange = epochMillisBetween(atDay(1), plusMonths(1).atDay(1), zoneId)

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

/** One field per line, so that a query never matches across two of them. */
private fun Transaction.searchText(): String {
    val category = if (isTransfer) "Transfer" else namedCategoryLabel() ?: CategoryKey.Uncategorized.label
    val absolute = cents.toLong().absoluteValue
    // "+$1,234.50" or "-$1,234.50", and "1234.50" as typed.
    val signedAmount = if (cents > 0) displayAmount() else MoneyFormatter.formatUsd(cents)
    val typedAmount = "${absolute / 100}.${(absolute % 100).toString().padStart(2, '0')}"
    return listOf(
        signedAmount,
        typedAmount,
        category.searchKey(),
        merchant.searchKey(),
        note.searchKey(),
        accountName.searchKey(),
        locationCity.searchKey(),
        locationState.searchKey(),
    ).joinToString("\n")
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
    if (isNullOrBlank()) return ""
    if (all { it in ' '..'~' } && "  " !in this) return trim().lowercase(Locale.US)

    val normalized =
        Normalizer
            .normalize(this, Normalizer.Form.NFD)
            .replace(DIACRITIC_MARKS, "")
    return normalized.trim().lowercase(Locale.US).replace(WHITESPACE, " ")
}

private const val SIMPLEFIN_SOURCE = "simplefin"
