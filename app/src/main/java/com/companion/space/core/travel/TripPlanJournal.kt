package com.companion.space.core.travel

import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.TripPlan
import com.companion.space.core.model.TripPlanRecord
import com.companion.space.core.network.GatewayApiClient
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.executeWithAutoAuthRetry
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** A pending deletion retains the previous id until the host explicitly confirms it. */
@Serializable
internal data class LocalTripPlan(
    val plan: TripPlan? = null,
    val revision: Long? = null,
    val requestId: String = "",
    val deletedId: String = "",
    val conflict: TripPlanRecord? = null,
    val version: String = "",
) {
    val pending: Boolean get() = requestId.isNotBlank()
    fun editVersion(pairingId: String) = "$pairingId:$version"

    fun describe(supported: Boolean): String = when {
        conflict != null -> "小屋的行程已变化，选择要保留的版本。"
        !pending -> ""
        !supported -> "修改保存在手机。更新电脑端小屋后可核对并同步。"
        deletedId.isNotBlank() -> "已从本机移除，等待小屋确认。"
        else -> "已保存到本机，等待小屋确认。"
    }

    fun withLocalChange(next: TripPlan?): LocalTripPlan {
        val id = UUID.randomUUID().toString()
        return copy(
            plan = next, requestId = id, version = id,
            deletedId = if (next == null) plan?.planId.orEmpty() else "",
        )
    }

    fun accepted(remote: TripPlanRecord) =
        LocalTripPlan(remote.plan, remote.revision, version = UUID.randomUUID().toString())
}

/** Network responses may commit only while the same pairing and local edit are still current. */
internal class TripPlanJournal(
    private val store: PrivacySettingsStore,
    private val auth: AuthRepository,
    private val api: GatewayApiClient,
    private val json: Json,
) {
    private val sync = Mutex()

    fun decode(raw: String): LocalTripPlan? {
        if (raw.isBlank()) return LocalTripPlan()
        return runCatching {
            val value = json.parseToJsonElement(raw) as JsonObject
            if ("plan" in value || "version" in value) {
                json.decodeFromJsonElement(LocalTripPlan.serializer(), value)
            } else {
                require(value.containsKey("plan_id") || value.containsKey("dest_city") || value.containsKey("title"))
                val plan = json.decodeFromJsonElement(TripPlan.serializer(), value)
                LocalTripPlan(plan, version = plan.planId)
            }
        }.getOrNull()
    }

    private fun changed() = GatewayResult.Error("行程已变化，请查看最新内容后再操作")
    private fun unreadable() = GatewayResult.Error("无法读取本机行程，原记录已保留")

    private suspend fun commit(base: PrivacySettings, next: LocalTripPlan): GatewayResult<Boolean> {
        var saved = false
        val encoded = json.encodeToString(LocalTripPlan.serializer(), next)
        try {
            store.update {
                if (it.pairingId != base.pairingId || it.activeTripPlanJson != base.activeTripPlanJson) it
                else {
                    saved = true
                    it.copy(activeTripPlanJson = encoded)
                }
            }
        } catch (_: java.io.IOException) {
            return GatewayResult.Error("手机未能保存行程，请稍后重试")
        }
        return if (saved) GatewayResult.Success(true) else changed()
    }

    suspend fun edit(plan: TripPlan?, version: String?): GatewayResult<Boolean> {
        val base = store.currentSettings()
        val local = decode(base.activeTripPlanJson) ?: return unreadable()
        if ((version != null && local.editVersion(base.pairingId) != version) || local.conflict != null) return changed()
        if (plan == null && local.plan == null) return GatewayResult.Success(true)
        if (plan != null && local.plan?.source == "manual" && plan.source != "manual") {
            return GatewayResult.Error("已保留手动填写的行程")
        }
        if (plan == local.plan) return GatewayResult.Success(true)
        return commit(base, local.withLocalChange(plan))
    }

    suspend fun resolve(version: String, useLocal: Boolean): GatewayResult<Boolean> {
        val base = store.currentSettings()
        val local = decode(base.activeTripPlanJson) ?: return unreadable()
        val remote = local.conflict ?: return changed()
        if (version != local.editVersion(base.pairingId)) return changed()
        if (!useLocal || remote.plan == local.plan) return commit(base, local.accepted(remote))
        if (local.plan == null && local.deletedId != remote.plan?.planId) return changed()
        val id = UUID.randomUUID().toString()
        return commit(base, local.copy(
            requestId = id, version = id, conflict = null, revision = remote.revision,
        ))
    }

    suspend fun refresh(): GatewayResult<TripPlan?> = sync.withLock {
        val base = store.currentSettings()
        val local = decode(base.activeTripPlanJson) ?: return@withLock unreadable()
        val owner = auth.authState.value
        if (!owner.hasSession || owner.pairingId != base.pairingId || local.conflict != null) {
            return@withLock GatewayResult.Success(local.plan)
        }
        val writable = owner.hasVerifiedOwner && owner.travelPlanRevision
        if (local.pending && !writable) return@withLock GatewayResult.Success(local.plan)
        val writing = local.pending && writable && local.revision != null
        val result = auth.executeWithAutoAuthRetry { url, token ->
            if (auth.authState.value.pairingId != owner.pairingId ||
                store.currentSettings().activeTripPlanJson != base.activeTripPlanJson
            ) changed()
            else if (writing) {
                api.changeTravelPlan(
                    url, token, local.plan, local.plan?.planId ?: local.deletedId,
                    requireNotNull(local.revision), local.requestId,
                )
            } else api.readTravelPlan(url, token)
        }
        val conflict = writing && result is GatewayResult.Error && result.httpCode == 409
        if (auth.authState.value.pairingId != owner.pairingId) return@withLock changed()
        val current = if (conflict) auth.executeWithAutoAuthRetry { url, token ->
            api.readTravelPlan(url, token)
        } else result
        if (current is GatewayResult.Error) return@withLock current
        val remote = (current as GatewayResult.Success).data
        if (writable && remote.revision == null) return@withLock GatewayResult.Error("小屋未返回行程版本")
        if (local.revision != null && (remote.revision ?: -1L) < local.revision) return@withLock changed()
        val updated = when {
            writing && !conflict -> local.accepted(remote)
            local.plan == remote.plan && local.revision == remote.revision && !local.pending -> local
            local.plan == remote.plan -> local.accepted(remote)
            !local.pending && (local.revision != null || local.plan == null) -> local.accepted(remote)
            !writable -> local
            local.pending && local.revision == null && remote.plan == null && local.plan != null ->
                local.copy(revision = remote.revision)
            else -> local.copy(conflict = remote, version = UUID.randomUUID().toString())
        }
        if (updated != local) {
            val applied = commit(base, updated)
            if (applied is GatewayResult.Error) return@withLock applied
        }
        GatewayResult.Success(updated.plan)
    }
}
