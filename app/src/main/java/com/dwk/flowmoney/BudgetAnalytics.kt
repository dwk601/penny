package com.dwk.flowmoney

import androidx.room.withTransaction
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val NEAR_LIMIT_PERCENT = 85

enum class BudgetStatus {
    None,
    OnTrack,
    Near,
    Over,
}

enum class PaceVerdict {
    OnPace,
    TooFast,
    Over,
}

/** Mean spending over the preceding completed months that have history. */
data class BudgetHint(
    val averageCents: Long,
    val monthsCounted: Int,
    val label: String,
)

data class BudgetProgress(
    val limitCents: Long?,
    val spentCents: Long,
    val hint: BudgetHint?,
) {
    /** Negative when over; null without a limit. */
    val remainingCents: Long? = limitCents?.minus(spentCents)

    /** Unclamped and rounded down; null without a limit. */
    val percent: Int? =
        limitCents?.let {
            (spentCents.toBigInteger() * 100.toBigInteger() / it.toBigInteger())
                .min(Int.MAX_VALUE.toBigInteger())
                .toInt()
        }

    val status: BudgetStatus =
        when {
            limitCents == null || percent == null -> BudgetStatus.None
            spentCents > limitCents -> BudgetStatus.Over
            percent >= NEAR_LIMIT_PERCENT -> BudgetStatus.Near
            else -> BudgetStatus.OnTrack
        }
}

data class CategoryBudget(
    val category: String,
    val progress: BudgetProgress,
)

/** Current-month budget position through [today]; future-dated transactions are excluded. */
data class BudgetSnapshot(
    val today: LocalDate,
    /** [BudgetProgress.spentCents] is this month's spending even without a budget. */
    val overall: BudgetProgress,
    /** Every category with a limit or with spending this month, by reporting label. */
    val categories: List<CategoryBudget>,
    val uncategorizedCents: Long,
    /** Calendar days left in the month, including today. */
    val daysRemaining: Int,
    /** Null without an overall limit. */
    val safePerDayCents: Long?,
    /** Average daily spending over the seven dates ending today. */
    val recentPaceCents: Long,
    /** Null without an overall limit. */
    val pace: PaceVerdict?,
    val categoryLimitsSumCents: Long,
    private val pastCategoryHints: Map<String, BudgetHint>,
    private val unusedCategoryHint: BudgetHint?,
) {
    val month: YearMonth get() = YearMonth.from(today)

    /** Also answers for categories absent from [categories], such as when choosing a new limit. */
    fun category(name: String): CategoryBudget {
        val label = name.toCategoryLabel()
        return categories.firstOrNull { it.category == label }
            ?: CategoryBudget(label, BudgetProgress(null, 0, pastCategoryHints[label] ?: unusedCategoryHint))
    }
}

object BudgetAnalytics {
    private const val HINT_MONTHS = 3L
    private const val PACE_DAYS = 7L
    private val hintMonthLabel = DateTimeFormatter.ofPattern("MMM", Locale.US)

    /** The only dates whose transactions affect a snapshot for [today]. */
    fun dateRange(today: LocalDate): DashboardDateRange =
        DashboardDateRange(
            startInclusive = YearMonth.from(today).minusMonths(HINT_MONTHS).atDay(1),
            endExclusive = today.plusDays(1),
            label = "Budget",
        )

    /** Reads only what a snapshot needs, consistently, for callers outside the UI. */
    suspend fun load(
        database: FlowMoneyDatabase,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): BudgetSnapshot {
        val range = dateRange(today)
        return database.withTransaction {
            snapshot(
                limits = database.budgetDao().limits(),
                transactions =
                    database
                        .transactionDao()
                        .getInRange(
                            startInclusiveEpochMillis = range.startInclusive.atStartOfDay(zoneId).toInstant().toEpochMilli(),
                            endExclusiveEpochMillis = range.endExclusive.atStartOfDay(zoneId).toInstant().toEpochMilli(),
                        ).map { it.toTransaction() },
                earliestEpochMillis = database.budgetDao().earliestTransactionEpochMillis(),
                today = today,
                zoneId = zoneId,
            )
        }
    }

    /** [transactions] must cover [dateRange]; rows outside it are ignored. */
    fun snapshot(
        limits: List<BudgetLimitEntity>,
        transactions: List<Transaction>,
        earliestEpochMillis: Long?,
        today: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): BudgetSnapshot {
        val month = YearMonth.from(today)
        val earliestMonth =
            earliestEpochMillis?.let { YearMonth.from(Instant.ofEpochMilli(it).atZone(zoneId)) }
        val hintMonths =
            (HINT_MONTHS downTo 1)
                .map(month::minusMonths)
                .filter { earliestMonth != null && it >= earliestMonth }
        val paceStart = today.minusDays(PACE_DAYS - 1)

        var spent = 0L
        var uncategorized = 0L
        var recent = 0L
        var pastSpent = 0L
        val categorySpent = mutableMapOf<String, Long>()
        val pastCategorySpent = mutableMapOf<String, Long>()
        for (transaction in transactions) {
            val key = transaction.reportingSpendingCategory() ?: continue
            val date = transaction.localDate(zoneId)
            if (date > today) continue
            val cents = -transaction.cents.toLong()
            if (date >= paceStart) recent += cents
            val transactionMonth = YearMonth.from(date)
            if (transactionMonth == month) {
                spent += cents
                when (key) {
                    is CategoryKey.Named -> categorySpent.merge(key.label, cents, Long::plus)
                    CategoryKey.Uncategorized -> uncategorized += cents
                }
            } else if (transactionMonth in hintMonths) {
                pastSpent += cents
                if (key is CategoryKey.Named) pastCategorySpent.merge(key.label, cents, Long::plus)
            }
        }

        fun hint(totalCents: Long): BudgetHint? {
            val count = hintMonths.size
            if (count == 0) return null
            val first = hintMonths.first().format(hintMonthLabel)
            val label =
                if (count == 1) "$first total" else "$first–${hintMonths.last().format(hintMonthLabel)} average"
            return BudgetHint((totalCents + count / 2) / count, count, label)
        }

        val overallLimit = limits.firstOrNull { it.scope == BudgetScope.OVERALL }?.limitCents
        val categoryLimits =
            limits.filter { it.scope == BudgetScope.CATEGORY }.associate { it.category to it.limitCents }
        val overall = BudgetProgress(overallLimit, spent, hint(pastSpent))
        val pastHints = pastCategorySpent.mapValues { (_, cents) -> checkNotNull(hint(cents)) }
        val unusedHint = hint(0)
        val daysRemaining = month.lengthOfMonth() - today.dayOfMonth + 1
        val safePerDay = overall.remainingCents?.let { it.coerceAtLeast(0) / daysRemaining }
        val recentPace = (recent + PACE_DAYS / 2) / PACE_DAYS
        return BudgetSnapshot(
            today = today,
            overall = overall,
            categories =
                (categoryLimits.keys + categorySpent.keys).sorted().map { name ->
                    CategoryBudget(
                        name,
                        BudgetProgress(categoryLimits[name], categorySpent[name] ?: 0, pastHints[name] ?: unusedHint),
                    )
                },
            uncategorizedCents = uncategorized,
            daysRemaining = daysRemaining,
            safePerDayCents = safePerDay,
            recentPaceCents = recentPace,
            pace =
                when {
                    safePerDay == null -> null
                    overall.status == BudgetStatus.Over -> PaceVerdict.Over
                    recentPace <= safePerDay -> PaceVerdict.OnPace
                    else -> PaceVerdict.TooFast
                },
            categoryLimitsSumCents = categoryLimits.values.sum(),
            pastCategoryHints = pastHints,
            unusedCategoryHint = unusedHint,
        )
    }
}
