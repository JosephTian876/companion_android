package com.companion.space.data.repository.impl

import com.companion.space.core.database.MomentHistoryDao
import com.companion.space.core.database.MomentHistoryEntity
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.MomentHistoryRecord
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.MomentUploadResult
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.preferences.MapFeatureGate
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.MomentRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MomentRepositoryImpl private constructor(
    private val authRepository: AuthRepository,
    private val apiClient: GatewayApiClient,
    private val momentHistoryDao: MomentHistoryDao,
    private val hapticFeedbackEngine: HapticFeedbackEngine,
    private val mapFeatureGate: MapFeatureGate?,
    @Suppress("UNUSED_PARAMETER") internalMarker: Boolean,
) : MomentRepository {

    @Inject
    constructor(
        authRepository: AuthRepository,
        apiClient: GatewayApiClient,
        momentHistoryDao: MomentHistoryDao,
        hapticFeedbackEngine: HapticFeedbackEngine,
        mapFeatureGate: MapFeatureGate,
    ) : this(
        authRepository = authRepository,
        apiClient = apiClient,
        momentHistoryDao = momentHistoryDao,
        hapticFeedbackEngine = hapticFeedbackEngine,
        mapFeatureGate = mapFeatureGate,
        internalMarker = true,
    )

    constructor(
        authRepository: AuthRepository,
        apiClient: GatewayApiClient,
        momentHistoryDao: MomentHistoryDao,
        hapticFeedbackEngine: HapticFeedbackEngine,
    ) : this(
        authRepository = authRepository,
        apiClient = apiClient,
        momentHistoryDao = momentHistoryDao,
        hapticFeedbackEngine = hapticFeedbackEngine,
        mapFeatureGate = null,
        internalMarker = false,
    )

    override val recentMoments: Flow<List<MomentHistoryRecord>> =
        momentHistoryDao.observeRecent()
            .map { list -> list.map { it.toDomain() } }

    override suspend fun sendMoment(request: MomentUploadRequest): GatewayResult<MomentUploadResult> {
        val baseUrl = authRepository.getGatewayBaseUrl()
        if (baseUrl.isBlank()) return GatewayResult.Error("尚未连接网关")

        val token = authRepository.getActiveSessionToken()
            ?: return GatewayResult.Error("尚未登录网关", httpCode = 401)

        val mapEnabled = mapFeatureGate?.currentEffectiveMapEnabled(baseUrl) ?: false
        val idempotencyKey = request.idempotencyKey?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val resolvedDurationSec = request.durationSeconds
            ?: request.audioDurationSec
            ?: if (request.durationMs > 0L) {
                kotlin.math.round((request.durationMs / 1000.0) * 10.0) / 10.0
            } else {
                null
            }
        val effectiveRequest = request.copy(
            pinToMap = if (!mapEnabled && request.pinToMap) false else request.pinToMap,
            durationSeconds = resolvedDurationSec,
            audioDurationSec = request.audioDurationSec ?: resolvedDurationSec,
            idempotencyKey = idempotencyKey,
        )

        var result = apiClient.uploadMoment(baseUrl, token, effectiveRequest)
        if (result is GatewayResult.Error && result.httpCode == 401) {
            val refreshed = authRepository.refreshOrRecoverSession(failedSessionToken = token)
            if (refreshed is GatewayResult.Success && refreshed.data.sessionToken.isNotBlank()) {
                val latestBaseUrl = authRepository.getGatewayBaseUrl().ifBlank { baseUrl }
                result = apiClient.uploadMoment(latestBaseUrl, refreshed.data.sessionToken, effectiveRequest)
            }
        }

        if (result is GatewayResult.Success) {
            val data = result.data
            val nowMs = System.currentTimeMillis()
            val resolvedId = data.momentId.ifBlank {
                if (data.isSavedLocalOnly) "local_mom_$nowMs" else "mom_$nowMs"
            }
            val resolvedPinned = if (data.isSavedLocalOnly || !mapEnabled) false else data.pinnedToMap
            val resolvedKind = data.resolvedKind(effectiveRequest.kind)
            momentHistoryDao.insert(
                MomentHistoryEntity(
                    momentId = resolvedId,
                    kind = resolvedKind,
                    caption = effectiveRequest.caption.take(300),
                    locationLabel = effectiveRequest.location?.label.orEmpty(),
                    pinnedToMap = resolvedPinned,
                    createdAtMs = nowMs,
                )
            )
            hapticFeedbackEngine.perform(HapticEmotion.MOMENT_SENT)
            return GatewayResult.Success(
                data.copy(
                    momentId = resolvedId,
                    kind = resolvedKind,
                    pinnedToMap = resolvedPinned,
                ),
            )
        }
        return result
    }
}
