package com.dwk.flowmoney

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import kotlin.math.roundToInt
import kotlin.math.sin

/** Layouts by the smallest widget size, in dp, that fits them; later entries win. */
internal enum class WidgetVariant(
    val layout: Int,
    val minWidthDp: Int,
    val minHeightDp: Int,
    val categoryRows: Int = 0,
) {
    LineNarrow(R.layout.widget_penny_line, 110, 48),
    LineCompact(R.layout.widget_penny_line, 160, 48),
    Line(R.layout.widget_penny_line, 220, 48),
    Small(R.layout.widget_penny_small, 110, 110),
    MediumShort(R.layout.widget_penny_medium, 220, 136),
    Medium(R.layout.widget_penny_medium, 220, 176),
    LargeOneRow(R.layout.widget_penny_large, 220, 276, 1),
    LargeTwoRows(R.layout.widget_penny_large, 220, 326, 2),
    Large(R.layout.widget_penny_large, 220, 376, 3),
    ;

    companion object {
        fun of(
            widthDp: Int,
            heightDp: Int,
        ): WidgetVariant = entries.lastOrNull { widthDp >= it.minWidthDp && heightDp >= it.minHeightDp } ?: LineNarrow
    }
}

private enum class WidgetColor(
    val light: Int,
    val dark: Int,
    val system: Int,
) {
    Background(R.color.widget_light_bg, R.color.widget_dark_bg, R.color.widget_bg),
    Mid(R.color.widget_light_mid, R.color.widget_dark_mid, R.color.widget_mid),
    On(R.color.widget_light_on, R.color.widget_dark_on, R.color.widget_on),
    OnVariant(R.color.widget_light_on_var, R.color.widget_dark_on_var, R.color.widget_on_var),
    Primary(R.color.widget_light_primary, R.color.widget_dark_primary, R.color.widget_primary),
    OnPrimary(R.color.widget_light_on_primary, R.color.widget_dark_on_primary, R.color.widget_on_primary),
    PrimaryContainer(R.color.widget_light_primary_c, R.color.widget_dark_primary_c, R.color.widget_primary_c),
    OnPrimaryContainer(R.color.widget_light_on_primary_c, R.color.widget_dark_on_primary_c, R.color.widget_on_primary_c),
    SecondaryContainer(R.color.widget_light_secondary_c, R.color.widget_dark_secondary_c, R.color.widget_secondary_c),
    OnSecondaryContainer(R.color.widget_light_on_secondary_c, R.color.widget_dark_on_secondary_c, R.color.widget_on_secondary_c),
    TertiaryContainer(R.color.widget_light_tertiary_c, R.color.widget_dark_tertiary_c, R.color.widget_tertiary_c),
    OnTertiaryContainer(R.color.widget_light_on_tertiary_c, R.color.widget_dark_on_tertiary_c, R.color.widget_on_tertiary_c),
    Error(R.color.widget_light_error, R.color.widget_dark_error, R.color.widget_error),
    ErrorContainer(R.color.widget_light_error_c, R.color.widget_dark_error_c, R.color.widget_error_c),
    OnErrorContainer(R.color.widget_light_on_error_c, R.color.widget_dark_on_error_c, R.color.widget_on_error_c),
}

private const val DEFAULT_WAVE_WIDTH_DP = 300
private const val WAVE_INSET_DP = 40
private const val WAVE_HEIGHT_DP = 20
private const val WAVE_TRACK_ALPHA = 56
private const val CENTS_SCALE = 0.42f

/** Binds one snapshot to RemoteViews; a null snapshot renders the unavailable state, or the mask alone when amounts are hidden. */
internal class PennyWidgetViews(
    private val context: Context,
    private val snapshot: PennyWidgetSnapshot?,
    private val settings: PennySettings,
    /** The placed widget's portrait size; zero when the launcher has not reported it. */
    private val widthDp: Int = 0,
    private val heightDp: Int = 0,
) {
    private val hidden = settings.hideWidgetAmounts
    private val overall = snapshot?.budget?.overall
    private val limit = overall?.limitCents
    private val over = !hidden && overall?.status == BudgetStatus.Over
    private val icons = mutableMapOf<ImageVector, Bitmap>()

    fun render(variant: WidgetVariant): RemoteViews {
        val views = RemoteViews(context.packageName, variant.layout)
        val cookie = variant.layout == R.layout.widget_penny_small
        val background =
            when {
                !cookie -> WidgetColor.Background
                over -> WidgetColor.ErrorContainer
                else -> WidgetColor.PrimaryContainer
            }
        views.tint(R.id.widget_background, background)
        if (cookie) squareCookie(views)
        bindHeadline(views, variant)
        bindPrivacy(views, variant)
        val headline = open(if (variant.categoryRows > 0) PennyDestination.Budgets else PennyDestination.Home)
        views.setOnClickPendingIntent(R.id.widget_root, headline)
        views.setOnClickPendingIntent(R.id.widget_amount, headline)
        when (variant.layout) {
            R.layout.widget_penny_line -> bindAdd(views)
            R.layout.widget_penny_medium -> {
                bindAdd(views)
                bindAddLabel(views)
                bindShortcuts(views)
            }
            R.layout.widget_penny_large -> {
                bindAdd(views)
                bindAddLabel(views)
                bindWave(views)
                bindCategories(views, variant.categoryRows)
                bindReview(views)
            }
        }
        return views
    }

    /** Keeps the text and the privacy button on the round background in a cell that is not square. */
    private fun squareCookie(views: RemoteViews) {
        val density = context.resources.displayMetrics.density
        val known = widthDp > 0 && heightDp > 0
        val horizontal = if (known) ((widthDp - heightDp) / 2 * density).roundToInt().coerceAtLeast(0) else 0
        val vertical = if (known) ((heightDp - widthDp) / 2 * density).roundToInt().coerceAtLeast(0) else 0
        views.setViewPadding(R.id.widget_root, horizontal, vertical, horizontal, vertical)
    }

    private fun bindHeadline(
        views: RemoteViews,
        variant: WidgetVariant,
    ) {
        val label =
            context.getString(
                when {
                    snapshot == null -> R.string.widget_initial_label
                    limit == null -> R.string.widget_spent_this_month
                    hidden -> R.string.widget_budget
                    over -> R.string.widget_over_budget
                    else -> R.string.widget_left_to_spend
                },
            )
        val cents = if (limit == null) overall?.spentCents else overall?.remainingCents?.let(Math::abs)
        val compact = variant.layout == R.layout.widget_penny_small || variant.layout == R.layout.widget_penny_line
        val amount: CharSequence
        val description: String
        when {
            hidden -> {
                amount = context.getString(R.string.widget_masked)
                description = context.getString(R.string.widget_amount_hidden)
            }
            cents == null -> {
                amount = context.getString(R.string.widget_unavailable)
                description = amount
            }
            else -> {
                amount = if (compact) wholeDollars(cents, roundUp = over) else smallCents(cents)
                description = MoneyFormatter.formatUsd(cents)
            }
        }
        val content = if (variant.layout == R.layout.widget_penny_small) smallContent() else WidgetColor.On
        val supporting = if (variant.layout == R.layout.widget_penny_small) content else WidgetColor.OnVariant
        views.setTextViewText(R.id.widget_spent_label, label)
        views.textColor(R.id.widget_spent_label, supporting)
        views.setTextViewText(R.id.widget_amount, amount)
        views.textColor(R.id.widget_amount, content)
        views.setContentDescription(R.id.widget_amount, description)
        if (variant.layout == R.layout.widget_penny_line) return

        views.setTextViewText(R.id.widget_count, supportingText(variant))
        views.textColor(R.id.widget_count, supporting)
        views.setViewVisibility(R.id.widget_count, visible(variant != WidgetVariant.MediumShort))
        // Takes the spare height, which a short widget needs for its amount.
        views.setViewVisibility(R.id.widget_headline_space, visible(variant == WidgetVariant.Medium))
        if (snapshot != null && limit == null) {
            views.setOnClickPendingIntent(R.id.widget_count, open(PennyDestination.Budgets))
        }
    }

    private fun supportingText(variant: WidgetVariant): String {
        val budget = snapshot?.budget ?: return context.getString(R.string.widget_open_app)
        if (limit == null) return context.getString(R.string.widget_set_budget)
        val small = variant.layout == R.layout.widget_penny_small
        if (hidden) return context.getString(if (small) R.string.widget_hidden else R.string.widget_amounts_hidden)
        if (variant.categoryRows > 0) {
            return context.getString(
                R.string.widget_spent_of,
                MoneyFormatter.formatUsd(budget.overall.spentCents),
                MoneyFormatter.formatUsd(limit).removeSuffix(".00"),
            )
        }
        val days = budget.daysRemaining
        if (over) return context.resources.getQuantityString(R.plurals.widget_days_left, days, days)
        val daily = wholeDollars(checkNotNull(budget.safePerDayCents), roundUp = false)
        return if (small) {
            context.getString(R.string.widget_per_day, daily)
        } else {
            context.resources.getQuantityString(R.plurals.widget_per_day_for, days, daily, days)
        }
    }

    private fun smallContent() = if (over) WidgetColor.OnErrorContainer else WidgetColor.OnPrimaryContainer

    private fun bindPrivacy(
        views: RemoteViews,
        variant: WidgetVariant,
    ) {
        val small = variant.layout == R.layout.widget_penny_small
        views.setViewVisibility(R.id.widget_privacy_button, visible(variant != WidgetVariant.LineNarrow))
        views.setViewVisibility(R.id.widget_privacy_background, visible(small))
        views.tint(R.id.widget_privacy_background, WidgetColor.Background)
        views.icon(R.id.widget_privacy_icon, if (hidden) PennyIcons.Hidden else PennyIcons.Visible, WidgetColor.On)
        views.setContentDescription(
            R.id.widget_privacy_button,
            context.getString(if (hidden) R.string.widget_show_amounts else R.string.widget_hide_amounts),
        )
        views.setOnClickPendingIntent(R.id.widget_privacy_button, PennyWidgetProvider.privacyIntent(context, hide = !hidden))
    }

    private fun bindAdd(views: RemoteViews) {
        views.tint(R.id.widget_add_background, WidgetColor.Primary)
        views.icon(R.id.widget_add_icon, PennyIcons.Add, WidgetColor.OnPrimary)
        views.setContentDescription(R.id.widget_add_button, context.getString(R.string.widget_add_description))
        views.setOnClickPendingIntent(R.id.widget_add_button, open(PennyDestination.AddTransaction()))
    }

    private fun bindAddLabel(views: RemoteViews) {
        views.setTextViewText(R.id.widget_add_label, context.getString(R.string.widget_add))
        views.textColor(R.id.widget_add_label, WidgetColor.OnPrimary)
    }

    private fun bindShortcuts(views: RemoteViews) {
        // Reapplying to a live widget keeps earlier children, so each slot is cleared first.
        val tiles = snapshot?.shortcuts.orEmpty()
        tiles.forEachIndexed { index, category ->
            val tileId = SHORTCUT_IDS[index]
            val tile = RemoteViews(context.packageName, R.layout.widget_penny_tile)
            tile.tint(R.id.widget_tile_background, WidgetColor.Mid)
            tile.icon(R.id.widget_tile_icon, categoryIcon(category), WidgetColor.On)
            tile.setTextViewText(R.id.widget_tile_label, category)
            tile.textColor(R.id.widget_tile_label, WidgetColor.On)
            tile.setContentDescription(R.id.widget_tile, context.getString(R.string.widget_add_category_description, category))
            tile.setOnClickPendingIntent(R.id.widget_tile, open(PennyDestination.AddTransaction(category)))
            views.removeAllViews(tileId)
            views.addView(tileId, tile)
        }
        SHORTCUT_IDS.forEachIndexed { index, id -> views.setViewVisibility(id, visible(index < tiles.size)) }
    }

    private fun bindWave(views: RemoteViews) {
        val show = !hidden && limit != null
        views.setViewVisibility(R.id.widget_wave, visible(show))
        if (!show) {
            // Reapplying to a live widget keeps earlier bitmaps, which would still hold the progress.
            views.setImageViewResource(R.id.widget_wave_track, 0)
            views.setImageViewResource(R.id.widget_wave_fill, 0)
            return
        }
        val fraction = (checkNotNull(overall).spentCents.toFloat() / checkNotNull(limit)).coerceIn(0f, 1f)
        val density = context.resources.displayMetrics.density.coerceAtMost(2f)
        val waveWidth = if (widthDp > WAVE_INSET_DP) widthDp - WAVE_INSET_DP else DEFAULT_WAVE_WIDTH_DP
        val (track, wave) = waveBitmaps(fraction, waveWidth, density)
        views.setImageViewBitmap(R.id.widget_wave_track, track)
        views.tint(R.id.widget_wave_track, WidgetColor.On)
        views.setInt(R.id.widget_wave_track, "setImageAlpha", WAVE_TRACK_ALPHA)
        views.setImageViewBitmap(R.id.widget_wave_fill, wave)
        views.tint(R.id.widget_wave_fill, if (over) WidgetColor.Error else WidgetColor.Primary)
    }

    private fun bindCategories(
        views: RemoteViews,
        rowLimit: Int,
    ) {
        views.removeAllViews(R.id.widget_categories)
        val rows =
            snapshot
                ?.budget
                ?.categories
                .orEmpty()
                .filter { it.progress.limitCents != null }
                .sortedByDescending { it.progress.spentCents.toDouble() / checkNotNull(it.progress.limitCents) }
                .take(rowLimit)
        views.setViewVisibility(R.id.widget_categories, visible(rows.isNotEmpty()))
        // The rows share a tall widget's spare height; unused slots keep one row from taking it all.
        repeat(rowLimit - rows.size) {
            views.addView(R.id.widget_categories, RemoteViews(context.packageName, R.layout.widget_penny_row_space))
        }
        rows.forEachIndexed { index, row ->
            views.addView(R.id.widget_categories, categoryRow(row, first = index == 0, last = index == rows.lastIndex))
        }
    }

    private fun categoryRow(
        row: CategoryBudget,
        first: Boolean,
        last: Boolean,
    ): RemoteViews {
        val (shape, fill) =
            when {
                first && last -> R.drawable.widget_shape_row_single to R.drawable.widget_shape_row_single_fill
                first -> R.drawable.widget_shape_row_first to R.drawable.widget_shape_row_first_fill
                last -> R.drawable.widget_shape_row_last to R.drawable.widget_shape_row_last_fill
                else -> R.drawable.widget_shape_row_middle to R.drawable.widget_shape_row_middle_fill
            }
        val progress = row.progress
        val views = RemoteViews(context.packageName, R.layout.widget_penny_row)
        views.setImageViewResource(R.id.widget_row_background, shape)
        views.tint(R.id.widget_row_background, WidgetColor.Mid)
        views.icon(R.id.widget_row_icon, categoryIcon(row.category), WidgetColor.On)
        views.setTextViewText(R.id.widget_row_name, row.category)
        views.textColor(R.id.widget_row_name, WidgetColor.On)
        views.textColor(R.id.widget_row_value, WidgetColor.On)
        views.setViewVisibility(R.id.widget_row_fill, visible(!hidden))
        views.setViewVisibility(R.id.widget_row_status, visible(!hidden))
        views.setOnClickPendingIntent(R.id.widget_row, open(PennyDestination.Category(CategoryKey.Named(row.category))))
        if (hidden) {
            views.setTextViewText(R.id.widget_row_value, context.getString(R.string.widget_masked))
            views.setContentDescription(R.id.widget_row, context.getString(R.string.widget_row_hidden_description, row.category))
            return views
        }

        val remaining = checkNotNull(progress.remainingCents)
        val value =
            context.getString(
                if (remaining < 0) R.string.widget_row_over else R.string.widget_row_left,
                MoneyFormatter.formatUsd(Math.abs(remaining)),
            )
        val (status, fillColor, statusIcon) =
            when (progress.status) {
                BudgetStatus.Over -> Triple(R.string.widget_status_over, WidgetColor.ErrorContainer, PennyIcons.Alert)
                BudgetStatus.Near -> Triple(R.string.widget_status_near, WidgetColor.TertiaryContainer, PennyIcons.Warning)
                else -> Triple(R.string.widget_status_on, WidgetColor.SecondaryContainer, PennyIcons.Check)
            }
        views.setImageViewResource(R.id.widget_row_fill, fill)
        views.tint(R.id.widget_row_fill, fillColor)
        views.setInt(R.id.widget_row_fill, "setImageLevel", checkNotNull(progress.percent).coerceIn(0, 100) * 100)
        views.setTextViewText(R.id.widget_row_value, value)
        views.icon(R.id.widget_row_status, statusIcon, WidgetColor.On)
        views.setContentDescription(
            R.id.widget_row,
            context.getString(R.string.widget_row_description, row.category, context.getString(status), value),
        )
        return views
    }

    private fun bindReview(views: RemoteViews) {
        views.setViewVisibility(R.id.widget_review, if (snapshot == null) View.INVISIBLE else View.VISIBLE)
        if (snapshot == null) return
        val count = snapshot.reviewCount
        val pending = count > 0
        val text =
            if (pending) {
                context.resources.getQuantityString(R.plurals.widget_pending_review_count, count, count)
            } else {
                context.getString(R.string.widget_all_categorized)
            }
        val content = if (pending) WidgetColor.OnTertiaryContainer else WidgetColor.OnSecondaryContainer
        views.tint(R.id.widget_review_background, if (pending) WidgetColor.TertiaryContainer else WidgetColor.SecondaryContainer)
        views.setTextViewText(R.id.widget_review_label, text)
        views.textColor(R.id.widget_review_label, content)
        views.icon(R.id.widget_review_icon, if (pending) PennyIcons.Next else PennyIcons.Check, content)
        views.setContentDescription(R.id.widget_review, text)
        views.setOnClickPendingIntent(
            R.id.widget_review,
            open(if (pending) PennyDestination.Review else PennyDestination.Activity),
        )
    }

    private fun open(destination: PennyDestination) = PennyWidgetProvider.pendingIntent(context, destination)

    private fun visible(show: Boolean) = if (show) View.VISIBLE else View.GONE

    private fun smallCents(cents: Long): CharSequence {
        val formatted = MoneyFormatter.formatUsd(cents)
        return SpannableString(formatted).apply {
            setSpan(RelativeSizeSpan(CENTS_SCALE), formatted.indexOf('.'), length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun wholeDollars(
        cents: Long,
        roundUp: Boolean,
    ): String {
        val dollars = if (roundUp) (cents + 99) / 100 else cents / 100
        return MoneyFormatter.formatUsd(dollars * 100).dropLast(3)
    }

    private fun RemoteViews.textColor(
        viewId: Int,
        color: WidgetColor,
    ) = color(viewId, "setTextColor", color)

    private fun RemoteViews.tint(
        viewId: Int,
        color: WidgetColor,
    ) = color(viewId, "setColorFilter", color)

    private fun RemoteViews.color(
        viewId: Int,
        method: String,
        color: WidgetColor,
    ) {
        when {
            settings.themeMode == PennyThemeMode.Light -> setInt(viewId, method, context.getColor(color.light))
            settings.themeMode == PennyThemeMode.Dark -> setInt(viewId, method, context.getColor(color.dark))
            // The launcher picks between the two, so a night mode change needs no refresh.
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                setColorInt(viewId, method, context.getColor(color.light), context.getColor(color.dark))
            else -> setInt(viewId, method, context.getColor(color.system))
        }
    }

    private fun RemoteViews.icon(
        viewId: Int,
        icon: ImageVector,
        color: WidgetColor,
    ) {
        setImageViewBitmap(viewId, icons.getOrPut(icon) { iconBitmap(icon) })
        tint(viewId, color)
    }

    private fun iconBitmap(icon: ImageVector): Bitmap {
        val size = (icon.defaultWidth.value * context.resources.displayMetrics.density).roundToInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(size / icon.viewportWidth, size / icon.viewportHeight)
        for (node in icon.root) {
            if (node !is VectorPath) continue
            canvas.drawPath(node.pathData.toPath().asAndroidPath(), strokePaint(node.strokeLineWidth))
        }
        return bitmap
    }

    private companion object {
        val SHORTCUT_IDS = listOf(R.id.widget_shortcut_1, R.id.widget_shortcut_2, R.id.widget_shortcut_3)
    }
}

private fun strokePaint(width: Float) =
    Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

/** The app's progress wave as two tintable masks: the unspent track and the spent wave. */
private fun waveBitmaps(
    fraction: Float,
    widthDp: Int,
    density: Float,
): Pair<Bitmap, Bitmap> {
    fun bitmap() =
        Bitmap.createBitmap((widthDp * density).roundToInt(), (WAVE_HEIGHT_DP * density).roundToInt(), Bitmap.Config.ARGB_8888)

    fun Bitmap.draw(path: Path) {
        Canvas(this).apply { scale(density, density) }.drawPath(path, strokePaint(8f))
    }

    val end = if (fraction > 0f) maxOf(4f, (widthDp - 8) * fraction + 4) else -11f
    val track = bitmap()
    if (end + 16 < widthDp - 4) {
        track.draw(
            Path().apply {
                moveTo(end + 15, 10f)
                lineTo(widthDp - 4f, 10f)
            },
        )
    }
    val wave = bitmap()
    if (fraction > 0f) {
        val amplitude = if (fraction >= 1f) 0f else 4f

        fun y(x: Float) = 10 + amplitude * sin((x - 4) / 6.4f)
        wave.draw(
            Path().apply {
                moveTo(4f, 10f)
                var x = 6f
                while (x <= end) {
                    lineTo(x, y(x))
                    x += 2
                }
                if (end > 4) lineTo(end, y(end))
            },
        )
    }
    return track to wave
}
