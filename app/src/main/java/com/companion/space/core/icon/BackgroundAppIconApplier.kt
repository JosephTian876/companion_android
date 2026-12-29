package com.companion.space.core.icon

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Applies any pending `<activity-alias>` launcher icon switch silently once the entire
 * app transitions to the background (`ProcessLifecycleOwner.ON_STOP`), avoiding foreground
 * task/process kills on MIUI, HyperOS, and Android 10+.
 *
 * Skips application while a voice call or watch-together foreground media session is active
 * so background audio/call sessions are never interrupted.
 */
class BackgroundAppIconApplier(
    private val ioScope: CoroutineScope,
    private val appIconManager: Lazy<AppIconManager>,
    private val isMediaSessionBusy: () -> Boolean,
) : DefaultLifecycleObserver {

    override fun onStart(owner: LifecycleOwner) {
        AppIconManager.resetExternalActivityFlow()
    }

    override fun onStop(owner: LifecycleOwner) {
        ioScope.launch {
            runCatching {
                appIconManager.get().applyPendingPresetIfNeeded(
                    canApplyNow = { !isMediaSessionBusy() },
                )
            }
        }
    }
}
