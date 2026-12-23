package com.dwk.flowmoney

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class ChartRangeMode(
    val label: String,
    val months: Long,
) {
    Week("Week", 0),
    Month("1 month", 1),
    Quarter("3 months", 3),
    HalfYear("6 months", 6),
}

data class DashboardDateRange(
    val startInclusive: LocalDate,
    val endExclusive: LocalDate,
    val label: String,
)

/**
 * Selected-range reporting totals.
 *
 * Spending, income, and [transactionCount] include only transactions whose
 * [Transaction.effectiveFlowKind] is [FlowKind.NORMAL]. [transferCents] is the sum of the
 * absolute value of every effective transfer in the range, so two matched transfer legs each
 * contribute their own magnitude. It is disclosure-only and defaults to zero for existing callers.
 */
data class DashboardMetrics(
    val spentCents: Long,
    val incomeCents: Long,
    val transactionCount: Int,
    val transferCents: Long = 0,
) {
    val netCents: Long = incomeCents - spentCents
}

data class DailySpend(
    val date: LocalDate,
    val cents: Long,
)

data class SpendBucket(
    val key: String,
    val label: String,
    val startInclusive: LocalDate,
    val endExclusive: LocalDate,
    val cents: Long,
)

/** Reporting identity of a category; [Uncategorized] never collides with a stored label. */
sealed interface CategoryKey {
    val label: String

    data class Named(override val label: String) : CategoryKey

    data object Uncategorized : CategoryKey {
        override val label = "Uncategorized"
    }
}

data class CategoryTotal(
    val category: CategoryKey,
    val cents: Long,
)

/**
 * Optional correction workload for selected-range, unreviewed normal expenses.
 *
 * These transactions are already included in dashboard spending and grouped under
 * [CategoryKey.Uncategorized] in category totals; review is not required for reporting. [transactionCount] counts negative
 * transactions where [Transaction.isUnreviewed] is true and [Transaction.effectiveFlowKind] is
 * [FlowKind.NORMAL]. [spentCents] is their positive spending total. Income, zero-value
 * transactions, and effective transfers do not contribute to either value.
 */
data class UnreviewedSpendingSummary(
    val spentCents: Long,
    val transactionCount: Int,
)

object DashboardAnalytics {
    fun rangeFor(
        mode: ChartRangeMode,
        selectedMonth: YearMonth,
        today: LocalDate = LocalDate.now(),
    ): DashboardDateRange =
        when (mode) {
            ChartRangeMode.Week -> {
                DashboardDateRange(
                    startInclusive = today.minusDays(6),
                    endExclusive = today.plusDays(1),
                    label = "Last 7 days",
                )
            }

            ChartRangeMode.Month, ChartRangeMode.Quarter, ChartRangeMode.HalfYear -> {
                val start = selectedMonth.minusMonths(mode.months - 1)
                val prefix = if (start == selectedMonth) "" else "${start.month.displayName()} ${start.year} – "
                DashboardDateRange(
                    startInclusive = start.atDay(1),
                    endExclusive = selectedMonth.plusMonths(1).atDay(1),
                    label = "$prefix${selectedMonth.month.displayName()} ${selectedMonth.year}",
                )
            }
        }

    /** Names what [month] is compared with: the same elapsed days of the month before, or all of it. */
    fun comparisonLabel(
        month: YearMonth,
        today: LocalDate = LocalDate.now(),
    ): String {
        val previous = month.minusMonths(1)
        val year = if (previous.year == today.year) "" else " ${previous.year}"
        if (month != YearMonth.from(today)) return previous.month.displayName() + year
        val last = minOf(today.dayOfMonth, previous.lengthOfMonth())
        return "${previous.month.getDisplayName(java.time.format.TextStyle.SHORT, Locale.US)} 1–$last$year"
    }

    fun metrics(transactions: List<Transaction>): DashboardMetrics {
        var spent = 0L
        var income = 0L
        var transfers = 0L
        var transactionCount = 0
        transactions.forEach { transaction ->
            if (transaction.effectiveFlowKind == FlowKind.TRANSFER) {
                transfers += kotlin.math.abs(transaction.cents.toLong())
            } else {
                transactionCount += 1
                when {
                    transaction.cents < 0 -> spent -= transaction.cents.toLong()
                    transaction.cents > 0 -> income += transaction.cents.toLong()
                }
            }
        }
        return DashboardMetrics(
            spentCents = spent,
            incomeCents = income,
            transactionCount = transactionCount,
            transferCents = transfers,
        )
    }

    fun spendBuckets(
        dailySpending: List<DailySpend>,
        mode: ChartRangeMode,
        range: DashboardDateRange,
    ): List<SpendBucket> =
        when (mode) {
            ChartRangeMode.Week ->
                dailySpending.map { day ->
                    SpendBucket(
                        key = day.date.toString(),
                        label = day.date.format(WeekBucketLabelFormatter),
                        startInclusive = day.date,
                        endExclusive = minOf(day.date.plusDays(1), range.endExclusive),
                        cents = day.cents,
                    )
                }

            ChartRangeMode.Quarter, ChartRangeMode.HalfYear ->
                dailySpending.groupBy { YearMonth.from(it.date) }.map { (month, days) ->
                    SpendBucket(
                        key = month.toString(),
                        label = "${month.month.displayName()} ${month.year}",
                        startInclusive = month.atDay(1),
                        endExclusive = month.plusMonths(1).atDay(1),
                        cents = days.sumOf { it.cents },
                    )
                }

            ChartRangeMode.Month ->
                dailySpending.chunked(7).map { chunk ->
                    val start = chunk.first().date
                    val endInclusive = chunk.last().date
                    val label =
                        if (chunk.size == 1) {
                            start.format(MonthDayLabelFormatter)
                        } else {
                            "${start.format(MonthDayLabelFormatter)}–${endInclusive.dayOfMonth}"
                        }
                    SpendBucket(
                        key = start.toString(),
                        label = label,
                        startInclusive = start,
                        endExclusive = minOf(endInclusive.plusDays(1), range.endExclusive),
                        cents = chunk.sumOf { it.cents },
                    )
                }
        }

    fun dailySpending(
        transactions: List<Transaction>,
        range: DashboardDateRange,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<DailySpend> {
        val spendingByDay = mutableMapOf<LocalDate, Long>()
        transactions.forEach { transaction ->
            if (transaction.reportingSpendingCategory() != null) {
                val date = transaction.localDate(zoneId)
                spendingByDay[date] = (spendingByDay[date] ?: 0L) - transaction.cents.toLong()
            }
        }

        return generateSequence(range.startInclusive) { date ->
            date.plusDays(1).takeIf { it.isBefore(range.endExclusive) }
        }.map { date ->
            DailySpend(date = date, cents = spendingByDay[date] ?: 0L)
        }.toList()
    }

    fun categoryTotals(
        transactions: List<Transaction>,
        limit: Int = 4,
    ): List<CategoryTotal> {
        val totals = mutableMapOf<CategoryKey, Long>()
        transactions.forEach { transaction ->
            transaction.reportingSpendingCategory()?.let { category ->
                totals[category] = (totals[category] ?: 0L) - transaction.cents.toLong()
            }
        }
        return totals
            .map { (category, cents) -> CategoryTotal(category = category, cents = cents) }
            .sortedByDescending { it.cents }
            .take(limit)
    }

    fun unreviewedSpendingSummary(transactions: List<Transaction>): UnreviewedSpendingSummary {
        var spent = 0L
        var count = 0
        transactions.forEach { transaction ->
            if (
                transaction.effectiveFlowKind == FlowKind.NORMAL &&
                transaction.isUnreviewed &&
                transaction.cents < 0
            ) {
                spent -= transaction.cents.toLong()
                count += 1
            }
        }
        return UnreviewedSpendingSummary(
            spentCents = spent,
            transactionCount = count,
        )
    }

}

internal fun Transaction.reportingSpendingCategory(): CategoryKey? {
    if (effectiveFlowKind != FlowKind.NORMAL || cents >= 0) return null
    return if (isUnreviewed) CategoryKey.Uncategorized else CategoryKey.Named(storedCategoryLabel())
}

internal fun Transaction.storedCategoryLabel(): String = category.toCategoryLabel()

/** The one label used by totals, filters and limits. Case and spelling stay distinct. */
internal fun String.toCategoryLabel(): String = trim().ifEmpty { "Other" }

/** The instants from the start of [startInclusive] to the start of [endExclusive]. */
internal fun epochMillisBetween(
    startInclusive: LocalDate,
    endExclusive: LocalDate,
    zoneId: ZoneId = ZoneId.systemDefault(),
): LongRange =
    startInclusive.atStartOfDay(zoneId).toInstant().toEpochMilli() until
        endExclusive.atStartOfDay(zoneId).toInstant().toEpochMilli()

internal fun List<Transaction>.inMonth(month: YearMonth): List<Transaction> {
    val instants = epochMillisBetween(month.atDay(1), month.plusMonths(1).atDay(1))
    return filter { it.occurredAtEpochMillis in instants }
}

internal fun Transaction.localDate(zoneId: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant
        .ofEpochMilli(occurredAtEpochMillis)
        .atZone(zoneId)
        .toLocalDate()

private val WeekBucketLabelFormatter = DateTimeFormatter.ofPattern("EEE d", Locale.US)
private val MonthDayLabelFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.US)

private fun java.time.Month.displayName(): String = getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.US)
