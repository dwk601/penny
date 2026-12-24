package com.dwk.flowmoney

import android.app.UiAutomation
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Injects real input against the real frame clock; a Compose test rule would settle between presses. */
@RunWith(AndroidJUnit4::class)
class EditorRapidInputE2ETest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val automation: UiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun openEditor() {
        FlowMoneyDatabase.resetForTest()
        context.deleteDatabase("flow_money.db")
        context
            .getSharedPreferences("flow_money", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .putBoolean("room_migrated", true)
            .commit()
        scenario = ActivityScenario.launch(PennyWidgetProvider.destinationIntent(context, PennyDestination.AddTransaction()))
        await("the editor") { find("Amount $0.00") }
        awaitStillScreen()
    }

    @After
    fun close() = scenario.close()

    @Test
    fun rapidKeyPressesNeverLoseADigit() {
        val keys = (1..6).map { digit -> bounds(await("key $digit") { find(digit.toString()) }) }
        val delete = bounds(await("delete key") { find("Delete digit") })
        val wrong = mutableListOf<String>()
        for (round in 0 until ROUNDS) {
            val pause = PAUSES_MS[round % PAUSES_MS.size]
            keys.forEach { tap(it, pause) }
            val shown = settled(::amount)
            if (shown != "Amount $123,456.00") wrong += "$pause ms: $shown"
            repeat(keys.size) { tap(delete, 50) }
            await("a cleared amount") { amount().takeIf { it == "Amount $0.00" } }
        }
        assertEquals("wrong amounts", emptyList<String>(), wrong)
    }

    @Test
    fun rapidMerchantTypingSurvivesAnImmediateCategoryTap() {
        tap(bounds(await("merchant field") { find("Merchant (optional)") }), 50)
        await("focus", ::focusedField)
        awaitStillScreen()
        val tiles = listOf("Groceries", "Restaurants").map { it to bounds(await(it) { find(it) }) }
        val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(MERCHANT.toCharArray())
        val wrong = mutableListOf<String>()
        for (round in 0 until ROUNDS) {
            val pause = PAUSES_MS[round % PAUSES_MS.size]
            val (category, tile) = tiles[round % tiles.size]
            events.forEach { event ->
                key(event)
                SystemClock.sleep(pause / 2)
            }
            tap(tile, pause)
            val shown = settled(::merchant)
            val selected = isChosen(category)
            if (shown != MERCHANT || !selected) wrong += "$pause ms: $shown, $category selected: $selected"
            val empty = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "") }
            await("the merchant field", ::focusedField).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, empty)
            await("an empty merchant") { merchant().takeIf(String::isEmpty) }
        }
        assertEquals("wrong entries", emptyList<String>(), wrong)
    }

    private fun tap(
        target: Rect,
        holdMs: Long,
    ) {
        val downAt = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, target.exactCenterX(), target.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            automation.injectInputEvent(event, false)
            event.recycle()
            SystemClock.sleep(holdMs)
        }
    }

    private fun key(event: KeyEvent) {
        val now = SystemClock.uptimeMillis()
        automation.injectInputEvent(KeyEvent(now, now, event.action, event.keyCode, 0, event.metaState), false)
    }

    private fun amount(): String =
        await("an amount") { find("Amount $", prefix = true)?.takeIf(AccessibilityNodeInfo::refresh) }.contentDescription.toString()

    private fun merchant(): String {
        val field = await("the merchant field", ::focusedField)
        return if (field.isShowingHintText) "" else field.text?.toString().orEmpty()
    }

    /** What [read] returns once queued input has been handled, right or wrong. */
    private fun settled(read: () -> String): String {
        var last = read()
        var since = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - since < SETTLE_MS) {
            SystemClock.sleep(50)
            val now = read()
            if (now != last) {
                last = now
                since = SystemClock.uptimeMillis()
            }
        }
        return last
    }

    /** Refreshed, because a found node comes from a cache that can lag behind the screen. */
    private fun focusedField(): AccessibilityNodeInfo? =
        automation.rootInActiveWindow
            ?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?.takeIf { it.refresh() && it.isEditable }

    /** The label can be a child of the tile that carries the state. */
    private fun isChosen(category: String): Boolean =
        listOfNotNull(find(category), find(category)?.parent).any { it.refresh() && (it.isChecked || it.isSelected) }

    private fun find(
        label: String,
        prefix: Boolean = false,
    ): AccessibilityNodeInfo? {
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val labels = listOfNotNull(node.contentDescription, node.text).map(CharSequence::toString)
            if (labels.any { if (prefix) it.startsWith(label) else it == label }) return node
            return (0 until node.childCount).firstNotNullOfOrNull { index -> node.getChild(index)?.let(::search) }
        }
        return automation.rootInActiveWindow?.let(::search)
    }

    /** Bounds are only worth reading once the sheet or the keyboard has stopped moving. */
    private fun awaitStillScreen() = automation.waitForIdle(500, 10_000)

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    private fun <T : Any> await(
        what: String,
        block: () -> T?,
    ): T {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            block()?.let { return it }
            SystemClock.sleep(50)
        }
        throw AssertionError("Timed out waiting for $what")
    }

    private companion object {
        const val ROUNDS = 24
        const val SETTLE_MS = 800L
        const val MERCHANT = "corner lantern cafe"
        val PAUSES_MS = listOf(4L, 10L, 18L, 30L)
    }
}
