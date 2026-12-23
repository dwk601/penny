package com.dwk.flowmoney

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.widget.RemoteViews
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.EmptyCoroutineContext

open class PennyWidgetProvider : AppWidgetProvider() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action == ACTION_TOGGLE_PRIVACY) {
            val preferences = PennyPreferences.get(context)
            preferences.setHideWidgetAmounts(!preferences.settings.value.hideWidgetAmounts)
            launchBroadcastUpdate { refreshAll(context.applicationContext) }
        } else if (isRefreshBroadcast(intent.action)) {
            launchBroadcastUpdate { refreshAll(context.applicationContext) }
        } else {
            // APPWIDGET_UPDATE and APPWIDGET_OPTIONS_CHANGED are dispatched exactly once by the base provider.
            super.onReceive(context, intent)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        launchBroadcastUpdate {
            updateWidgets(context.applicationContext, appWidgetManager, appWidgetIds)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        // Padding and the wave are drawn for the current size, so a resize redraws on every version.
        launchBroadcastUpdate {
            updateWidgets(context.applicationContext, appWidgetManager, intArrayOf(appWidgetId))
        }
    }

    /**
     * Runs a suspending update without an application-global or otherwise unowned CoroutineScope.
     * The dispatched work is structured by runBlocking, and the broadcast remains pending until it returns.
     */
    internal open fun launchBroadcastUpdate(update: suspend () -> Unit) {
        val pendingResult = goAsync()
        Dispatchers.IO.dispatch(EmptyCoroutineContext) {
            runWidgetBroadcastUpdateAtRunnableBoundary(update) { pendingResult.finish() }
        }
    }

    companion object {
        const val EXTRA_OPEN_ADD_TRANSACTION = "com.dwk.flowmoney.OPEN_ADD_TRANSACTION"

        /** "activity", "budgets", "review" or "category". */
        internal const val EXTRA_DESTINATION = "com.dwk.flowmoney.DESTINATION"

        /** Exact label of the "category" destination, or the category the Add editor starts with. */
        internal const val EXTRA_CATEGORY = "com.dwk.flowmoney.CATEGORY"

        internal const val OVERVIEW_REQUEST_CODE = 1
        internal const val ADD_REQUEST_CODE = 2
        internal const val ACTION_TOGGLE_PRIVACY = "com.dwk.flowmoney.TOGGLE_WIDGET_PRIVACY"

        private const val DEFAULT_WIDTH_DP = 110
        private const val DEFAULT_HEIGHT_DP = 110

        private val refreshBroadcasts =
            setOf(
                Intent.ACTION_DATE_CHANGED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_LOCALE_CHANGED,
            )

        // Loading and publishing happen under one lock, so an older visible render cannot replace a hidden one.
        private val renderLock = Mutex()

        internal fun isRefreshBroadcast(action: String?): Boolean = action in refreshBroadcasts

        suspend fun refreshAll(context: Context) =
            withContext(Dispatchers.IO) {
                val appContext = context.applicationContext
                val manager = AppWidgetManager.getInstance(appContext)
                val ids = manager.getAppWidgetIds(ComponentName(appContext, PennyWidgetProvider::class.java))
                if (ids.isNotEmpty()) updateWidgets(appContext, manager, ids)
            }

        private suspend fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray,
        ) = renderLock.withLock {
            val snapshot = snapshotOrNull(context)
            val settings = PennyPreferences.get(context).settings.value
            ids.forEach { id ->
                manager.updateAppWidget(id, viewsFor(context, snapshot, settings, manager.getAppWidgetOptions(id)))
            }
        }

        /** Null when the data cannot be read. */
        internal suspend fun snapshotOrNull(
            context: Context,
            loader: suspend (Context) -> PennyWidgetSnapshot = { PennyWidgetSnapshot.load(it) },
        ): PennyWidgetSnapshot? =
            try {
                loader(context)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }

        private fun viewsFor(
            context: Context,
            snapshot: PennyWidgetSnapshot?,
            settings: PennySettings,
            options: Bundle,
        ): RemoteViews {
            val views =
                PennyWidgetViews(
                    context,
                    snapshot,
                    settings,
                    widthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                    heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
                )
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                RemoteViews(
                    WidgetVariant.entries.associate {
                        SizeF(it.minWidthDp.toFloat(), it.minHeightDp.toFloat()) to views.render(it)
                    },
                )
            } else {
                RemoteViews(
                    views.render(landscapeVariantForOptions(options)),
                    views.render(portraitVariantForOptions(options)),
                )
            }
        }

        internal fun landscapeVariantForOptions(options: Bundle): WidgetVariant =
            variantForOptionBounds(
                options,
                AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,
                AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,
            )

        internal fun portraitVariantForOptions(options: Bundle): WidgetVariant =
            variantForOptionBounds(
                options,
                AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,
                AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,
            )

        private fun variantForOptionBounds(
            options: Bundle,
            widthKey: String,
            heightKey: String,
        ): WidgetVariant =
            WidgetVariant.of(
                options.getInt(widthKey).takeIf { it > 0 } ?: DEFAULT_WIDTH_DP,
                options.getInt(heightKey).takeIf { it > 0 } ?: DEFAULT_HEIGHT_DP,
            )

        /** The only way the widget opens the app. */
        internal fun pendingIntent(
            context: Context,
            destination: WidgetDestination,
        ): PendingIntent =
            PendingIntent.getActivity(
                context,
                if (destination is WidgetDestination.Add) ADD_REQUEST_CODE else OVERVIEW_REQUEST_CODE,
                destinationIntent(context, destination),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        internal fun overviewIntent(context: Context): Intent = destinationIntent(context, WidgetDestination.Home)

        internal fun addTransactionIntent(context: Context): Intent = destinationIntent(context, WidgetDestination.Add())

        internal fun destinationIntent(
            context: Context,
            destination: WidgetDestination,
        ): Intent {
            val intent =
                Intent(context, MainActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    )
            // Extras do not distinguish PendingIntents; the data URI does.
            val uri = Uri.Builder().scheme("penny").authority("widget")
            when (destination) {
                WidgetDestination.Home -> {
                    uri.appendPath("home")
                    intent.putExtra(EXTRA_OPEN_OVERVIEW, true)
                }
                is WidgetDestination.Add -> {
                    uri.appendPath("add")
                    intent.putExtra(EXTRA_OPEN_ADD_TRANSACTION, true)
                    destination.category?.let {
                        uri.appendPath(it)
                        intent.putExtra(EXTRA_CATEGORY, it)
                    }
                }
                WidgetDestination.Activity -> {
                    uri.appendPath("activity")
                    intent.putExtra(EXTRA_DESTINATION, "activity")
                }
                WidgetDestination.Budgets -> {
                    uri.appendPath("budgets")
                    intent.putExtra(EXTRA_DESTINATION, "budgets")
                }
                WidgetDestination.Review -> {
                    uri.appendPath("review")
                    intent.putExtra(EXTRA_DESTINATION, "review")
                }
                is WidgetDestination.Category -> {
                    uri.appendPath("category").appendPath(destination.name)
                    intent.putExtra(EXTRA_DESTINATION, "category").putExtra(EXTRA_CATEGORY, destination.name)
                }
            }
            return intent.setData(uri.build())
        }

        internal fun togglePrivacyIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, PennyWidgetProvider::class.java).setAction(ACTION_TOGGLE_PRIVACY),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
    }
}

internal sealed interface WidgetDestination {
    data object Home : WidgetDestination

    data class Add(val category: String? = null) : WidgetDestination

    data object Activity : WidgetDestination

    data object Budgets : WidgetDestination

    data object Review : WidgetDestination

    data class Category(val name: String) : WidgetDestination
}

internal fun runWidgetBroadcastUpdateAtRunnableBoundary(
    update: suspend () -> Unit,
    finish: () -> Unit,
) {
    try {
        runWidgetBroadcastUpdate(update, finish)
    } catch (_: Throwable) {
        // Dispatchers.IO has no exception channel for this Runnable. Contain failures from both
        // the update and PendingResult.finish() after making exactly one finish attempt.
    }
}

internal fun runWidgetBroadcastUpdate(
    update: suspend () -> Unit,
    finish: () -> Unit,
) {
    try {
        runBlocking { update() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        // A later periodic or system-triggered update will retry this local-only refresh.
    } finally {
        finish()
    }
}
