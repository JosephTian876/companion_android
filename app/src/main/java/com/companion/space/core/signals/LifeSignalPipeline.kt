package com.companion.space.core.signals

import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.LifeSignalBatchRequest
import com.companion.space.core.model.LifeSignalCardPayload
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.TravelCompanionController
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.executeWithAutoAuthRetry
import com.companion.space.core.model.LifeSignalDetailLevel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Off-main-thread (`Dispatchers.Default`) life-signal pipeline bridging `NowPlayingListenerService`
 * to [TieredPayloadExtractor], [LifeCardRuleRegistry], [LifeSignalDetailProjector],
 * [ThrottleCoalescer], [LocalNotificationLabBuffer], [TravelCompanionController] (auto `TripPlan`
 * sync for 12306/航旅纵横/飞常准), and [GatewayApiClient.uploadLifeSignals] (with 404/405 silent degrade).
 */
@Singleton
class LifeSignalPipeline private constructor(
    private val privacySettingsStore: PrivacySettingsStore,
    private val authRepository: AuthRepository,
    private val apiClient: GatewayApiClient,
    private val travelCompanionController: TravelCompanionController,
    private val processingDispatcher: CoroutineDispatcher,
    private val coalescer: ThrottleCoalescer,
) {

    @Inject
    constructor(
        privacySettingsStore: PrivacySettingsStore,
        authRepository: AuthRepository,
        apiClient: GatewayApiClient,
        travelCompanionController: TravelCompanionController,
    ) : this(
        privacySettingsStore = privacySettingsStore,
        authRepository = authRepository,
        apiClient = apiClient,
        travelCompanionController = travelCompanionController,
        processingDispatcher = Dispatchers.Default,
        coalescer = ThrottleCoalescer(),
    )

    private val scope = CoroutineScope(SupervisorJob() + processingDispatcher)
    private val activeCardMap = ConcurrentHashMap<String, LifeSignalCardPayload>()
    private val _activeCards = MutableStateFlow<List<LifeSignalCardPayload>>(emptyList())
    val activeCards: StateFlow<List<LifeSignalCardPayload>> = _activeCards.asStateFlow()

    private val serial = Mutex()
    private val wireKeys = ConcurrentHashMap<String, String>()
    private var lastPlan: com.companion.space.core.model.TripPlan? = null

    private fun enqueue(block: suspend () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            serial.withLock { withContext(processingDispatcher) { block() } }
        }
    }

    private fun PrivacySettings.sameNotificationGrant(other: PrivacySettings): Boolean =
        pairingId == other.pairingId &&
            lifeSignalsEnabled == other.lifeSignalsEnabled &&
            lifeSignalEnabledCategories == other.lifeSignalEnabledCategories &&
            lifeSignalCustomPackages == other.lifeSignalCustomPackages &&
            lifeSignalDetailLevel == other.lifeSignalDetailLevel &&
            lifeSignalTransientTtlHours == other.lifeSignalTransientTtlHours &&
            lifeSignalPersistTransient == other.lifeSignalPersistTransient

    fun onSettingsChanged(previous: PrivacySettings, current: PrivacySettings) {
        if (previous.sameNotificationGrant(current)) return
        val removals = wireKeys.values.toList()
        clearAllState()
        if (previous.pairingId == current.pairingId && removals.isNotEmpty()) {
            enqueue { pushCardsToGateway(emptyList(), removals, current, System.currentTimeMillis()) }
        }
    }

    /**
     * Submits a raw notification input for asynchronous off-main-thread processing.
     */
    fun submitNotificationAsync(
        input: RawNotificationInput,
        settingsSnapshot: PrivacySettings,
    ) {
        val lab = LocalNotificationLabBuffer.currentSession()
        enqueue {
            if (settingsSnapshot.sameNotificationGrant(privacySettingsStore.currentSettings())) {
                processNotification(input, settingsSnapshot, labSession = lab)
            }
        }
    }

    /**
     * Submits a notification removal for 8-second debounced processing.
     */
    fun submitRemovalAsync(
        notificationKey: String,
        settingsSnapshot: PrivacySettings,
    ) {
        if (!settingsSnapshot.lifeSignalsEnabled) return
        enqueue {
            coalescer.scheduleRemoval(notificationKey, scope) { localKey ->
                enqueue { removeCard(localKey, settingsSnapshot) }
            }
        }
    }

    private suspend fun removeCard(localKey: String, settings: PrivacySettings) {
        if (!settings.sameNotificationGrant(privacySettingsStore.currentSettings())) return
        val wireKey = wireKeys.remove(localKey) ?: return
        activeCardMap.remove(wireKey)
        publishActiveCardsSnapshot()
        pushRemovedCardToGateway(wireKey, settings)
    }

    /**
     * Evaluates a simulated card locally in 「本地通知实验室」 WITHOUT sending anything over the network.
     */
    fun runOfflineSimulation(
        sample: LocalNotificationLabBuffer.SimulatorSample,
        settings: PrivacySettings,
        nowMs: Long = System.currentTimeMillis(),
    ): LifeSignalCardPayload? {
        val input = sample.inputFactory(nowMs)
        val extracted = TieredPayloadExtractor.extract(input, nowMs)
        // Enable the sample's category transiently for local simulation preview only
        val sampleCategory = LifeCardRuleRegistry.classifyPackageCategory(input.packageName)
        val previewSettings = settings.copy(
            lifeSignalsEnabled = true,
            lifeSignalEnabledCategories = if (sampleCategory != null) {
                settings.lifeSignalEnabledCategories + sampleCategory.wireKey
            } else {
                settings.lifeSignalEnabledCategories
            },
        )
        val signal = LifeCardRuleRegistry.extract(extracted, previewSettings)
        val projected = signal?.let { LifeSignalDetailProjector.project(it, previewSettings) }
        val outcome = if (projected != null) {
            ThrottleOutcome(
                decision = ThrottleDecision.EMIT_NEW,
                reasonZh = "离线模拟预览（仅本机演示，未联网发送）",
            )
        } else {
            ThrottleOutcome(
                decision = ThrottleDecision.SUPPRESSED_UNSELECTED_APP,
                reasonZh = "离线模拟未命中规则",
            )
        }
        LocalNotificationLabBuffer.record(
            extracted = extracted,
            signal = signal,
            projected = projected,
            detailLevelWire = settings.lifeSignalDetailLevel.wireValue,
            throttleOutcome = outcome,
            isSimulated = true,
        )
        return projected
    }

    fun clearAllState() {
        coalescer.clear()
        activeCardMap.clear()
        wireKeys.clear()
        lastPlan = null
        LocalNotificationLabBuffer.clear()
        _activeCards.value = emptyList()
    }

    internal suspend fun processNotification(
        input: RawNotificationInput,
        settings: PrivacySettings,
        nowMs: Long = input.postTimeMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
        labSession: Long? = LocalNotificationLabBuffer.currentSession(),
    ): ThrottleOutcome {
        if (!settings.lifeSignalsEnabled) {
            return ThrottleOutcome(ThrottleDecision.SUPPRESSED_DISABLED)
        }
        if (!LifeCardRuleRegistry.isPackageAllowed(input.packageName, settings)) {
            return ThrottleOutcome(ThrottleDecision.SUPPRESSED_UNSELECTED_APP)
        }

        val extracted = TieredPayloadExtractor.extract(input, nowMs)
        val signal = LifeCardRuleRegistry.extract(extracted, settings)
        if (signal == null) return ThrottleOutcome(ThrottleDecision.SUPPRESSED_UNSELECTED_APP)
        val payload = LifeSignalDetailProjector.project(signal, settings)
        val projected = payload.copy(cardKey = wireKeys.getOrPut(signal.cardKey) { payload.cardKey })
        // Only compare fields that are actually visible in this detail level.
        val measured = signal.copy(
            etaMinutes = projected.etaMinutes, progressPercent = projected.progressPercent,
            destination = projected.destination, trainOrFlightNo = projected.trainOrFlightNo,
            carriageSeat = projected.carriageSeat, gatePlatform = projected.gatePlatform,
            pickupCode = projected.pickupCode, parcelCode = projected.parcelCode,
            plateTail = projected.plateTail, movieOrMealSeat = projected.movieOrMealSeat,
            delayMinutes = projected.delayMinutes, weatherAlertType = projected.weatherAlertType,
            weatherSeverity = projected.weatherSeverity, rawText = "", rawTitle = "",
        )
        var replaced: String? = null
        val outcome = coalescer.evaluate(measured, input.notificationKey, nowMs) { replaced = it }
        replaced?.let { removeCard(it, settings) }
        LocalNotificationLabBuffer.record(
            extracted = extracted, signal = signal, projected = projected,
            detailLevelWire = settings.lifeSignalDetailLevel.wireValue,
            throttleOutcome = outcome, session = labSession,
        )

        if (!outcome.shouldEmit) {
            return outcome
        }

        if (!settings.sameNotificationGrant(privacySettingsStore.currentSettings())) {
            return ThrottleOutcome(ThrottleDecision.SUPPRESSED_DISABLED)
        }
        activeCardMap[projected.cardKey] = projected
        publishActiveCardsSnapshot()
        val accepted = pushCardsToGateway(listOf(projected), emptyList(), settings, nowMs)
        if (!accepted) {
            coalescer.markUnconfirmed(signal.cardKey)
            return outcome.copy(reasonZh = "已保留在本机，小屋尚未确认")
        }
        if (settings.lifeSignalDetailLevel in setOf(LifeSignalDetailLevel.RICH_COMPANION, LifeSignalDetailLevel.FULL_RAW) &&
            settings.sameNotificationGrant(privacySettingsStore.currentSettings())
        ) {
            val plan = LifeCardRuleRegistry.toAutoTripPlan(measured)
            val current = travelCompanionController.travelState.value.activePlan
            if (plan != null && plan != lastPlan &&
                (current == null || (current.source == "life_signal_auto" && current.planId == plan.planId))
            ) {
                if (travelCompanionController.saveTripPlan(plan) is GatewayResult.Success) lastPlan = plan
            }
        }
        return outcome
    }

    private suspend fun pushRemovedCardToGateway(
        removedCardKey: String,
        settings: PrivacySettings,
    ) {
        pushCardsToGateway(
            cards = emptyList(),
            removedKeys = listOf(removedCardKey),
            settings = settings,
            nowMs = System.currentTimeMillis(),
        )
    }

    private suspend fun pushCardsToGateway(
        cards: List<LifeSignalCardPayload>,
        removedKeys: List<String>,
        settings: PrivacySettings,
        nowMs: Long,
    ): Boolean {
        val batch = LifeSignalBatchRequest(
            capturedAt = if (settings.lifeSignalDetailLevel == LifeSignalDetailLevel.MINIMAL) nowMs / 300_000L * 300.0 else nowMs / 1000.0,
            detailLevel = settings.lifeSignalDetailLevel.wireValue,
            proactiveTravelMode = settings.proactiveTravelMode.wireValue,
            cards = cards,
            removedCardKeys = removedKeys,
        )
        val result = authRepository.executeWithAutoAuthRetry { url, token ->
            if (authRepository.authState.value.pairingId != settings.pairingId ||
                (cards.isNotEmpty() && !settings.sameNotificationGrant(privacySettingsStore.currentSettings()))
            ) GatewayResult.Error("授权已变更")
            else apiClient.uploadLifeSignals(url, token, batch)
        }
        return result is GatewayResult.Success && result.data.accepted && !result.data.serverUnsupported
    }

    private fun publishActiveCardsSnapshot(nowSec: Double = System.currentTimeMillis() / 1000.0) {
        // Evict stale non-persistent cards whose TTL elapsed without a removal callback
        val iter = activeCardMap.entries.iterator()
        while (iter.hasNext()) {
            val card = iter.next().value
            val ttl = card.ttlSeconds
            if (!card.persist && ttl > 0 && card.capturedAt > 0.0 && (nowSec - card.capturedAt) > ttl) {
                iter.remove()
            }
        }
        _activeCards.value = activeCardMap.values
            .sortedByDescending { it.capturedAt }
            .take(12)
    }

    companion object {
        internal fun createForTest(
            privacySettingsStore: PrivacySettingsStore,
            authRepository: AuthRepository,
            apiClient: GatewayApiClient,
            travelCompanionController: TravelCompanionController,
            processingDispatcher: CoroutineDispatcher,
            coalescer: ThrottleCoalescer,
        ): LifeSignalPipeline = LifeSignalPipeline(
            privacySettingsStore = privacySettingsStore,
            authRepository = authRepository,
            apiClient = apiClient,
            travelCompanionController = travelCompanionController,
            processingDispatcher = processingDispatcher,
            coalescer = coalescer,
        )
    }
}
