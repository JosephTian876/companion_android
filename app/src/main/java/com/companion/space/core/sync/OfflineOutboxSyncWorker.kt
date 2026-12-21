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
import com.companion.space.core.database.PendingTravelEventDao
import com.companion.space.core.database.PendingTravelEventEntity
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.LocationUploadRequest
import com.companion.space.core.model.TravelEventUploadRequest
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.executeWithAutoAuthRetry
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

/** A single bounded reader for user-initiated retries, reconnect and scheduled work. */
@Singleton
class OfflineOutboxDrainer @Inject constructor(
    private val authRepository: AuthRepository,
    private val pendingTravelEventDao: PendingTravelEventDao,
    private val diaryEntryDao: DiaryEntryDao,
    private val delivery: DiaryDelivery,
    private val travel: TravelReplay,
) {
    private val drainMutex = Mutex()

    suspend fun hasPendingWork(): Boolean {
        authRepository.getGatewayBaseUrl()
        val owner = authRepository.authState.value
        if (!owner.hasSession || owner.pairingId.isBlank()) return false
        return pendingTravelEventDao.countForPairing(owner.pairingId) > 0 ||
            diaryEntryDao.pendingIds(owner.pairingId, 0, 1).isNotEmpty()
    }

    suspend fun drainTravel(): Int = travel.drain(System.currentTimeMillis()).travelEventsSynced

    suspend fun drainAll(nowMs: Long = System.currentTimeMillis()): OfflineOutboxDrainReport =
        drainMutex.withLock {
            authRepository.getGatewayBaseUrl()
            val owner = authRepository.authState.value
            if (!owner.hasSession || owner.pairingId.isBlank()) return@withLock OfflineOutboxDrainReport()

            val report = travel.drain(nowMs)
            var sent = 0
            var failed = report.transientFailures
            var held = report.droppedExpired
            var lastId = 0L
            while (owner.pairingId == authRepository.authState.value.pairingId) {
                val page = diaryEntryDao.pendingIds(owner.pairingId, lastId, PAGE_SIZE)
                if (page.isEmpty()) break
                for (id in page) {
                    if (owner.pairingId != authRepository.authState.value.pairingId) break
                    when (val result = delivery.retry(id, nowMs)) {
                        is GatewayResult.Success -> if (result.data.confirmedChat) sent++
                        is GatewayResult.Error -> if (result.errorCode == "checking") failed++ else held++
                    }
                }
                lastId = page.last()
                if (page.size < PAGE_SIZE || failed > 0) break
            }
            report.copy(diaryEntriesSynced = sent, transientFailures = failed, droppedExpired = held)
        }

    private companion object {
        const val PAGE_SIZE = 40
    }
}

@Singleton
class TravelReplay @Inject constructor(
    private val auth: AuthRepository,
    private val api: GatewayApiClient,
    private val dao: PendingTravelEventDao,
    private val settings: PrivacySettingsStore,
    private val json: Json,
) {
    private val lock = Mutex()

    suspend fun drain(nowMs: Long): OfflineOutboxDrainReport = lock.withLock {
        val owner = auth.authState.value
        if (!owner.hasSession || owner.pairingId.isBlank()) return@withLock OfflineOutboxDrainReport()
        var sent = 0
        var failed = 0
        var discarded = 0
        dao.pruneExpired(nowMs - MAX_TRAVEL_AGE_MS)
        while (auth.authState.value.pairingId == owner.pairingId) {
            val page = dao.pendingForPairing(owner.pairingId, PAGE_SIZE)
            if (page.isEmpty()) break
            for (item in page) {
                if (auth.authState.value.pairingId != owner.pairingId) break
                val result = auth.executeWithAutoAuthRetry { url, token ->
                    val current = settings.currentSettings()
                    if (!current.allowsBackgroundLocationWork(nowMs) || current.pairingId != owner.pairingId ||
                        item.grantId.isBlank() || item.grantId != current.locationGrantId ||
                        auth.authState.value.pairingId != owner.pairingId || !dao.contains(item.id)
                    ) GatewayResult.Error("授权已变更", httpCode = 403)
                    else send(item, nowMs, url, token)
                }
                when {
                    result is GatewayResult.Success && result.data -> {
                        dao.deleteById(item.id)
                        sent++
                    }
                    result is GatewayResult.Success ||
                        (result is GatewayResult.Error && result.httpCode in 400..499 && result.httpCode !in setOf(401, 408, 429)) -> {
                        dao.deleteById(item.id)
                        discarded++
                    }
                    else -> {
                        dao.markAttemptFailed(item.id, item.retryCount + 1, nowMs)
                        failed++
                        break
                    }
                }
            }
            if (page.size < PAGE_SIZE || failed > 0) break
        }
        OfflineOutboxDrainReport(travelEventsSynced = sent, transientFailures = failed, droppedExpired = discarded)
    }

    private suspend fun send(
        item: PendingTravelEventEntity,
        nowMs: Long,
        url: String,
        token: String,
    ): GatewayResult<Boolean> {
        return when (item.eventKind) {
            PendingTravelEventEntity.KIND_TRAVEL_EVENT -> {
                val request = runCatching { json.decodeFromString<TravelEventUploadRequest>(item.payloadJson) }
                    .getOrNull() ?: return GatewayResult.Success(false)
                when (val result = api.uploadTravelEvent(url, token, request)) {
                    is GatewayResult.Error -> result
                    is GatewayResult.Success -> GatewayResult.Success(
                        result.data.accepted && !result.data.serverUnsupported && result.data.eventId == request.eventId,
                    )
                }
            }
            PendingTravelEventEntity.KIND_LOCATION_FIX -> {
                if (nowMs - item.occurredAtMs !in 0L..MAX_LOCATION_AGE_MS) return GatewayResult.Success(false)
                val request = runCatching { json.decodeFromString<LocationUploadRequest>(item.payloadJson) }
                    .getOrNull() ?: return GatewayResult.Success(false)
                val owner = auth.authState.value
                if (!owner.hasVerifiedOwner || !owner.locationReceipts || request.requestId.isBlank() ||
                    request.requestId != item.eventId || owner.gatewayId != request.expectedGatewayId.orEmpty() ||
                    owner.userId != request.expectedUserId.orEmpty() || owner.personaId != request.expectedPersonaId.orEmpty()
                ) return GatewayResult.Success(false)
                if (request.place.matched) {
                    val id = request.place.id.toLongOrNull() ?: return GatewayResult.Success(false)
                    val current = dao.currentPlace(id)?.toDomain() ?: return GatewayResult.Success(false)
                    if (current.name != request.place.name || current.aliases != request.place.aliases ||
                        current.parentName != request.place.parentName || current.kind != request.place.kind
                    ) return GatewayResult.Success(false)
                }
                when (val result = api.uploadLocation(url, token, request)) {
                    is GatewayResult.Error -> result
                    is GatewayResult.Success -> GatewayResult.Success(result.data.available)
                }
            }
            else -> GatewayResult.Success(false)
        }
    }

    private companion object {
        const val PAGE_SIZE = 40
        const val MAX_TRAVEL_AGE_MS = 12L * 60L * 60L * 1000L
        const val MAX_LOCATION_AGE_MS = 9L * 60L * 1000L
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
