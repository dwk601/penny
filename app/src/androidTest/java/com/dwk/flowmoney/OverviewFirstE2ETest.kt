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
            sample.copy(id = "cafe", occurredAtEpochMillis = at(today) + 500, merchant = "Bloom Coffee", cents = -580),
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
    private fun ready() = shows("\$970.00")
    private fun shows(hero: String) =
        ui.waitUntil(8000) { runCatching { tag("hero_amount").assertContentDescriptionEquals(hero) }.isSuccess }
    private fun limit(cents: Long) = runBlocking {
        FlowMoneyDatabase.get(context).budgetDao().changeLimit(BudgetTarget.Overall, cents)
        Unit
    }
    private fun reveal(name: String): SemanticsNodeInteraction {
        ui.revealAboveDock("overview_list", hasTestTag(name))
        return tag(name)
    }
    private fun await(matcher: SemanticsMatcher) =
        ui.waitUntil(5000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    private fun assertNoOverflow(name: String) {
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        ui.onNodeWithTag(name, useUnmergedTree = true)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        repeat(layout.lineCount) {
            assertFalse("$name ellipsized", layout.isLineEllipsized(it))
            assertTrue("$name clipped", layout.getLineRight(it) - layout.getLineLeft(it) <= layout.size.width + 1)
        }
    }

    @Test fun persistedHomeShowsBudgetRecentRowsAndRoutes() {
        limit(200_000)
        val before = rows()
        ActivityScenario.launch(MainActivity::class.java).use {
            shows("\$1,030.00")
            ui.onNodeWithText("Left to spend").assertIsDisplayed()
            tag("tab_home").assertIsSelected()
            tag("monthly_spent").assertTextEquals("\$970.00 spent")
            tag("monthly_limit").assertTextEquals("of \$2,000")
            tag("budget_wave").assertContentDescriptionEquals("48 percent of budget used")
            tag("daily_card").assertIsDisplayed()
            tag("pace_tag").assertExists()
            listOf("overview_month", "monthly_income", "spending_comparison", "review_accept", "set_budget")
                .forEach { tag(it).assertDoesNotExist() }
            listOf("tab_home", "tab_activity", "tab_budgets", "tab_insights", "add_transaction_fab", "open_settings").forEach(::target)
            tag("overview_review_action").assertContentDescriptionEquals("Review 2 synced transactions")
            listOf("market", "pay", "move", "cafe").forEach { reveal("transaction_content_$it").assertIsDisplayed() }
            reveal("transaction_content_market")
            ui.onNodeWithText("Review: Groceries?", substring = true, useUnmergedTree = true).assertExists()
            ui.onNodeWithText("Today, Transfer", substring = true, useUnmergedTree = true).assertExists()
            reveal("overview_review_action").performClick()
            tag("review_list").assertExists()
            tag("screen_back").performClick()
            reveal("overview_recent-action").performClick()
            tag("tab_activity").assertIsSelected()
            tag("transactions_list").assertIsDisplayed()
            tag("tab_insights").performClick()
            tag("insights_list").assertIsDisplayed()
            ui.revealAboveDock("insights_list", hasTestTag("range_mode_group"))
            tag("range_quarter").performClick().assertIsSelected()
            tag("range_halfyear").performClick().assertIsSelected()
            assertEquals(before, rows())
        }
    }

    @Test fun overspentBudgetStatesTheOverageAndNoAllowance() {
        limit(50_000)
        ActivityScenario.launch(MainActivity::class.java).use {
            shows("\$470.00")
            ui.onNodeWithText("Over budget by").assertIsDisplayed()
            ui.onNodeWithText("\$0 a day", substring = true).assertIsDisplayed()
            tag("pace_tag").assertTextContains("Over")
        }
    }

    @Test fun emptyInstallationOffersConnectAndAdd() {
        runBlocking { FlowMoneyDatabase.get(context).clearAllTables() }
        ActivityScenario.launch(MainActivity::class.java).use {
            shows("\$0.00")
            reveal("empty_add_transaction").assertIsDisplayed()
            tag("overview_recent-action").assertDoesNotExist()
            tag("overview_review_action").assertDoesNotExist()
            tag("tab_activity").performClick()
            ui.revealAboveDock("transactions_list", hasTestTag("empty_add_transaction"))
            tag("empty_add_transaction").performClick()
            tag("transaction_editor").assertIsDisplayed()
            tag("editor_close").performClick()
            tag("tab_insights").performClick()
            ui.revealAboveDock("insights_list", hasTestTag("insights_empty_add"))
            tag("insights_empty_add").performClick()
            tag("transaction_editor").assertIsDisplayed()
            tag("editor_close").performClick()
            tag("tab_home").performClick()
            reveal("empty_data_action").performClick()
            tag("settings_screen").assertExists()
        }
    }

    @Test fun bankProblemsOfferRetryOrSettings() {
        var syncs = 0
        val bank = FlowMoneyDatabase.get(context).simpleFinDao()
        configuredOverview(412, 915, manualSync = { syncs++; SimpleFinSyncResult.Throttled }) {
            tag("sync_strip").assertDoesNotExist()
            val now = System.currentTimeMillis()
            val failed = SimpleFinProfileEntity(
                automaticSyncsPerDay = 4,
                lastSuccessfulSyncAtEpochMillis = now - 172_800_000,
                lastSyncAttemptAtEpochMillis = now - 86_400_000,
                lastError = "failed",
            )
            runBlocking { bank.upsertProfile(failed) }
            await(hasText("Bank sync failed"))
            await(hasText("Last updated", substring = true))
            target("sync_strip-action")
            tag("sync_strip-action").performClick()
            ui.waitUntil(5000) { syncs == 1 }
            runBlocking { bank.upsertProfile(failed.copy(lastSyncAttemptAtEpochMillis = System.currentTimeMillis())) }
            val retry = java.time.Instant.ofEpochMilli(checkNotNull(simpleFinNextEligibleSyncAt(runBlocking { checkNotNull(bank.getProfile()) }))).atZone(ZoneId.systemDefault())
            val format = if (retry.toLocalDate() == LocalDate.now()) TimeFormatter else ListDateFormatter
            await(hasText("Retry after ${retry.format(format)}.", substring = true))
            tag("sync_strip-action").assertDoesNotExist()
            runBlocking { bank.upsertProfile(failed.copy(isPaused = true)) }
            await(hasText("Bank connection paused"))
            tag("sync_strip").performClick()
            tag("settings_screen").assertExists()
        }
    }

    @Test fun deletingARecentRowKeepsContentAboveTheSnackbarAndCanBeUndone() {
        val before = rows()
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            val row = reveal("transaction_content_market").fetchSemanticsNode()
            val delete = row.config[androidx.compose.ui.semantics.SemanticsActions.CustomActions].single { it.label == "Delete" }
            ui.runOnUiThread { delete.action() }
            ui.onNodeWithTag("confirm_delete_transaction").performClick()
            ui.waitUntil(5000) { rows().none { it.id == "market" } }
            await(hasText("Undo"))
            ui.waitForIdle()
            assertLastRowScrollsClearOf("app_snackbar_host")
            ui.onNodeWithText("Undo").performClick()
            ui.waitUntil(5000) { rows() == before }
        }
    }

    private fun configuredOverview(
        width: Int,
        height: Int,
        fontScale: Float = 1f,
        dark: Boolean = false,
        manualSync: suspend () -> SimpleFinSyncResult = { SimpleFinSyncResult.Throttled },
        verify: () -> Unit,
    ) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            ready()
            scenario.onActivity { activity ->
                val viewModel = ViewModelProvider(activity)[MainViewModel::class.java]
                activity.setContent {
                    DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, height.dp))) {
                        DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(fontScale)) {
                            FlowMoneyTheme(darkTheme = dark) {
                                FlowMoneyApp(viewModel, coldStartSimpleFinSync = { null }, manualSimpleFinSync = manualSync)
                            }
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

    private fun assertLastRowScrollsClearOf(overlay: String) {
        repeat(3) { tag("overview_list").performTouchInput { swipeUp(startY = height * .6f, endY = height * .1f) } }
        ui.waitForIdle()
        val last = rows().sortedByDescending { it.occurredAtEpochMillis }.take(4).last().id
        val row = tag("transaction_content_$last").assertIsDisplayed().fetchSemanticsNode()
        val cover = tag(overlay).fetchSemanticsNode().boundsInRoot
        assertEquals("last row clipped", row.size.height.toFloat(), row.boundsInRoot.height, 1f)
        assertTrue("row=${row.boundsInRoot} $overlay=$cover", row.boundsInRoot.bottom <= cover.top)
    }

    private fun scrollRange() = tag("overview_list").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

    @Test fun compactHomeAndKeypadFit() {
        limit(200_000)
        for ((width, height) in listOf(360 to 780, 412 to 915)) ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            shows("\$1,030.00")
            scenario.onActivity { activity ->
                val viewModel = ViewModelProvider(activity)[MainViewModel::class.java]
                activity.setContent {
                    DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, height.dp))) {
                        FlowMoneyTheme { FlowMoneyApp(viewModel, coldStartSimpleFinSync = { null }) }
                    }
                }
            }
            shows("\$1,030.00")
            val viewport = tag("overview_list").fetchSemanticsNode().boundsInRoot
            val dock = tag("compact_navigation").fetchSemanticsNode().boundsInRoot
            assertTrue("$width rows must pass behind the dock: viewport=$viewport dock=$dock", viewport.bottom >= dock.bottom)
            for (name in listOf("penny_top_bar", "monthly_summary", "overview_review_action")) {
                val node = tag(name).assertIsDisplayed().fetchSemanticsNode()
                val bounds = node.boundsInRoot
                assertTrue("$width $name: $bounds / $viewport", bounds.left >= viewport.left - 1 && bounds.right <= viewport.right + 1 && bounds.top >= viewport.top - 1 && bounds.bottom <= viewport.bottom + 1)
                assertEquals("$name clipped vertically", node.size.height.toFloat(), bounds.height, 1f)
                assertTrue("$width $name behind the dock", bounds.bottom <= dock.top)
            }
            assertLastRowScrollsClearOf("compact_navigation")
            tag("tab_insights").performClick()
            val latest = "insight_bucket_$today"
            ui.revealAboveDock("insights_list", hasTestTag(latest))
            target(latest)
            ui.revealAboveDock("insights_list", hasTestTag("insights_pending_review_action"))
            target("insights_pending_review_action")
            ui.revealAboveDock("insights_list", hasTestTag(latest))
            tag(latest).performClick().assertIsSelected()
            tag("add_transaction_fab").performClick()
            listOf("amount_key_1", "amount_key_back", "save_transaction_button").forEach(::target)
            // Everything a quick entry needs is on screen without scrolling.
            val form = tag("transaction_editor_form").fetchSemanticsNode().boundsInRoot
            for (name in listOf("editor_category-more", "merchant_field", "date_picker_button", "note_field")) {
                target(name)
                val node = tag(name).fetchSemanticsNode()
                assertEquals("$width $name cut off by $form", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
            }
        }
    }

    @Test fun largeTextKeepsHomeContentReachableAndWhole() {
        limit(200_000)
        for ((width, height) in listOf(360 to 780, 412 to 915)) for (scale in listOf(1.5f, 2f)) ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            shows("\$1,030.00")
            scenario.onActivity { activity ->
                val viewModel = ViewModelProvider(activity)[MainViewModel::class.java]
                activity.setContent {
                    DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, height.dp))) {
                        DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(scale)) {
                            FlowMoneyTheme { FlowMoneyApp(viewModel, coldStartSimpleFinSync = { null }) }
                        }
                    }
                }
            }
            shows("\$1,030.00")
            assertEquals(scale, tag("overview_list").fetchSemanticsNode().layoutInfo.density.fontScale, .01f)
            assertTrue(scrollRange().maxValue() > 0f)
            listOf("monthly_spent", "monthly_limit").forEach { reveal("monthly_summary"); assertNoOverflow(it) }
            reveal("overview_review_action").assertIsDisplayed()
            listOf("market", "pay", "move", "cafe").forEach { reveal("transaction_content_$it").assertIsDisplayed() }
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
        contrast("Spent this month")
        contrast("2 to review")
        reveal("transaction_content_market")
        contrast("Recent")
        contrast("Juniper Market", hasText("Juniper Market") and hasAnyAncestor(hasTestTag("transaction_content_market")))
        tag("tab_activity").performClick()
        contrast("Activity", hasText("Activity") and hasAnyAncestor(hasTestTag("transactions_list")))
        tag("tab_insights").performClick()
        contrast("Insights", hasText("Insights") and hasAnyAncestor(hasTestTag("insights_list")))
        ui.revealAboveDock("insights_list", hasText("By category"))
        contrast("By category")
        ui.revealAboveDock("insights_list", hasTestTag("insight_category_uncategorized"))
        val other = hasAnyAncestor(hasTestTag("insight_category_uncategorized"))
        contrast("Uncategorized", hasText("Uncategorized") and other)
        contrast("Uncategorized total", hasText("$", substring = true) and other)
        ui.revealAboveDock("insights_list", hasText("Over time"))
        contrast("Over time")
        tag("add_transaction_fab").performClick()
        contrast("Merchant (optional)")
    }

    @Test fun quickExpenseAndIncomePersistAndUpdateTotals() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            tag("add_transaction_fab").performClick()
            tag("transaction_editor").assertIsDisplayed()
            ((0..9).map { it.toString() } + listOf("decimal", "back")).forEach { target("amount_key_$it") }
            target("save_transaction_button")
            listOf("1", "2", "decimal", "decimal", "3", "4", "5").forEach { tag("amount_key_$it").performClick() }
            tag("amount_display").assertContentDescriptionEquals("Amount \$12.34")
            tag("save_transaction_button").performClick()
            ui.waitUntil(5000) { rows().count { it.source == "local" && it.cents == -1234 } == 1 }
            shows("\$982.34")
            tag("add_transaction_fab").performClick()
            ui.onNode(hasText("Income") and hasClickAction()).performClick()
            tag("amount_key_5").performClick()
            tag("category_chip_salary").performClick()
            tag("save_transaction_button").performClick()
            ui.waitUntil(5000) { rows().count { it.source == "local" && it.cents == 500 } == 1 }
            tag("tab_insights").performClick()
            ui.revealAboveDock("insights_list", hasTestTag("insights_net"))
            tag("insights_income").assertTextContains("\$3,845.00")
            tag("insights_net").assertTextContains("+\$2,862.66")
            ui.revealAboveDock("insights_list", hasTestTag("range_mode_group"))
            tag("range_month").performClick()
            await(hasText("Income \$3,845.00, net +\$2,862.66"))
            assertEquals(12, rows().size)
        }
    }

    @Test fun staleUndoCannotOverwriteNewerCategory() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            tag("overview_review_action").performClick()
            tag("review_select_action").performClick()
            tag("review_list").performScrollToNode(hasTestTag("review_row_market"))
            tag("review_row_market").performClick()
            tag("review_bulk_actions").performClick()
            tag("review_accept_other_action").performClick()
            tag("review_confirm_accept_other").performClick()
            ui.waitUntil(5000) { rows().single { it.id == "market" }.reviewedAtEpochMillis != null }
            val changed = rows().single { it.id == "market" }.copy(category = "Travel", merchantOverride = "New name")
            runBlocking { dao.upsert(changed) }
            ui.onNodeWithText("Undo").performClick()
            ui.waitUntil(5000) { runCatching { ui.onNodeWithText("Could not undo review.").assertIsDisplayed() }.isSuccess }
            assertEquals(changed, rows().single { it.id == "market" })
        }
    }

    @Test fun comparisonClampsToPriorMonth() {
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
    }

    @Test fun amountCapRejectsOverflowBeforeSaving() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ready()
            tag("add_transaction_fab").performClick()
            "21474836".forEach { digit -> tag("amount_key_$digit").performClick() }
            tag("amount_key_9").performClick()
            tag("amount_display").assertContentDescriptionEquals("Amount \$21,474,836.00")
            tag("amount_key_decimal").performClick()
            tag("amount_key_4").performClick()
            tag("amount_key_8").performClick()
            tag("amount_display").assertContentDescriptionEquals("Amount \$21,474,836.40")
            tag("amount_key_7").performClick()
            tag("amount_display").assertContentDescriptionEquals("Amount \$21,474,836.47")
            tag("save_transaction_button").performClick()
            ui.waitUntil(5000) { rows().any { row -> row.source == "local" && row.cents == -Int.MAX_VALUE } }
            shows("\$21,475,806.47")
        }
    }
}
