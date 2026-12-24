package com.dwk.flowmoney

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class PennyWidgetIntentTest {
    @get:Rule val composeRule = createEmptyComposeRule()

    @Test
    fun everyVariantFitsEveryStateAtSupportedFontScales() {
        val states =
            listOf(
                "budget" to render(snapshot()),
                "over" to render(snapshot(overallLimit = 1_000)),
                "hidden" to render(snapshot(), hidden = true),
                "no budget" to render(snapshot(overallLimit = null)),
                "huge" to render(snapshot(overallLimit = 99_999_999, spentCents = 2_000_000_000)),
                "unavailable" to render(null),
            )

        listOf(1f, 1.3f, 2f).forEach { fontScale ->
            val configured =
                context.createConfigurationContext(
                    Configuration(context.resources.configuration).apply { this.fontScale = fontScale },
                )
            val density = configured.resources.displayMetrics.density
            val touchTarget = (48 * density).toInt()
            states.forEach { (state, views) ->
                WidgetVariant.entries.forEach { variant ->
                    val description = "$variant, $state, font scale $fontScale"
                    val root = views(variant).applied(variant, configured)
                    val visible = visibleDescendants(root)

                    visible.forEach { child ->
                        val bounds = descendantBounds(root, child)
                        val name = "$description ${viewDescription(configured, child)}"
                        assertTrue("$name has empty bounds $bounds", bounds.width() > 0 && bounds.height() > 0)
                        assertTrue(
                            "$name leaves the widget: $bounds",
                            bounds.left >= 0 && bounds.top >= 0 && bounds.right <= root.width && bounds.bottom <= root.height,
                        )
                    }
                    visible.filterIsInstance<TextView>().forEach { text ->
                        val narrowLabel = variant in NARROW_LINES && text.id == R.id.widget_spent_label
                        assertTextFits(
                            "$description ${viewDescription(configured, text)} '${text.text}'",
                            text,
                            ellipsisPermitted = narrowLabel || text.id in NAME_IDS,
                        )
                    }

                    assertTrue("$description amount", root.findViewById<View>(R.id.widget_amount) in visible)
                    val targets =
                        listOfNotNull(
                            R.id.widget_add_button.takeIf { variant != WidgetVariant.Small },
                            R.id.widget_privacy_button.takeIf { variant != WidgetVariant.LineNarrow },
                        )
                    targets.forEach { id ->
                        val target = root.findViewById<View>(id)
                        assertTrue("$description ${viewDescription(configured, target)} missing", target in visible)
                        assertTrue("$description touch width", target.width >= touchTarget)
                        assertTrue("$description touch height", target.height >= touchTarget)
                        assertTrue("$description has no action", target.hasOnClickListeners())
                    }
                    assertTrue(root.findViewById<View>(R.id.widget_amount).hasOnClickListeners())
                }
            }
        }
    }

    @Test
    fun aOneLineWidgetOffersPrivacyOnceItIsWideEnough() {
        for ((width, offered) in listOf(110 to false, 159 to false, 160 to true, 200 to true, 220 to true)) {
            val variant = WidgetVariant.of(width, 48)
            val root = render(snapshot())(variant).applied(variant, widthDp = width, heightDp = 48)
            val shown = visibleDescendants(root).map { it.id }

            assertEquals("$width dp", offered, R.id.widget_privacy_button in shown)
            assertTrue("$width dp", R.id.widget_add_button in shown)
            assertTextFits("$width dp amount", root.findViewById(R.id.widget_amount), ellipsisPermitted = false)
        }
    }

    @Test
    fun headlineTextStaysTogetherAtEveryHeight() {
        val density = context.resources.displayMetrics.density
        for ((name, state) in listOf("budget" to snapshot(), "no budget" to snapshot(overallLimit = null))) {
            for ((variant, heights) in listOf(WidgetVariant.Medium to listOf(170, 224, 264), WidgetVariant.Large to listOf(370, 420, 520))) {
                for (height in heights) {
                    val root = render(state)(variant).applied(variant, widthDp = 360, heightDp = height)
                    val lines =
                        listOf(R.id.widget_spent_label, R.id.widget_amount, R.id.widget_count).map { id ->
                            val text = root.findViewById<TextView>(id)
                            val bounds = descendantBounds(root, text)
                            val top = bounds.top + text.totalPaddingTop
                            top to top + text.layout.height
                        }
                    lines.zipWithNext { above, below ->
                        val gap = (below.first - above.second) / density
                        assertTrue("$name $variant at $height dp has a $gap dp gap", gap <= 8)
                    }
                }
            }
        }
    }

    @Test
    fun budgetStatesBindTheirLabelAmountAndDailyContext() {
        fun headline(
            snapshot: PennyWidgetSnapshot,
            variant: WidgetVariant = WidgetVariant.Medium,
        ): List<String> {
            val root = render(snapshot)(variant).applied(variant)
            return listOf(R.id.widget_spent_label, R.id.widget_amount, R.id.widget_count)
                .map { root.findViewById<TextView>(it).text.toString() }
        }

        assertEquals(listOf("Left to spend", "$876.55", "$97 a day for 9 days"), headline(snapshot()))
        assertEquals(listOf("Left to spend", "$876", "$97 a day"), headline(snapshot(), WidgetVariant.Small))
        assertEquals(listOf("Left to spend", "$876.55", "$123.45 of $1,000 spent"), headline(snapshot(), WidgetVariant.Large))
        assertEquals(listOf("Over budget by", "$23.45", "9 days left"), headline(snapshot(overallLimit = 10_000)))
        assertEquals(
            "an overage is never rounded down",
            listOf("Over budget by", "$24", "9 days left"),
            headline(snapshot(overallLimit = 10_000), WidgetVariant.Small),
        )
        assertEquals(listOf("Spent this month", "$123.45", "Set a budget"), headline(snapshot(overallLimit = null)))
        assertEquals(listOf("Spent this month", "$0.00", "Set a budget"), headline(snapshot(overallLimit = null, spentCents = 0)))

        val medium = render(snapshot())(WidgetVariant.Medium).applied(WidgetVariant.Medium)
        assertEquals("$876.55", medium.findViewById<View>(R.id.widget_amount).contentDescription.toString())
    }

    @Test
    fun largeWidgetListsTheMostUsedUpLimitsAndAllOfTheReviewQueue() {
        val root = render(snapshot(reviewCount = 4))(WidgetVariant.Large).applied(WidgetVariant.Large)

        assertEquals(
            listOf("Dining, Over limit, $3.45 over", "Travel, On track, $400.00 left"),
            categoryDescriptions(root),
        )
        assertEquals("4 to review", root.findViewById<TextView>(R.id.widget_review_label).text.toString())

        val clear = render(snapshot(categoryLimits = false))(WidgetVariant.Large).applied(WidgetVariant.Large)
        assertEquals(emptyList<String>(), categoryDescriptions(clear))
        assertEquals("All categorized", clear.findViewById<TextView>(R.id.widget_review_label).text.toString())

        val oneRow = render(snapshot())(WidgetVariant.LargeOneRow).applied(WidgetVariant.LargeOneRow)
        assertEquals(1, categoryDescriptions(oneRow).size)
    }

    @Test
    fun reapplyingReplacesRowsAndShortcutsInsteadOfStackingThem() {
        listOf(WidgetVariant.Medium, WidgetVariant.Large).forEach { variant ->
            val views = render(snapshot())(variant)
            val root = views.applied(variant)
            val before = visibleDescendants(root).size

            views.reapply(context, root)
            root.layoutAt(variant.minWidthDp, variant.minHeightDp, context)

            assertEquals("$variant", before, visibleDescendants(root).size)
        }
    }

    @Test
    fun hiddenWidgetsExposeNoMoneyOrProgress() {
        listOf(snapshot(), snapshot(overallLimit = 1_000), snapshot(overallLimit = null)).forEach { snapshot ->
            WidgetVariant.entries.forEach { variant ->
                val root = render(snapshot, hidden = true)(variant).applied(variant)
                val spoken =
                    visibleDescendants(root).flatMap { view ->
                        listOfNotNull((view as? TextView)?.text?.toString(), view.contentDescription?.toString())
                    }

                spoken.forEach { value ->
                    assertFalse("$variant exposes $value", Regex("\\$|\\d+%|over|left to").containsMatchIn(value.lowercase()))
                }
                assertEquals("••••", root.findViewById<TextView>(R.id.widget_amount).text.toString())
                listOf(R.id.widget_wave, R.id.widget_row_fill, R.id.widget_row_status).forEach { id ->
                    val view = root.findViewById<View>(id)
                    assertTrue("$variant shows progress", view == null || view.visibility == View.GONE)
                }
                if (variant == WidgetVariant.Large) {
                    assertTrue(categoryDescriptions(root).all { it.endsWith(", amount hidden") })
                }
            }
        }
    }

    @Test
    fun unreadableDataShowsUnavailableAndNeverAZero() =
        runBlocking {
            val snapshot = PennyWidgetProvider.snapshotOrNull(context) { throw IOException("Room read failed") }
            assertNull(snapshot)

            WidgetVariant.entries.forEach { variant ->
                val root = render(snapshot)(variant).applied(variant)
                val amount = root.findViewById<TextView>(R.id.widget_amount)

                assertEquals("Unavailable", amount.text.toString())
                assertEquals("Unavailable", amount.contentDescription.toString())
                assertTrue(categoryDescriptions(root).isEmpty())
                assertTrue(root.findViewById<View>(R.id.widget_tile) == null)
                assertTrue(visibleDescendants(root).filterIsInstance<TextView>().none { "$" in it.text })
            }
        }

    @Test
    fun savedTransactionsReachTheWidgetWithTheAppsFinancialRules() =
        runBlocking {
            resetDatabase()
            val today = LocalDate.of(2026, 6, 22)
            val zone = ZoneId.of("UTC")
            val noon = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

            fun entity(
                id: String,
                category: String,
                cents: Int,
                source: String = "local",
                flowKind: FlowKind = FlowKind.NORMAL,
                at: Long = noon,
            ) = TransactionEntity(
                id = id,
                occurredAtEpochMillis = at,
                merchant = id,
                category = category,
                note = "",
                cents = cents,
                recurringInterval = null,
                source = source,
                flowKind = flowKind,
            )
            val database = FlowMoneyDatabase.get(context)
            database.transactionDao().upsertAll(
                listOf(
                    entity("pets-1", "Pets", -1_000),
                    entity("pets-2", " Pets ", -1_000),
                    entity("coffee-1", "Coffee", -250),
                    entity("coffee-2", "Coffee\t", -250),
                    entity("coffee-3", "\u00a0Coffee", -1),
                    entity("coffee-4", "Coffee ", -1),
                    entity("refund", "Refund", 9_000),
                    entity("unreviewed-1", "Gas", -2_000, source = "simplefin"),
                    entity("unreviewed-2", "Gas", -2_000, source = "simplefin"),
                    entity("unreviewed-income", "Salary", 4_000, source = "simplefin"),
                    entity("transfer", "Transfer", -50_000, flowKind = FlowKind.TRANSFER),
                    entity("future", "Pets", -70_000, at = noon + 86_400_000),
                ),
            )
            database.budgetDao().changeLimit(BudgetTarget.Overall, 100_000)

            val snapshot = PennyWidgetSnapshot.load(context, today, zone)

            assertEquals(6_502, snapshot.budget.overall.spentCents)
            assertEquals(3, snapshot.reviewCount)
            assertEquals("labels are grouped as the app shows them", listOf("Coffee", "Pets", "Food"), snapshot.shortcuts)
            val medium = render(snapshot)(WidgetVariant.Medium).applied(WidgetVariant.Medium)
            assertEquals(
                listOf("Coffee", "Pets", "Food"),
                visibleDescendants(medium).filter { it.id == R.id.widget_tile_label }.map { (it as TextView).text.toString() },
            )
            assertEquals("$934.98", medium.findViewById<TextView>(R.id.widget_amount).text.toString())
            resetDatabase()
        }

    @Test
    fun privacyButtonsSetTheSettingWithoutTouchingData() =
        runBlocking {
            resetDatabase()
            val dao = FlowMoneyDatabase.get(context).transactionDao()
            dao.upsertAll(
                listOf(
                    TransactionEntity(
                        id = "kept",
                        occurredAtEpochMillis = 1_765_000_000_000,
                        merchant = "Invented shop",
                        category = "Food",
                        note = "",
                        cents = -100,
                        recurringInterval = null,
                    ),
                ),
            )
            val before = dao.getAll()
            val preferences = PennyPreferences.get(context)
            preferences.setHideWidgetAmounts(false)

            val hide = PennyWidgetProvider.privacyIntent(context, hide = true)
            val show = PennyWidgetProvider.privacyIntent(context, hide = false)
            assertFalse(hide == show)
            listOf(hide to true, show to false, hide to true).forEach { (action, expected) ->
                action.send()
                withTimeout(10_000) { preferences.settings.first { it.hideWidgetAmounts == expected } }
            }
            val seen = mutableListOf<Boolean>()
            val watcher = launch(Dispatchers.Unconfined) { preferences.settings.collect { seen += it.hideWidgetAmounts } }
            val handled = CountDownLatch(2)
            repeat(2) { hide.send(context, 0, null, { _, _, _, _, _ -> handled.countDown() }, null) }
            assertTrue(withContext(Dispatchers.IO) { handled.await(30, TimeUnit.SECONDS) })
            watcher.cancel()
            assertEquals("a repeated Hide never shows amounts", listOf(true), seen)

            preferences.setHideWidgetAmounts(false)
            assertEquals(before, dao.getAll())
            resetDatabase()
        }

    @Test
    fun hidingWinsOverADelayedRenderOnEveryPlacedWidget() =
        runBlocking {
            val preferences = PennyPreferences.get(context)
            preferences.setHideWidgetAmounts(false)
            val placed = FakePlacedWidgets(ids = intArrayOf(1, 2, 3), failing = 2)
            try {
                val loading = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val visible =
                    launch(Dispatchers.IO) {
                        PennyWidgetProvider.refresh(context, placed) {
                            loading.complete(Unit)
                            release.await()
                            snapshot()
                        }
                    }
                loading.await()
                val hiding =
                    launch(start = CoroutineStart.UNDISPATCHED) { PennyWidgetProvider.setAmountsHidden(context, true, placed) }
                hiding.cancel()
                release.complete(Unit)
                visible.join()
                hiding.join()

                assertTrue(preferences.settings.value.hideWidgetAmounts)
                assertEquals(setOf(1, 3), placed.drawn.keys)
                placed.drawn.values.forEach { frames ->
                    assertEquals(setOf("Amount hidden"), frames.map(::spokenAmount).toSet())
                }
            } finally {
                preferences.setHideWidgetAmounts(false)
            }
        }

    @Test
    fun hidingMasksEveryWidgetBeforeTheDatabaseAnswers() =
        runBlocking {
            val preferences = PennyPreferences.get(context)
            preferences.setHideWidgetAmounts(false)
            val placed = FakePlacedWidgets(ids = intArrayOf(1, 2))
            val release = CompletableDeferred<Unit>()
            try {
                PennyWidgetProvider.refresh(context, placed) { snapshot() }
                assertEquals(listOf("$876.55", "$876.55"), placed.lastAmounts())

                val loading = CompletableDeferred<Unit>()
                val hiding =
                    launch(Dispatchers.IO) {
                        PennyWidgetProvider.setAmountsHidden(context, true, placed) {
                            loading.complete(Unit)
                            release.await()
                            snapshot()
                        }
                    }
                loading.await()
                assertEquals(listOf("Amount hidden", "Amount hidden"), placed.lastAmounts())
                assertEquals(listOf(2, 2), placed.drawn.values.map { it.size })

                release.complete(Unit)
                hiding.join()
                assertEquals(listOf("Amount hidden", "Amount hidden"), placed.lastAmounts())
                assertEquals(listOf(3, 3), placed.drawn.values.map { it.size })
            } finally {
                release.complete(Unit)
                preferences.setHideWidgetAmounts(false)
            }
        }

    @Test
    fun aWidgetThatMissedItsMaskGetsItWithTheNextRefresh() =
        runBlocking {
            val preferences = PennyPreferences.get(context)
            preferences.setHideWidgetAmounts(false)
            val placed = FakePlacedWidgets(ids = intArrayOf(1, 2))
            try {
                PennyWidgetProvider.refresh(context, placed) { snapshot() }
                placed.failing = 2
                PennyWidgetProvider.setAmountsHidden(context, true, placed) { snapshot() }
                assertEquals(listOf("Amount hidden", "$876.55"), placed.lastAmounts())

                placed.failing = null
                // A resize refreshes only its own widget.
                placed.ids = intArrayOf(1)
                PennyWidgetProvider.refresh(context, placed) { snapshot() }
                assertEquals(listOf("Amount hidden", "Amount hidden"), placed.lastAmounts())
            } finally {
                preferences.setHideWidgetAmounts(false)
            }
        }

    @Test
    fun amountsStayHiddenWhenTheSettingCannotBeSaved() =
        runBlocking {
            val preferences = PennyPreferences.get(context)
            preferences.setHideWidgetAmounts(false)
            val placed = FakePlacedWidgets(ids = intArrayOf(1))
            val folder = File(context.dataDir, "shared_prefs")
            val stored = File(folder, "penny_preferences.xml")

            fun savedAsHidden() = """name="hide_widget_amounts" value="true"""" in stored.readText()
            try {
                assertTrue(folder.setWritable(false))
                PennyWidgetProvider.setAmountsHidden(context, true, placed) { snapshot() }
                assertEquals(listOf("Amount hidden"), placed.lastAmounts())
                assertFalse(savedAsHidden())

                assertTrue(folder.setWritable(true))
                PennyWidgetProvider.refresh(context, placed) { snapshot() }
                assertTrue(savedAsHidden())

                assertTrue(folder.setWritable(false))
                PennyWidgetProvider.setAmountsHidden(context, false, placed) { snapshot() }
                assertTrue(preferences.settings.value.hideWidgetAmounts)
                assertEquals(listOf("Amount hidden"), placed.lastAmounts())
            } finally {
                folder.setWritable(true)
                preferences.setHideWidgetAmounts(false)
            }
        }

    @Test
    fun hidingALiveWidgetClearsItsProgressBitmaps() {
        val root = render(snapshot())(WidgetVariant.Large).applied(WidgetVariant.Large)
        val wave = listOf(R.id.widget_wave_track, R.id.widget_wave_fill).map { root.findViewById<ImageView>(it) }
        assertTrue(wave.all { it.drawable != null })

        render(snapshot(), hidden = true)(WidgetVariant.Large).reapply(context, root)

        assertTrue(wave.all { it.drawable == null })
    }

    private inner class FakePlacedWidgets(
        var ids: IntArray,
        var failing: Int? = null,
    ) : PlacedWidgets {
        val drawn = sortedMapOf<Int, MutableList<RemoteViews>>()

        override fun ids() = ids

        override fun options(id: Int) =
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 360)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 224)
            }

        override fun update(
            id: Int,
            views: RemoteViews,
        ) {
            check(id != failing) { "This widget cannot be drawn" }
            drawn.getOrPut(id) { mutableListOf() } += views
        }

        /** What each widget says now, by id. */
        fun lastAmounts(): List<String> = drawn.values.map { spokenAmount(it.last()) }
    }

    private fun spokenAmount(views: RemoteViews): String =
        views.apply(context, null).findViewById<View>(R.id.widget_amount).contentDescription.toString()

    @Test
    fun forcedThemesUseTheirOwnColoursAndSystemFollowsTheHost() {
        listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES).forEach { nightMode ->
            val host =
                context.createConfigurationContext(
                    Configuration(context.resources.configuration).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
                    },
                )

            fun amountColor(theme: PennyThemeMode): Int =
                PennyWidgetViews(context, snapshot(), PennySettings(themeMode = theme))
                    .render(WidgetVariant.Medium)
                    .applied(WidgetVariant.Medium, host)
                    .findViewById<TextView>(R.id.widget_amount)
                    .currentTextColor

            assertEquals(context.getColor(R.color.widget_light_on), amountColor(PennyThemeMode.Light))
            assertEquals(context.getColor(R.color.widget_dark_on), amountColor(PennyThemeMode.Dark))
            assertEquals(host.getColor(R.color.widget_on), amountColor(PennyThemeMode.System))
        }
    }

    @Test
    fun sizesChooseTheLargestVariantThatFits() {
        assertEquals(WidgetVariant.LineNarrow, WidgetVariant.of(100, 40))
        assertEquals(WidgetVariant.LineNarrow, WidgetVariant.of(159, 104))
        assertEquals(WidgetVariant.LineCompact, WidgetVariant.of(160, 104))
        assertEquals(WidgetVariant.LineCompact, WidgetVariant.of(200, 104))
        assertEquals(WidgetVariant.Line, WidgetVariant.of(360, 104))
        assertEquals(WidgetVariant.Small, WidgetVariant.of(170, 224))
        assertEquals(WidgetVariant.MediumShort, WidgetVariant.of(360, 140))
        assertEquals(WidgetVariant.Medium, WidgetVariant.of(360, 224))
        assertEquals(WidgetVariant.LargeOneRow, WidgetVariant.of(360, 300))
        assertEquals(WidgetVariant.LargeTwoRows, WidgetVariant.of(360, 344))
        assertEquals(WidgetVariant.Large, WidgetVariant.of(360, 460))

        val options =
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 170)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 360)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 104)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 224)
            }
        assertEquals(WidgetVariant.Line, PennyWidgetProvider.landscapeVariantForOptions(options))
        assertEquals(WidgetVariant.Small, PennyWidgetProvider.portraitVariantForOptions(options))
        assertEquals(WidgetVariant.Small, PennyWidgetProvider.portraitVariantForOptions(Bundle()))
    }

    @Test
    fun manifestRefreshActionsResolveAndRouteExplicitlyToWidgetProvider() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val component = ComponentName(context, PennyWidgetProvider::class.java)
        val provider = RecordingPennyWidgetProvider()
        val refreshActions =
            listOf(
                Intent.ACTION_DATE_CHANGED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_LOCALE_CHANGED,
            )

        // Apps cannot forge these protected system broadcasts, so resolve the real manifest filter
        // and invoke the explicitly targeted receiver to cover the app-owned delivery path.
        refreshActions.forEachIndexed { index, action ->
            assertReceiverDeclaresAction(context, component, action)
            val explicitIntent = Intent(action).setComponent(component)
            assertEquals(component, explicitIntent.component)
            provider.onReceive(context, explicitIntent)
            assertEquals(index + 1, provider.refreshDispatchCount)
            assertEquals(0, provider.frameworkUpdateCount)
        }

        assertReceiverDeclaresAction(context, component, AppWidgetManager.ACTION_APPWIDGET_UPDATE)
        provider.onReceive(
            context,
            Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .setComponent(component)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(42)),
        )
        assertEquals(refreshActions.size, provider.refreshDispatchCount)
        assertEquals(1, provider.frameworkUpdateCount)
        assertArrayEquals(intArrayOf(42), provider.frameworkUpdateWidgetIds)
    }

    @Test
    fun refreshBroadcastsExcludeAppWidgetUpdateFromCustomProcessing() {
        assertTrue(PennyWidgetProvider.isRefreshBroadcast(Intent.ACTION_DATE_CHANGED))
        assertTrue(PennyWidgetProvider.isRefreshBroadcast(Intent.ACTION_TIME_CHANGED))
        assertTrue(PennyWidgetProvider.isRefreshBroadcast(Intent.ACTION_TIMEZONE_CHANGED))
        assertTrue(PennyWidgetProvider.isRefreshBroadcast(Intent.ACTION_LOCALE_CHANGED))
        assertFalse(PennyWidgetProvider.isRefreshBroadcast(AppWidgetManager.ACTION_APPWIDGET_UPDATE))
    }

    @Test
    fun widgetDestinationsUseDistinctExplicitImmutableIntents() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val overview = PennyWidgetProvider.destinationIntent(context, PennyDestination.Home)
        val add = PennyWidgetProvider.destinationIntent(context, PennyDestination.AddTransaction())
        val expectedFlags =
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP

        assertEquals(ComponentName(context, MainActivity::class.java), overview.component)
        assertEquals(ComponentName(context, MainActivity::class.java), add.component)
        assertEquals(expectedFlags, overview.flags and expectedFlags)
        assertEquals(expectedFlags, add.flags and expectedFlags)
        assertTrue(overview.getBooleanExtra(EXTRA_OPEN_OVERVIEW, false))
        assertFalse(overview.hasExtra(PennyWidgetProvider.EXTRA_OPEN_ADD_TRANSACTION))
        assertTrue(add.getBooleanExtra(PennyWidgetProvider.EXTRA_OPEN_ADD_TRANSACTION, false))
        assertFalse(add.hasExtra(EXTRA_OPEN_OVERVIEW))
        assertTrue(PennyWidgetProvider.OVERVIEW_REQUEST_CODE != PennyWidgetProvider.ADD_REQUEST_CODE)

        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val overviewPending =
            PendingIntent.getActivity(
                context,
                PennyWidgetProvider.OVERVIEW_REQUEST_CODE,
                overview,
                pendingFlags,
            )
        val addPending =
            PendingIntent.getActivity(
                context,
                PennyWidgetProvider.ADD_REQUEST_CODE,
                add,
                pendingFlags,
            )
        assertTrue(overviewPending.isImmutable)
        assertTrue(addPending.isImmutable)
        assertFalse(overviewPending == addPending)
        overviewPending.cancel()
        addPending.cancel()
    }

    @Test
    fun everyDestinationHasItsOwnPendingIntent() {
        val destinations =
            listOf(
                PennyDestination.Home,
                PennyDestination.Activity,
                PennyDestination.Budgets,
                PennyDestination.Review,
                PennyDestination.AddTransaction(),
                PennyDestination.AddTransaction("Food"),
                PennyDestination.AddTransaction("Travel"),
                PennyDestination.Category(CategoryKey.Named("Food")),
                PennyDestination.Category(CategoryKey.Named("Travel")),
            )
        val pending = destinations.map { PennyWidgetProvider.pendingIntent(context, it) }

        assertEquals(destinations.size, pending.distinct().size)
        assertTrue(pending.all { it.isImmutable })
        val add = PennyWidgetProvider.destinationIntent(context, PennyDestination.AddTransaction("Food"))
        assertTrue(add.getBooleanExtra(PennyWidgetProvider.EXTRA_OPEN_ADD_TRANSACTION, false))
        assertEquals("Food", add.getStringExtra(PennyWidgetProvider.EXTRA_CATEGORY))
        val category = PennyWidgetProvider.destinationIntent(context, PennyDestination.Category(CategoryKey.Named("Food")))
        assertEquals("category", category.getStringExtra(PennyWidgetProvider.EXTRA_DESTINATION))
        assertEquals("Food", category.getStringExtra(PennyWidgetProvider.EXTRA_CATEGORY))
        pending.forEach(PendingIntent::cancel)
    }

    @Test
    fun everyDestinationOpensItsScreenFromColdAndWarmLaunches() {
        resetDatabase()
        context.getSharedPreferences("flow_money", Context.MODE_PRIVATE).edit().clear().putBoolean("room_migrated", true).commit()
        val destinations =
            listOf(
                PennyDestination.Home to "overview_list",
                PennyDestination.Activity to "transactions_list",
                PennyDestination.Budgets to "budgets_list",
                PennyDestination.Review to "review_list",
                PennyDestination.Category(CategoryKey.Named("Travel")) to "category_detail_list",
                PennyDestination.AddTransaction() to "transaction_editor",
                PennyDestination.AddTransaction("Coffee") to "transaction_editor",
            )

        fun assertArrived(
            destination: PennyDestination,
            tag: String,
        ) {
            composeRule.waitUntil(10_000) { runCatching { composeRule.onNodeWithTag(tag).assertIsDisplayed() }.isSuccess }
            if (destination is PennyDestination.AddTransaction) {
                destination.category?.let { composeRule.onNodeWithTag("category_chip_${it.lowercase()}").assertIsSelected() }
            }
        }

        try {
            destinations.forEach { (destination, tag) ->
                ActivityScenario.launch<MainActivity>(PennyWidgetProvider.destinationIntent(context, destination)).use {
                    assertArrived(destination, tag)
                }
            }
            destinations.forEach { (destination, tag) ->
                // onNewIntent replaces the launch intent, so the scenario can no longer close itself.
                val scenario = ActivityScenario.launch(MainActivity::class.java)
                composeRule.onNodeWithTag("tab_insights").performClick().assertIsSelected()
                lateinit var activity: MainActivity
                scenario.onActivity {
                    activity = it
                    it.onNewIntent(PennyWidgetProvider.destinationIntent(it, destination))
                }
                assertArrived(destination, tag)
                scenario.onActivity { it.finishAndRemoveTask() }
                composeRule.waitUntil(10_000) { activity.isDestroyed }
            }
        } finally {
            resetDatabase()
        }
    }

    @Test
    fun theLargeHeadlineOpensBudgetsWhereverItIsTapped() {
        resetDatabase()
        context.getSharedPreferences("flow_money", Context.MODE_PRIVATE).edit().clear().putBoolean("room_migrated", true).commit()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        lateinit var activity: MainActivity
        scenario.onActivity { activity = it }
        try {
            for ((variant, tab) in listOf(WidgetVariant.Large to "tab_budgets", WidgetVariant.Medium to "tab_home")) {
                val root = render(snapshot())(variant).applied(variant)
                for (id in listOf(R.id.widget_root, R.id.widget_amount)) {
                    composeRule.onNodeWithTag("tab_insights").performClick().assertIsSelected()
                    composeRule.runOnUiThread { root.findViewById<View>(id).performClick() }
                    composeRule.waitUntil(10_000) { runCatching { composeRule.onNodeWithTag(tab).assertIsSelected() }.isSuccess }
                }
            }
        } finally {
            scenario.onActivity { it.finishAndRemoveTask() }
            composeRule.waitUntil(10_000) { activity.isDestroyed }
            resetDatabase()
        }
    }

    @Test
    fun coldStartQuickAddWaitsForLearnedHistoryAndRequiresAnAmount() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        // Readiness waits for this legacy row's import, which the open transaction below holds back.
        val learned =
            Transaction(
                id = "learned-travel",
                occurredAtEpochMillis = 1_765_000_000_000,
                merchant = "Should not be seeded",
                category = "Travel",
                note = "Should not be seeded",
                cents = -4_200,
            )
        context
            .getSharedPreferences("flow_money", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .putString("transactions_csv", CsvCodec.encode(listOf(learned)))
            .commit()
        val database = FlowMoneyDatabase.get(context)
        val sqlDatabase = database.openHelper.writableDatabase
        sqlDatabase.beginTransaction()
        var transactionOpen = true
        val scenario = ActivityScenario.launch<MainActivity>(PennyWidgetProvider.destinationIntent(context, PennyDestination.AddTransaction()))

        try {
            composeRule.waitUntil(10_000) {
                runCatching { composeRule.onNodeWithTag("app_loading_state").assertIsDisplayed() }.isSuccess
            }
            composeRule.onNodeWithTag("app_loading_state").assertIsDisplayed()
            composeRule.onNodeWithTag("transaction_editor").assertDoesNotExist()

            sqlDatabase.endTransaction()
            transactionOpen = false

            composeRule.waitUntil(5_000) {
                runCatching {
                    composeRule.onNodeWithTag("transaction_editor").assertIsDisplayed()
                }.isSuccess
            }
            composeRule.onNodeWithTag("category_chip_travel").assertIsSelected()
            composeRule.onNodeWithTag("merchant_field").performScrollTo().assert(
                SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")),
            )
            composeRule.onNodeWithTag("category_chip_travel").performScrollTo().assertIsSelected()
            composeRule.onNodeWithTag("amount_display").assertContentDescriptionEquals("Amount \$0.00")
            composeRule.onNodeWithTag("save_transaction_button").performClick()
            composeRule.onNodeWithText("Enter an amount above \$0").assertIsDisplayed()
            assertTrue(runBlocking { database.transactionDao().getAll() }.size == 1)
        } finally {
            if (transactionOpen) sqlDatabase.endTransaction()
            scenario.close()
            FlowMoneyDatabase.resetForTest()
        }
    }

    @Test
    fun restoredLaunchIntentDoesNotReplayQuickAddAndLiveTapStillRoutes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        context
            .getSharedPreferences("flow_money", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .putBoolean("room_migrated", true)
            .commit()
        val scenario = ActivityScenario.launch<MainActivity>(PennyWidgetProvider.destinationIntent(context, PennyDestination.AddTransaction()))

        try {
            composeRule.onNodeWithTag("transaction_editor").assertIsDisplayed()
            composeRule.onNodeWithTag("amount_key_1").performClick()
            composeRule.onNodeWithTag("merchant_field").performScrollTo().performTextInput("Restored widget draft")
            composeRule.onNodeWithTag("merchant_field").assertTextContains("Restored widget draft")

            // Process restoration can recreate the framework's original launch intent, including its route extra.
            scenario.onActivity { activity ->
                activity.intent.putExtra(PennyWidgetProvider.EXTRA_OPEN_ADD_TRANSACTION, true)
            }
            scenario.recreate()

            composeRule.waitUntil(5_000) {
                runCatching {
                    composeRule.onNodeWithTag("transaction_editor_form").performScrollToNode(hasTestTag("merchant_field"))
                    composeRule.onNodeWithTag("merchant_field").assertTextContains("Restored widget draft")
                }.isSuccess
            }
            composeRule.onNodeWithText("Discard changes?").assertDoesNotExist()

            scenario.onActivity { activity ->
                activity.onNewIntent(PennyWidgetProvider.destinationIntent(activity, PennyDestination.AddTransaction()))
            }
            composeRule.onNodeWithText("Discard changes?").assertIsDisplayed()
            composeRule.onNodeWithText("Keep editing").performClick()
            composeRule.onNodeWithTag("merchant_field").assertTextContains("Restored widget draft")
        } finally {
            scenario.close()
            FlowMoneyDatabase.resetForTest()
        }
    }

    @Test
    fun restoredLaunchIntentDoesNotReplayOverviewAndLiveTapStillRoutes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        context
            .getSharedPreferences("flow_money", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .putBoolean("room_migrated", true)
            .commit()
        val scenario = ActivityScenario.launch<MainActivity>(PennyWidgetProvider.destinationIntent(context, PennyDestination.Home))

        try {
            composeRule.onNodeWithTag("tab_activity").performClick().assertIsSelected()

            // Mirror a process-restored launch intent rather than the in-process object whose extra was removed.
            scenario.onActivity { activity ->
                activity.intent.putExtra(EXTRA_OPEN_OVERVIEW, true)
            }
            scenario.recreate()

            composeRule.onNodeWithTag("tab_activity").assertIsSelected()
            scenario.onActivity { activity ->
                activity.onNewIntent(PennyWidgetProvider.destinationIntent(activity, PennyDestination.Home))
            }
            composeRule.onNodeWithTag("tab_home").assertIsSelected()
        } finally {
            scenario.close()
            FlowMoneyDatabase.resetForTest()
        }
    }

    @Test
    fun onNewIntentRoutesExistingActivityToDistinctDestinations() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        context
            .getSharedPreferences("flow_money", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .putBoolean("room_migrated", true)
            .commit()
        val scenario = ActivityScenario.launch(MainActivity::class.java)

        composeRule.onNodeWithTag("tab_activity").performClick().assertIsSelected()
        scenario.onActivity { activity ->
            activity.onNewIntent(PennyWidgetProvider.destinationIntent(activity, PennyDestination.Home))
        }
        composeRule.onNodeWithTag("tab_home").assertIsSelected()
        scenario.onActivity { activity ->
            activity.onNewIntent(PennyWidgetProvider.destinationIntent(activity, PennyDestination.AddTransaction()))
        }
        composeRule.onNodeWithTag("transaction_editor").assertIsDisplayed()
        composeRule.onNodeWithTag("amount_key_1").performClick()
        composeRule.onNodeWithTag("merchant_field").performScrollTo().performTextInput("Dirty widget draft")

        scenario.onActivity { activity ->
            activity.onNewIntent(PennyWidgetProvider.destinationIntent(activity, PennyDestination.AddTransaction()))
        }
        composeRule.onNodeWithText("Discard changes?").assertIsDisplayed()
        composeRule.onNodeWithText("Keep editing").performClick()
        composeRule.onNodeWithTag("merchant_field").assertTextContains("Dirty widget draft")

        scenario.onActivity { activity ->
            activity.onNewIntent(PennyWidgetProvider.destinationIntent(activity, PennyDestination.AddTransaction()))
        }
        composeRule.onNodeWithText("Discard changes?").assertIsDisplayed()
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.onNodeWithTag("merchant_field").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")),
        )
        composeRule.onNodeWithTag("amount_display").assertContentDescriptionEquals("Amount $0.00")
        scenario.onActivity { it.finishAndRemoveTask() }
    }

    private class RecordingPennyWidgetProvider : PennyWidgetProvider() {
        var refreshDispatchCount = 0
            private set
        var frameworkUpdateCount = 0
            private set
        var frameworkUpdateWidgetIds = intArrayOf()
            private set

        override fun launchBroadcastUpdate(update: suspend () -> Unit) {
            refreshDispatchCount += 1
        }

        override fun onUpdate(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
        ) {
            frameworkUpdateCount += 1
            frameworkUpdateWidgetIds = appWidgetIds.copyOf()
        }
    }

    @Suppress("DEPRECATION")
    private fun assertReceiverDeclaresAction(
        context: Context,
        component: ComponentName,
        action: String,
    ) {
        val match =
            context.packageManager
                .queryBroadcastReceivers(
                    Intent(action).setPackage(context.packageName),
                    PackageManager.GET_RESOLVED_FILTER,
                ).firstOrNull {
                    ComponentName(it.activityInfo.packageName, it.activityInfo.name) == component
                }
        assertTrue("$action is not declared for $component", match != null)
        assertTrue("$action did not resolve through its manifest filter", match?.filter?.hasAction(action) == true)
    }

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun resetDatabase() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
    }

    /** June 22nd, with $123.45 spent and nine days left. */
    private fun snapshot(
        overallLimit: Long? = 100_000,
        spentCents: Int = 12_345,
        categoryLimits: Boolean = true,
        reviewCount: Int = 0,
    ): PennyWidgetSnapshot {
        val today = LocalDate.of(2026, 6, 22)
        val zone = ZoneId.of("UTC")
        val at = today.atStartOfDay(zone).toInstant().toEpochMilli()

        fun expense(
            category: String,
            cents: Int,
        ) = Transaction(id = category, occurredAtEpochMillis = at, merchant = category, category = category, note = "", cents = -cents)
        val dining = spentCents / 2
        val limits =
            listOfNotNull(overallLimit?.let { BudgetLimitEntity(BudgetScope.OVERALL, "", it) }) +
                if (categoryLimits) {
                    listOf(
                        BudgetLimitEntity(BudgetScope.CATEGORY, "Travel", 40_000 + (spentCents - dining).toLong()),
                        BudgetLimitEntity(BudgetScope.CATEGORY, "Dining", (dining - 345).coerceAtLeast(1).toLong()),
                    )
                } else {
                    emptyList()
                }
        return PennyWidgetSnapshot(
            budget =
                BudgetAnalytics.snapshot(
                    limits = limits,
                    transactions = listOf(expense("Dining", dining), expense("Travel", spentCents - dining)),
                    earliestEpochMillis = at,
                    today = today,
                    zoneId = zone,
                ),
            reviewCount = reviewCount,
            shortcuts = listOf("Food", "Home improvement and garden supplies", "Restaurants"),
        )
    }

    private fun render(
        snapshot: PennyWidgetSnapshot?,
        hidden: Boolean = false,
    ): (WidgetVariant) -> RemoteViews =
        PennyWidgetViews(context, snapshot, PennySettings(hideWidgetAmounts = hidden))::render

    private fun RemoteViews.applied(
        variant: WidgetVariant,
        host: Context = context,
        widthDp: Int = variant.minWidthDp,
        heightDp: Int = variant.minHeightDp,
    ): ViewGroup = (apply(host, null) as ViewGroup).also { it.layoutAt(widthDp, heightDp, host) }

    private fun ViewGroup.layoutAt(
        widthDp: Int,
        heightDp: Int,
        host: Context,
    ) {
        val density = host.resources.displayMetrics.density
        measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density + 0.5f).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((heightDp * density + 0.5f).toInt(), View.MeasureSpec.EXACTLY),
        )
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun categoryDescriptions(root: ViewGroup): List<String> =
        visibleDescendants(root).filter { it.id == R.id.widget_row }.map { it.contentDescription.toString() }

    private fun visibleDescendants(root: ViewGroup): List<View> =
        buildList {
            fun addVisibleChildren(parent: ViewGroup) {
                repeat(parent.childCount) { index ->
                    val child = parent.getChildAt(index)
                    if (child.visibility == View.VISIBLE) {
                        add(child)
                        if (child is ViewGroup) addVisibleChildren(child)
                    }
                }
            }
            addVisibleChildren(root)
        }

    private fun assertTextFits(
        description: String,
        textView: TextView,
        ellipsisPermitted: Boolean,
    ) {
        val layout = requireNotNull(textView.layout) { "$description has no text layout" }
        assertTrue("$description exceeds maxLines", layout.lineCount <= textView.maxLines)
        assertTrue(
            "$description text layout height ${layout.height} exceeds content height " +
                "${textView.height - textView.compoundPaddingTop - textView.compoundPaddingBottom}",
            layout.height <= textView.height - textView.compoundPaddingTop - textView.compoundPaddingBottom,
        )
        if (ellipsisPermitted) {
            assertEquals("$description truncation policy", TextUtils.TruncateAt.END, textView.ellipsize)
        } else {
            repeat(layout.lineCount) { line ->
                assertEquals("$description ellipsized line $line", 0, layout.getEllipsisCount(line))
            }
            assertEquals(
                "$description did not lay out all required text",
                textView.text.length,
                layout.getLineEnd(layout.lineCount - 1),
            )
        }
    }

    private fun viewDescription(
        context: Context,
        view: View,
    ): String =
        if (view.id == View.NO_ID) {
            view.javaClass.simpleName
        } else {
            context.resources.getResourceEntryName(view.id)
        }

    private fun descendantBounds(
        root: ViewGroup,
        child: View,
    ): Rect =
        Rect(0, 0, child.width, child.height).also {
            root.offsetDescendantRectToMyCoords(child, it)
        }

    private companion object {
        val NARROW_LINES = setOf(WidgetVariant.LineNarrow, WidgetVariant.LineCompact)
        val NAME_IDS = setOf(R.id.widget_row_name, R.id.widget_tile_label)
    }
}
