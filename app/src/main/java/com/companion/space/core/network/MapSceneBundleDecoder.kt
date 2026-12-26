package com.companion.space.core.network

import com.companion.space.core.model.DualCityResonanceBadge
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GeoPoint
import com.companion.space.core.model.IndoorDoorwaySpec
import com.companion.space.core.model.IndoorFloorLayout
import com.companion.space.core.model.IndoorFurnitureItem
import com.companion.space.core.model.IndoorLightingSpec
import com.companion.space.core.model.IndoorRoomLayout
import com.companion.space.core.model.IndoorSpaceLayout
import com.companion.space.core.model.IndoorVoxelLayer
import com.companion.space.core.model.IndoorWindowSpec
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.SceneAction
import com.companion.space.core.model.TourFogMilestone
import com.companion.space.core.model.TourFogProgressCalculator
import com.companion.space.core.model.TourFogProgressSummary
import com.companion.space.core.model.VirtualWorldNode
import com.companion.space.core.model.VirtualWorldRoute
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Pure decoder & topology-change detector for `/map/api/mobile-bundle`, `/map/api/scene`,
 * `/map/api/state`, and `/map/api/bootstrap` payloads.
 */
internal class MapSceneBundleDecoder(
    private val executor: GatewayHttpExecutor,
) {

    /**
     * Decodes `GET /api/mobile-bundle` responses (`{snapshot, weather, indoor_summary,
     * recent_memories_pins, revision}` and/or nested `{scene, state, bootstrap}`) into a single
     * unified [MapSceneState], preserving previously cached static `bootstrap` geometry when
     * `include_bootstrap=0`.
     */
    fun decodeMobileBundle(
        raw: GatewayHttpExecutor.RawResponse.Http,
        baseUrl: String,
        previousCached: MapSceneState?,
    ): GatewayResult<MapSceneState> = with(executor) {
        val root = raw.parseJsonObjectOrError()
            ?: return@with raw.toHttpError("地图聚合包响应格式异常")
        if (raw.code !in 200..299 || root.booleanField("ok") == false || root.stringField("status") == "error") {
            return@with raw.toEnvelopeError(root)
        }
        val dataObj = (root["data"] as? JsonObject) ?: root
        val hasBundleSignal = MOBILE_BUNDLE_SENTINEL_KEYS.any { key ->
            val el = dataObj[key]
            el != null && el !is JsonNull
        }
        if (!hasBundleSignal) {
            return@with GatewayResult.Error(
                message = "服务端暂未提供聚合接口，自动回退兼容路径",
                httpCode = 404,
                errorCode = "mobile_bundle_unsupported",
            )
        }

        fun decodeSubObject(obj: JsonObject?): MapSceneState? {
            if (obj == null) return null
            val subRaw = GatewayHttpExecutor.RawResponse.Http(code = 200, body = obj.toString())
            return (decodeMapScene(subRaw, baseUrl) as? GatewayResult.Success)?.data
        }

        val topLevelDecoded = (decodeMapScene(GatewayHttpExecutor.RawResponse.Http(code = 200, body = dataObj.toString()), baseUrl) as? GatewayResult.Success)?.data
        val sceneDecoded = decodeSubObject(dataObj["scene"] as? JsonObject)
        val snapshotDecoded = decodeSubObject(dataObj["snapshot"] as? JsonObject)
        val stateDecoded = decodeSubObject(dataObj["state"] as? JsonObject)
        val bootstrapDecoded = decodeSubObject(dataObj["bootstrap"] as? JsonObject)
        val indoorSummaryObj = dataObj["indoor_summary"] as? JsonObject
        val weatherObj = dataObj["weather"] as? JsonObject

        val primaryScene = mergeMapSceneStates(
            scene = sceneDecoded ?: snapshotDecoded ?: topLevelDecoded,
            state = stateDecoded ?: topLevelDecoded,
            bootstrap = bootstrapDecoded ?: previousCached,
        ) ?: return@with GatewayResult.Error("地图聚合包数据为空", httpCode = raw.code)

        val decodedStepFog = extractStepFog(dataObj) ?: primaryScene.stepFogProgress
        val resonanceResult = extractDualCityResonance(dataObj)
        val decodedResonance = if (dataObj.containsKey("dual_city_resonance")) {
            resonanceResult?.first
        } else {
            resonanceResult?.first ?: primaryScene.dualCityResonance
        }
        val decodedPorchLight = dataObj.booleanField("porch_light_on")
            ?: resonanceResult?.second
            ?: primaryScene.porchLightOn
        val userWeatherExtracted = extractUserWeather(dataObj)

        val enriched = primaryScene.copy(
            roomId = primaryScene.roomId.ifBlank { indoorSummaryObj?.stringField("room_id").orEmpty() },
            roomName = primaryScene.roomName.ifBlank { indoorSummaryObj?.stringField("room_name").orEmpty() },
            floorId = primaryScene.floorId.ifBlank { indoorSummaryObj?.stringField("floor_id").orEmpty() },
            floorLabel = primaryScene.floorLabel.ifBlank { indoorSummaryObj?.stringField("floor_label").orEmpty() },
            activeSpaceId = primaryScene.activeSpaceId.ifBlank {
                indoorSummaryObj?.stringField("space_id")
                    ?: indoorSummaryObj?.stringField("indoor_space_id")
                    ?: ""
            },
            weatherLabel = primaryScene.weatherLabel.ifBlank {
                firstNonBlank(
                    weatherObj?.stringField("label"),
                    weatherObj?.stringField("condition"),
                ).orEmpty()
            },
            weatherTempC = primaryScene.weatherTempC ?: weatherObj?.doubleField("temperature_c"),
            weatherCode = primaryScene.weatherCode
                ?: weatherObj?.intField("weather_code")
                ?: weatherObj?.intField("wmo_code"),
            weatherAdverseLevel = primaryScene.weatherAdverseLevel
                ?: weatherObj?.intField("adverse_level"),
            unclaimedFootprintCount = dataObj.intField("unclaimed_footprint_count")
                ?: dataObj.intField("unclaimed_legacy_count")
                ?: dataObj.intField("unclaimed_photo_pins")
                ?: primaryScene.unclaimedFootprintCount,
            storyArc = if (dataObj.containsKey("story_arc")) {
                (dataObj["story_arc"] as? JsonObject)?.let(::decodeStoryArcObject)
            } else {
                extractStoryArc(dataObj) ?: primaryScene.storyArc
            },
            stepFogProgress = decodedStepFog,
            tourFogMilestones = decodedStepFog?.milestones?.takeIf { it.isNotEmpty() }
                ?: primaryScene.tourFogMilestones,
            dualCityResonance = decodedResonance,
            porchLightOn = decodedPorchLight,
            userCity = primaryScene.userCity.ifBlank { userWeatherExtracted.userCity },
            userWeatherTempC = primaryScene.userWeatherTempC ?: userWeatherExtracted.tempC,
            userWeatherCode = primaryScene.userWeatherCode ?: userWeatherExtracted.weatherCode,
            userWeatherLabel = primaryScene.userWeatherLabel.ifBlank { userWeatherExtracted.weatherLabel },
        )
        GatewayResult.Success(enriched)
    }

    internal data class DecodedUserWeather(
        val userCity: String = "",
        val tempC: Double? = null,
        val weatherCode: Int? = null,
        val weatherLabel: String = "",
    )

    internal fun extractUserWeather(container: JsonObject): DecodedUserWeather {
        val candidates = listOfNotNull(
            container["dual_city_resonance"] as? JsonObject,
            container["distance_arc"] as? JsonObject,
            (container["snapshot"] as? JsonObject)?.get("distance_arc") as? JsonObject,
            (container["scene_snapshot"] as? JsonObject)?.get("distance_arc") as? JsonObject,
            (container["scene"] as? JsonObject)?.get("distance_arc") as? JsonObject,
        )
        var city = ""
        var tempC: Double? = null
        var code: Int? = null
        var label = ""
        for (cand in candidates) {
            if (city.isBlank()) {
                city = firstNonBlank(cand.stringField("user_city"), (cand["user_weather"] as? JsonObject)?.stringField("city")).orEmpty()
            }
            val uw = cand["user_weather"] as? JsonObject ?: continue
            if (tempC == null) tempC = uw.doubleField("temperature_c") ?: uw.doubleField("temp_c")
            if (code == null) code = uw.intField("weather_code") ?: uw.intField("wmo_code")
            if (label.isBlank()) {
                label = firstNonBlank(uw.stringField("label"), uw.stringField("condition")).orEmpty()
            }
        }
        return DecodedUserWeather(userCity = city, tempC = tempC, weatherCode = code, weatherLabel = label)
    }

    private fun extractStepFog(container: JsonObject): TourFogProgressSummary? {
        val direct = container["step_fog"] as? JsonObject
        if (direct != null) return decodeStepFogObject(direct)
        val nested = listOf(
            container["scene_snapshot"] as? JsonObject,
            container["scene"] as? JsonObject,
            container["snapshot"] as? JsonObject,
            container["state"] as? JsonObject,
            container["bootstrap"] as? JsonObject,
        )
        for (cand in nested) {
            val fogObj = cand?.get("step_fog") as? JsonObject ?: continue
            return decodeStepFogObject(fogObj)
        }
        return null
    }

    /**
     * Decodes backend `step_fog` prioritizing cumulative multi-day steps (`cumulative_steps` /
     * `total_steps`) over volatile daily `today_steps` so progress NEVER resets at midnight.
     */
    internal fun decodeStepFogObject(obj: JsonObject): TourFogProgressSummary = with(executor) {
        val cumulativeSteps = obj.intField("cumulative_steps") ?: obj.intField("total_steps")
        val todaySteps = obj.intField("today_steps")
        val effectiveSteps = (cumulativeSteps ?: todaySteps ?: 0).coerceAtLeast(0)
        val isCumulative = cumulativeSteps != null

        fun parseMilestoneObj(m: JsonObject): TourFogMilestone? {
            val req = m.intField("threshold_steps") ?: m.intField("required_steps") ?: return null
            val name = firstNonBlank(m.stringField("title"), m.stringField("name")).orEmpty()
            if (name.isBlank()) return null
            return TourFogMilestone(
                id = m.stringField("id").orEmpty(),
                name = name,
                city = m.stringField("city").orEmpty(),
                requiredSteps = req,
                emoji = m.stringField("emoji") ?: "🎵",
                teaser = firstNonBlank(m.stringField("voice_hint"), m.stringField("teaser")).orEmpty(),
                unlocked = m.booleanField("unlocked") ?: false,
            )
        }

        val rawList = obj["milestones"] as? JsonArray
        val parsedMilestones = rawList?.mapNotNull { el ->
            (el as? JsonObject)?.let(::parseMilestoneObj)
        }.orEmpty()

        val nextMilestoneObj = (obj["next_milestone"] as? JsonObject)?.let(::parseMilestoneObj)
        val effectiveMilestones = when {
            parsedMilestones.isNotEmpty() -> parsedMilestones
            nextMilestoneObj != null -> {
                val merged = TourFogProgressCalculator.DEFAULT_MILESTONES
                    .filterNot { it.id.isNotBlank() && it.id == nextMilestoneObj.id }
                    .toMutableList()
                merged += nextMilestoneObj
                merged
            }
            else -> TourFogProgressCalculator.DEFAULT_MILESTONES
        }
        return@with TourFogProgressCalculator.compute(
            steps = effectiveSteps,
            serverMilestones = effectiveMilestones,
            isCumulative = isCumulative,
            todaySteps = todaySteps,
        )
    }

    private fun extractDualCityResonance(container: JsonObject): Pair<DualCityResonanceBadge?, Boolean>? {
        val direct = container["dual_city_resonance"] as? JsonObject
        if (direct != null) return decodeDualCityResonanceObject(direct)
        val nested = listOf(
            container["scene_snapshot"] as? JsonObject,
            container["scene"] as? JsonObject,
            container["snapshot"] as? JsonObject,
            container["state"] as? JsonObject,
            container["bootstrap"] as? JsonObject,
        )
        for (cand in nested) {
            val resObj = cand?.get("dual_city_resonance") as? JsonObject ?: continue
            return decodeDualCityResonanceObject(resObj)
        }
        return null
    }

    internal fun decodeDualCityResonanceObject(obj: JsonObject): Pair<DualCityResonanceBadge?, Boolean> = with(executor) {
        val eventsArr = obj["events"] as? JsonArray
        val firstEvent = eventsArr?.firstOrNull() as? JsonObject
        val hasPorchEvent = eventsArr?.any { el ->
            val kind = (el as? JsonObject)?.stringField("kind")?.lowercase().orEmpty()
            kind == "porch_light" || kind == "homecoming_light"
        } == true
        val porchLightOn = obj.booleanField("porch_light_on") == true || hasPorchEvent

        val primary = (obj["primary"] as? JsonObject) ?: firstEvent ?: obj
        val active = obj.booleanField("active") ?: (obj["primary"] is JsonObject || firstEvent != null || porchLightOn)
        val rawKind = primary.stringField("kind").orEmpty().lowercase()
        val normalizedKind = if (rawKind == "porch_light") "homecoming_light" else rawKind
        if (!active || normalizedKind.isBlank()) {
            return@with null to porchLightOn
        }
        val emoji = primary.stringField("icon") ?: when (normalizedKind) {
            "co_rain" -> "🌧️"
            "co_snow" -> "❄️"
            "homecoming_light" -> "🕯️"
            "temp_gap" -> "🌡️"
            else -> "🧣"
        }
        val label = firstNonBlank(
            primary.stringField("badge"),
            primary.stringField("title"),
            primary.stringField("detail"),
        ) ?: return@with null to porchLightOn
        return@with DualCityResonanceBadge(
            kind = normalizedKind,
            emoji = emoji,
            label = label,
        ) to (porchLightOn || normalizedKind == "homecoming_light")
    }

    private fun extractStoryArc(container: JsonObject): com.companion.space.core.model.MapStoryArc? {
        val direct = container["story_arc"] as? JsonObject
        if (direct != null) {
            return decodeStoryArcObject(direct)
        }
        val nestedCandidates = listOf(
            container["scene_snapshot"] as? JsonObject,
            container["scene"] as? JsonObject,
            container["snapshot"] as? JsonObject,
            container["state"] as? JsonObject,
            container["bootstrap"] as? JsonObject,
        )
        for (candidate in nestedCandidates) {
            val arcObj = candidate?.get("story_arc") as? JsonObject ?: continue
            decodeStoryArcObject(arcObj)?.let { return it }
        }
        return null
    }

    internal fun decodeStoryArcObject(arcObj: JsonObject): com.companion.space.core.model.MapStoryArc? = with(executor) {
        if (arcObj.booleanField("active") == false) return@with null
        val rawChapters = arcObj["chapters"] as? JsonArray ?: return@with null
        if (rawChapters.isEmpty()) return@with null
        val curIdx = (
            arcObj.intField("current_chapter_index")
                ?: arcObj.intField("current_index")
                ?: 0
            ).coerceIn(0, rawChapters.lastIndex)
        val topDisplayBeat = arcObj.stringField("display_beat")?.trim()?.takeIf { it.isNotEmpty() }
        val isNightWhisper = arcObj.booleanField("is_night_whisper") == true
        val chapters = rawChapters.mapIndexedNotNull { idx, el ->
            val obj = el as? JsonObject ?: return@mapIndexedNotNull null
            val chIdx = obj.intField("day_index")?.minus(1)?.coerceAtLeast(0)
                ?: obj.intField("index")
                ?: idx
            val isCurrentChapter = obj.booleanField("current") ?: (idx == curIdx)
            val vignette = firstNonBlank(
                if (isCurrentChapter) topDisplayBeat else null,
                obj.stringField("display_beat"),
                if (isCurrentChapter && isNightWhisper) obj.stringField("night_whisper") else null,
                obj.stringField("beat_summary"),
                obj.stringField("vignette"),
                obj.stringField("summary"),
                obj.stringField("night_whisper"),
            ).orEmpty()
            com.companion.space.core.model.MapStoryChapter(
                index = chIdx,
                title = obj.stringField("title").orEmpty(),
                placeName = firstNonBlank(obj.stringField("place_name"), obj.stringField("placeName")).orEmpty(),
                vignette = vignette,
                completed = obj.booleanField("completed") ?: (idx < curIdx),
                current = isCurrentChapter,
            )
        }
        if (chapters.isEmpty()) return@with null
        val title = arcObj.stringField("title").orEmpty()
        val subtitle = firstNonBlank(
            arcObj.stringField("badge_label"),
            arcObj.stringField("subtitle"),
        ).orEmpty()
        com.companion.space.core.model.MapStoryArc(
            arcId = firstNonBlank(arcObj.stringField("arc_id"), arcObj.stringField("arcId")).orEmpty(),
            title = title,
            subtitle = subtitle,
            currentIndex = curIdx.coerceIn(0, chapters.lastIndex),
            chapters = chapters,
        )
    }

    fun extractBundleRevisionEtag(rawBody: String): String? {
        if (rawBody.isBlank()) return null
        val root = runCatching { executor.json.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return null
        val dataObj = (root["data"] as? JsonObject) ?: root
        val rev = firstNonBlank(
            dataObj.stringField("etag"),
            dataObj.stringField("revision"),
            root.stringField("revision"),
        ) ?: return null
        return if (rev.startsWith("\"") || rev.startsWith("W/\"")) rev else "\"$rev\""
    }

    fun hasInlineBootstrapGeometry(rawBody: String): Boolean {
        if (rawBody.isBlank()) return false
        val root = runCatching { executor.json.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return false
        val dataObj = (root["data"] as? JsonObject) ?: root
        val boot = dataObj["bootstrap"] as? JsonObject
        if (boot != null && boot.isNotEmpty()) return true
        return dataObj["indoor_spaces"] is JsonArray
    }

    fun extractBundleTopologyVersion(
        rawBody: String,
        decodedScene: MapSceneState? = null,
    ): String {
        if (rawBody.isBlank()) return ""
        val root = runCatching { executor.json.parseToJsonElement(rawBody).jsonObject }.getOrNull() ?: return ""
        val dataObj = (root["data"] as? JsonObject) ?: root
        val indoorSummary = dataObj["indoor_summary"] as? JsonObject
        val snapshotObj = dataObj["snapshot"] as? JsonObject
        val bootstrapObj = dataObj["bootstrap"] as? JsonObject

        val explicitVersion = firstNonBlank(
            dataObj.stringField("topology_version"),
            root.stringField("topology_version"),
            dataObj.stringField("bootstrap_revision"),
            dataObj.stringField("bootstrap_etag"),
            bootstrapObj?.stringField("topology_version"),
            indoorSummary?.stringField("topology_version"),
            indoorSummary?.stringField("layout_rev"),
            indoorSummary?.intField("layout_rev")?.toString(),
        )

        val spaceId = firstNonBlank(
            indoorSummary?.stringField("space_id"),
            indoorSummary?.stringField("indoor_space_id"),
            snapshotObj?.stringField("indoor_space_id"),
            decodedScene?.activeSpaceId,
        ).orEmpty()
        val roomCount = indoorSummary?.intField("room_count")
            ?: (indoorSummary?.get("rooms") as? JsonArray)?.size
        val roomIds = (indoorSummary?.get("rooms") as? JsonArray)
            ?.mapNotNull { el ->
                when (el) {
                    is JsonPrimitive -> el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    is JsonObject -> firstNonBlank(el.stringField("room_id"), el.stringField("id"), el.stringField("name"))
                    else -> null
                }
            }
            ?.sorted()
            ?.joinToString(",")
            .orEmpty()
        val worldMode = firstNonBlank(
            dataObj.stringField("world_mode"),
            snapshotObj?.stringField("world_mode"),
            (dataObj["world"] as? JsonObject)?.stringField("world_mode"),
            decodedScene?.worldMode,
        ).orEmpty()
        val worldName = firstNonBlank(
            dataObj.stringField("world_name"),
            snapshotObj?.stringField("world_name"),
            (dataObj["world"] as? JsonObject)?.stringField("name"),
            decodedScene?.worldName,
        ).orEmpty()

        return buildList {
            if (!explicitVersion.isNullOrBlank()) add("tv=$explicitVersion")
            if (worldMode.isNotBlank()) add("wm=$worldMode")
            if (worldName.isNotBlank()) add("wn=$worldName")
            if (spaceId.isNotBlank()) add("sp=$spaceId")
            if (roomCount != null) add("rc=$roomCount")
            if (roomIds.isNotBlank()) add("rm=$roomIds")
        }.joinToString("|")
    }

    fun shouldRefreshBootstrapTopology(
        cachedTopology: String,
        incomingTopology: String,
        cachedEtag: String,
        incomingEtag: String,
    ): Boolean {
        val cleanCached = cachedTopology.trim()
        val cleanIncoming = incomingTopology.trim()
        if (cleanIncoming.isNotEmpty() && cleanCached.isNotEmpty() && cleanIncoming != cleanCached) {
            return true
        }
        if (cleanCached.isEmpty() && cleanIncoming.contains("tv=")) {
            return true
        }
        val cleanInEtag = incomingEtag.trim()
        if (cleanInEtag.isNotEmpty() && cleanInEtag != cachedEtag.trim() && cleanInEtag.contains("topo", ignoreCase = true)) {
            return true
        }
        return false
    }

    fun mergeMapSceneStates(
        scene: MapSceneState?,
        state: MapSceneState?,
        bootstrap: MapSceneState?,
    ): MapSceneState? {
        val primary = scene ?: state ?: bootstrap
        val sources = listOfNotNull(scene, state, bootstrap).filter { source ->
            (source.worldId.isBlank() || primary?.worldId.isNullOrBlank() || source.worldId == primary?.worldId) &&
                (source.roleId.isBlank() || primary?.roleId.isNullOrBlank() || source.roleId == primary?.roleId)
        }
        if (sources.isEmpty()) return null

        fun pickStr(selector: (MapSceneState) -> String): String =
            sources.firstNotNullOfOrNull { selector(it).trim().takeIf { s -> s.isNotEmpty() } }.orEmpty()

        val spaces = sources.firstOrNull { it.indoorSpaces.isNotEmpty() }?.indoorSpaces.orEmpty()

        val nodes = state?.virtualNodes?.takeIf { it.isNotEmpty() }
            ?: bootstrap?.virtualNodes?.takeIf { it.isNotEmpty() }
            ?: scene?.virtualNodes.orEmpty()

        val routes = state?.virtualRoutes?.takeIf { it.isNotEmpty() }
            ?: bootstrap?.virtualRoutes?.takeIf { it.isNotEmpty() }
            ?: scene?.virtualRoutes.orEmpty()

        val worldMode = sources.map { it.worldMode.trim() }
            .firstOrNull { it.isNotEmpty() && !it.equals("real_earth", ignoreCase = true) && !it.equals("real", ignoreCase = true) }
            ?: pickStr { it.worldMode }.ifBlank { "real_earth" }

        val activeSpaceId = pickStr { it.activeSpaceId }
        val activeSpace = spaces.firstOrNull { it.id == activeSpaceId }
        val backdrop = activeSpace?.backdropImageUrl?.takeIf { it.isNotBlank() }
            ?: pickStr { it.backdropImageUrl }

        return MapSceneState(
            worldId = pickStr { it.worldId },
            roleId = pickStr { it.roleId },
            worldName = pickStr { it.worldName },
            placeName = pickStr { it.placeName },
            roomName = pickStr { it.roomName },
            characterMood = pickStr { it.characterMood },
            weatherLabel = pickStr { it.weatherLabel },
            timeLabel = pickStr { it.timeLabel },
            narrative = pickStr { it.narrative },
            actions = sources.firstOrNull { it.actions.isNotEmpty() }?.actions.orEmpty(),
            activeSpaceId = activeSpaceId,
            backdropImageUrl = backdrop,
            indoorSpaces = spaces,
            worldMode = worldMode,
            city = pickStr { it.city },
            weatherTempC = sources.firstNotNullOfOrNull { it.weatherTempC },
            weatherCode = sources.firstNotNullOfOrNull { it.weatherCode },
            weatherAdverseLevel = sources.firstNotNullOfOrNull { it.weatherAdverseLevel },
            companionCoords = sources.firstNotNullOfOrNull { it.companionCoords },
            distanceKm = sources.firstNotNullOfOrNull { it.distanceKm },
            placeId = pickStr { it.placeId },
            roomId = pickStr { it.roomId },
            floorId = pickStr { it.floorId },
            floorLabel = pickStr { it.floorLabel },
            worldMapImageUrl = pickStr { it.worldMapImageUrl },
            terrainStyle = pickStr { it.terrainStyle }.ifBlank { "coastal" },
            virtualNodes = nodes,
            virtualRoutes = routes,
            unclaimedFootprintCount = sources.firstOrNull { it.unclaimedFootprintCount > 0 }?.unclaimedFootprintCount ?: 0,
            storyArc = sources.firstNotNullOfOrNull { it.storyArc },
            tourFogMilestones = sources.firstOrNull { it.tourFogMilestones.isNotEmpty() }?.tourFogMilestones.orEmpty(),
            recentPostcards = sources.firstOrNull { it.recentPostcards.isNotEmpty() }?.recentPostcards.orEmpty(),
            stepFogProgress = sources.firstNotNullOfOrNull { it.stepFogProgress },
            dualCityResonance = sources.firstNotNullOfOrNull { it.dualCityResonance },
            porchLightOn = sources.any { it.porchLightOn },
            presenceStatus = pickStr { it.presenceStatus },
            userCity = pickStr { it.userCity },
            userWeatherTempC = sources.firstNotNullOfOrNull { it.userWeatherTempC },
            userWeatherCode = sources.firstNotNullOfOrNull { it.userWeatherCode },
            userWeatherLabel = pickStr { it.userWeatherLabel },
        )
    }

    fun decodeMapScene(
        raw: GatewayHttpExecutor.RawResponse,
        baseUrl: String = "",
    ): GatewayResult<MapSceneState> = with(executor) {
        when (raw) {
            is GatewayHttpExecutor.RawResponse.Failure -> raw.toError()
            is GatewayHttpExecutor.RawResponse.Http -> {
                if (raw.code == 503 || raw.code in setOf(404, 405)) {
                    val root = raw.parseJsonObjectOrError()
                    val msg = root?.stringField("message").orEmpty().ifBlank { "陪伴地图插件未安装或未启动" }
                    return@with GatewayResult.Error(
                        message = msg,
                        httpCode = raw.code,
                        errorCode = root?.stringField("code").orEmpty().ifBlank { "map_companion_unavailable" },
                    )
                }
                val root = raw.parseJsonObjectOrError()
                    ?: return@with raw.toHttpError("地图场景响应格式异常")
                if (raw.code !in 200..299 || root.booleanField("ok") == false || root.stringField("status") == "error") {
                    return@with raw.toEnvelopeError(root)
                }
                val dataObj = (root["data"] as? JsonObject) ?: root
                val snapObj = (dataObj["scene_snapshot"] as? JsonObject)
                val sceneObj = snapObj ?: (dataObj["scene"] as? JsonObject) ?: dataObj
                val presenceObj = dataObj["presence"] as? JsonObject
                val worldObj = dataObj["world"] as? JsonObject
                val vectorMapObj = worldObj?.get("vector_map") as? JsonObject
                val placeObj = dataObj["place"] as? JsonObject
                val weatherObj = (sceneObj["weather"] as? JsonObject)
                    ?: (dataObj["weather"] as? JsonObject)
                val distArcObj = (sceneObj["distance_arc"] as? JsonObject)
                    ?: (dataObj["distance_arc"] as? JsonObject)

                val actionsList = extractActions(sceneObj["actions"] ?: dataObj["actions"])
                val spaces = extractIndoorSpaces(dataObj, baseUrl).ifEmpty {
                    extractIndoorSpaces(sceneObj, baseUrl)
                }
                val activeSpaceId = firstNonBlank(
                    sceneObj.stringField("indoor_space_id"),
                    sceneObj.stringField("space_id"),
                    dataObj.stringField("active_space_id"),
                    (dataObj["indoor_floors"] as? JsonObject)?.stringField("space_id"),
                ).orEmpty()

                val activeSpace = spaces.firstOrNull { it.id == activeSpaceId }
                val backdropRaw = firstNonBlank(
                    activeSpace?.backdropImageUrl,
                    sceneObj.stringField("backdrop_image_url"),
                    sceneObj.stringField("backdropImageUrl"),
                    sceneObj.stringField("background_image_url"),
                    dataObj.stringField("backdrop_image_url"),
                ).orEmpty()

                val lat = sceneObj.doubleField("latitude")
                    ?: presenceObj?.doubleField("current_lat")
                    ?: dataObj.doubleField("latitude")
                val lng = sceneObj.doubleField("longitude")
                    ?: presenceObj?.doubleField("current_lng")
                    ?: dataObj.doubleField("longitude")
                val coords = if (lat != null && lng != null && (lat != 0.0 || lng != 0.0)) {
                    GeoPoint(latitude = lat, longitude = lng)
                } else {
                    null
                }

                val worldModeRaw = firstNonBlank(
                    dataObj.stringField("world_mode"),
                    sceneObj.stringField("world_mode"),
                    worldObj?.stringField("world_mode"),
                    worldObj?.stringField("mode"),
                ).orEmpty().ifBlank { "real_earth" }

                val vectorBackdropMode = vectorMapObj?.stringField("backdrop_mode")?.lowercase().orEmpty()
                val worldMapRaw = firstNonBlank(
                    dataObj.stringField("world_map_image_url"),
                    when (vectorBackdropMode) {
                        "custom_image" -> firstNonBlank(
                            vectorMapObj?.stringField("custom_backdrop_url"),
                            vectorMapObj?.stringField("backdrop_image_url"),
                        )
                        "ai_art" -> firstNonBlank(
                            vectorMapObj?.stringField("ai_backdrop_url"),
                            vectorMapObj?.stringField("backdrop_image_url"),
                        )
                        "vector" -> null
                        else -> vectorMapObj?.stringField("backdrop_image_url")
                    },
                ).orEmpty()

                val currentPlaceId = firstNonBlank(
                    sceneObj.stringField("place_id"),
                    presenceObj?.stringField("current_place_id"),
                    placeObj?.stringField("place_id"),
                    placeObj?.stringField("id"),
                ).orEmpty()

                val virtualNodes = extractVirtualNodes(dataObj, worldObj, currentPlaceId)
                val virtualRoutes = extractVirtualRoutes(dataObj, vectorMapObj)
                val decodedStoryArc = extractStoryArc(dataObj) ?: extractStoryArc(sceneObj)
                val decodedStepFog = extractStepFog(dataObj) ?: extractStepFog(sceneObj)
                val decodedResPair = extractDualCityResonance(dataObj) ?: extractDualCityResonance(sceneObj)
                val decodedPorchLight = dataObj.booleanField("porch_light_on")
                    ?: sceneObj.booleanField("porch_light_on")
                    ?: decodedResPair?.second
                    ?: false
                val decodedUserWeather = extractUserWeather(dataObj).let { uw ->
                    if (uw.tempC == null && uw.weatherCode == null && uw.weatherLabel.isBlank() && uw.userCity.isBlank()) {
                        extractUserWeather(sceneObj)
                    } else uw
                }
                val decodedPresenceStatus = firstNonBlank(
                    sceneObj.stringField("status"),
                    presenceObj?.stringField("status"),
                    dataObj.stringField("presence_status"),
                ).orEmpty()
                val decodedUnclaimedCount = dataObj.intField("unclaimed_footprint_count")
                    ?: dataObj.intField("unclaimed_legacy_count")
                    ?: dataObj.intField("unclaimed_photo_pins")
                    ?: sceneObj.intField("unclaimed_footprint_count")
                    ?: sceneObj.intField("unclaimed_legacy_count")
                    ?: 0

                GatewayResult.Success(
                    MapSceneState(
                        worldName = firstNonBlank(
                            dataObj.stringField("world_name"),
                            worldObj?.stringField("name"),
                            sceneObj.stringField("worldName"),
                            sceneObj.stringField("world_name"),
                        ).orEmpty(),
                        placeName = firstNonBlank(
                            sceneObj.stringField("placeName"),
                            sceneObj.stringField("place_name"),
                            dataObj.stringField("place_name"),
                            placeObj?.stringField("name"),
                        ).orEmpty(),
                        roomName = firstNonBlank(
                            sceneObj.stringField("roomName"),
                            sceneObj.stringField("room_name"),
                            dataObj.stringField("room_name"),
                            dataObj.stringField("room"),
                        ).orEmpty(),
                        characterMood = firstNonBlank(
                            sceneObj.stringField("mood_label"),
                            presenceObj?.stringField("mood_label"),
                            sceneObj.stringField("characterMood"),
                            sceneObj.stringField("character_mood"),
                            sceneObj.stringField("mood"),
                            dataObj.stringField("mood"),
                        ).orEmpty(),
                        weatherLabel = firstNonBlank(
                            sceneObj.stringField("weatherLabel"),
                            sceneObj.stringField("weather_label"),
                            weatherObj?.stringField("label"),
                            weatherObj?.stringField("condition"),
                        ).orEmpty(),
                        timeLabel = firstNonBlank(
                            sceneObj.stringField("local_time_label"),
                            sceneObj.stringField("timeLabel"),
                            sceneObj.stringField("time_label"),
                            dataObj.stringField("local_time_display"),
                        ).orEmpty(),
                        narrative = firstNonBlank(
                            sceneObj.stringField("status_line"),
                            presenceObj?.stringField("status_line"),
                            sceneObj.stringField("narrative"),
                            sceneObj.stringField("description"),
                            sceneObj.stringField("summary"),
                            dataObj.stringField("narrative"),
                        ).orEmpty(),
                        roleId = sceneObj.stringField("role_id") ?: dataObj.stringField("role_id").orEmpty(),
                        worldId = sceneObj.stringField("world_id") ?: dataObj.stringField("world_id").orEmpty(),
                        actions = actionsList,
                        activeSpaceId = activeSpaceId,
                        backdropImageUrl = resolveRelativeAssetUrl(baseUrl, backdropRaw),
                        indoorSpaces = spaces,
                        worldMode = worldModeRaw,
                        city = firstNonBlank(
                            sceneObj.stringField("city"),
                            dataObj.stringField("city"),
                        ).orEmpty(),
                        weatherTempC = weatherObj?.doubleField("temperature_c"),
                        weatherCode = weatherObj?.intField("weather_code")
                            ?: weatherObj?.intField("wmo_code"),
                        weatherAdverseLevel = weatherObj?.intField("adverse_level"),
                        companionCoords = coords,
                        distanceKm = distArcObj?.doubleField("distance_km")
                            ?: dataObj.doubleField("distance_km"),
                        placeId = currentPlaceId,
                        roomId = firstNonBlank(
                            sceneObj.stringField("room_id"),
                            presenceObj?.stringField("room_id"),
                        ).orEmpty(),
                        floorId = firstNonBlank(
                            sceneObj.stringField("floor_id"),
                            dataObj.stringField("floor_id"),
                        ).orEmpty(),
                        floorLabel = firstNonBlank(
                            sceneObj.stringField("floor_label"),
                            dataObj.stringField("floor_label"),
                        ).orEmpty(),
                        worldMapImageUrl = resolveRelativeAssetUrl(baseUrl, worldMapRaw),
                        terrainStyle = firstNonBlank(
                            vectorMapObj?.stringField("terrain_style"),
                            dataObj.stringField("terrain_style"),
                        ).orEmpty().ifBlank { "coastal" },
                        virtualNodes = virtualNodes,
                        virtualRoutes = virtualRoutes,
                        unclaimedFootprintCount = decodedUnclaimedCount,
                        storyArc = decodedStoryArc,
                        tourFogMilestones = decodedStepFog?.milestones.orEmpty(),
                        stepFogProgress = decodedStepFog,
                        dualCityResonance = decodedResPair?.first,
                        porchLightOn = decodedPorchLight,
                        presenceStatus = decodedPresenceStatus,
                        userCity = decodedUserWeather.userCity,
                        userWeatherTempC = decodedUserWeather.tempC,
                        userWeatherCode = decodedUserWeather.weatherCode,
                        userWeatherLabel = decodedUserWeather.weatherLabel,
                    ),
                )
            }
        }
    }

    private fun extractIndoorSpaces(container: JsonObject, baseUrl: String): List<IndoorSpaceLayout> {
        val rawSpaces = (container["indoor_spaces"] as? JsonArray)
            ?: (container["spaces"] as? JsonArray)
            ?: (container["indoor"] as? JsonObject)?.get("spaces") as? JsonArray
            ?: (container["world"] as? JsonObject)?.get("indoor_spaces") as? JsonArray

        if (rawSpaces != null) {
            val parsed = rawSpaces.mapIndexedNotNull { idx, elem ->
                val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
                parseSingleIndoorSpace(obj, idx, baseUrl)
            }
            if (parsed.isNotEmpty()) return parsed
        }

        // Support v2.3.0 compact `indoor_floors` object in `/api/state`
        val indoorFloorsObj = container["indoor_floors"] as? JsonObject
        if (indoorFloorsObj != null) {
            parseSingleIndoorSpace(indoorFloorsObj, 0, baseUrl)?.let { return listOf(it) }
        }

        val directRooms = extractRoomsArray(container["rooms"] as? JsonArray, vbW = null, vbH = null, floorId = "F1")
        if (directRooms.isNotEmpty()) {
            val backdrop = resolveRelativeAssetUrl(
                baseUrl,
                firstNonBlank(
                    container.stringField("backdrop_image_url"),
                    container.stringField("background_image_url"),
                ).orEmpty(),
            )
            return listOf(
                IndoorSpaceLayout(
                    id = "space_main",
                    name = firstNonBlank(container.stringField("place_name"), container.stringField("world_name")) ?: "室内空间",
                    backdropImageUrl = backdrop,
                    rooms = directRooms,
                    floors = listOf(IndoorFloorLayout(floorId = "F1", label = "1层", level = 1, rooms = directRooms)),
                ),
            )
        }
        return emptyList()
    }

    private fun parseSingleIndoorSpace(
        obj: JsonObject,
        idx: Int,
        baseUrl: String,
    ): IndoorSpaceLayout? {
        val name = firstNonBlank(obj.stringField("name"), obj.stringField("title")) ?: "室内空间 ${idx + 1}"
        val id = firstNonBlank(obj.stringField("space_id"), obj.stringField("id")) ?: "space_$idx"
        val placeId = obj.stringField("place_id").orEmpty()
        val subtitle = obj.stringField("subtitle").orEmpty()
        val exteriorLabel = obj.stringField("exterior_label").orEmpty()
        val (vbW, vbH) = parseViewBox(obj["viewbox"])
        val aspectRatio = (vbW / vbH).coerceIn(1.0f, 1.85f)
        val backdropMode = obj.stringField("backdrop_mode")?.lowercase().orEmpty().ifBlank { "vector" }

        // Respect backdrop_mode strictly: vector mode renders crisp vector floorplan!
        val rawBackdrop = when (backdropMode) {
            "ai_art" -> firstNonBlank(
                obj.stringField("ai_backdrop_url"),
                obj.stringField("backdrop_image_url"),
            ).orEmpty()
            "custom_image" -> firstNonBlank(
                obj.stringField("custom_backdrop_url"),
                obj.stringField("backdrop_image_url"),
            ).orEmpty()
            "vector" -> ""
            else -> firstNonBlank(
                obj.stringField("backdrop_image_url"),
                obj.stringField("background_image_url"),
                obj.stringField("image_url"),
            ).orEmpty()
        }
        val backdrop = resolveRelativeAssetUrl(baseUrl, rawBackdrop)

        val floorsArr = obj["floors"] as? JsonArray
        val parsedFloors: List<IndoorFloorLayout> = if (floorsArr != null && floorsArr.isNotEmpty()) {
            floorsArr.mapIndexedNotNull { fIdx, fElem ->
                val fObj = fElem as? JsonObject ?: return@mapIndexedNotNull null
                val fid = firstNonBlank(fObj.stringField("floor_id"), fObj.stringField("id")) ?: "F${fIdx + 1}"
                val flabel = firstNonBlank(fObj.stringField("label"), fObj.stringField("name")) ?: "${fIdx + 1}层"
                val level = fObj.intField("level") ?: (fIdx + 1)
                val fRooms = extractRoomsArray(fObj["rooms"] as? JsonArray, vbW = vbW, vbH = vbH, floorId = fid)
                if (fRooms.isEmpty()) null else IndoorFloorLayout(
                    floorId = fid,
                    label = flabel,
                    level = level,
                    rooms = fRooms,
                )
            }
        } else {
            val flatRooms = extractRoomsArray(obj["rooms"] as? JsonArray, vbW = vbW, vbH = vbH, floorId = "F1")
            if (flatRooms.isEmpty()) emptyList()
            else listOf(IndoorFloorLayout(floorId = "F1", label = "1层", level = 1, rooms = flatRooms))
        }

        val allRooms = parsedFloors.flatMap { it.rooms }
        if (allRooms.isEmpty() && backdrop.isBlank()) return null

        return IndoorSpaceLayout(
            id = id,
            name = name,
            backdropImageUrl = backdrop,
            rooms = parsedFloors.firstOrNull()?.rooms ?: allRooms,
            placeId = placeId,
            subtitle = subtitle,
            exteriorLabel = exteriorLabel,
            backdropMode = backdropMode,
            viewboxAspectRatio = aspectRatio,
            isMobileBase = obj.booleanField("is_mobile_base") == true,
            mobileBaseKind = obj.stringField("mobile_base_kind").orEmpty(),
            mobileBaseLabel = obj.stringField("mobile_base_label").orEmpty(),
            floors = parsedFloors,
            renderMode = firstNonBlank(obj.stringField("render_mode"), obj.stringField("renderMode")),
            layoutRev = obj.intField("layout_rev") ?: obj.intField("layoutRev"),
            houseStyle = firstNonBlank(obj.stringField("house_style"), obj.stringField("houseStyle")),
            palette = parseStringMap(obj["palette"]),
            lighting = parseLightingSpec(obj["lighting"]),
            voxels = parseVoxelLayer(obj["voxels"]),
        )
    }

    private fun parseStringMap(elem: JsonElement?): Map<String, String>? {
        val obj = elem as? JsonObject ?: return null
        val out = linkedMapOf<String, String>()
        for ((k, v) in obj) {
            val s = (v as? JsonPrimitive)?.contentOrNull?.trim()
            if (!s.isNullOrEmpty()) {
                out[k] = s
            }
        }
        return out.takeIf { it.isNotEmpty() }
    }

    private fun parseLightingSpec(elem: JsonElement?): IndoorLightingSpec? {
        val obj = elem as? JsonObject ?: return null
        return runCatching {
            executor.json.decodeFromJsonElement(IndoorLightingSpec.serializer(), obj)
        }.getOrNull()
    }

    private fun parseVoxelLayer(elem: JsonElement?): IndoorVoxelLayer? {
        val obj = elem as? JsonObject ?: return null
        return runCatching {
            executor.json.decodeFromJsonElement(IndoorVoxelLayer.serializer(), obj)
        }.getOrNull()
    }

    private fun parseViewBox(elem: JsonElement?): Pair<Float, Float> {
        val defaultPair = 640f to 440f
        if (elem == null) return defaultPair
        return when (elem) {
            is JsonArray -> {
                val w = (elem.getOrNull(2) as? JsonPrimitive)?.floatOrNull ?: 640f
                val h = (elem.getOrNull(3) as? JsonPrimitive)?.floatOrNull ?: 440f
                (if (w > 0f) w else 640f) to (if (h > 0f) h else 440f)
            }
            is JsonPrimitive -> {
                val parts = elem.content.trim().split(Regex("\\s+")).mapNotNull { it.toFloatOrNull() }
                if (parts.size >= 4 && parts[2] > 0f && parts[3] > 0f) {
                    parts[2] to parts[3]
                } else {
                    defaultPair
                }
            }
            else -> defaultPair
        }
    }

    private fun extractRoomsArray(
        arr: JsonArray?,
        vbW: Float?,
        vbH: Float?,
        floorId: String,
    ): List<IndoorRoomLayout> {
        if (arr == null) return emptyList()
        val raw = arr.mapIndexedNotNull { idx, elem ->
            val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
            val name = firstNonBlank(obj.stringField("name"), obj.stringField("label")) ?: return@mapIndexedNotNull null
            val id = firstNonBlank(obj.stringField("room_id"), obj.stringField("id")) ?: "room_$idx"
            val kind = firstNonBlank(obj.stringField("kind"), obj.stringField("type")).orEmpty().ifBlank { "room" }
            val flooring = obj.stringField("flooring").orEmpty().ifBlank { defaultFlooringForKind(kind) }
            val desc = firstNonBlank(obj.stringField("description"), obj.stringField("subtitle"), obj.stringField("atmosphere")).orEmpty()
            val bounds = obj["bounds"] as? JsonArray
            val xVal = obj.floatField("x") ?: (bounds?.getOrNull(0) as? JsonPrimitive)?.floatOrNull
            val yVal = obj.floatField("y") ?: (bounds?.getOrNull(1) as? JsonPrimitive)?.floatOrNull
            val wVal = obj.floatField("w") ?: obj.floatField("width") ?: (bounds?.getOrNull(2) as? JsonPrimitive)?.floatOrNull
            val hVal = obj.floatField("h") ?: obj.floatField("height") ?: (bounds?.getOrNull(3) as? JsonPrimitive)?.floatOrNull

            val furnNames = mutableListOf<String>()
            val furnItems = mutableListOf<IndoorFurnitureItem>()
            (obj["furniture"] as? JsonArray)?.forEach { item ->
                when (item) {
                    is JsonPrimitive -> item.content.trim().takeIf { it.isNotEmpty() }?.let { furnNames.add(it) }
                    is JsonObject -> {
                        val fType = firstNonBlank(item.stringField("type"), item.stringField("kind")).orEmpty()
                        val fLabel = firstNonBlank(item.stringField("label"), item.stringField("name"), fType).orEmpty()
                        if (fLabel.isNotBlank()) furnNames.add(fLabel)
                        val fx = item.floatField("x")
                        val fy = item.floatField("y")
                        val fw = item.floatField("w") ?: item.floatField("width")
                        val fh = item.floatField("h") ?: item.floatField("height")
                        if (fx != null && fy != null && fw != null && fh != null && fw > 0f && fh > 0f) {
                            furnItems.add(
                                IndoorFurnitureItem(
                                    type = fType.lowercase(),
                                    label = fLabel,
                                    x = fx,
                                    y = fy,
                                    width = fw,
                                    height = fh,
                                    rotation = item.intField("rotation") ?: 0,
                                    itemId = firstNonBlank(
                                        item.stringField("item_id"),
                                        item.stringField("itemId"),
                                        item.stringField("id"),
                                    ),
                                    z = item.floatField("z"),
                                    elevation = item.floatField("elevation"),
                                    style = item.stringField("style"),
                                    surface = item.stringField("surface"),
                                    placedBy = firstNonBlank(
                                        item.stringField("placed_by"),
                                        item.stringField("placedBy"),
                                    ),
                                    updatedAt = firstNonBlank(
                                        item.stringField("updated_at"),
                                        item.stringField("updatedAt"),
                                    ),
                                    photoRef = firstNonBlank(
                                        item.stringField("photo_ref"),
                                        item.stringField("photoRef"),
                                    ),
                                    glbUrl = firstNonBlank(
                                        item.stringField("glb_url"),
                                        item.stringField("glbUrl"),
                                    ),
                                    lampOn = item.booleanField("lamp_on") ?: item.booleanField("lampOn"),
                                ),
                            )
                        }
                    }
                    else -> Unit
                }
            }

            val doorways = buildList {
                (obj["doorways"] as? JsonArray)?.forEach { d ->
                    (d as? JsonObject)?.let { dObj ->
                        val dx = dObj.floatField("x")
                        val dy = dObj.floatField("y")
                        if (dx != null && dy != null) {
                            add(
                                IndoorDoorwaySpec(
                                    x = dx,
                                    y = dy,
                                    orientation = dObj.stringField("orientation").orEmpty().ifBlank { "right" },
                                    radiusNorm = dObj.floatField("radius") ?: 24f,
                                ),
                            )
                        }
                    }
                }
                if (isEmpty()) {
                    (obj["door"] as? JsonObject)?.let { dObj ->
                        val dx = dObj.floatField("x")
                        val dy = dObj.floatField("y")
                        if (dx != null && dy != null) {
                            add(
                                IndoorDoorwaySpec(
                                    x = dx,
                                    y = dy,
                                    orientation = dObj.stringField("orientation").orEmpty().ifBlank { "right" },
                                    radiusNorm = dObj.floatField("radius") ?: 24f,
                                ),
                            )
                        }
                    }
                }
            }

            val windows = (obj["windows"] as? JsonArray)?.mapNotNull { wElem ->
                val wObj = wElem as? JsonObject ?: return@mapNotNull null
                val wx = wObj.floatField("x") ?: return@mapNotNull null
                val wy = wObj.floatField("y") ?: return@mapNotNull null
                IndoorWindowSpec(
                    x = wx,
                    y = wy,
                    lengthNorm = wObj.floatField("w") ?: wObj.floatField("length") ?: 80f,
                    side = wObj.stringField("side").orEmpty().ifBlank { "top" },
                )
            }.orEmpty()

            IndoorRoomLayout(
                id = id,
                name = name,
                x = xVal ?: -1f,
                y = yVal ?: -1f,
                width = wVal ?: -1f,
                height = hVal ?: -1f,
                kind = kind,
                description = desc,
                furniture = furnNames,
                floorId = obj.stringField("floor_id").orEmpty().ifBlank { floorId },
                flooring = flooring,
                furnitureItems = furnItems,
                doorways = doorways,
                windows = windows,
                renderMode = firstNonBlank(obj.stringField("render_mode"), obj.stringField("renderMode")),
                layoutRev = obj.intField("layout_rev") ?: obj.intField("layoutRev"),
                houseStyle = firstNonBlank(obj.stringField("house_style"), obj.stringField("houseStyle")),
                wallMaterial = firstNonBlank(obj.stringField("wall_material"), obj.stringField("wallMaterial")),
                palette = parseStringMap(obj["palette"]),
                lighting = parseLightingSpec(obj["lighting"]),
                voxels = parseVoxelLayer(obj["voxels"]),
            )
        }
        if (raw.isEmpty()) return emptyList()

        val maxX = raw.maxOf { it.x + it.width }
        val maxY = raw.maxOf { it.y + it.height }
        val maxCoord = maxOf(maxX, maxY)
        val needsGridLayout = raw.any { it.x < 0f || it.y < 0f || it.width <= 0f || it.height <= 0f }

        return if (needsGridLayout) {
            val cols = if (raw.size <= 4) 2 else 3
            val rows = (raw.size + cols - 1) / cols
            val cellW = 0.92f / cols
            val cellH = 0.90f / rows
            raw.mapIndexed { i, room ->
                val col = i % cols
                val row = i / cols
                room.copy(
                    x = 0.04f + col * cellW,
                    y = 0.05f + row * cellH,
                    width = (cellW - 0.02f).coerceAtLeast(0.18f),
                    height = (cellH - 0.03f).coerceAtLeast(0.20f),
                    furnitureItems = emptyList(),
                    doorways = emptyList(),
                    windows = emptyList(),
                )
            }
        } else if (maxCoord > 1.05f) {
            // Normalize cleanly by viewBox (e.g. 640 x 440) when coordinates exceed [0, 1]
            val scaleX = when {
                vbW != null && vbW > 10f && maxX <= vbW * 1.15f -> vbW
                maxCoord <= 100f -> 100f
                else -> maxX.coerceAtLeast(1f)
            }
            val scaleY = when {
                vbH != null && vbH > 10f && maxY <= vbH * 1.15f -> vbH
                maxCoord <= 100f -> 100f
                else -> maxY.coerceAtLeast(1f)
            }
            raw.map { r ->
                r.copy(
                    x = (r.x / scaleX).coerceIn(0f, 0.95f),
                    y = (r.y / scaleY).coerceIn(0f, 0.95f),
                    width = (r.width / scaleX).coerceIn(0.08f, 1f),
                    height = (r.height / scaleY).coerceIn(0.08f, 1f),
                    furnitureItems = r.furnitureItems.map { f ->
                        f.copy(
                            x = (f.x / scaleX).coerceIn(0f, 1f),
                            y = (f.y / scaleY).coerceIn(0f, 1f),
                            width = (f.width / scaleX).coerceIn(0.01f, 1f),
                            height = (f.height / scaleY).coerceIn(0.01f, 1f),
                        )
                    },
                    doorways = r.doorways.map { d ->
                        val refScale = minOf(scaleX, scaleY)
                        d.copy(
                            x = (d.x / scaleX).coerceIn(0f, 1f),
                            y = (d.y / scaleY).coerceIn(0f, 1f),
                            radiusNorm = (d.radiusNorm / refScale).coerceIn(0.02f, 0.14f),
                        )
                    },
                    windows = r.windows.map { w ->
                        val axisScale = if (w.side == "left" || w.side == "right") scaleY else scaleX
                        w.copy(
                            x = (w.x / scaleX).coerceIn(0f, 1f),
                            y = (w.y / scaleY).coerceIn(0f, 1f),
                            lengthNorm = (w.lengthNorm / axisScale).coerceIn(0.03f, 0.5f),
                        )
                    },
                )
            }
        } else {
            raw
        }
    }

    private fun extractVirtualNodes(
        dataObj: JsonObject,
        worldObj: JsonObject?,
        currentPlaceId: String,
    ): List<VirtualWorldNode> {
        val rawNodes = (dataObj["nodes"] as? JsonArray)
        if (rawNodes != null && rawNodes.isNotEmpty()) {
            return rawNodes.mapIndexedNotNull { idx, elem ->
                val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
                val pid = firstNonBlank(obj.stringField("place_id"), obj.stringField("id")) ?: "node_$idx"
                val name = firstNonBlank(obj.stringField("name"), obj.stringField("label")) ?: return@mapIndexedNotNull null
                val x = (obj.floatField("x_pct") ?: obj.floatField("canvas_x") ?: 0.5f).coerceIn(0.04f, 0.96f)
                val y = (obj.floatField("y_pct") ?: obj.floatField("canvas_y") ?: 0.5f).coerceIn(0.06f, 0.94f)
                val fog = obj.stringField("fog_state").orEmpty().ifBlank {
                    if (obj.booleanField("discovered") == false) "unknown" else "discovered"
                }
                VirtualWorldNode(
                    placeId = pid,
                    name = name,
                    city = obj.stringField("city").orEmpty(),
                    kind = obj.stringField("kind").orEmpty().ifBlank { "landmark" },
                    xPct = x,
                    yPct = y,
                    fogState = fog,
                    discovered = obj.booleanField("discovered") ?: (fog != "unknown"),
                    isHome = obj.booleanField("is_home") == true,
                    isCurrent = obj.booleanField("is_current") == true || (currentPlaceId.isNotBlank() && pid == currentPlaceId),
                    indoorSpaceId = obj.stringField("indoor_space_id").orEmpty(),
                    summary = firstNonBlank(obj.stringField("summary"), obj.stringField("description")).orEmpty(),
                )
            }
        }

        val places = dataObj["places"] as? JsonArray ?: return emptyList()
        val anchors = (worldObj?.get("vector_map") as? JsonObject)?.get("anchors") as? JsonObject
        val discoveredSet = (worldObj?.get("discovered_place_ids") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.toSet()
            .orEmpty()
        val familiarity = worldObj?.stringField("world_familiarity").orEmpty()
        return places.mapIndexedNotNull { idx, elem ->
            val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
            val pid = firstNonBlank(obj.stringField("place_id"), obj.stringField("id")) ?: "place_$idx"
            val name = firstNonBlank(obj.stringField("name"), obj.stringField("label")) ?: return@mapIndexedNotNull null
            val anchorArr = anchors?.get(pid) as? JsonArray
            val x = ((anchorArr?.getOrNull(0) as? JsonPrimitive)?.floatOrNull
                ?: obj.floatField("canvas_x")
                ?: obj.floatField("x_pct")
                ?: (0.2f + (idx % 4) * 0.2f)).coerceIn(0.05f, 0.95f)
            val y = ((anchorArr?.getOrNull(1) as? JsonPrimitive)?.floatOrNull
                ?: obj.floatField("canvas_y")
                ?: obj.floatField("y_pct")
                ?: (0.25f + (idx / 4) * 0.25f)).coerceIn(0.08f, 0.92f)
            val isDisc = familiarity != "fog_explore" || pid == currentPlaceId || pid in discoveredSet
            VirtualWorldNode(
                placeId = pid,
                name = name,
                city = obj.stringField("city").orEmpty(),
                kind = obj.stringField("kind").orEmpty().ifBlank { "landmark" },
                xPct = x,
                yPct = y,
                fogState = if (isDisc) "discovered" else "unknown",
                discovered = isDisc,
                isHome = obj.stringField("kind").equals("home", ignoreCase = true),
                isCurrent = currentPlaceId.isNotBlank() && pid == currentPlaceId,
                indoorSpaceId = obj.stringField("indoor_space_id").orEmpty(),
                summary = firstNonBlank(obj.stringField("summary"), obj.stringField("description")).orEmpty(),
            )
        }
    }

    private fun extractVirtualRoutes(
        dataObj: JsonObject,
        vectorMapObj: JsonObject?,
    ): List<VirtualWorldRoute> {
        val rawRoutes = (dataObj["routes"] as? JsonArray)
            ?: (dataObj["edges"] as? JsonArray)
            ?: (vectorMapObj?.get("routes") as? JsonArray)
            ?: return emptyList()
        return rawRoutes.mapIndexedNotNull { idx, elem ->
            val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
            val fromId = firstNonBlank(obj.stringField("from_place_id"), obj.stringField("from")).orEmpty()
            val toId = firstNonBlank(obj.stringField("to_place_id"), obj.stringField("to")).orEmpty()
            if (fromId.isBlank() || toId.isBlank()) return@mapIndexedNotNull null
            VirtualWorldRoute(
                edgeId = firstNonBlank(obj.stringField("edge_id"), obj.stringField("id")) ?: "edge_$idx",
                fromPlaceId = fromId,
                toPlaceId = toId,
                mode = obj.stringField("mode").orEmpty().ifBlank { "walk" },
                durationMinutes = obj.intField("duration_minutes") ?: 0,
                label = obj.stringField("label").orEmpty(),
            )
        }
    }

    private fun defaultFlooringForKind(kind: String): String = when (kind.lowercase()) {
        "music", "study" -> "herringbone"
        "balcony", "courtyard", "alchemy", "observatory" -> "slate_tile"
        "kitchen", "hallway" -> "terrazzo"
        "tea" -> "tatami"
        else -> "oak_plank"
    }

    private fun resolveRelativeAssetUrl(baseUrl: String, raw: String): String {
        var clean = raw.trim()
        if (clean.isEmpty()) return ""
        if (clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true)) {
            return clean
        }
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) return ""
        while (clean.startsWith("./")) {
            clean = clean.removePrefix("./")
        }
        return when {
            clean.startsWith("/map/") -> "$cleanBase$clean"
            clean.startsWith("/") -> "$cleanBase/map$clean"
            else -> "$cleanBase/map/$clean"
        }
    }

    private fun extractActions(elem: JsonElement?): List<SceneAction> {
        val array = elem as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            val obj = item as? JsonObject
            val command = obj?.stringField("action") ?: (item as? JsonPrimitive)?.contentOrNull
                ?: return@mapNotNull null
            val label = firstNonBlank(obj?.stringField("label"), obj?.stringField("title"), obj?.stringField("name"))
                ?: when (command) {
                    "join" -> "加入陪伴"
                    "observe" -> "切换旁观"
                    "leave" -> "离开陪伴"
                    "set_mood" -> "设置心情"
                    else -> return@mapNotNull null
                }
            SceneAction(command, label, obj?.stringField("mood")).takeIf { it.supported }
        }.distinct()
    }

    private companion object {
        val MOBILE_BUNDLE_SENTINEL_KEYS = setOf(
            "revision",
            "etag",
            "snapshot",
            "scene_snapshot",
            "scene",
            "state",
            "bootstrap",
            "indoor_summary",
            "weather",
            "recent_memories_pins",
            "indoor_spaces",
            "nodes",
            "world",
            "world_name",
            "place_name",
            "city",
        )
    }
}
