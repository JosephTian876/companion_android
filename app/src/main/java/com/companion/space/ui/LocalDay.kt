package com.companion.space.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.companion.space.widget.WidgetStateStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/** One date signal for the foreground UI, resampled after a night in the background. */
internal object LocalDay {
    private val current = MutableStateFlow(LocalDate.now())
    val today = current.asStateFlow()

    fun observe(activity: ComponentActivity) {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            private fun sync() {
                val date = LocalDate.now()
                if (current.value == date) return
                current.value = date
                activity.lifecycleScope.launch { WidgetStateStore.refreshAll(activity.applicationContext) }
            }

            private val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = sync()
            }

            override fun onStart(owner: LifecycleOwner) {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_DATE_CHANGED)
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                }
                ContextCompat.registerReceiver(activity, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                sync()
            }

            override fun onStop(owner: LifecycleOwner) {
                activity.unregisterReceiver(receiver)
            }
        })
    }
}
