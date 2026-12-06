package com.companion.space.widget

import android.content.Context
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import com.companion.space.core.sync.OfflineOutboxSyncWorker
import com.companion.space.data.repository.CompanionRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.withTimeoutOrNull

enum class WidgetLayoutTier {
    COMPACT,
    STANDARD,
    EXPANDED,
}

/**
 * Shared [androidx.glance.appwidget.SizeMode.Responsive] breakpoints and pure layout tier
 * classifiers for all 3 Jetpack Glance desktop widgets (`2x2`, `4x2`, `4x4`).
 */
object WidgetResponsiveLayout {
    val MINI_COMPACT = DpSize(110.dp, 110.dp)
    val MINI_EXPANDED = DpSize(180.dp, 140.dp)
    val MINI_SIZES: Set<DpSize> = setOf(MINI_COMPACT, MINI_EXPANDED)

    val DUAL_COMPACT = DpSize(250.dp, 110.dp)
    val DUAL_WIDE = DpSize(320.dp, 140.dp)
    val DUAL_CITY_SIZES: Set<DpSize> = setOf(DUAL_COMPACT, DUAL_WIDE)

    val DASHBOARD_COMPACT = DpSize(240.dp, 190.dp)
    val DASHBOARD_MEDIUM = DpSize(270.dp, 250.dp)
    val DASHBOARD_EXPANDED = DpSize(330.dp, 300.dp)
    val DASHBOARD_SIZES: Set<DpSize> = setOf(
        DASHBOARD_COMPACT,
        DASHBOARD_MEDIUM,
        DASHBOARD_EXPANDED,
    )

    fun resolveMiniTier(size: DpSize): WidgetLayoutTier = when {
        size.width >= MINI_EXPANDED.width && size.height >= MINI_EXPANDED.height -> WidgetLayoutTier.EXPANDED
        else -> WidgetLayoutTier.COMPACT
    }

    fun resolveDualCityTier(size: DpSize): WidgetLayoutTier = when {
        size.width >= DUAL_WIDE.width || size.height >= DUAL_WIDE.height -> WidgetLayoutTier.EXPANDED
        else -> WidgetLayoutTier.COMPACT
    }

    fun resolveDashboardTier(size: DpSize): WidgetLayoutTier = when {
        size.width >= DASHBOARD_EXPANDED.width && size.height >= DASHBOARD_EXPANDED.height -> WidgetLayoutTier.EXPANDED
        size.height >= DASHBOARD_MEDIUM.height -> WidgetLayoutTier.STANDARD
        else -> WidgetLayoutTier.COMPACT
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetRefreshEntryPoint {
    fun companionRepository(): CompanionRepository
}

/**
 * Silent 1-tap Jetpack Glance [ActionCallback] that syncs live companion presence & map state
 * directly from the home-screen widget without launching `MainActivity`.
 */
class RefreshCompanionWidgetAction : ActionCallback {

    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val appContext = context.applicationContext
        val refreshedViaGateway = runCatching {
            val entryPoint = EntryPointAccessors.fromApplication(
                appContext,
                WidgetRefreshEntryPoint::class.java,
            )
            withTimeoutOrNull(SYNC_TIMEOUT_MS) {
                entryPoint.companionRepository().refreshAll()
            } != null
        }.getOrDefault(false)

        // Opportunistically wake WorkManager offline outbox if any queued entries remain
        OfflineOutboxSyncWorker.enqueue(appContext)

        if (!refreshedViaGateway) {
            // Even offline, update timestamp & re-render all Glance widgets cleanly
            WidgetStateStore.touchAndRefreshAll(appContext)
        }
    }

    companion object {
        private const val SYNC_TIMEOUT_MS = 8_000L
    }
}
