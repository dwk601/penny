package com.dwk.flowmoney

import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class TransactionRowUiTest {
    @get:Rule val composeRule = createComposeRule()

    private val day = ReportingDay(LocalDate.of(2026, 9, 15), ZoneId.systemDefault())

    @Test
    fun compactWidthAtTwoXFontKeepsFullAmountVisibleAndRowAccessible() {
        val transaction = transaction(id = "compact", cents = Int.MIN_VALUE)
        setTransactionScreen(transaction = transaction, width = 240, fontScale = 2f)
        scrollToTransaction(transaction.id)

        val rowTag = "transaction_content_${transaction.id}"
        val row = composeRule.onNodeWithTag(rowTag).assertIsDisplayed().assertHasClickAction()
        val rowNode = row.fetchSemanticsNode()
        assertTrue(rowNode.boundsInRoot.height / composeRule.density.density >= 48f)
        assertEquals(Role.Button, rowNode.config[SemanticsProperties.Role])
        assertEquals(
            listOf("Edit", "Delete"),
            rowNode.config[SemanticsActions.CustomActions].map { it.label },
        )

        val amountText = "\$21,474,836.48"
        val amount =
            composeRule
                .onNode(
                    hasText(amountText) and hasAnyAncestor(hasTestTag(rowTag)),
                    useUnmergedTree = true,
                ).assertIsDisplayed()
        val amountBounds = amount.fetchSemanticsNode().boundsInRoot
        assertContained(amountText, amountBounds, rowTag, rowNode.boundsInRoot)

        val textLayoutResults = mutableListOf<TextLayoutResult>()
        amount.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
            assertTrue(action(textLayoutResults))
        }
        val textLayout = textLayoutResults.single()
        assertFalse(
            "Amount was clipped at compact width and 2x font scale: $textLayout",
            textLayout.hasVisualOverflow,
        )
        assertEquals(1, textLayout.lineCount)
        assertTrue("Expected reduced font for row width ${rowNode.boundsInRoot.width}: $textLayout", textLayout.layoutInput.style.fontSize.value < 16f)
        val minimumLayoutWidth =
            rowNode.boundsInRoot.width - with(composeRule.density) { 33.dp.toPx() }
        assertTrue(
            "Amount layout width=${textLayout.size.width} did not use the compact row width=${rowNode.boundsInRoot.width}",
            textLayout.size.width >= minimumLayoutWidth,
        )
    }

    @Test
    fun defaultWidthShowsAmountBesideMerchantAndPlaceOnSecondLine() {
        val transaction = transaction("place", -783).copy(
            merchant = "Starbucks", category = "Coffee", source = "simplefin",
            accountName = "Checking", locationCity = "New York", locationState = "NY",
            transactedAtEpochMillis = null, reviewedAtEpochMillis = 1,
        )
        setTransactionScreen(transaction)
        scrollToTransaction(transaction.id)
        composeRule.onNodeWithTag("transaction_content_place").assertContentDescriptionEquals(
            "Starbucks, spent \$7.83, Coffee, New York, NY, Checking, Secondary row text, Posted " +
                java.time.Instant.ofEpochMilli(1L).atZone(ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy")),
        )
        val merchant = composeRule.onNodeWithText("Starbucks", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val amount = composeRule.onNodeWithText("\$7.83", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("amount should share the merchant line", amount.top < merchant.bottom && merchant.top < amount.bottom)
        composeRule.onNodeWithText("Coffee, New York, NY", substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun bankRowUsesPurchaseTimeRatherThanPostingTime() {
        val posted = LocalDateTime.of(2026, 7, 11, 2, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val purchased = LocalDateTime.of(2026, 7, 10, 14, 15).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val transaction = transaction("purchase-time", -100).copy(
            source = "simplefin", accountName = "Checking", occurredAtEpochMillis = posted,
            transactedAtEpochMillis = purchased, reviewedAtEpochMillis = 1,
        )
        setTransactionScreen(transaction)
        scrollToTransaction(transaction.id)
        composeRule.onNodeWithText("Other, Checking, Jul 10, 2:15 PM", substring = true, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("transaction_content_purchase-time").assert(hasContentDescription("Checking, ", substring = true))
    }

    @Test fun activityShowsTheAccountInPlaceOfAMissingCityOnOneLine() {
        val account = "Invented Everyday Checking With A Long Descriptive Name"
        val imported = transaction("imported", -100).copy(accountName = account, note = "")
        val placed = imported.copy(id = "placed", merchant = "Placed", locationCity = "New York", locationState = "NY")
        var tab by mutableStateOf(DashboardTab.Activity)
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.Companion.ForcedSize(DpSize(360.dp, 800.dp))) {
                FlowMoneyTheme { TabScreen(MainUiState(isLoading = false, day = day, sortedTransactions = listOf(imported, placed)), tab) }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        val time = imported.occurredAtDateTime().format(TimeFormatter)
        composeRule.onNode(hasText("Other, Invented", substring = true) and hasAnyAncestor(hasTestTag("transaction_content_imported")), useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(hasText("…, $time", substring = true))
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
        assertFalse("the category and the time stay whole", layouts.single().isLineEllipsized(0))
        composeRule.onNode(hasText("New York, NY", substring = true) and hasAnyAncestor(hasTestTag("transaction_content_placed")), useUnmergedTree = true).assertExists()
        composeRule.onNode(hasText(account, substring = true) and hasAnyAncestor(hasTestTag("transaction_content_placed")), useUnmergedTree = true).assertDoesNotExist()

        composeRule.runOnIdle { tab = DashboardTab.Home }
        composeRule.onNodeWithTag("overview_list").performScrollToNode(hasTestTag("transaction_content_imported"))
        composeRule.onNode(hasText(account, substring = true), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun signsAndWordsTellSpendingIncomeAndTransfersApart() {
        val transfer = transaction("in", 5_000).copy(merchant = "Card payment", flowKind = FlowKind.TRANSFER, accountName = "Savings", note = "")
        val rows = listOf(
            transaction("spent", -1_250).copy(merchant = "Shop", note = ""),
            transaction("received", 1_250).copy(merchant = "Payroll", note = ""),
            transfer,
            transfer.copy(id = "out", cents = -5_000),
        )
        val spoken = mapOf("spent" to "Shop, spent \$12.50", "received" to "Payroll, received \$12.50", "in" to "Card payment, transfer in \$50.00", "out" to "Card payment, transfer out \$50.00")
        val shown = mapOf("spent" to "\$12.50", "received" to "+\$12.50", "in" to "+\$50.00", "out" to "\$50.00")
        setTransactionScreen(rows)
        rows.forEach { row ->
            scrollToTransaction(row.id)
            val inRow = hasAnyAncestor(hasTestTag("transaction_content_${row.id}"))
            composeRule.onNodeWithTag("transaction_content_${row.id}").assert(hasContentDescription(spoken.getValue(row.id), substring = true))
            composeRule.onNode(hasText(shown.getValue(row.id)) and inRow, useUnmergedTree = true).assertIsDisplayed()
            if (row.effectiveFlowKind == FlowKind.TRANSFER) {
                composeRule.onNode(hasText("Transfer, ", substring = true) and hasText("Savings", substring = true) and inRow, useUnmergedTree = true).assertExists()
            }
        }
    }

    @Test fun localRowWithoutPurchaseTimeUsesOccurrenceTime() {
        val occurred = LocalDateTime.of(2026, 7, 10, 9, 45).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val transaction = transaction("local-time", -100).copy(occurredAtEpochMillis = occurred)
        setTransactionScreen(transaction)
        scrollToTransaction(transaction.id)
        composeRule.onNodeWithText("Other, 9:45 AM", substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun overviewRowsUsePostedDateAndAnnounceBothDatesWhenDifferent() {
        val zone = ZoneId.systemDefault()
        val posted = LocalDateTime.of(2026, 7, 10, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val purchase = LocalDateTime.of(2026, 7, 8, 8, 0).atZone(zone).toInstant().toEpochMilli()
        val rows = listOf(
            transaction("different", -100).copy(merchant = "Different", source = "simplefin", occurredAtEpochMillis = posted, transactedAtEpochMillis = purchase, recurringInterval = RecurrenceInterval.Monthly),
            transaction("same", -200).copy(merchant = "Same", source = "simplefin", occurredAtEpochMillis = posted, transactedAtEpochMillis = posted - 60_000),
            transaction("missing", -300).copy(merchant = "Missing", source = "simplefin", occurredAtEpochMillis = posted),
            transaction("local", -400).copy(merchant = "Local", occurredAtEpochMillis = posted, transactedAtEpochMillis = purchase),
        ).map { it.copy(note = "") }
        composeRule.setContent {
            FlowMoneyTheme {
                val state = MainUiState(isLoading = false, day = day, sortedTransactions = rows)
                TabScreen(uiState = state.copy(overview = state.overview.copy(recent = rows)), selectedTab = DashboardTab.Home,
                    onChartRangeModeSelected = {}, onSelectedMonthChange = {}, onEdit = {}, onViewAllTransactions = {}, onDelete = {}, onAddTransaction = {}, onData = {})
            }
        }
        rows.forEach { row ->
            composeRule.onNodeWithTag("overview_list").performScrollToNode(hasTestTag("transaction_content_${row.id}"))
            val date = if (row.id == "different") "Jul 8, posted Jul 10" else "Jul 10"
            val node = composeRule.onNode(hasText(date, substring = true) and hasAnyAncestor(hasTestTag("transaction_content_${row.id}")), useUnmergedTree = true).assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertWhole(layouts.single())
            when (row.id) {
                "different" -> {
                    composeRule.onNodeWithTag("transaction_content_different").assertContentDescriptionEquals("Different, spent \$1.00, needs review, Purchase Jul 8, 2026, 8:00 AM, Posted Jul 10, 2026, Recurring Monthly")
                    composeRule.onNodeWithTag("transaction_repeat_different", useUnmergedTree = true).assertExists()
                }
                "same" -> composeRule.onNodeWithTag("transaction_repeat_same", useUnmergedTree = true).assertDoesNotExist()
                "local" -> composeRule.onNodeWithTag("transaction_content_local").assertContentDescriptionEquals("Local, spent \$4.00, Other, Purchase Jul 8, 2026, 8:00 AM, Posted Jul 10, 2026")
            }
        }
    }

    @Test fun recurringMetadataKeepsCompleteDatesAtCompactTwoX() {
        val zone = ZoneId.systemDefault()
        val posted = LocalDateTime.of(2026, 7, 10, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val purchase = LocalDateTime.of(2026, 7, 8, 8, 0).atZone(zone).toInstant().toEpochMilli()
        val row = transaction("repeat-compact", -1200).copy(source = "simplefin", occurredAtEpochMillis = posted, transactedAtEpochMillis = purchase, recurringInterval = RecurrenceInterval.Monthly)
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.Companion.ForcedSize(DpSize(300.dp, 800.dp))) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.Companion.FontScale(2f)) {
                    FlowMoneyTheme {
                        TransactionRow(transaction = row, day = day, onClick = {}, first = true, last = true, showDate = true)
                    }
                }
            }
        }
        composeRule.onNodeWithTag("transaction_repeat_repeat-compact", useUnmergedTree = true).assertExists()
        val temporal = composeRule.onNodeWithText("Jul 8, posted Jul 10", substring = true, useUnmergedTree = true).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        temporal.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertWhole(layouts.single())
        val description = composeRule.onNodeWithTag("transaction_content_repeat-compact").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].single()
        assertEquals(1, Regex("Recurring Monthly").findAll(description).count())
    }

    @Test fun searchTotalsCountEffectiveNonTransfersIncludingOverrides() {
        val rows = listOf(
            transaction("expense", -100), transaction("income", 200),
            transaction("zero-transfer", 0).copy(flowKind = FlowKind.TRANSFER),
            transaction("override-normal", -300).copy(flowKind = FlowKind.TRANSFER, flowKindOverride = FlowKind.NORMAL),
            transaction("override-transfer", -400).copy(flowKindOverride = FlowKind.TRANSFER),
        )
        var current by mutableStateOf(rows)
        composeRule.setContent {
            FlowMoneyTheme {
                TabScreen(uiState = MainUiState(isLoading = false, day = day, sortedTransactions = current), selectedTab = DashboardTab.Activity,
                    onChartRangeModeSelected = {}, onSelectedMonthChange = {}, onEdit = {}, onViewAllTransactions = {}, onDelete = {}, onAddTransaction = {}, onData = {})
            }
        }
        composeRule.onNodeWithText("3 transactions, \$4.00 spent, \$2.00 income, 2 transfers not counted").assertExists()
        composeRule.onNodeWithTag("transaction_where_filter").performTextInput("merchant name")
        composeRule.onNodeWithText("5 found, \$4.00 spent, \$2.00 income, 2 transfers not counted").assertExists()
        composeRule.onNodeWithTag("transactions_list").performScrollToNode(hasTestTag("transaction_content_zero-transfer"))
        composeRule.onNodeWithTag("transaction_content_zero-transfer").assertExists()
        composeRule.runOnIdle { current = listOf(rows.first()) }
        composeRule.onNodeWithText("1 found, \$1.00 spent").assertExists()
        composeRule.runOnIdle { current = listOf(rows[2]) }
        composeRule.onNodeWithText("1 found, 1 transfer not counted").assertExists()
        composeRule.runOnIdle { current = listOf(rows[2], rows[4]) }
        composeRule.onNodeWithText("2 found, 2 transfers not counted").assertExists()
    }

    @Test fun rowAbove280DpDoesNotStack() = assertAmountPlacement(screenWidth = 324, stacked = false)

    @Test fun longMerchantYieldsToAmount() = assertAmountPlacement(screenWidth = 300, stacked = false, merchantName = "A very long merchant name")

    @Test fun largeFontMovesTheAmountUnderTheMerchant() = assertAmountPlacement(screenWidth = 360, fontScale = 1.5f, stacked = true)

    @Test fun amazonNamesEllipsizeInsteadOfStackingAt360Dp() {
        val names = listOf("AMAZON MKTPLACE PMTS WA", "AMAZON MKTPLACE PMTS WA SEATTLE MARKETPLACE")
        val rows = names.mapIndexed { i, name -> transaction("amazon$i", -12300 - i).copy(merchant = name, occurredAtEpochMillis = 86_400_000L * (i + 1)) }
        setTransactionScreen(rows)
        rows.forEach { row ->
            scrollToTransaction(row.id)
            val merchant = composeRule.onNodeWithText(row.merchant, useUnmergedTree = true)
            val merchantBounds = merchant.fetchSemanticsNode().boundsInRoot
            val amount = composeRule.onNodeWithText(row.displayAmount(), useUnmergedTree = true)
            assertTrue(amount.fetchSemanticsNode().boundsInRoot.top < merchantBounds.bottom)
            val merchantLayout = mutableListOf<TextLayoutResult>()
            merchant.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(merchantLayout) }
            assertTrue(merchantLayout.single().isLineEllipsized(0))
            val amountLayout = mutableListOf<TextLayoutResult>()
            amount.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(amountLayout) }
            assertEquals(16f, amountLayout.single().layoutInput.style.fontSize.value)
        }
    }

    @Test fun largeTextStacksEveryRowAndTruncatesNothing() {
        val rows = listOf(
            transaction("wide", -12_345_678).copy(merchant = "Bramblewood Home & Garden Supply Warehouse 14"),
            transaction("short", -100).copy(merchant = "Short"),
        )
        var scale by mutableStateOf(1.5f)
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.Companion.ForcedSize(DpSize(360.dp, 800.dp))) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.Companion.FontScale(scale)) {
                    FlowMoneyTheme { TabScreen(MainUiState(isLoading = false, day = day, sortedTransactions = rows), DashboardTab.Activity) }
                }
            }
        }
        for (fontScale in listOf(1.5f, 2f)) {
            composeRule.runOnIdle { scale = fontScale }
            rows.forEach { row ->
                scrollToTransaction(row.id)
                val merchant = composeRule.onNodeWithText(row.merchant, useUnmergedTree = true)
                val amount = composeRule.onNodeWithText(row.displayAmount(), useUnmergedTree = true)
                assertTrue("${row.id} amount must stack", amount.fetchSemanticsNode().boundsInRoot.top >= merchant.fetchSemanticsNode().boundsInRoot.bottom)
                listOf(merchant, amount).forEach { node ->
                    val layouts = mutableListOf<TextLayoutResult>()
                    node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    assertWhole(layouts.single())
                }
            }
        }
    }

    @Test fun shortAmountsGiveMerchantMoreRoomWithinSameList() {
        val rows = listOf(transaction("long-amount", -12_345_678).copy(merchant = "First merchant with a name longer than its line"), transaction("short-amount", -100).copy(merchant = "Second merchant with a name longer than its line"))
        setTransactionScreen(rows)
        scrollToTransaction("short-amount")
        val first = composeRule.onNodeWithText("First merchant", substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val second = composeRule.onNodeWithText("Second merchant", substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("short amount should leave more merchant width", second.width > first.width)
    }

    @Test fun metadataKeepsTimeWholeAndEllipsizesPlaceAtOneX() = assertMetadata(1f)
    @Test fun metadataKeepsTimeAndPlaceWholeAtTwoX() = assertMetadata(2f)
    @Test fun recurringMetadataKeepsTimeWholeAtOneX() = assertMetadata(1f, recurring = true)
    @Test fun recurringMetadataKeepsTimeAndPlaceWholeAtTwoX() = assertMetadata(2f, recurring = true)

    private fun assertMetadata(fontScale: Float, recurring: Boolean = false) {
        val posted = LocalDateTime.of(2026, 7, 11, 2, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val purchased = LocalDateTime.of(2026, 7, 10, 14, 15).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val row = transaction("metadata", -100).copy(source = "simplefin", reviewedAtEpochMillis = 1, occurredAtEpochMillis = posted, transactedAtEpochMillis = purchased, locationCity = "An exceptionally long municipality name that must yield", locationState = "NY", recurringInterval = if (recurring) RecurrenceInterval.Monthly else null)
        setTransactionScreen(row, width = 300, fontScale = fontScale)
        scrollToTransaction(row.id)
        if (recurring) composeRule.onNodeWithTag("transaction_repeat_metadata", useUnmergedTree = true).assertExists()
        val shown = "Other, Jul 10, 2:15 PM"
        val layouts = mutableListOf<TextLayoutResult>()
        composeRule.onNodeWithText("$shown, An exceptionally long municipality name that must yield, NY", substring = true, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        if (fontScale >= 1.5f) {
            assertWhole(layout)
        } else {
            val last = layout.lineCount - 1
            assertTrue(layout.isLineEllipsized(last))
            assertTrue("time cut at ${layout.getLineEnd(last, visibleEnd = true)}", layout.getLineEnd(last, visibleEnd = true) >= shown.length)
        }
    }

    /** Measures the drawn lines, because wrapped text reports the width it was offered. */
    private fun assertWhole(layout: TextLayoutResult) {
        assertFalse("$layout", layout.didOverflowHeight)
        repeat(layout.lineCount) {
            assertFalse("$layout", layout.isLineEllipsized(it))
            assertTrue("$layout", layout.getLineRight(it) - layout.getLineLeft(it) <= layout.size.width + 1f)
        }
    }

    private fun assertAmountPlacement(screenWidth: Int, fontScale: Float = 1f, stacked: Boolean, merchantName: String = "Shop") {
        val transaction = transaction("threshold", -783).copy(merchant = merchantName)
        setTransactionScreen(transaction, width = screenWidth, fontScale = fontScale)
        scrollToTransaction(transaction.id)
        val row = composeRule.onNodeWithTag("transaction_content_threshold").fetchSemanticsNode()
        val rowWidthDp = row.boundsInRoot.width / row.layoutInfo.density.density
        val merchant = composeRule.onNodeWithText(merchantName, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val amount = composeRule.onNodeWithText("\$7.83", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("unexpected row width $rowWidthDp", kotlin.math.abs(rowWidthDp - (screenWidth - 32)) < 1f)
        assertEquals(stacked, amount.top >= merchant.bottom)
    }

    @Test
    fun swipeLabelsAreAbsentAtRestAndOnlyShownForActiveDirection() {
        val transaction = transaction(id = "swipe", cents = -1_250)
        setTransactionScreen(transaction = transaction)
        scrollToTransaction(transaction.id)
        val rowTag = "transaction_content_${transaction.id}"

        composeRule.onNodeWithText("Edit").assertDoesNotExist()
        composeRule.onNodeWithText("Delete").assertDoesNotExist()

        composeRule.onNodeWithTag(rowTag).performTouchInput {
            down(center)
            moveBy(Offset(width.toFloat() * 0.25f, 0f))
        }
        composeRule.onNodeWithText("Edit").assertIsDisplayed()
        composeRule.onNodeWithText("Delete").assertDoesNotExist()
        composeRule.onNodeWithTag(rowTag).performTouchInput { up() }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Edit").assertDoesNotExist()
        composeRule.onNodeWithText("Delete").assertDoesNotExist()

        composeRule.onNodeWithTag(rowTag).performTouchInput {
            down(center)
            moveBy(Offset(-width.toFloat() * 0.25f, 0f))
        }
        composeRule.onNodeWithText("Edit").assertDoesNotExist()
        composeRule.onNodeWithText("Delete").assertIsDisplayed()
        composeRule.onNodeWithTag(rowTag).performTouchInput { up() }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Edit").assertDoesNotExist()
        composeRule.onNodeWithText("Delete").assertDoesNotExist()
    }

    private fun setTransactionScreen(transaction: Transaction, width: Int = 360, fontScale: Float = 1f) =
        setTransactionScreen(listOf(transaction), width, fontScale)

    private fun setTransactionScreen(
        transactions: List<Transaction>,
        width: Int = 360,
        fontScale: Float = 1f,
    ) {
        composeRule.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.Companion.ForcedSize(DpSize(width.dp, 800.dp)),
            ) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.Companion.FontScale(fontScale)) {
                    FlowMoneyTheme {
                        TabScreen(
                            uiState = MainUiState(isLoading = false, day = day, sortedTransactions = transactions),
                            selectedTab = DashboardTab.Activity,
                            onChartRangeModeSelected = {},
                            onSelectedMonthChange = {},
                            onEdit = {},
                            onViewAllTransactions = {},
                            onDelete = {},
                            onAddTransaction = {},
                            onData = {},
                        )
                    }
                }
            }
        }
    }

    private fun scrollToTransaction(id: String) {
        composeRule
            .onNodeWithTag("transactions_list")
            .performScrollToNode(hasTestTag("transaction_content_$id"))
    }

    private fun assertContained(
        text: String,
        child: Rect,
        parentTag: String,
        parent: Rect,
    ) {
        assertTrue(
            "$text bounds=$child escaped $parentTag bounds=$parent",
            child.left >= parent.left && child.top >= parent.top &&
                child.right <= parent.right && child.bottom <= parent.bottom,
        )
    }

    private fun transaction(
        id: String,
        cents: Int,
    ) = Transaction(
        id = id,
        occurredAtEpochMillis = 1L,
        merchant = "A merchant name that yields before the amount",
        category = "Other",
        note = "Secondary row text",
        cents = cents,
    )
}
