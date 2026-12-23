package com.dwk.flowmoney

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class FlowMoneyApplication : Application() {
    internal val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // ponytail: block startup once so a migrated credential cannot outlive its deleted profile.
        runBlocking { SimpleFinMigrationCleanup.run(this@FlowMoneyApplication) }
        TransactionLocationBackfill.start(this)
        PennyPreferences
            .get(this)
            .settings
            .map { it.themeMode }
            .distinctUntilChanged()
            .drop(1)
            .onEach { refreshWidgets() }
            .launchIn(applicationScope)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Before Android 12 widget colours are resolved at render time, not by the launcher.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) applicationScope.launch { refreshWidgets() }
    }

    private suspend fun refreshWidgets() = bestEffortWidgetRefresh { PennyWidgetProvider.refreshAll(this) }
}

internal object SimpleFinMigrationCleanup {
    internal const val PREFERENCES = "simplefin_migration_cleanup"
    internal const val COMPLETE = "v5_disconnection_complete"

    suspend fun run(context: Context) {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (preferences.getBoolean(COMPLETE, false)) return
        run(context, FlowMoneyDatabase.get(context), preferences)
    }

    suspend fun run(context: Context, db: FlowMoneyDatabase) {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (preferences.getBoolean(COMPLETE, false)) return
        run(context, db, preferences)
    }

    private suspend fun run(
        context: Context,
        db: FlowMoneyDatabase,
        preferences: android.content.SharedPreferences,
    ) {
        if (db.simpleFinDao().getProfile() == null) {
            SimpleFinCredentialStore(context).delete()
            SimpleFinSyncWorker.cancel(context)
        }
        check(preferences.edit().putBoolean(COMPLETE, true).commit()) {
            "SimpleFIN migration cleanup could not be recorded"
        }
    }
}
