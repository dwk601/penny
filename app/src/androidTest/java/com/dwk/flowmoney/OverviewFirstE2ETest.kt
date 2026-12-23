package com.dwk.flowmoney

import android.content.Context
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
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

    @Test fun persistedOverviewFitsAndReviewIsReversible() {
        val before = rows()
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            tag("tab_home").assertIsSelected()
            tag("monthly_delta").assertTextContains("↓ 3%", substring = true)
            tag("monthly_income").assertExists()
            ui.onNodeWithText("\$3,840.00").assertIsDisplayed()
            ui.onNodeWithText("+\$2,870.00").assertIsDisplayed()
            tag("penny_top_bar").assertIsDisplayed()
            listOf("tab_home", "tab_activity", "tab_insights", "add_transaction_fab", "review_next", "review_change", "review_accept", "overview_review_action").forEach(::target)
            listOf("market", "pay", "move").forEach { target("transaction_content_$it") }
            ui.onNodeWithText("Transfer", substring = true, useUnmergedTree = true).assertIsDisplayed()
            tag("review_change").assertTextContains("Groceries", substring = true)
            tag("review_next").performClick()
            tag("review_change").assertTextContains("Bloom Coffee")
            tag("review_change").assertTextContains("Choose category", substring = true)
            tag("review_accept").assertIsNotEnabled()
            assertEquals(before, rows())
            tag("review_next").performClick()
            tag("review_accept").performClick()
            ui.waitUntil(5000) { rows().single { it.id == "market" }.reviewedAtEpochMillis != null }
            val saved = rows()
            val market = saved.single { it.id == "market" }
            assertEquals(before.map { if (it.id == "market") it.copy(category = "Groceries", reviewedAtEpochMillis = market.reviewedAtEpochMillis) else it }, saved)
            assertTrue(runBlocking { dao.getMerchantRules().isEmpty() })
            tag("monthly_spent").assertTextEquals("\$970.00")
            ui.waitUntil(5000) { runCatching { ui.onNodeWithText("Undo").assertIsDisplayed() }.isSuccess }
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
            tag("tab_activity").assertIsSelected()
            tag("transactions_list").assertIsDisplayed()
            tag("tab_insights").performClick()
            tag("insights_list").assertIsDisplayed()
            tag("range_quarter").performClick().assertIsSelected()
            tag("range_halfyear").performClick().assertIsSelected()
        }
    }

    private fun configuredOverview(width: Int, height: Int, fontScale: Float = 1f, dark: Boolean = false, verify: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            ready()
            scenario.onActivity { activity ->
                val viewModel = ViewModelProvider(activity)[MainViewModel::class.java]
                activity.setContent {
                    DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, height.dp))) {
                        DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(fontScale)) {
                            FlowMoneyTheme(darkTheme = dark) { FlowMoneyApp(viewModel, coldStartSimpleFinSync = { null }) }
                        }
                    }
                }
            }
            ready()
            ui.waitForIdle()
            assertEquals(fontScale, tag("overview_list").fetchSemanticsNode().layoutInfo.density.fontScale, .01f)
            verify()
        }
    }

    private fun scrollRange() = tag("overview_list").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

    @Test fun undoKeepsAllRecentRowsInsideCompactOverview() = verifyReviewUndo(360, 780)

    @Test fun undoKeepsAllRecentRowsInsideTallOverview() = verifyReviewUndo(412, 915)

    private fun verifyReviewUndo(width: Int, height: Int) {
        configuredOverview(width, height) {
            val viewport = tag("overview_list").fetchSemanticsNode().boundsInRoot
            val recent = listOf("market", "pay", "move").map { tag("transaction_content_$it") }
            val before = recent.map { it.fetchSemanticsNode().boundsInRoot }
            tag("review_accept").performClick()
            val undo = ui.onNodeWithText("Undo")
            ui.waitUntil(5000) { runCatching { undo.assertIsDisplayed() }.isSuccess }
            fun assertRecentRowsInPlace() {
                assertEquals(viewport, tag("overview_list").fetchSemanticsNode().boundsInRoot)
                recent.forEachIndexed { index, row ->
                    val node = row.assertIsDisplayed().fetchSemanticsNode()
                    val bounds = node.boundsInRoot
                    assertEquals(before[index], bounds)
                    assertTrue("$bounds outside $viewport", bounds.top >= viewport.top && bounds.bottom <= viewport.bottom &&
                        bounds.left >= viewport.left && bounds.right <= viewport.right)
                    assertEquals(node.size.height.toFloat(), bounds.height, 1f)
                    assertEquals(node.size.width.toFloat(), bounds.width, 1f)
                }
            }
            assertRecentRowsInPlace()
            val action = undo.assertHasClickAction().fetchSemanticsNode()
            val touch = action.touchBoundsInRoot
            assertTrue("Undo: $touch", minOf(touch.width, touch.height) / action.layoutInfo.density.density >= 47.5f)
            undo.performClick()
            ui.waitUntil(5000) { rows().single { it.id == "market" }.reviewedAtEpochMillis == null }
            ui.waitUntil(5000) { runCatching { tag("review_change").assertTextContains("Juniper Market") }.isSuccess }
            undo.assertDoesNotExist()

            tag("review_accept").performClick()
            ui.waitUntil(5000) { runCatching { undo.assertIsDisplayed() }.isSuccess }
            ui.mainClock.advanceTimeBy(11_000)
            undo.assertDoesNotExist()
            tag("app_snackbar_host").assertIsNotDisplayed()
            assertRecentRowsInPlace()
            assertNotNull(rows().single { it.id == "market" }.reviewedAtEpochMillis)
        }
    }

    @Test fun compactOverviewAndKeypadFitWithoutScrolling() {
        for ((width, height) in listOf(360 to 780, 412 to 915)) configuredOverview(width, height) {
            val viewport = tag("overview_list").fetchSemanticsNode().boundsInRoot
            val root = ui.onRoot().fetchSemanticsNode().boundsInRoot
            val header = tag("penny_top_bar").fetchSemanticsNode().boundsInRoot
            val dock = tag("compact_navigation").fetchSemanticsNode().boundsInRoot
            assertTrue("$width header=$header viewport=$viewport dock=$dock", header.bottom <= viewport.top && viewport.bottom <= dock.top)
            assertEquals(0f, scrollRange().maxValue(), .01f)
            val children = listOf("monthly_summary", "review_accept", "review_change", "transaction_content_market", "transaction_content_pay", "transaction_content_move")
            for (name in children + listOf("penny_top_bar", "compact_navigation", "add_transaction_fab")) {
                val node = tag(name).assertIsDisplayed().fetchSemanticsNode()
                val bounds = node.boundsInRoot
                val parent = if (name in children) viewport else root
                assertTrue("$width $name: $bounds / $parent", bounds.left >= parent.left - 1 && bounds.right <= parent.right + 1 && bounds.top >= parent.top - 1 && bounds.bottom <= parent.bottom + 1)
                assertEquals("$name clipped vertically", node.size.height.toFloat(), bounds.height, 1f)
                assertEquals("$name clipped horizontally", node.size.width.toFloat(), bounds.width, 1f)
            }
            tag("tab_insights").performClick()
            val latest = "insight_bucket_$today"
            target(latest)
            tag("insights_list").performScrollToNode(hasTestTag("insights_pending_review_action"))
            tag("insights_pending_review_action").performScrollTo()
            target("insights_pending_review_action")
            tag(latest).performScrollTo().performClick().assertIsSelected()
            tag("add_transaction_fab").performClick()
            val pad = ui.onNodeWithTag("quick_entry", useUnmergedTree = true).fetchSemanticsNode()
            assertEquals(0f, pad.config[SemanticsProperties.VerticalScrollAxisRange].maxValue(), .01f)
            listOf("amount_key_1", "amount_key_back", "save_transaction_button").forEach(::target)
        }
    }

    @Test fun largeTextKeepsOverviewActionsReachable() {
        for ((width, height) in listOf(360 to 780, 412 to 915)) for (scale in listOf(1.5f, 2f)) configuredOverview(width, height, scale) {
            assertTrue(scrollRange().maxValue() > 0f)
            val start = scrollRange().value()
            tag("overview_list").performScrollToNode(hasTestTag("overview_review_action"))
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            ui.onNodeWithText("✦  Category review", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertFalse("Review heading clipped at $width/$scale", layouts.single().hasVisualOverflow)
            tag("overview_list").performScrollToNode(hasTestTag("review_accept"))
            tag("review_accept").performScrollTo().assertIsDisplayed()
            tag("overview_list").performScrollToNode(hasTestTag("transaction_content_move"))
            tag("transaction_content_move").performScrollTo().assertIsDisplayed()
            assertTrue(scrollRange().value() > start)
            target("add_transaction_fab")
        }
    }

    @Test fun darkShellHeadingsHaveReadableInk() = configuredOverview(412, 915, dark = true) {
        fun contrast(text: String, matcher: SemanticsMatcher = hasText(text)) {
            val pixels = ui.onNode(matcher, useUnmergedTree = true).assertIsDisplayed().captureToImage().toPixelMap()
            val background = pixels[0, 0].luminance()
            var lightest = 0f
            for (x in 0 until pixels.width) for (y in 0 until pixels.height) lightest = maxOf(lightest, pixels[x, y].luminance())
            val ratio = (lightest + .05f) / (background + .05f)
            assertTrue("$text contrast $ratio", ratio >= 4.5f)
        }
        val month = java.time.format.DateTimeFormatter.ofPattern("MMMM", java.util.Locale.US).format(java.time.LocalDate.now())
        contrast(month, hasText(month) and hasAnyAncestor(hasTestTag("penny_top_bar")))
        contrast("Recent transactions")
        contrast("✦  Category review")
        contrast("Juniper Market", hasText("Juniper Market") and hasAnyAncestor(hasTestTag("review_change")))
        tag("tab_activity").performClick()
        contrast("Transactions", hasText("Transactions") and hasAnyAncestor(hasTestTag("transactions_list")))
        tag("tab_insights").performClick()
        contrast("When you spent")
        contrast("Top categories")
        val other = hasAnyAncestor(hasTestTag("insight_category_uncategorized"))
        contrast("Uncategorized", hasText("Uncategorized") and other)
        contrast("Uncategorized total", hasText("$", substring = true) and other)
        tag("add_transaction_fab").performClick()
        contrast("Add transaction")
    }

    @Test fun quickExpenseAndIncomePersistAndUpdateTotals() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            tag("add_transaction_fab").performClick()
            tag("quick_entry").assertIsDisplayed()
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
            ui.onNodeWithText("+\$2,862.66").assertIsDisplayed()
            assertEquals(12, rows().size)
        }
    }

    @Test fun staleUndoCannotOverwriteNewerCategory() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            tag("review_accept").performClick()
            ui.waitUntil(5000) { rows().single { it.id == "market" }.reviewedAtEpochMillis != null }
            val changed = rows().single { it.id == "market" }.copy(category = "Travel", merchantOverride = "New name")
            runBlocking { dao.upsert(changed) }
            ui.onNodeWithText("Undo").performClick()
            ui.waitUntil(5000) { runCatching { ui.onNodeWithText("Could not undo review.").assertIsDisplayed() }.isSuccess }
            assertEquals(changed, rows().single { it.id == "market" })
        }
    }

    @Test fun comparisonClampsToPriorMonthAndZeroBaselineOmitsDelta() {
        val sample = rows().first()
        val months = listOf(LocalDate.of(2024, 3, 31) to 29, LocalDate.of(2025, 3, 31) to 28, LocalDate.of(2025, 5, 31) to 30)
        runBlocking {
            months.forEach { (day, _) ->
                dao.upsert(sample.copy(id = "end-$day", occurredAtEpochMillis = at(day.withDayOfMonth(1).minusDays(1)), cents = -101))
            }
            rows().filter { it.id.startsWith("prior-") || it.id == "learn" }.forEach { dao.upsert(it.copy(cents = 2500)) }
        }
        val index = ReportingIndex(rows().map { it.toTransaction() })
        months.forEach { (day, length) ->
            val data = index.overview(YearMonth.from(day), day)
            assertEquals(31, data.spending.size)
            assertEquals(length, data.previous.size)
            assertEquals(101L, data.previous.last())
            assertEquals(0L, data.previous[length - 2])
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            tag("monthly_delta").assertDoesNotExist()
            tag("spending_comparison").assertIsDisplayed()
        }
    }

    @Test fun amountCapRejectsOverflowBeforeSaving() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            tag("add_transaction_fab").performClick()
            "21474836".forEach { digit -> tag("amount_key_$digit").performClick() }
            tag("amount_key_9").performClick()
            tag("amount_display").assertTextEquals("-\$21,474,836.00")
            tag("amount_key_decimal").performClick()
            tag("amount_key_4").performClick()
            tag("amount_key_8").performClick()
            tag("amount_display").assertTextEquals("-\$21,474,836.40")
            tag("amount_key_7").performClick()
            tag("amount_display").assertTextEquals("-\$21,474,836.47")
            tag("save_transaction_button").performClick()
            ui.waitUntil(5000) { rows().any { row -> row.source == "local" && row.cents == -Int.MAX_VALUE } }
            ui.waitUntil(5000) { runCatching { ui.onNodeWithText("-\$21,471,966.47").assertIsDisplayed() }.isSuccess }
        }
    }
}
