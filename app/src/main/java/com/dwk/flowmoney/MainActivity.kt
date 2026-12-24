package com.dwk.flowmoney

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import android.graphics.Color as AndroidColor

class MainActivity : ComponentActivity() {
    private val destinationRequest = MutableStateFlow<PennyDestination?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )
        if (savedInstanceState == null) requestDestinationFrom(intent)
        val db = FlowMoneyDatabase.get(applicationContext)
        val repository = TransactionRepository(db.transactionDao())
        val simpleFinRepository = SimpleFinSyncRepository(applicationContext)
        val viewModel =
            ViewModelProvider(
                this,
                MainViewModel.Factory(
                    repository,
                    simpleFinRepository,
                    db.simpleFinDao().observeAccounts(),
                    budgetDao = db.budgetDao(),
                    refreshWidgets = { PennyWidgetProvider.refreshAll(applicationContext) },
                ),
            ).get(MainViewModel::class.java)
        migrateLegacyPreferencesIfNeeded(viewModel)
        val preferences = PennyPreferences.get(applicationContext)
        setContent {
            val destination by destinationRequest.collectAsStateWithLifecycle()
            val settings by preferences.settings.collectAsStateWithLifecycle()
            FlowMoneyTheme(darkTheme = settings.themeMode.isDark()) {
                FlowMoneyApp(
                    viewModel = viewModel,
                    destination = destination,
                    onDestinationHandled = { destinationRequest.value = null },
                )
            }
        }
    }

    public override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestDestinationFrom(intent)
    }

    private fun migrateLegacyPreferencesIfNeeded(viewModel: MainViewModel) {
        if (viewModel.isInitializationReady) return
        val preferences = getSharedPreferences(KEY_PREFS, Context.MODE_PRIVATE)
        if (preferences.getBoolean(KEY_ROOM_MIGRATED, false)) {
            viewModel.reportInitializationComplete()
            return
        }

        lifecycleScope.launch {
            try {
                val legacyCsv = preferences.getString(KEY_TRANSACTIONS, "").orEmpty()
                if (legacyCsv.isNotBlank()) {
                    viewModel.importTrustedLegacyCsv(legacyCsv)
                    bestEffortWidgetRefresh { refreshPennyWidgets(applicationContext) }
                }
                check(
                    preferences
                        .edit()
                        .putBoolean(KEY_ROOM_MIGRATED, true)
                        .commit(),
                ) { "Could not record legacy migration" }
                viewModel.reportInitializationComplete()
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Throwable) {
                viewModel.reportInitializationComplete(
                    "Saved transaction migration could not be completed; it will retry next launch.",
                )
            }
        }
    }

    private fun requestDestinationFrom(intent: Intent?) {
        intent?.takePennyDestination()?.let { destinationRequest.value = it }
    }

    private companion object {
        const val KEY_PREFS = "flow_money"
        const val KEY_TRANSACTIONS = "transactions_csv"
        const val KEY_ROOM_MIGRATED = "room_migrated"
    }
}
