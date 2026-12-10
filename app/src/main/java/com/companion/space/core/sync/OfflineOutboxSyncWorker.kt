package com.companion.space.core.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.companion.space.core.database.DiaryEntryDao
import com.companion.space.core.database.DiaryEntryEntity
import com.companion.space.core.database.MomentHistoryDao
import com.companion.space.core.database.MomentHistoryEntity
import com.companion.space.core.database.PendingTravelEventDao
import com.companion.space.core.database.PendingTravelEventEntity
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.data.repository.AuthRepository
import com.companion.space.feature.notebook.NotebookFormatter
import com.companion.space.feature.notebook.NotebookMediaStorage
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class OfflineOutboxDrainReport(
    val travelEventsSynced: Int = 0,
    val diaryEntriesSynced: Int = 0,
    val transientFailures: Int = 0,
    val droppedExpired: Int = 0,
) {
    val totalSynced: Int
        get() = travelEventsSynced + diaryEntriesSynced
}

/**
 * Concurrency-safe, idempotency-keyed unified offline outbox drainer serving both:
 * 1. [PendingTravelEventDao] (chronological travel milestones & fresh location fixes), and
 * 2. [DiaryEntryDao] (pending offline notebook entries marked `sync_moment_id = 'pending'`).
 */
@Singleton
class OfflineOutboxDrainer @Inject constructor(
    private val authRepository: AuthRepository,
    private val apiClient: GatewayApiClient,
    private val pendingTravelEventDao: PendingTravelEventDao,
    private val diaryEntryDao: DiaryEntryDao,
    private val momentHistoryDao: MomentHistoryDao,
    private val json: Json,
) {
    private val drainMutex = Mutex()

    suspend fun hasPendingWork(): Boolean =
        pendingTravelEventDao.count() > 0 || diaryEntryDao.getPendingSync().isNotEmpty()

    suspend fun drainAll(nowMs: Long = System.currentTimeMillis()): OfflineOutboxDrainReport =
        drainMutex.withLock {
            val baseUrl = authRepository.getGatewayBaseUrl()
            if (baseUrl.isBlank()) {
                return@withLock OfflineOutboxDrainReport()
            }

            var travelSynced = 0
            var diarySynced = 0
            var transientFailures = 0
            var droppedExpired = 0

            // 1. Drain PendingTravelEventDao in strict chronological order (each carries deterministic eventId)
            pendingTravelEventDao.pruneExpired(nowMs - MAX_TRAVEL_QUEUE_AGE_MS)
            val pendingTravel = pendingTravelEventDao.getPending(limit = MAX_TRAVEL_BATCH_SIZE)
            for (item in pendingTravel) {
                when (item.eventKind) {
                    PendingTravelEventEntity.KIND_TRAVEL_EVENT -> {
                        val req = runCatching {
                            json.decodeFromString(TravelEventUploadRequest.serializer(), item.payloadJson)
                        }.getOrNull()
                        if (req == null) {
                            pendingTravelEventDao.deleteById(item.id)
                            droppedExpired++
                            continue
                        }
                        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
                            apiClient.uploadTravelEvent(activeBase, token, req)
                        }
                        when {
                            res is GatewayResult.Success -> {
                                pendingTravelEventDao.deleteById(item.id)
                                travelSynced++
                            }
                            isPermanentClientFailure(res) -> {
                                pendingTravelEventDao.deleteById(item.id)
                                droppedExpired++
                            }
                            else -> {
                                pendingTravelEventDao.markAttemptFailed(item.id, item.retryCount + 1, nowMs)
                                transientFailures++
                                if (isNetworkOfflineError(res)) break
                            }
                        }
                    }

                    PendingTravelEventEntity.KIND_LOCATION_FIX -> {
                        val req = runCatching {
                            json.decodeFromString(LocationUploadRequest.serializer(), item.payloadJson)
                        }.getOrNull()
                        if (req == null || (nowMs - item.occurredAtMs) > MAX_LOCATION_REPLAY_AGE_MS) {
                            pendingTravelEventDao.deleteById(item.id)
                            droppedExpired++
                            continue
                        }
                        val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
                            apiClient.uploadLocation(activeBase, token, req)
                        }
                        when {
                            res is GatewayResult.Success -> {
                                pendingTravelEventDao.deleteById(item.id)
                                travelSynced++
                            }
                            isPermanentClientFailure(res) -> {
                                pendingTravelEventDao.deleteById(item.id)
                                droppedExpired++
                            }
                            else -> {
                                pendingTravelEventDao.markAttemptFailed(item.id, item.retryCount + 1, nowMs)
                                transientFailures++
                                if (isNetworkOfflineError(res)) break
                            }
                        }
                    }

                    else -> {
                        pendingTravelEventDao.deleteById(item.id)
                        droppedExpired++
                    }
                }
            }

            // 2. Drain pending offline DiaryEntryDao entries with deterministic idempotency keys
            val pendingDiary = diaryEntryDao.getPendingSync()
            for (entity in pendingDiary) {
                val entry = entity.toDomain()
                val attachment = NotebookMediaStorage.encodeAttachmentForMoment(
                    imagePath = entry.imageUri,
                    audioPath = entry.audioUri,
                )
                val idempotencyKey = buildDiaryIdempotencyKey(entity)
                val originalCapturedAtMs = entity.createdAtMs.takeIf { it > 0L } ?: nowMs
                val request = NotebookFormatter.buildMomentRequest(
                    entry = entry,
                    mediaBase64 = attachment?.first,
                    mimeType = attachment?.second,
                    locationSnapshot = null,
                    nowMs = originalCapturedAtMs,
                    idempotencyKey = idempotencyKey,
                ).copy(capturedAt = originalCapturedAtMs / 1000.0)
                val res = withAutoAuthRetry(baseUrl) { activeBase, token ->
                    apiClient.uploadMoment(activeBase, token, request)
                }
                when (res) {
                    is GatewayResult.Success -> {
                        val momentId = res.data.momentId.ifBlank { "mom_${entity.id}_$nowMs" }
                        diaryEntryDao.markSynced(
                            id = entity.id,
                            momentId = momentId,
                            syncedAtMs = nowMs,
                        )
                        momentHistoryDao.insert(
                            MomentHistoryEntity(
                                momentId = momentId,
                                kind = res.data.kind.ifBlank { request.kind },
                                caption = request.caption.take(300),
                                locationLabel = entry.locationLabel,
                                pinnedToMap = res.data.pinnedToMap,
                                createdAtMs = originalCapturedAtMs,
                            ),
                        )
                        diarySynced++
                    }

                    is GatewayResult.Error -> {
                        if (isPermanentClientFailure(res)) {
                            // Clear 'pending' so permanent 4xx (e.g. 413 payload too large) never
                            // loops infinitely re-encoding images on every network restore!
                            diaryEntryDao.clearPendingSync(entity.id, nowMs)
                            droppedExpired++
                        } else {
                            transientFailures++
                            if (isNetworkOfflineError(res)) break
                        }
                    }
                }
            }

            OfflineOutboxDrainReport(
                travelEventsSynced = travelSynced,
                diaryEntriesSynced = diarySynced,
                transientFailures = transientFailures,
                droppedExpired = droppedExpired,
            )
        }

    private fun isPermanentClientFailure(result: GatewayResult<*>): Boolean =
        result is GatewayResult.Error &&
            result.httpCode in 400..499 &&
            result.httpCode !in RETRYABLE_CLIENT_CODES

    private fun isNetworkOfflineError(result: GatewayResult<*>): Boolean =
        result is GatewayResult.Error && result.httpCode == 0

    private suspend fun <T> withAutoAuthRetry(
        initialBaseUrl: String,
        call: suspend (activeBaseUrl: String, token: String) -> GatewayResult<T>,
    ): GatewayResult<T> {
        val currentBase = authRepository.getGatewayBaseUrl().ifBlank { initialBaseUrl }
        val token = authRepository.getActiveSessionToken()
            ?: return GatewayResult.Error("尚未登录陪伴空间", httpCode = 401)
        val first = call(currentBase, token)
        if (first is GatewayResult.Error && first.httpCode == 401) {
            val refreshed = authRepository.refreshOrRecoverSession(failedSessionToken = token)
            if (refreshed is GatewayResult.Success && refreshed.data.sessionToken.isNotBlank()) {
                val latestBase = authRepository.getGatewayBaseUrl().ifBlank { currentBase }
                return call(latestBase, refreshed.data.sessionToken)
            }
        }
        return first
    }

    companion object {
        private const val MAX_TRAVEL_BATCH_SIZE = 40
        private const val MAX_TRAVEL_QUEUE_AGE_MS = 12L * 60L * 60L * 1000L
        private const val MAX_LOCATION_REPLAY_AGE_MS = 9L * 60L * 1000L
        private val RETRYABLE_CLIENT_CODES = setOf(401, 408, 429)

        /**
         * Stable deterministic idempotency key per pending diary entry so retries never
         * create duplicate moments on the gateway.
         */
        fun buildDiaryIdempotencyKey(entity: DiaryEntryEntity): String {
            val anchorTs = entity.createdAtMs.takeIf { it > 0L } ?: entity.updatedAtMs
            return "diary_${entity.id}_$anchorTs"
        }
    }
}

/**
 * WorkManager [CoroutineWorker] constrained on [NetworkType.CONNECTED] with exponential backoff
 * that reliably drains both [PendingTravelEventDao] and pending offline [DiaryEntryDao] outboxes
 * even when the app was backgrounded or killed during an offline gap (tunnel / flight / poor signal).
 */
@HiltWorker
class OfflineOutboxSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val drainer: OfflineOutboxDrainer,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val report = runCatching { drainer.drainAll() }
            .getOrElse {
                return if (runAttemptCount < MAX_WORK_RETRY_ATTEMPTS) Result.retry() else Result.failure()
            }
        return if (report.transientFailures > 0 && runAttemptCount < MAX_WORK_RETRY_ATTEMPTS) {
            Result.retry()
        } else {
            Result.success()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "companion_offline_outbox_sync"
        const val BACKOFF_DELAY_SECONDS = 30L
        const val MAX_WORK_RETRY_ATTEMPTS = 6

        fun buildWorkRequest(): OneTimeWorkRequest {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            return OneTimeWorkRequestBuilder<OfflineOutboxSyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    BACKOFF_DELAY_SECONDS,
                    TimeUnit.SECONDS,
                )
                .build()
        }

        fun enqueue(context: Context) {
            runCatching {
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    UNIQUE_WORK_NAME,
                    ExistingWorkPolicy.APPEND_OR_REPLACE,
                    buildWorkRequest(),
                )
            }
        }
    }
}
