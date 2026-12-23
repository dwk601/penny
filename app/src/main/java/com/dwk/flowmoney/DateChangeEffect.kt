package com.dwk.flowmoney

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect

/** Refreshes [viewModel]'s date when the app becomes visible and on clock changes while it stays visible. */
@Composable
internal fun DateChangeEffect(viewModel: MainViewModel) {
    val context = LocalContext.current
    LifecycleStartEffect(viewModel, context) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) = viewModel.refreshDate()
            }
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_DATE_CHANGED)
            }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        viewModel.refreshDate()
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
}
