package com.companion.space.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.companion.space.core.model.LocationShareMode

/** Only the action that opened the permission dialog may run after the grant. */
sealed interface LocationAction {
    data object Check : LocationAction
    data object UploadOnce : LocationAction
    data class Select(val mode: LocationShareMode) : LocationAction
}

@Composable
fun rememberLocationRequest(
    pairingId: String,
    onResult: (LocationAction, Boolean) -> Unit,
): (LocationAction) -> Unit {
    val context = LocalContext.current
    val permissions = remember {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    // Deliberately not saveable. An abandoned request cannot re-enable sharing on recreation.
    var pending by remember(pairingId) { mutableStateOf<LocationAction?>(null) }
    val complete by rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val action = pending
        pending = null
        if (action != null) complete(action, permissions.any { result[it] == true })
    }
    return { action ->
        when {
            action is LocationAction.Select && action.mode == LocationShareMode.OFF -> {
                pending = null
                complete(action, true)
            }
            pending != null -> Unit
            permissions.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED } ->
                complete(action, true)
            else -> {
                pending = action
                launcher.launch(permissions)
            }
        }
    }
}
