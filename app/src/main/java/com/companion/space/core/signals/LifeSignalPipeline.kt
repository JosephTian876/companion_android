package com.companion.space.core.signals

import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.LifeSignalBatchRequest
import com.companion.space.core.model.LifeSignalCardPayload
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.TravelCompanionController
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.data.repository.AuthRepository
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

    @Volatile
    private var lastSyncedAutoPlanSignature: String = ""

    /**
     * Submits a raw notification input for asynchronous off-main-thread processing.
     */
    fun submitNotificationAsync(
        input: RawNotificationInput,
        settingsSnapshot: PrivacySettings,
    ) {
        scope.launch {
            processNotification(input, settingsSnapshot)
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
        coalescer.scheduleRemoval(notificationKey, scope) { removedCardKey ->
            activeCardMap.remove(removedCardKey)
            publishActiveCardsSnapshot()
            pushRemovedCardToGateway(removedCardKey, settingsSnapshot)
        }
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
        lastSyncedAutoPlanSignature = ""
        _activeCards.value = emptyList()
    }

    internal suspend fun processNotification(
        input: RawNotificationInput,
        settings: PrivacySettings,
        nowMs: Long = input.postTimeMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
    ): ThrottleOutcome {
        if (!settings.lifeSignalsEnabled) {
            return ThrottleOutcome(ThrottleDecision.SUPPRESSED_DISABLED)
        }
        if (!LifeCardRuleRegistry.isPackageAllowed(input.packageName, settings)) {
            return ThrottleOutcome(ThrottleDecision.SUPPRESSED_UNSELECTED_APP)
        }

        val extracted = TieredPayloadExtractor.extract(input, nowMs)
        val signal = LifeCardRuleRegistry.extract(extracted, settings)
        if (signal == null) {
            if (LocalNotificationLabBuffer.isLabActive()) {
                LocalNotificationLabBuffer.record(
                    extracted = extracted,
                    signal = null,
                    projected = null,
                    detailLevelWire = settings.lifeSignalDetailLevel.wireValue,
                    throttleOutcome = ThrottleOutcome(
                        decision = ThrottleDecision.SUPPRESSED_UNSELECTED_APP,
                        reasonZh = "已忽略：非生活行程/服务类通知",
                    ),
                )
            }
            return ThrottleOutcome(ThrottleDecision.SUPPRESSED_UNSELECTED_APP)
        }

        val projected = LifeSignalDetailProjector.project(signal, settings)
        val outcome = coalescer.evaluate(signal, notificationKey = input.notificationKey, nowMs = nowMs)

        if (LocalNotificationLabBuffer.isLabActive()) {
            LocalNotificationLabBuffer.record(
                extracted = extracted,
                signal = signal,
                projected = projected,
                detailLevelWire = settings.lifeSignalDetailLevel.wireValue,
                throttleOutcome = outcome,
            )
        }

        if (!outcome.shouldEmit) {
            return outcome
        }

        activeCardMap[projected.cardKey] = projected
        publishActiveCardsSnapshot()

        // Auto-sync 12306 / 航旅纵横 / 飞常准 into active TripPlan (zero manual form filling!)
        LifeCardRuleRegistry.toAutoTripPlan(signal)?.let { autoPlan ->
            val sig = "${autoPlan.planId}|${autoPlan.status}|${autoPlan.carriageSeat}|${autoPlan.gatePlatform}|${autoPlan.delayMinutes}"
            if (sig != lastSyncedAutoPlanSignature) {
                lastSyncedAutoPlanSignature = sig
                runCatching { travelCompanionController.saveTripPlan(autoPlan) }
            }
        }

        pushCardsToGateway(listOf(projected), emptyList(), settings, nowMs)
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
    ) {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return
        val token = authRepository.getActiveSessionToken() ?: return
        val batch = LifeSignalBatchRequest(
            capturedAt = nowMs / 1000.0,
            detailLevel = settings.lifeSignalDetailLevel.wireValue,
            proactiveTravelMode = settings.proactiveTravelMode.wireValue,
            cards = cards,
            removedCardKeys = removedKeys,
        )
        val first = apiClient.uploadLifeSignals(baseUrl, token, batch)
        if (first is GatewayResult.Error && first.httpCode == 401) {
            val refreshed = authRepository.refreshOrRecoverSession(failedSessionToken = token)
            if (refreshed is GatewayResult.Success && refreshed.data.sessionToken.isNotBlank()) {
                val latestBaseUrl = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
                apiClient.uploadLifeSignals(latestBaseUrl, refreshed.data.sessionToken, batch)
            }
        }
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
