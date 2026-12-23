package com.dwk.flowmoney

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Typography contract for the widget layouts. Launchers ignore bundled fonts in RemoteViews, so the
 * widgets use the system family with the design's weights, tabular figures and auto-size ceilings.
 * Fitting is covered by PennyWidgetIntentTest and PennyWidgetResourceTest.
 */
@RunWith(AndroidJUnit4::class)
class PennyWidgetTypeResourceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private val layouts =
        listOf(
            R.layout.widget_penny_line,
            R.layout.widget_penny_small,
            R.layout.widget_penny_medium,
            R.layout.widget_penny_large,
            R.layout.widget_penny_tile,
            R.layout.widget_penny_row,
            R.layout.widget_penny_initial,
            R.layout.widget_penny_preview,
        )

    @Test
    fun everyTextAutoSizesOnOneScaleWithTabularFigures() {
        layouts.forEach { layout ->
            textViews(layout).forEach { text ->
                val name = "${context.resources.getResourceEntryName(layout)}.${context.resources.getResourceEntryName(text.id)}"
                assertEquals("$name autosize", TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM, text.autoSizeTextType)
                assertTrue("$name floor", text.autoSizeMinTextSize >= dp(6f) - 1)
                if (layout != R.layout.widget_penny_initial && layout != R.layout.widget_penny_preview) {
                    assertEquals("$name figures", "tnum", text.fontFeatureSettings)
                    assertTrue("$name weight ${text.typeface.weight}", text.typeface.weight >= 600)
                }
            }
        }
    }

    @Test
    fun amountCeilingsFollowTheDesignScale() {
        mapOf(
            R.layout.widget_penny_line to 22f,
            R.layout.widget_penny_small to 48f,
            R.layout.widget_penny_medium to 46f,
            R.layout.widget_penny_large to 52f,
        ).forEach { (layout, maximum) ->
            val amount = textViews(layout).single { it.id == R.id.widget_amount }
            val expected = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, maximum, context.resources.displayMetrics)

            assertEquals(context.resources.getResourceEntryName(layout), expected, amount.autoSizeMaxTextSize.toFloat(), 1f)
            assertTrue("amount is the heaviest text", amount.typeface.weight >= 700)
        }
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)

    private fun textViews(layout: Int): List<TextView> {
        val found = mutableListOf<TextView>()

        fun visit(view: View) {
            if (view is TextView) found += view
            if (view is ViewGroup) repeat(view.childCount) { visit(view.getChildAt(it)) }
        }
        visit(RemoteViews(context.packageName, layout).apply(context, null))
        return found
    }
}
