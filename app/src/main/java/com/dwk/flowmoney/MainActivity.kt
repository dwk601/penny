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
    private val openAddSheetRequests = MutableStateFlow(0)
    private val openOverviewRequests = MutableStateFlow(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )
        if (savedInstanceState == null) {
            requestAddSheetFrom(intent)
            requestOverviewFrom(intent)
        }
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
        setContent {
            val openAddSheetRequest by openAddSheetRequests.collectAsStateWithLifecycle()
            val openOverviewRequest by openOverviewRequests.collectAsStateWithLifecycle()
            FlowMoneyTheme {
                FlowMoneyApp(
                    viewModel = viewModel,
                    openAddSheetRequest = openAddSheetRequest,
                    openOverviewRequest = openOverviewRequest,
                )
            }
        }
    }

    public override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestAddSheetFrom(intent)
        requestOverviewFrom(intent)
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

    private fun requestAddSheetFrom(intent: Intent?) {
        if (intent?.getBooleanExtra(PennyWidgetProvider.EXTRA_OPEN_ADD_TRANSACTION, false) == true) {
            openAddSheetRequests.value = openAddSheetRequests.value + 1
            intent?.removeExtra(PennyWidgetProvider.EXTRA_OPEN_ADD_TRANSACTION)
        }
    }

    private fun requestOverviewFrom(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_OVERVIEW, false) == true) {
            openOverviewRequests.value = openOverviewRequests.value + 1
            intent?.removeExtra(EXTRA_OPEN_OVERVIEW)
        }
    }

    private companion object {
        const val KEY_PREFS = "flow_money"
        const val KEY_TRANSACTIONS = "transactions_csv"
        const val KEY_ROOM_MIGRATED = "room_migrated"
    }
}

internal const val EXTRA_OPEN_OVERVIEW = "com.dwk.flowmoney.OPEN_OVERVIEW"
