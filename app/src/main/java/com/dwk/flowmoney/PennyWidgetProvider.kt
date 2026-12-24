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
import kotlinx.coroutines.NonCancellable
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
        if (intent.action == ACTION_HIDE_AMOUNTS || intent.action == ACTION_SHOW_AMOUNTS) {
            val hidden = intent.action == ACTION_HIDE_AMOUNTS
            launchBroadcastUpdate { setAmountsHidden(context, hidden) }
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
            refresh(context, LauncherWidgets(appWidgetManager, appWidgetIds))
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
            refresh(context, LauncherWidgets(appWidgetManager, intArrayOf(appWidgetId)))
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

        // Explicit rather than a toggle, so that a repeated tap on "Hide" never shows the amounts.
        internal const val ACTION_HIDE_AMOUNTS = "com.dwk.flowmoney.HIDE_WIDGET_AMOUNTS"
        internal const val ACTION_SHOW_AMOUNTS = "com.dwk.flowmoney.SHOW_WIDGET_AMOUNTS"

        private const val DEFAULT_WIDTH_DP = 110
        private const val DEFAULT_HEIGHT_DP = 110

        private val refreshBroadcasts =
            setOf(
                Intent.ACTION_DATE_CHANGED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_LOCALE_CHANGED,
            )

        /** Keeps refreshes in order, so older figures never replace newer ones. */
        private val refreshLock = Mutex()

        /**
         * Held to change privacy and to publish, never to load: hiding does not wait for the database, and a
         * refresh that was already loading publishes with the setting of that moment.
         */
        private val publishLock = Mutex()

        /** Widgets that missed their last frame; guarded by [publishLock]. */
        private val missedIds = mutableSetOf<Int>()

        internal fun isRefreshBroadcast(action: String?): Boolean = action in refreshBroadcasts

        suspend fun refreshAll(context: Context) = refresh(context, LauncherWidgets.all(context))

        internal suspend fun refresh(
            context: Context,
            widgets: PlacedWidgets,
            loader: suspend (Context) -> PennyWidgetSnapshot = { PennyWidgetSnapshot.load(it) },
        ) = withContext(Dispatchers.IO) {
            refreshLock.withLock {
                val placed = widgets.ids().isNotEmpty()
                val snapshot = if (placed) snapshotOrNull(context.applicationContext, loader) else null
                publishLock.withLock {
                    PennyPreferences.get(context).retryUnsavedHide()
                    if (placed) publish(context.applicationContext, widgets, snapshot)
                }
            }
        }

        /**
         * The only way to change widget privacy. Once started it finishes, even if its caller goes away.
         * Hiding masks every widget first, before anything that can fail or take long.
         */
        internal suspend fun setAmountsHidden(
            context: Context,
            hidden: Boolean,
            widgets: PlacedWidgets = LauncherWidgets.all(context),
            loader: suspend (Context) -> PennyWidgetSnapshot = { PennyWidgetSnapshot.load(it) },
        ) = withContext(NonCancellable) {
            // Taking the lock before changing threads keeps quick changes in the order they were made.
            publishLock.withLock {
                withContext(Dispatchers.IO) {
                    try {
                        if (hidden) publish(context.applicationContext, widgets, snapshot = null, hidden = true)
                    } finally {
                        PennyPreferences.get(context).setHideWidgetAmounts(hidden)
                    }
                }
            }
            refresh(context, widgets, loader)
        }

        private fun publish(
            context: Context,
            widgets: PlacedWidgets,
            snapshot: PennyWidgetSnapshot?,
            hidden: Boolean = PennyPreferences.get(context).settings.value.hideWidgetAmounts,
        ) {
            val settings = PennyPreferences.get(context).settings.value.copy(hideWidgetAmounts = hidden)
            (widgets.ids().toSet() + missedIds).forEach { id ->
                try {
                    widgets.update(id, viewsFor(context, snapshot, settings, widgets.options(id)))
                    missedIds -= id
                } catch (_: Exception) {
                    // The other widgets still need this update; the next refresh retries this one.
                    missedIds += id
                }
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
            destination: PennyDestination,
        ): PendingIntent =
            PendingIntent.getActivity(
                context,
                if (destination is PennyDestination.AddTransaction) ADD_REQUEST_CODE else OVERVIEW_REQUEST_CODE,
                destinationIntent(context, destination),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        internal fun destinationIntent(
            context: Context,
            destination: PennyDestination,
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
                PennyDestination.Home -> uri.appendPath("home")
                PennyDestination.Activity -> uri.appendPath("activity")
                PennyDestination.Budgets -> uri.appendPath("budgets")
                PennyDestination.Review -> uri.appendPath("review")
                is PennyDestination.Category -> uri.appendPath("category").appendPath(destination.category.label)
                is PennyDestination.AddTransaction -> {
                    uri.appendPath("add")
                    destination.category?.let { uri.appendPath(it) }
                }
            }
            intent.putPennyDestination(destination)
            return intent.setData(uri.build())
        }

        internal fun privacyIntent(
            context: Context,
            hide: Boolean,
        ): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, PennyWidgetProvider::class.java).setAction(if (hide) ACTION_HIDE_AMOUNTS else ACTION_SHOW_AMOUNTS),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
    }
}

/** The widgets that one refresh draws. */
internal interface PlacedWidgets {
    fun ids(): IntArray

    fun options(id: Int): Bundle

    fun update(
        id: Int,
        views: RemoteViews,
    )
}

private class LauncherWidgets(
    private val manager: AppWidgetManager,
    private val findIds: () -> IntArray,
) : PlacedWidgets {
    constructor(manager: AppWidgetManager, ids: IntArray) : this(manager, { ids })

    override fun ids() = findIds()

    override fun options(id: Int): Bundle = manager.getAppWidgetOptions(id)

    override fun update(
        id: Int,
        views: RemoteViews,
    ) = manager.updateAppWidget(id, views)

    companion object {
        fun all(context: Context): LauncherWidgets {
            val manager = AppWidgetManager.getInstance(context.applicationContext)
            return LauncherWidgets(manager) {
                manager.getAppWidgetIds(ComponentName(context.applicationContext, PennyWidgetProvider::class.java))
            }
        }
    }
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
