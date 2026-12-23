package com.dwk.flowmoney

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Every foreground the widget draws against the surface it sits on, in both night modes. */
@RunWith(AndroidJUnit4::class)
class PennyWidgetColorValueTest {
    private val textPairs =
        listOf(
            R.color.widget_on to R.color.widget_bg,
            R.color.widget_on_var to R.color.widget_bg,
            R.color.widget_on to R.color.widget_mid,
            R.color.widget_on to R.color.widget_secondary_c,
            R.color.widget_on to R.color.widget_tertiary_c,
            R.color.widget_on to R.color.widget_error_c,
            R.color.widget_on_primary to R.color.widget_primary,
            R.color.widget_on_primary_c to R.color.widget_primary_c,
            R.color.widget_on_secondary_c to R.color.widget_secondary_c,
            R.color.widget_on_tertiary_c to R.color.widget_tertiary_c,
            R.color.widget_on_error_c to R.color.widget_error_c,
        )

    /** WCAG 2.1 SC 1.4.11: the Add fill and the wave must read against the card. */
    private val graphicPairs =
        listOf(
            R.color.widget_primary to R.color.widget_bg,
            R.color.widget_error to R.color.widget_bg,
        )

    @Test
    fun widgetColorsMeetContrastInBothNightModes() {
        listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES).forEach { nightMode ->
            val themed = configuredFor(nightMode)
            listOf(textPairs to 4.5, graphicPairs to 3.0).forEach { (pairs, minimum) ->
                pairs.forEach { (foreground, background) ->
                    val contrast = contrast(themed.getColor(foreground), themed.getColor(background))
                    assertTrue(
                        "${themed.resources.getResourceEntryName(foreground)} on " +
                            "${themed.resources.getResourceEntryName(background)} is $contrast:1 (nightMode=$nightMode)",
                        contrast >= minimum,
                    )
                }
            }
        }
    }

    @Test
    fun systemColorsAreTheExplicitLightAndDarkOnes() {
        val day = configuredFor(Configuration.UI_MODE_NIGHT_NO)
        val night = configuredFor(Configuration.UI_MODE_NIGHT_YES)

        assertEquals(day.getColor(R.color.widget_light_bg), day.getColor(R.color.widget_bg))
        assertEquals(night.getColor(R.color.widget_dark_bg), night.getColor(R.color.widget_bg))
        assertNotEquals(day.getColor(R.color.widget_bg), night.getColor(R.color.widget_bg))
    }

    private fun configuredFor(nightMode: Int): Context {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration =
            Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
            }
        return context.createConfigurationContext(configuration)
    }

    private fun contrast(
        foreground: Int,
        background: Int,
    ): Double {
        val lighter = maxOf(Color.luminance(foreground), Color.luminance(background))
        val darker = minOf(Color.luminance(foreground), Color.luminance(background))
        return (lighter + 0.05) / (darker + 0.05)
    }
}
