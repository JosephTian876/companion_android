package com.companion.space.core.sync

import com.companion.space.core.database.DiaryEntryDao
import com.companion.space.core.database.DiaryEntryEntity
import com.companion.space.core.database.MomentHistoryDao
import com.companion.space.core.database.MomentHistoryEntity
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.DiaryEntry
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.LocationShareMode
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.MomentUploadResult
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.core.preferences.MapFeatureGate
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.executeWithAutoAuthRetry
import com.companion.space.feature.notebook.NotebookMediaStorage
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Only metadata goes into Room. The selected attachment must still match when retried. */
@Serializable
private data class QueuedMoment(
    val request: MomentUploadRequest,
    val mediaDigest: String,
    val locationGrantId: String,
)

@Singleton
class DiaryDelivery @Inject constructor(
    private val auth: AuthRepository,
    private val api: GatewayApiClient,
    private val diary: DiaryEntryDao,
    private val history: MomentHistoryDao,
    private val settings: PrivacySettingsStore,
    private val map: MapFeatureGate,
    private val json: Json,
) {
    private val sending = Mutex()

    suspend fun submit(entry: DiaryEntry, request: MomentUploadRequest): GatewayResult<MomentUploadResult> =
        withContext(Dispatchers.IO) {
            val key = prepare(entry, request) ?: return@withContext paused()
            send(entry.id, initialKey = key, nowMs = System.currentTimeMillis())
        }

    internal suspend fun prepare(entry: DiaryEntry, request: MomentUploadRequest): String? {
        val owner = auth.authState.value
        if (!owner.hasSession || request.pairingId != owner.pairingId) return null
        val key = request.idempotencyKey ?: UUID.randomUUID().toString()
        val plan = QueuedMoment(
            request.copy(
                mediaBase64 = null,
                audioBase64 = null,
                idempotencyKey = key,
                expectedGatewayId = owner.gatewayId.ifBlank { null },
                expectedUserId = owner.userId.ifBlank { null },
                expectedPersonaId = owner.personaId.ifBlank { null },
            ),
            digest(request.mediaBase64),
            request.locationGrantId,
        )
        val queued = diary.queueShare(
            entry.id, entry.stableId, entry.updatedAtMs, owner.pairingId, key, json.encodeToString(plan),
        )
        return key.takeIf { queued == 1 }
    }

    suspend fun retry(id: Long, nowMs: Long = System.currentTimeMillis()): GatewayResult<MomentUploadResult> =
        withContext(Dispatchers.IO) { send(id, initialKey = null, nowMs = nowMs) }

    suspend fun cancel(id: Long): Boolean {
        val row = diary.getById(id) ?: return false
        if (row.shareId.isBlank()) return false
        return diary.cancelShare(id, row.shareId) == 1
    }

    private suspend fun send(id: Long, initialKey: String?, nowMs: Long): GatewayResult<MomentUploadResult> = sending.withLock {
        val row = diary.getById(id) ?: return@withLock paused()
        val owner = auth.authState.value
        val key = row.shareId
        if (!owner.hasSession || owner.pairingId != row.sharePairing || key.isBlank() ||
            row.syncMomentId != DiaryEntry.PENDING_SYNC_MARKER || (initialKey != null && initialKey != key)
        ) return@withLock paused()
        if (initialKey == null && (!owner.hasVerifiedOwner || !owner.momentReceipts)) {
            return@withLock hold(row)
        }
        val plan = runCatching { json.decodeFromString<QueuedMoment>(row.sharePayload) }.getOrNull()
            ?: return@withLock hold(row)
        if (!plan.belongsTo(owner) || plan.request.idempotencyKey != key) return@withLock hold(row)
        if (row.delivery == "checking") {
            val receipt = auth.executeWithAutoAuthRetry { url, token ->
                if (auth.authState.value.pairingId != owner.pairingId) paused()
                else api.fetchMomentReceipt(url, token, key)
            }
            if (receipt !is GatewayResult.Error || receipt.errorCode != "receipt_not_found") {
                return@withLock complete(row, owner, plan.request, receipt, nowMs)
            }
        }

        val media = NotebookMediaStorage.encodeAttachmentForMoment(row.imageUri, row.audioUri)
        if (digest(media?.first) != plan.mediaDigest ||
            (media == null && (row.imageUri.isNotBlank() || row.audioUri.isNotBlank()))
        ) return@withLock hold(row)
        val request = plan.request.copy(
            mediaBase64 = media?.first,
            audioBase64 = media?.first?.takeIf { plan.request.mediaType == "audio" },
        )
        // Mark the uncertain interval before the network call. After a crash, reconcile first.
        if (diary.setDelivery(id, key, "checking") != 1) return@withLock paused()
        var submitted = request
        val result = auth.executeWithAutoAuthRetry { url, token ->
            val current = settings.currentSettings()
            val allowLocation = current.effectiveLocationShareMode != LocationShareMode.OFF &&
                !current.isLocationStealthActive() && current.locationGrantId == plan.locationGrantId &&
                initialKey != null
            submitted = submitted.copy(
                location = submitted.location?.takeIf { allowLocation && it.isRecent() },
                weatherHint = if (allowLocation && submitted.location?.isRecent() == true) submitted.weatherHint else "",
                pinToMap = submitted.pinToMap && map.currentEffectiveMapEnabled(url),
            )
            if (diary.getById(id)?.shareId != key || auth.authState.value.pairingId != owner.pairingId) {
                paused()
            } else {
                api.uploadMoment(url, token, submitted)
            }
        }
        complete(row, owner, submitted, result, nowMs)
    }

    private suspend fun complete(
        row: DiaryEntryEntity,
        owner: AuthState,
        request: MomentUploadRequest,
        result: GatewayResult<MomentUploadResult>,
        nowMs: Long,
    ): GatewayResult<MomentUploadResult> {
        if (auth.authState.value.pairingId != owner.pairingId) return paused()
        if (result is GatewayResult.Error) {
            val permanent = result.httpCode in 400..499 && result.httpCode !in setOf(401, 408, 429)
            if (permanent || !owner.hasVerifiedOwner || !owner.momentReceipts) return hold(row, result)
            return GatewayResult.Error("已保存在本机，等待小屋确认", errorCode = "checking", uncertain = true)
        }
        val data = (result as GatewayResult.Success).data
        if (data.isSavedLocalOnly) {
            diary.finishShare(row.id, row.shareId, "local", "", 0)
            return result
        }
        if (data.momentId.isBlank() || (owner.momentReceipts && data.idempotencyKey != row.shareId)) {
            return hold(row)
        }
        if (data.deliveryStatus == "pending" && owner.momentReceipts) {
            return GatewayResult.Error("小屋已收到，等待对话回执", errorCode = "checking", uncertain = true)
        }
        val delivered = data.confirmedChat
        val updated = diary.finishShare(
            row.id, row.shareId, if (delivered) "sent" else "received", data.momentId,
            if (delivered) nowMs else 0L,
        )
        if (updated == 1) {
            try {
                history.insert(
                    MomentHistoryEntity(
                        momentId = data.momentId, kind = data.resolvedKind(request.kind),
                        caption = request.caption.take(300), locationLabel = request.location?.label.orEmpty(),
                        pinnedToMap = data.pinnedToMap, createdAtMs = (request.capturedAt * 1000).toLong(),
                    ),
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // The acknowledged diary is authoritative. A history failure must never requeue it.
                return GatewayResult.Success(data.copy(historySaved = false))
            }
        }
        return result
    }

    private suspend fun hold(row: DiaryEntryEntity, reason: GatewayResult.Error = paused()): GatewayResult.Error {
        diary.finishShare(row.id, row.shareId, "paused", "", 0)
        return reason
    }

    private fun paused() = GatewayResult.Error("分享已暂停，请核对手记和接收方", errorCode = "paused")

    private fun QueuedMoment.belongsTo(owner: AuthState): Boolean =
        request.expectedGatewayId.orEmpty() == owner.gatewayId &&
            request.expectedUserId.orEmpty() == owner.userId &&
            request.expectedPersonaId.orEmpty() == owner.personaId

    private fun digest(media: String?): String = if (media == null) "" else
        java.util.Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(media.encodeToByteArray()))
}
