package com.dwk.flowmoney

import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

data class OverviewSnapshot(
    val spending: List<Long>,
    val previous: List<Long>,
    val incomeCents: Long,
    val recent: List<Transaction>,
    val review: List<Transaction>,
    /** Learned or provider-stored categories only; a review row without one is absent. */
    val suggestions: Map<String, String>,
    val hasTransfers: Boolean = false,
    /** The month's spending by category through the same day as [spending], largest first. */
    val categories: List<CategoryTotal> = emptyList(),
) {
    val spentCents get() = spending.lastOrNull() ?: 0L
    val netCents get() = incomeCents - spentCents
}

/** Built once per newest-first Room emission, independent of the selected reporting period. */
internal class ReportingIndex(
    private val rows: List<Transaction>,
    val zone: ZoneId = ZoneId.systemDefault(),
) {
    private class Day {
        var hasTransfers = false
        var spending = 0L
        var income = 0L
    }

    private val days = mutableMapOf<LocalDate, Day>()
    private val months = linkedSetOf<YearMonth>()
    private val currentMonth = YearMonth.now(zone)
    private val choices: List<YearMonth>
    private val review = mutableListOf<Transaction>()
    private val recent = rows.take(4)
    private val suggestions: Map<String, String>

    private fun merchantKey(row: Transaction): Pair<Boolean, String>? {
        val raw = row.providerMerchant ?: row.merchant
        if (raw.isBlank()) return null
        return (row.cents < 0) to (canonicalProviderMerchantKey(raw) ?: normalizedProviderMerchantKey(raw))
    }

    init {
        val categories = mutableMapOf<Pair<Boolean, String>, String>()
        for (row in rows) {
            val date = row.localDate(zone)
            val day = days.getOrPut(date) {
                months.add(YearMonth.from(date))
                Day()
            }
            if (row.isUnreviewed) review.add(row)
            if (row.effectiveFlowKind != FlowKind.NORMAL) {
                day.hasTransfers = true
                continue
            }
            if (row.reviewedAtEpochMillis != null && row.category.isNotBlank()) merchantKey(row)?.let { key ->
                val category = row.storedCategoryLabel()
                val existing = categories.putIfAbsent(key, category)
                if (existing != null && existing != category) categories[key] = ""
            }
            if (row.cents < 0) day.spending -= row.cents.toLong() else day.income += row.cents
        }
        choices = (months + currentMonth).sortedDescending()
        suggestions = buildMap {
            review.forEach { row ->
                val learned = merchantKey(row)?.let(categories::get)?.ifEmpty { null }
                val stored = row.storedCategoryLabel().takeIf { it != "Other" }
                (learned ?: stored)?.let { put(row.id, it) }
            }
        }
    }

    fun availableMonths(today: LocalDate): List<YearMonth> {
        val month = YearMonth.from(today)
        return if (month == currentMonth) choices else (months + month).sortedDescending()
    }

    fun range(range: DashboardDateRange): List<Transaction> {
        fun firstBefore(date: LocalDate): Int {
            val boundary = date.atStartOfDay(zone).toInstant().toEpochMilli()
            var low = 0
            var high = rows.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (rows[mid].occurredAtEpochMillis >= boundary) low = mid + 1 else high = mid
            }
            return low
        }
        return rows.subList(firstBefore(range.endExclusive), firstBefore(range.startInclusive))
    }

    fun overview(month: YearMonth, today: LocalDate): OverviewSnapshot {
        val previous = month.minusMonths(1)
        val current = month == YearMonth.from(today)
        val last = if (current) today.dayOfMonth else month.lengthOfMonth()
        val priorLast = if (current) minOf(last, previous.lengthOfMonth()) else previous.lengthOfMonth()
        var income = 0L
        var transfers = false
        var spent = 0L
        var baseline = 0L
        var hasBaseline = false
        val spending = List(last) { index ->
            days[month.atDay(index + 1)]?.let {
                transfers = transfers || it.hasTransfers
                income += it.income
                spent += it.spending
            }
            spent
        }
        val prior = List(priorLast) { index ->
            days[previous.atDay(index + 1)]?.let {
                hasBaseline = true
                baseline += it.spending
            }
            baseline
        }
        val counted = DashboardDateRange(month.atDay(1), month.atDay(last).plusDays(1), "")
        return OverviewSnapshot(
            spending = spending,
            previous = if (hasBaseline) prior else emptyList(),
            incomeCents = income,
            recent = recent,
            review = review,
            suggestions = suggestions,
            hasTransfers = transfers,
            categories = DashboardAnalytics.categoryTotals(range(counted), limit = Int.MAX_VALUE),
        )
    }
}
