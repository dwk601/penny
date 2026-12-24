package com.dwk.flowmoney

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PennyComponentsUiTest {
    @get:Rule val composeRule = createComposeRule()

    private fun compactLargeText(
        dark: Boolean,
        content: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.Companion.ForcedSize(DpSize(360.dp, 780.dp))) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.Companion.FontScale(2f)) {
                    FlowMoneyTheme(darkTheme = dark) { Column(Modifier.width(360.dp)) { content() } }
                }
            }
        }
    }

    @Test
    fun numberPadEntersExactCentsAndAnnouncesThem() {
        var entry by mutableStateOf(pennyAmountEntry(1_200))
        composeRule.setContent {
            FlowMoneyTheme {
                Column {
                    PennyAmountDisplay(entry)
                    PennyNumberPad(onKey = { entry = entry.press(it) })
                }
            }
        }
        fun tap(vararg keys: String) = keys.forEach { composeRule.onNodeWithTag("key-$it").performClick() }
        fun assertCents(expected: Long) = composeRule.runOnIdle { assertEquals(expected, entry.cents) }

        tap("0", "0", "7")
        assertCents(700)
        tap("dot", "dot", "0", "5", "9")
        assertCents(705)
        composeRule.onNodeWithTag("amount_display").assertContentDescriptionEquals("Amount $7.05")
        tap("back", "back", "back", "back")
        assertCents(0)
        tap("9", "9", "9", "9", "9", "9", "9", "9")
        assertCents(999_999_900)
        composeRule.onNodeWithTag("key-back").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun heroAmountAndControlsFitCompactLargeTextInDarkTheme() {
        compactLargeText(dark = true) {
            PennyBigAmount(cents = -123_456_789_012, testTag = "hero")
            PennySegmentedControl(listOf("System", "Light", "Dark"), selectedIndex = 0, onSelect = {})
            PennyBudgetBar(
                title = "Entertainment",
                amount = "$12,345.67 over",
                amountSupporting = "of $20,000",
                status = "Over limit",
                tone = PennyTone.Over,
                progress = 1f,
                onClick = {},
                testTag = "bar",
            )
        }

        val hero = composeRule.onNodeWithTag("hero").assertContentDescriptionEquals("-$1,234,567,890.12")
        val bounds = hero.getUnclippedBoundsInRoot()
        assertTrue("$bounds", bounds.left >= 0.dp && bounds.right <= 360.dp)
        composeRule.onNodeWithTag("segment-2").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithText("$12,345.67 over", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("bar").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
    }

    @Test
    fun segmentedChoiceKeepsRadioSemanticsAndTargetsAtCompactLargeText() {
        var selected by mutableStateOf(1)
        val clicks = mutableListOf<Int>()
        compactLargeText(dark = false) {
            PennySegmentedControl(listOf("Expense", "Income"), selected, onSelect = { clicks += it; selected = it })
        }
        assertTrue(composeRule.onNodeWithTag("segment").fetchSemanticsNode().config.contains(SemanticsProperties.SelectableGroup))
        val group = composeRule.onNodeWithTag("segment").getUnclippedBoundsInRoot()
        val options = listOf("segment-0", "segment-1").map { tag ->
            composeRule.onNodeWithTag(tag)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
        }
        assertTrue("$options in $group", options[0].left >= group.left && options[0].right <= options[1].left && options[1].right <= group.right)
        fun assertSelected(index: Int) = repeat(2) {
            composeRule.onNodeWithTag("segment-$it").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, it == index))
        }
        assertSelected(1)
        composeRule.onNodeWithTag("segment-0").performClick()
        assertSelected(0)
        composeRule.onNodeWithTag("segment-1").performClick()
        assertSelected(1)
        composeRule.runOnIdle { assertEquals(listOf(0, 1), clicks) }
    }

    @Test
    fun categoryGridKeepsOutsideSelectionVisibleAndSearchesEveryLabel() {
        var selected by mutableStateOf<String?>("Charity")
        compactLargeText(dark = false) {
            PennyCategoryGrid(CategoryCatalog.expenseCategories, selected, onSelect = { selected = it })
        }
        val isSelected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)

        composeRule.onNodeWithTag("category-Food").assertIsDisplayed()
        composeRule.onNodeWithTag("category-Charity").assert(isSelected)
        composeRule.onNodeWithTag("category-Debt").assertDoesNotExist()
        composeRule.onNodeWithTag("category-more").performClick()
        composeRule.onNodeWithTag("category-search").performTextInput("deb")
        composeRule.onNodeWithTag("category-option-Debt").performClick()

        composeRule.onNodeWithTag("category-sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("category-Debt").assert(isSelected)
        composeRule.onNodeWithTag("category-Food").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals("Debt", selected) }
    }

    @Test
    fun calendarChangesMonthAndRejectsDatesPastTheLimit() {
        val today = LocalDate.of(2026, 3, 15)
        var picked: LocalDate? = null
        composeRule.setContent {
            FlowMoneyTheme {
                PennyMonthCalendarSheet(today, today, onSelect = { picked = it }, onDismiss = {}, maxDate = today)
            }
        }

        composeRule.onNodeWithTag("calendar_next").assertIsNotEnabled()
        composeRule.onNodeWithTag("day-2026-03-16").assertIsNotEnabled()
        composeRule.onNodeWithTag("calendar_previous").performClick()
        composeRule.onNodeWithText("February 2026").assertIsDisplayed()
        composeRule.onNodeWithTag("day-2026-02-28").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.runOnIdle { assertEquals(LocalDate.of(2026, 2, 28), picked) }
    }

    @Test
    fun displaySettingsPersistAndDriveTheSwitchRow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val stored = context.getSharedPreferences("penny_preferences", Context.MODE_PRIVATE)
        val preferences = PennyPreferences.get(context)
        preferences.setHideWidgetAmounts(false)
        try {
            composeRule.setContent {
                var hidden by remember { mutableStateOf(preferences.settings.value.hideWidgetAmounts) }
                FlowMoneyTheme {
                    PennySwitchRow(
                        title = "Hide amounts",
                        checked = hidden,
                        onCheckedChange = {
                            preferences.setHideWidgetAmounts(it)
                            hidden = it
                        },
                        testTag = "hide",
                    )
                }
            }
            composeRule.onNodeWithTag("hide").performClick()
            preferences.setThemeMode(PennyThemeMode.Dark)

            composeRule.runOnIdle {
                assertEquals(PennySettings(PennyThemeMode.Dark, hideWidgetAmounts = true), preferences.settings.value)
                assertEquals("Dark", stored.getString("theme_mode", null))
                assertTrue(stored.getBoolean("hide_widget_amounts", false))
            }
        } finally {
            preferences.setThemeMode(PennyThemeMode.System)
            preferences.setHideWidgetAmounts(false)
        }
    }

    @Test
    fun theFullScreenSheetSlidesInAndATapHitsWhatIsDrawnThere() =
        withAnimatorScale("1") {
            var taps = 0
            composeRule.mainClock.autoAdvance = false
            showSheetWithTopBar(onTap = { taps++ })
            composeRule.mainClock.advanceTimeBy(64)

            assertFalse("the sheet starts below its place", topBarIsDrawn())
            val image = composeRule.onNodeWithTag("sheet").captureToImage().toPixelMap()
            val x = image.width / 2
            val drawnAt = (0 until image.height).filter { y -> image[x, y].let { it.red > 0.6f && it.green < 0.7f * it.red } }
            assertTrue("the bar is on its way in", drawnAt.isNotEmpty())
            composeRule.onNodeWithTag("sheet").performTouchInput { click(Offset(x.toFloat(), drawnAt[drawnAt.size / 2].toFloat())) }
            composeRule.mainClock.advanceTimeBy(32)
            assertEquals(1, taps)

            composeRule.mainClock.advanceTimeBy(1_000)
            assertTrue("the sheet comes to rest", topBarIsDrawn())
        }

    @Test
    fun aKeyHeldWhileTheSheetSlidesInStillCounts() =
        withAnimatorScale("1") {
            val pressed = mutableListOf<PennyKey>()
            composeRule.mainClock.autoAdvance = false
            showSheetWithTopBar(onKey = pressed::add)
            composeRule.mainClock.advanceTimeBy(64)

            val key = composeRule.onNodeWithTag("sheet_key_5")
            val atStart = key.getUnclippedBoundsInRoot()
            key.performTouchInput { down(Offset(centerX, bottom - 4f)) }
            composeRule.mainClock.advanceTimeBy(160)
            key.performTouchInput { up() }
            composeRule.mainClock.advanceTimeBy(1_000)

            assertEquals(listOf<PennyKey>(PennyKey.Digit(5)), pressed)
            assertEquals("the pad never moves", atStart, key.getUnclippedBoundsInRoot())
        }

    @Test
    fun theFullScreenSheetIsInPlaceAtOnceUnderReducedMotion() =
        withAnimatorScale("0") {
            composeRule.mainClock.autoAdvance = false
            showSheetWithTopBar()
            composeRule.mainClock.advanceTimeByFrame()

            assertTrue(topBarIsDrawn())
        }

    private fun showSheetWithTopBar(
        onTap: () -> Unit = {},
        onKey: (PennyKey) -> Unit = {},
    ) =
        composeRule.setContent {
            FlowMoneyTheme {
                PennyFullScreenSheet(onDismiss = {}, testTag = "sheet") {
                    Box(Modifier.weight(1f).fillMaxWidth().pennySheetRise()) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .background(Color.Red)
                                .clickable(interactionSource = null, indication = null, onClick = onTap),
                        )
                    }
                    PennyNumberPad(onKey = onKey, keyHeight = 56.dp, testTag = "sheet_key", keyTag = { "sheet_key_$it" })
                }
            }
        }

    private fun topBarIsDrawn(): Boolean {
        val image = composeRule.onNodeWithTag("sheet").captureToImage().toPixelMap()
        return (0 until image.height / 4).any { y -> image[image.width / 2, y] == Color.Red }
    }

    private fun withAnimatorScale(
        scale: String,
        block: () -> Unit,
    ) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation

        fun shell(command: String) =
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes().decodeToString().trim() }
        val before = shell("settings get global animator_duration_scale")
        shell("settings put global animator_duration_scale $scale")
        try {
            block()
        } finally {
            if (before == "null") {
                shell("settings delete global animator_duration_scale")
            } else {
                shell("settings put global animator_duration_scale $before")
            }
        }
    }
}
