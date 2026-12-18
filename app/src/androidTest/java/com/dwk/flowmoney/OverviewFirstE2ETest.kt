package com.dwk.flowmoney

import android.content.Context
import android.os.Bundle
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class OverviewFirstE2ETest {
    @get:Rule val ui = createEmptyComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var dao: TransactionDao
    private val today = LocalDate.now()
    private fun at(day: LocalDate) = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before fun seed() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        context.getSharedPreferences("flow_money", Context.MODE_PRIVATE).edit().clear().putBoolean("room_migrated", true).commit()
        dao = FlowMoneyDatabase.get(context).transactionDao()
        val first = today.withDayOfMonth(1)
        val sample = Transaction("market", at(today) + 3000, "Juniper Market", "Other", "Receipt", -6420,
            source = "simplefin", accountKey = "primary", accountName = "Checking", providerDescription = "Juniper Market")
        val rows = listOf(
            sample,
            sample.copy(id = "pay", occurredAtEpochMillis = at(today) + 2000, merchant = "Studio North", cents = 384000, category = "Salary", reviewedAtEpochMillis = 1),
            sample.copy(id = "move", occurredAtEpochMillis = at(today) + 1000, merchant = "Card payment", cents = -99000, flowKind = FlowKind.TRANSFER, reviewedAtEpochMillis = 1),
            sample.copy(id = "cafe", occurredAtEpochMillis = at(today), merchant = "Bloom Coffee", cents = -580),
            sample.copy(id = "home", occurredAtEpochMillis = at(first), merchant = "Willow Court", cents = -65000, category = "Home", reviewedAtEpochMillis = 1),
            sample.copy(id = "learn", occurredAtEpochMillis = at(first.minusMonths(1)), cents = -65000, category = "Groceries", reviewedAtEpochMillis = 1),
            sample.copy(id = "rail", occurredAtEpochMillis = at(today.minusDays(today.dayOfMonth / 2L)), merchant = "Metro Loop", cents = -13500, category = "Travel", reviewedAtEpochMillis = 1),
            sample.copy(id = "books", occurredAtEpochMillis = at(today.minusDays(today.dayOfMonth / 4L)), merchant = "Owl Books", cents = -11500, category = "Shopping", reviewedAtEpochMillis = 1),
            sample.copy(id = "prior-rail", occurredAtEpochMillis = at(today.minusMonths(1).minusDays(today.dayOfMonth / 3L)), merchant = "Metro Loop", cents = -12000, category = "Travel", reviewedAtEpochMillis = 1),
            sample.copy(id = "prior-books", occurredAtEpochMillis = at(today.minusMonths(1).minusDays(today.dayOfMonth * 2L / 3L)), merchant = "Owl Books", cents = -23000, category = "Shopping", reviewedAtEpochMillis = 1),
        )
        runBlocking { rows.forEach { dao.upsert(it.toEntity()) } }
    }

    @After fun cleanup() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
    }

    private fun rows() = runBlocking { dao.getAll() }
    private fun tag(name: String) = ui.onNodeWithTag(name)
    private fun target(name: String) {
        val node = tag(name).assertIsDisplayed().fetchSemanticsNode()
        val bounds = node.boundsInRoot
        val density = node.layoutInfo.density.density
        assertTrue("$name: $bounds at $density", minOf(bounds.width, bounds.height) / density >= 47.5f)
    }
    private fun ready() = ui.waitUntil(8000) { runCatching { tag("monthly_spent").assertTextEquals("\$970.00") }.isSuccess }
    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("capture") != "true") return
        ui.waitForIdle()
        Thread.sleep(500)
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("screen", name) })
        Thread.sleep(1800)
    }

    @Test fun persistedOverviewFitsAndReviewIsReversible() {
        val before = rows()
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            tag("tab_overview").assertIsSelected()
            tag("monthly_delta").assertTextContains("↓ 3%", substring = true)
            tag("monthly_income").assertExists()
            ui.onNodeWithText("\$3,840.00").assertIsDisplayed()
            ui.onNodeWithText("\$2,870.00").assertIsDisplayed()
            tag("penny_top_bar").assertIsDisplayed()
            listOf("tab_overview", "tab_transactions", "tab_insights", "add_transaction_fab", "review_next", "review_change", "review_accept", "overview_review_action").forEach(::target)
            listOf("market", "pay", "move").forEach { target("transaction_content_$it") }
            ui.onNodeWithText("Transfer", substring = true, useUnmergedTree = true).assertIsDisplayed()
            tag("review_change").assertTextContains("Groceries", substring = true)
            capture("overview")
            tag("review_next").performClick()
            tag("review_change").assertTextContains("Bloom Coffee")
            assertEquals(before, rows())
            tag("review_next").performClick()
            tag("review_accept").performClick()
            ui.waitUntil(5000) { rows().single { it.id == "market" }.reviewedAtEpochMillis != null }
            val saved = rows()
            val market = saved.single { it.id == "market" }
            assertEquals(before.map { if (it.id == "market") it.copy(category = "Groceries", reviewedAtEpochMillis = market.reviewedAtEpochMillis) else it }, saved)
            assertTrue(runBlocking { dao.getMerchantRules().isEmpty() })
            tag("monthly_spent").assertTextEquals("\$970.00")
            capture("review-undo")
            ui.onNodeWithText("Undo").performClick()
            ui.waitUntil(5000) { rows() == before }
            ui.waitUntil(5000) { runCatching { tag("review_change").assertTextContains("Juniper Market") }.isSuccess }
            tag("review_change").performClick()
            ui.onNodeWithText("Food").performClick()
            ui.waitUntil(5000) { rows().single { it.id == "market" }.category == "Food" }
            assertEquals(1, rows().count { it !in before })
            assertEquals(listOf("cafe"), runBlocking { dao.getUnreviewedTransactions() }.map { it.id })
            ui.onNodeWithText("Undo").performClick()
            ui.waitUntil(5000) { rows() == before }
            tag("overview_see_all").performClick()
            tag("tab_transactions").assertIsSelected()
            capture("transactions")
            tag("tab_insights").performClick()
            capture("insights")
            tag("range_quarter").performClick().assertIsSelected()
            tag("range_halfyear").performClick().assertIsSelected()
        }
    }

    @Test fun largeTextKeepsOverviewActionsReachable() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            capture("large-text")
            tag("overview_list").performScrollToNode(hasTestTag("review_accept"))
            tag("review_accept").performScrollTo().assertIsDisplayed()
            tag("overview_list").performScrollToNode(hasTestTag("transaction_content_move"))
            tag("transaction_content_move").performScrollTo().assertIsDisplayed()
            target("add_transaction_fab")
        }
    }

    @Test fun quickExpenseAndIncomePersistAndUpdateTotals() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            tag("add_transaction_fab").performClick()
            capture("add")
            ((0..9).map { it.toString() } + listOf("decimal", "back")).forEach { target("amount_key_$it") }
            target("save_transaction_button")
            listOf("1", "2", "decimal", "decimal", "3", "4", "5").forEach { tag("amount_key_$it").performClick() }
            tag("amount_display").assertTextEquals("-\$12.34")
            tag("save_transaction_button").performClick()
            ui.waitUntil(5000) { rows().count { it.source == "local" && it.cents == -1234 } == 1 }
            ui.waitUntil(5000) { runCatching { tag("monthly_spent").assertTextEquals("\$982.34") }.isSuccess }
            tag("add_transaction_fab").performClick()
            ui.onNode(hasText("Income") and hasClickAction()).performClick()
            tag("amount_key_5").performClick()
            tag("save_transaction_button").performClick()
            ui.waitUntil(5000) { rows().count { it.source == "local" && it.cents == 500 } == 1 }
            ui.waitUntil(5000) { runCatching { ui.onNodeWithText("\$3,845.00").assertIsDisplayed() }.isSuccess }
            ui.onNodeWithText("\$2,862.66").assertIsDisplayed()
            assertEquals(12, rows().size)
        }
    }

    @Test fun reportingTimingOnPersistedOverview() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            val sample = rows().first().toTransaction().copy(source = "local")
            val month = YearMonth.from(today)
            val range = DashboardAnalytics.rangeFor(ChartRangeMode.Month, month, today)
            for (size in listOf(1000, 10000)) {
                val fixture = List(size) { sample.copy(id = "$it", occurredAtEpochMillis = at(today.minusDays(it / 10L))) }
                val index = ReportingIndex(fixture)
                fun before(): Long {
                    val months = DashboardAnalytics.availableMonths(fixture, today)
                    val filtered = DashboardAnalytics.filterTransactions(fixture, range)
                    return DashboardAnalytics.metrics(filtered).spentCents + fixture.count(Transaction::isUnreviewed) + months.size
                }
                fun after(snapshot: ReportingIndex): Long {
                    val overview = snapshot.overview(month, today)
                    return overview.spentCents + overview.review.size + snapshot.availableMonths(today).size
                }
                fun median(work: () -> Long): Long {
                    val expected = before()
                    repeat(4) { assertEquals(expected, work()) }
                    return List(15) {
                        val start = System.nanoTime()
                        val result = work()
                        val elapsed = System.nanoTime() - start
                        assertEquals(expected, result)
                        elapsed / 1000
                    }.sorted()[7]
                }
                assertEquals(DashboardAnalytics.filterTransactions(fixture, range), index.range(range))
                val baseline = median(::before)
                val rebuilt = median { after(ReportingIndex(fixture)) }
                val cached = median { after(index) }
                InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                    putString("timing", "$size median us: before=$baseline rebuilt=$rebuilt cached=$cached")
                })
            }
        }
    }
}
