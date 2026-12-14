package com.companion.space.data.repository.impl

import com.companion.space.core.database.MomentHistoryDao
import com.companion.space.core.database.MomentHistoryEntity
import com.companion.space.core.model.GatewayResult
import android.content.Context
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.sync.DiaryDelivery
import com.companion.space.core.sync.OfflineOutboxSyncWorker
import com.companion.space.data.repository.executeWithAutoAuthRetry
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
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
class MomentRepositoryImpl @Inject constructor(
    private val authRepository: AuthRepository,
    private val apiClient: GatewayApiClient,
    private val momentHistoryDao: MomentHistoryDao,
    private val mapFeatureGate: MapFeatureGate,
    private val settings: PrivacySettingsStore,
    private val delivery: DiaryDelivery,
    @ApplicationContext private val context: Context,
) : MomentRepository {

    override suspend fun sendDiary(
        entry: DiaryEntry,
        request: MomentUploadRequest,
    ): GatewayResult<MomentUploadResult> {
        val result = delivery.submit(entry, request)
        if (result is GatewayResult.Error && result.errorCode == "checking") OfflineOutboxSyncWorker.enqueue(context)
        return result
    }

    override suspend fun retryDiary(id: Long) = delivery.retry(id)

    override suspend fun cancelDiary(id: Long) = delivery.cancel(id)

    override val recentMoments: Flow<List<MomentHistoryRecord>> =
        momentHistoryDao.observeRecent()
            .map { list -> list.map { it.toDomain() } }

    override suspend fun sendMoment(request: MomentUploadRequest): GatewayResult<MomentUploadResult> {
        val owner = authRepository.authState.value
        val key = request.idempotencyKey?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        var effective = request.copy(
            idempotencyKey = key,
            expectedGatewayId = owner.gatewayId.ifBlank { null },
            expectedUserId = owner.userId.ifBlank { null },
            expectedPersonaId = owner.personaId.ifBlank { null },
        )
        val result = authRepository.executeWithAutoAuthRetry { url, token ->
            val current = settings.currentSettings()
            val allowed = current.effectiveLocationShareMode != LocationShareMode.OFF &&
                !current.isLocationStealthActive() && request.locationGrantId == current.locationGrantId
            effective = effective.copy(
                location = effective.location?.takeIf { allowed && it.isRecent() },
                weatherHint = if (allowed && effective.location?.isRecent() == true) effective.weatherHint else "",
                pinToMap = effective.pinToMap && mapFeatureGate.currentEffectiveMapEnabled(url),
            )
            if (authRepository.authState.value.pairingId != request.pairingId) {
                GatewayResult.Error("配对已变更，请重新确认分享")
            } else {
                apiClient.uploadMoment(url, token, effective)
            }
        }
        if (result is GatewayResult.Error) return result
        val data = (result as GatewayResult.Success).data
        if (!data.isSavedLocalOnly && (data.momentId.isBlank() ||
                (owner.momentReceipts && data.idempotencyKey != key))
        ) return GatewayResult.Error("小屋回执不完整，请先核对送达状态", uncertain = true)
        val received = data.copy(
            kind = data.resolvedKind(effective.kind),
            pinnedToMap = !data.isSavedLocalOnly && effective.pinToMap && data.pinnedToMap,
        )
        return try {
            momentHistoryDao.insert(
                MomentHistoryEntity(
                    momentId = received.momentId.ifBlank { "local_$key" },
                    kind = received.kind,
                    caption = effective.caption.take(300),
                    locationLabel = effective.location?.label.orEmpty(),
                    pinnedToMap = received.pinnedToMap,
                    createdAtMs = (effective.capturedAt * 1000).toLong(),
                ),
            )
            GatewayResult.Success(received)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            GatewayResult.Success(received.copy(historySaved = false))
        }
    }
}
