package com.companion.space.core.model

import kotlinx.serialization.Serializable

data class SavedPlace(
    val id: Long = 0L,
    val name: String,
    val kind: String = "custom", // home | work | custom
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float = 150f,
    val aliases: List<String> = emptyList(),
    val parentName: String = "",
    val coordSystem: String = "wgs84",
)

data class GeofenceTransitionRecord(
    val id: Long = 0L,
    val placeName: String,
    val placeKind: String = "custom",
    val eventType: String, // enter | exit
    val latitude: Double,
    val longitude: Double,
    val occurredAtMs: Long,
)

data class LocationTrailPoint(
    val id: Long = 0L,
    val latitude: Double,
    val longitude: Double,
    val coordSystem: String,
    val provider: String,
    val accuracyMeters: Float,
    val addressLabel: String,
    val motionState: String,
    val recordedAtMs: Long,
    val firstRecordedAtMs: Long = recordedAtMs,
)

enum class NoteSyncStatus(val label: String) {
    LOCAL_ONLY("本机保存"),
    PENDING_SYNC("待联网发送"),
    SYNCED("已分享"),
}

data class DiaryEntry(
    val id: Long = 0L,
    val title: String,
    val content: String,
    val moodEmoji: String = "🌿",
    val authorRole: String = "",
    val createdAtMs: Long,
    val updatedAtMs: Long = createdAtMs,
    val tagsCsv: String = "",
    val weatherLabel: String = "",
    val locationLabel: String = "",
    val imageUri: String = "",
    val audioUri: String = "",
    val isPinned: Boolean = false,
    val isDraft: Boolean = false,
    val syncedAtMs: Long = 0L,
    val syncMomentId: String = "",
    val stableId: String = java.util.UUID.randomUUID().toString(),
    val delivery: String = "",
    val sharePairing: String = "",
) {
    fun pendingFor(pairing: String): Boolean =
        pairing.isNotBlank() && sharePairing == pairing && syncStatus == NoteSyncStatus.PENDING_SYNC

    val tags: List<String>
        get() = tagsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    val effectiveUpdatedAtMs: Long
        get() = if (updatedAtMs > 0L) updatedAtMs else createdAtMs

    val syncStatus: NoteSyncStatus
        get() = when {
            syncedAtMs > 0L -> NoteSyncStatus.SYNCED
            syncMomentId == PENDING_SYNC_MARKER -> NoteSyncStatus.PENDING_SYNC
            else -> NoteSyncStatus.LOCAL_ONLY
        }

    val deliveryLabel: String
        get() = when (delivery) {
            "checking" -> "送达待确认"
            "paused" -> "仅本机 · 分享已暂停"
            "received" -> "小屋已收 · 对话未确认"
            "modified" -> "有本机修改"
            else -> syncStatus.label
        }

    val wordCount: Int
        get() = countNoteWords(title, content)

    companion object {
        const val PENDING_SYNC_MARKER = "pending"
        val MOOD_EMOJIS = listOf("🌿", "☀️", "🌧️", "🌙", "💭", "🎵", "✨", "🍵")

        fun countNoteWords(title: String, content: String): Int {
            val combined = "$title$content"
            var count = 0
            for (ch in combined) {
                if (!ch.isWhitespace()) count++
            }
            return count
        }
    }
}

data class AnniversaryItem(
    val id: Long = 0L,
    val title: String,
    val targetDateIso: String, // YYYY-MM-DD
    val emoji: String = "✨",
    val note: String = "",
)

data class GameStatsRecord(
    val gameType: String,
    val gameTitle: String,
    val userWins: Int = 0,
    val companionWins: Int = 0,
    val draws: Int = 0,
    val lastPlayedAtMs: Long = 0L,
)

data class WatchResumeRecord(
    val mediaUrl: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long,
)

data class LocalBookRecord(
    val id: Long = 0L,
    val title: String,
    val fileName: String,
    val mimeType: String,
    val chapterTitle: String = "",
    val paragraphIndex: Int = 0,
    val totalParagraphs: Int = 0,
    val localPath: String = "",
    val syncedToServer: Boolean = false,
    val syncPairing: String = "",
    val serverBookId: String = "",
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class MomentHistoryRecord(
    val id: Long = 0L,
    val momentId: String,
    val kind: String,
    val caption: String,
    val locationLabel: String,
    val pinnedToMap: Boolean,
    val createdAtMs: Long,
)

@Serializable
enum class StepsSource(val displayLabel: String) {
    HEALTH_CONNECT("健康连接"),
    HARDWARE_SENSOR("本机计步"),
    MERGED("融合同步"),
    NONE("未同步"),
}

@Serializable
enum class HealthSyncState {
    DISABLED,
    NEEDS_PERMISSION,
    NO_METRICS_SELECTED,
    SYNCING,
    READY,
    NO_WRITER_DATA,
    UNSUPPORTED_HARDWARE,
    ERROR,
}

@Serializable
data class HealthSummarySnapshot(
    val todaySteps: Int? = null,
    val lastNightSleepHours: Double? = null,
    val restingHeartRateBpm: Int? = null,
    val avgHeartRateBpm: Int? = null,
    val systolicMmHg: Int? = null,
    val diastolicMmHg: Int? = null,
    val latestExerciseType: String? = null,
    val latestExerciseMinutes: Int? = null,
    val latestExerciseTitle: String? = null,
    val syncedAtMs: Long = 0L,
    val confirmedAtMs: Long = 0L,
    val pairingId: String = "",
    val dateIso: String = "",
    val stepsSource: StepsSource = StepsSource.NONE,
    val syncState: HealthSyncState = HealthSyncState.DISABLED,
    val statusDetail: String = "",
)

enum class DiagnosticStatus {
    PASS,
    WARN,
    FAIL,
    SKIPPED,
}

enum class DiagnosticActionType {
    REQUEST_LOCATION,
    REQUEST_BATTERY_EXEMPTION,
    REQUEST_NOTIFICATION,
    REQUEST_HEALTH_CONNECT,
    REQUEST_ACTIVITY_RECOGNITION,
    OPEN_NOTIFICATION_LISTENER,
    OPEN_USAGE_ACCESS,
}

data class DiagnosticCheckItem(
    val id: String,
    val title: String,
    val status: DiagnosticStatus,
    val detail: String,
    val latencyMs: Long? = null,
    val actionHint: String = "",
    val actionType: DiagnosticActionType? = null,
    val actionLabel: String = "",
    val requiresExtensions: Set<String> = emptySet(),
)

data class DiscoveredGateway(
    val serviceName: String,
    val host: String,
    val port: Int,
) {
    val baseUrl: String get() = java.net.URI("http", null, host, port, null, null, null).toASCIIString()
}

enum class ConnectionState {
    UNPAIRED,
    CONNECTING,
    CONNECTED_V2,
    CONNECTED_V1,
    RECONNECTING,
    AUTH_EXPIRED,
    KEYSTORE_RETRY,
    OFFLINE,
}

data class AuthState(
    val connectionState: ConnectionState = ConnectionState.UNPAIRED,
    val baseUrl: String = "",
    val userId: String = "",
    val deviceId: String = "",
    val apiVersion: String = "1.0",
    val statusMessage: String = "",
    /** Changes on explicit pairing, even when reconnecting to the same address. */
    val pairingId: String = "",
    val gatewayId: String = "",
    val personaId: String = "",
    val momentReceipts: Boolean = false,
    val locationReceipts: Boolean = false,
    val travelPlanRevision: Boolean = false,
    val healthSnapshotPatch: Boolean = false,
) {
    val hasSession: Boolean
        get() = connectionState == ConnectionState.CONNECTED_V1 ||
            connectionState == ConnectionState.CONNECTED_V2 ||
            connectionState == ConnectionState.RECONNECTING ||
            (connectionState == ConnectionState.OFFLINE && pairingId.isNotBlank())

    val hasVerifiedOwner: Boolean
        get() = hasSession && pairingId.isNotBlank() && gatewayId.isNotBlank() &&
            userId.isNotBlank() && personaId.isNotBlank()
}
