package com.companion.space.ui.components

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import java.util.UUID

/** A result belongs to one WebChromeClient request. Never reuse its key after navigation or rotation. */
internal class WebDocumentRequest<I, O>(
    private val registry: ActivityResultRegistry,
    private val contract: ActivityResultContract<I, O>,
) {
    private var owner: Any? = null
    private var launcher: ActivityResultLauncher<I>? = null
    private var complete: ((O?) -> Unit)? = null

    fun launch(request: Any, input: I, onResult: (O?) -> Unit) {
        cancel()
        owner = request
        complete = onResult
        try {
            val next = registry.register(UUID.randomUUID().toString(), contract) { result ->
                if (owner === request) finish(result)
            }
            launcher = next
            next.launch(input)
        } catch (_: RuntimeException) {
            if (owner === request) cancel()
        }
    }

    fun cancel() = finish(null)

    /** Chromium already closed this request. Don't call grant/deny a second time. */
    fun forget(request: Any?) {
        if (owner === request) {
            complete = null
            cancel()
        }
    }

    private fun finish(result: O?) {
        val notify = complete
        owner = null
        complete = null
        launcher?.unregister()
        launcher = null
        notify?.invoke(result)
    }
}
