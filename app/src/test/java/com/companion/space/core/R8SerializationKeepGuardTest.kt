package com.companion.space.core

import com.companion.space.core.backup.TimeCapsuleManifestV2
import com.companion.space.core.backup.TimeCapsuleNdjsonLine
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.HealthSyncState
import com.companion.space.core.model.IndoorFloorLayout
import com.companion.space.core.model.IndoorRoomLayout
import com.companion.space.core.model.IndoorSpaceLayout
import com.companion.space.core.model.MomentUploadRequest
import com.companion.space.core.model.StepsSource
import com.companion.space.core.model.TripPlan
import com.companion.space.core.model.TripPlanRecord
import com.companion.space.core.network.PersonaInfo
import com.companion.space.core.security.VaultTokens
import com.companion.space.core.travel.LocalTripPlan
import com.companion.space.widget.WidgetDisplaySnapshot
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * PR-A2 regression guard ensuring annotation-driven R8 keep rules cover every
 * `@kotlinx.serialization.Serializable` class across `com.companion.space.**`
 * (including `private` / `internal` persistence models such as `QueuedMoment` and `LocalTripPlan`).
 */
class R8SerializationKeepGuardTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        encodeDefaults = true
        coerceInputValues = true
    }

    @Test
    fun proguardRules_useAnnotationDrivenSerializableKeepRulesCoveringEntireAppPackage() {
        val appDir = resolveAppDir()
        val proguard = File(appDir, "proguard-rules.pro").readText(Charsets.UTF_8)

        assertTrue(
            "proguard-rules.pro must preserve @kotlinx.serialization.Serializable classes under com.companion.space.**",
            proguard.contains("@kotlinx.serialization.Serializable class com.companion.space.**"),
        )
        assertTrue(
            "proguard-rules.pro must retain Companion fields on @kotlinx.serialization.Serializable classes",
            proguard.contains("-keepclassmembers @kotlinx.serialization.Serializable class com.companion.space.**") &&
                proguard.contains("*** Companion;"),
        )
        assertTrue(
            "proguard-rules.pro must retain generated **\$\$serializer classes",
            proguard.contains("class com.companion.space.**\$\$serializer { *; }"),
        )
        assertTrue(
            "proguard-rules.pro must retain Companion.serializer(...) entry points",
            proguard.contains("kotlinx.serialization.KSerializer serializer(...);"),
        )
        assertTrue(
            "proguard-rules.pro must retain custom KSerializer implementations under com.companion.space.**",
            proguard.contains("class com.companion.space.** implements kotlinx.serialization.KSerializer"),
        )

        val discoveredTypes = scanMainSerializableTypes(File(appDir, "src/main/java"))
        assertTrue("Expected at least 50 @Serializable types in app/src/main, found ${discoveredTypes.size}", discoveredTypes.size >= 50)
        assertTrue(
            "Scanner must detect DiaryDelivery's private QueuedMoment",
            discoveredTypes.contains("com.companion.space.core.sync.QueuedMoment"),
        )
        assertTrue(
            "Scanner must detect TripPlanJournal's internal LocalTripPlan",
            discoveredTypes.contains("com.companion.space.core.travel.LocalTripPlan"),
        )
        val outsideAppPackage = discoveredTypes.filterNot { it.startsWith("com.companion.space.") }
        assertTrue(
            "All @Serializable types must live under com.companion.space.** to match R8 rules, found: $outsideAppPackage",
            outsideAppPackage.isEmpty(),
        )
    }

    @Test
    fun criticalSerializableModels_preserveRuntimeAnnotationCompanionSerializerAndRoundTrip() {
        // 1. DiaryDelivery private data class QueuedMoment (previously uncovered by manual ProGuard list)
        val queuedMomentClass = Class.forName("com.companion.space.core.sync.QueuedMoment")
        assertNotNull(
            "QueuedMoment must retain @kotlinx.serialization.Serializable runtime annotation for R8 matching",
            queuedMomentClass.getAnnotation(Serializable::class.java),
        )
        val companionField = queuedMomentClass.getDeclaredField("Companion")
        companionField.isAccessible = true
        val companionInstance = companionField.get(null)
        assertNotNull("QueuedMoment.Companion must exist", companionInstance)
        val serializerMethod = companionInstance.javaClass.getMethod("serializer")
        @Suppress("UNCHECKED_CAST")
        val queuedMomentSerializer = serializerMethod.invoke(companionInstance) as KSerializer<Any>
        assertNotNull("QueuedMoment\$\$serializer class must exist", Class.forName("com.companion.space.core.sync.QueuedMoment\$\$serializer"))

        val queuedMomentCtor = queuedMomentClass.getDeclaredConstructor(
            MomentUploadRequest::class.java,
            String::class.java,
            String::class.java,
        )
        queuedMomentCtor.isAccessible = true
        val queuedMomentSample = queuedMomentCtor.newInstance(
            MomentUploadRequest(
                kind = "diary",
                caption = "晚风与黑胶",
                capturedAt = 1700000000.0,
                idempotencyKey = "idem-r8-1",
                expectedGatewayId = "gw-1",
                expectedUserId = "u-1",
                expectedPersonaId = "p-1",
            ),
            "sha256-digest-demo",
            "grant-1",
        )
        val encodedQueued = json.encodeToString(queuedMomentSerializer, queuedMomentSample)
        val decodedQueued = json.decodeFromString(queuedMomentSerializer, encodedQueued)
        assertEquals(queuedMomentSample, decodedQueued)

        // 2. TripPlanJournal internal data class LocalTripPlan (previously uncovered by manual ProGuard list)
        assertNotNull(
            "LocalTripPlan must retain @kotlinx.serialization.Serializable runtime annotation for R8 matching",
            LocalTripPlan::class.java.getAnnotation(Serializable::class.java),
        )
        assertNotNull("LocalTripPlan\$\$serializer class must exist", Class.forName("com.companion.space.core.travel.LocalTripPlan\$\$serializer"))
        val tripSample = LocalTripPlan(
            plan = TripPlan(
                planId = "trip-r8-1",
                title = "维也纳听音乐会",
                destCity = "维也纳",
                source = "manual",
            ),
            revision = 4L,
            requestId = "req-4",
            deletedId = "",
            conflict = TripPlanRecord(
                plan = TripPlan(planId = "trip-r8-remote", title = "维也纳音乐厅", destCity = "维也纳"),
                revision = 5L,
            ),
            version = "v4",
        )
        val encodedTrip = json.encodeToString(LocalTripPlan.serializer(), tripSample)
        val decodedTrip = json.decodeFromString(LocalTripPlan.serializer(), encodedTrip)
        assertEquals(tripSample, decodedTrip)

        // 3. Cross-package @Serializable models (security, network, widget, backup, model + custom serializers)
        val tokens = VaultTokens(sessionToken = "sess", refreshToken = "ref", gatewayId = "gw")
        assertEquals(tokens, json.decodeFromString<VaultTokens>(json.encodeToString(tokens)))

        val persona = PersonaInfo(roleName = "伙伴", source = "gateway")
        assertEquals(persona, json.decodeFromString<PersonaInfo>(json.encodeToString(persona)))

        val widget = WidgetDisplaySnapshot(roleName = "伙伴", companionCity = "维也纳", moodLabel = "平静")
        assertEquals(widget, json.decodeFromString<WidgetDisplaySnapshot>(json.encodeToString(widget)))

        val manifest = TimeCapsuleManifestV2(schemaVersion = 2, exportedAtMs = 1700000000000L)
        assertEquals(manifest, json.decodeFromString<TimeCapsuleManifestV2>(json.encodeToString(manifest)))

        val ndjson = TimeCapsuleNdjsonLine(kind = "diary")
        assertEquals(ndjson, json.decodeFromString<TimeCapsuleNdjsonLine>(json.encodeToString(ndjson)))

        val health = HealthSummarySnapshot(
            todaySteps = 6420,
            stepsSource = StepsSource.HEALTH_CONNECT,
            syncState = HealthSyncState.READY,
        )
        assertEquals(health, json.decodeFromString<HealthSummarySnapshot>(json.encodeToString(health)))

        val indoor = IndoorSpaceLayout(
            id = "home-1",
            name = "小屋",
            floors = listOf(
                IndoorFloorLayout(
                    floorId = "F1",
                    label = "1层",
                    rooms = listOf(IndoorRoomLayout(id = "living", name = "客厅")),
                ),
            ),
        )
        val decodedIndoor = json.decodeFromString<IndoorSpaceLayout>(json.encodeToString(indoor))
        assertEquals(indoor.id, decodedIndoor.id)
        assertEquals(indoor.floors.first().rooms.first().id, decodedIndoor.floors.first().rooms.first().id)
    }

    private fun scanMainSerializableTypes(srcRoot: File): Set<String> {
        val packageRegex = Regex("""^\s*package\s+([A-Za-z0-9_.]+)""")
        val typeDeclRegex = Regex("""(?:public|internal|private|protected|sealed|data|enum|value|abstract|open|\s)*(?:class|object|interface)\s+([A-Za-z0-9_]+)""")
        val results = linkedSetOf<String>()

        srcRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val lines = file.readLines(Charsets.UTF_8)
                val pkg = lines.firstNotNullOfOrNull { line -> packageRegex.find(line)?.groupValues?.get(1) } ?: return@forEach
                var idx = 0
                while (idx < lines.size) {
                    val trimmed = lines[idx].trim()
                    if (trimmed.startsWith("@Serializable")) {
                        // Look ahead up to 4 non-blank/annotation lines for a class/object/interface declaration
                        // (skips property-level @Serializable(with = ...) annotations on val/var).
                        var probe = idx + 1
                        var steps = 0
                        while (probe < lines.size && steps < 5) {
                            val candidate = lines[probe].trim()
                            if (candidate.isEmpty() || candidate.startsWith("@") || candidate.startsWith("//")) {
                                probe++
                                continue
                            }
                            if (candidate.startsWith("val ") || candidate.startsWith("var ")) {
                                break
                            }
                            val match = typeDeclRegex.find(candidate)
                            if (match != null) {
                                results += "$pkg.${match.groupValues[1]}"
                                break
                            }
                            probe++
                            steps++
                        }
                    }
                    idx++
                }
            }
        return results
    }

    private fun resolveAppDir(): File =
        listOf(File("app"), File(".")).first { File(it, "proguard-rules.pro").isFile }
}
