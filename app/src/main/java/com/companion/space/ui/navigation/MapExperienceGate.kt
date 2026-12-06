package com.companion.space.ui.navigation

import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.GatewayStatusData

/**
 * Thin, zero-conflict map capability gate for the adaptive 4-Tab navigation & pure-companion UI.
 *
 * When `MapFeatureMode` / `effectiveMapEnabled` is supplied from `CompanionRepository` or
 * `PrivacySettings`, pass it directly via [overrideEnabled].
 */
object MapExperienceGate {

    /**
     * Resolves whether the paired server currently advertises an active map plugin.
     * Defaults cleanly to `false` when unpaired or connected to a pure companion gateway.
     */
    fun resolveServerMapAvailable(
        gatewayStatus: GatewayStatusData?,
        presence: CompanionPresence?,
    ): Boolean {
        val statusMapAvailable = gatewayStatus?.map?.available == true ||
            gatewayStatus?.capabilities?.map == true
        val presenceMapAvailable = presence?.mapAvailable == true
        return statusMapAvailable || presenceMapAvailable
    }

    /**
     * Resolves effective map UI enablement:
     * - If [overrideEnabled] is non-null (from `MapFeatureMode`), honors it directly.
     * - Otherwise follows [resolveServerMapAvailable] (`false` -> 4-Tab pure companion mode).
     */
    fun resolveEffectiveMapEnabled(
        gatewayStatus: GatewayStatusData?,
        presence: CompanionPresence?,
        overrideEnabled: Boolean? = null,
    ): Boolean = overrideEnabled ?: resolveServerMapAvailable(gatewayStatus, presence)
}
