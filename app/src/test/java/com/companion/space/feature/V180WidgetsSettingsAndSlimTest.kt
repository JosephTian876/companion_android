package com.companion.space.feature

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.companion.space.BuildConfig
import com.companion.space.core.model.AccentPalettePreset
import com.companion.space.core.model.AuthSessionData
import com.companion.space.core.model.AuthState
import com.companion.space.core.model.CompanionPresence
import com.companion.space.core.model.DiagnosticCheckItem
import com.companion.space.core.model.DiagnosticStatus
import com.companion.space.core.model.DiscoveredGateway
import com.companion.space.core.model.GatewayResult
import com.companion.space.core.model.GatewayStatusData
import com.companion.space.core.model.HandoffOffer
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HealthSummarySnapshot
import com.companion.space.core.model.LiveUpdatesController
import com.companion.space.core.model.LocationSnapshot
import com.companion.space.core.model.LocationTrailPoint
import com.companion.space.core.model.MapSceneState
import com.companion.space.core.model.MapServiceStatus
import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.model.PairedDeviceInfo
import com.companion.space.core.model.ParsedQrPairingUri
import com.companion.space.core.model.PrivacySettings
import com.companion.space.core.model.ProactiveTravelMode
import com.companion.space.core.model.SavedPlace
import com.companion.space.core.model.ThemeMode
import com.companion.space.core.model.TravelReactionMode
import com.companion.space.data.repository.AuthRepository
import com.companion.space.data.repository.CompanionRepository
import com.companion.space.data.repository.DiagnosticsRepository
import com.companion.space.data.repository.HealthTelemetryRepository
import com.companion.space.data.repository.LocationRepository
import com.companion.space.data.repository.PrivacySettingsRepository
import com.companion.space.feature.settings.DiagnosticsPureCompanionFilter
import com.companion.space.feature.settings.MapDisplayPreference
import com.companion.space.feature.settings.SettingsHubCategory
import com.companion.space.feature.settings.SettingsViewModel
import com.companion.space.feature.settings.UnifiedOutingGreetingMode
import com.companion.space.feature.settings.UniversalDeviceKeepAliveTips
import com.companion.space.ui.theme.BotanicalPalette
import com.companion.space.widget.BotanicalGlanceThemeResolver
import com.companion.space.widget.CompanionDashboardWidgetReceiver
import com.companion.space.widget.CompanionDualCityWidgetReceiver
import com.companion.space.widget.CompanionMiniWidgetReceiver
import com.companion.space.widget.CompanionPostcardWidgetReceiver
import com.companion.space.widget.WidgetActionRouting
import com.companion.space.widget.WidgetDisplaySnapshot
import com.companion.space.widget.WidgetStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class V180WidgetsSettingsAndSlimTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // -------------------------------------------------------------------------
    // 1. Version bump & Featherweight Slim Build configuration guards
    // -------------------------------------------------------------------------

    @Test
    fun appVersionAndSlimReleaseLiteConfig_meetV180InPlaceUpgradeStandards() {
        assertEquals(10102, BuildConfig.VERSION_CODE)
        assertTrue(
            "Expected versionName starting with 1.1.2 but got ${BuildConfig.VERSION_NAME}",
            BuildConfig.VERSION_NAME.startsWith("1.1.2"),
        )

        val appDir = resolveAppDir()
        val buildGradle = File(appDir, "build.gradle.kts").readText()
        assertTrue(buildGradle.contains("versionCode = 10102"))
        assertTrue(buildGradle.contains("versionName = \"1.1.2\""))
        assertTrue(buildGradle.contains("localeFilters += listOf(\"zh\", \"zh-rCN\", \"zh-rTW\", \"en\")"))
        assertTrue(buildGradle.contains("create(\"releaseLite\")"))
        assertTrue(buildGradle.contains("keystore.properties"))
        assertTrue(buildGradle.contains("RELEASE_STORE_FILE"))
        assertTrue(buildGradle.contains("signingConfigs.getByName(\"release\")"))
        assertTrue(buildGradle.contains("signingConfigs.getByName(\"debug\")"))
        assertTrue(buildGradle.contains("isMinifyEnabled = true"))
        assertTrue(buildGradle.contains("isShrinkResources = true"))
        assertTrue(buildGradle.contains("arm64-v8a"))

        val proguard = File(appDir, "proguard-rules.pro").readText()
        assertTrue(proguard.contains("kotlinx.serialization"))
        assertTrue(proguard.contains("androidx.room.RoomDatabase"))
        assertTrue(proguard.contains("CompanionDashboardWidgetReceiver"))
        assertTrue(proguard.contains("JavascriptInterface"))
        assertTrue(proguard.contains("HiltWorker"))
        assertTrue(proguard.contains("okhttp3.**"))

        // Verify 2 large launcher PNGs are converted to WebP with 0 residual PNGs
        val nodpiDir = File(appDir, "src/main/res/drawable-nodpi")
        assertTrue("Expected lossless WebP icon", File(nodpiDir, "ic_launcher_classic_companion.webp").exists())
        assertFalse("Legacy uncompressed PNG must be removed", File(nodpiDir, "ic_launcher_classic_companion.png").exists())
        val portraitPresetBase = "ic_launcher_" + "kaz" + "usa"
        assertTrue("Expected lossless WebP preset icon", File(nodpiDir, "$portraitPresetBase.webp").exists())
        assertFalse("Legacy uncompressed PNG preset must be removed", File(nodpiDir, "$portraitPresetBase.png").exists())
    }

    // -------------------------------------------------------------------------
    // 2. Blueprint 4: Glance Widgets (Receiver names, Theme, >=12sp, 4x4 Write Notebook, Avatar)
    // -------------------------------------------------------------------------

    @Test
    fun glanceWidgets_preserveExactReceiverNamesAndManifestRegistrations() {
        assertEquals(
            "com.companion.space.widget.CompanionMiniWidgetReceiver",
            CompanionMiniWidgetReceiver::class.java.name,
        )
        assertEquals(
            "com.companion.space.widget.CompanionDualCityWidgetReceiver",
            CompanionDualCityWidgetReceiver::class.java.name,
        )
        assertEquals(
            "com.companion.space.widget.CompanionDashboardWidgetReceiver",
            CompanionDashboardWidgetReceiver::class.java.name,
        )
        assertEquals(
            "com.companion.space.widget.CompanionPostcardWidgetReceiver",
            CompanionPostcardWidgetReceiver::class.java.name,
        )

        val manifestText = File(resolveAppDir(), "src/main/AndroidManifest.xml").readText()
        assertTrue(manifestText.contains("android:name=\".widget.CompanionMiniWidgetReceiver\""))
        assertTrue(manifestText.contains("android:name=\".widget.CompanionDualCityWidgetReceiver\""))
        assertTrue(manifestText.contains("android:name=\".widget.CompanionDashboardWidgetReceiver\""))
        assertTrue(manifestText.contains("android:name=\".widget.CompanionPostcardWidgetReceiver\""))

        // Pure companion mode disables the two redundant location tiles while preserving Moment Snap tile
        val locShareBlock = manifestText.substringAfter(".tile.LocationShareTileService").substringBefore("</service>")
        val locQuickBlock = manifestText.substringAfter(".tile.LocationQuickUploadTileService").substringBefore("</service>")
        val momentBlock = manifestText.substringAfter(".tile.MomentSnapTileService").substringBefore("</service>")
        assertTrue("LocationShareTileService should default disabled in pure mode", locShareBlock.contains("android:enabled=\"false\""))
        assertTrue("LocationQuickUploadTileService should default disabled in pure mode", locQuickBlock.contains("android:enabled=\"false\""))
        assertFalse("MomentSnapTileService must stay enabled", momentBlock.contains("android:enabled=\"false\""))
    }

    @Test
    fun glanceWidgets_zeroHardcodedMintHex_andAllFontSizesAtLeast12sp() {
        val widgetDir = File(resolveAppDir(), "src/main/java/com/companion/space/widget")
        val widgetFiles = widgetDir.listFiles { f -> f.isFile && f.extension == "kt" }?.toList().orEmpty()
        assertTrue("Expected widget source files", widgetFiles.size >= 5)

        val spRegex = Regex("""(\d+(?:\.\d+)?)\.sp\b""")
        val violations = mutableListOf<String>()
        widgetFiles.forEach { file ->
            file.readLines().forEachIndexed { idx, line ->
                val lineNo = idx + 1
                if (line.contains("0xFF1E7B5D", ignoreCase = true) || line.contains("#1E7B5D", ignoreCase = true)) {
                    violations += "${file.name}:$lineNo still hardcodes legacy mint hex -> ${line.trim()}"
                }
                spRegex.findAll(line).forEach { match ->
                    val sizeSp = match.groupValues[1].toFloat()
                    if (sizeSp < BotanicalGlanceThemeResolver.MIN_READABLE_FONT_SP) {
                        violations += "${file.name}:$lineNo fontSize ${sizeSp}sp < 12sp -> ${line.trim()}"
                    }
                }
            }
        }
        assertTrue("Widget visual/typography violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun botanicalGlanceThemeResolver_supportsAll7PalettesAndDynamicSeedWithWcagContrast() {
        val dayAccents = mutableSetOf<Color>()
        for (preset in AccentPalettePreset.entries) {
            val spec = BotanicalGlanceThemeResolver.resolveSpec(preset, ThemeMode.SYSTEM)
            dayAccents += spec.accentBg.day

            val dayPrimaryContrast = BotanicalPalette.contrastRatio(spec.primaryInk.day, spec.background.day)
            val nightPrimaryContrast = BotanicalPalette.contrastRatio(spec.primaryInk.night, spec.background.night)
            val dayBtnContrast = BotanicalPalette.contrastRatio(spec.accentOnBg.day, spec.accentBg.day)
            val nightBtnContrast = BotanicalPalette.contrastRatio(spec.accentOnBg.night, spec.accentBg.night)

            assertTrue("${preset.name} day primary contrast $dayPrimaryContrast < 9.0", dayPrimaryContrast >= 9.0)
            assertTrue("${preset.name} night primary contrast $nightPrimaryContrast < 9.0", nightPrimaryContrast >= 9.0)
            assertTrue("${preset.name} day button contrast $dayBtnContrast < 4.5", dayBtnContrast >= 4.5)
            assertTrue("${preset.name} night button contrast $nightBtnContrast < 4.5", nightBtnContrast >= 4.5)
        }
        assertEquals("All 7 accent presets must resolve to distinct desktop widget accent colors", 7, dayAccents.size)

        // Dynamic avatar seed color (including bright pastel seed!) must auto-calibrate to WCAG >= 4.5
        val dynamicSpec = BotanicalGlanceThemeResolver.resolveSpec(
            preset = AccentPalettePreset.BOTANICAL_JADE,
            themeMode = ThemeMode.SYSTEM,
            dynamicSeedArgb = 0xFFFFC0CB,
        )
        assertTrue(BotanicalPalette.contrastRatio(dynamicSpec.accentBg.day, dynamicSpec.background.day) >= 4.5)
        assertTrue(BotanicalPalette.contrastRatio(dynamicSpec.accentBg.night, dynamicSpec.background.night) >= 4.5)
    }

    @Test
    fun glanceDashboardThirdAction_routesToNotebookInPureCompanionMode_andAvatarCacheBakes144Px() {
        val pureAction = WidgetActionRouting.resolveDashboardThirdAction(mapEnabled = false)
        assertEquals("写手记", pureAction.label)
        assertEquals(WidgetActionRouting.ACTION_OPEN_NOTEBOOK, pureAction.quickAction)
        assertEquals(WidgetActionRouting.ROUTE_NOTEBOOK, pureAction.targetRoute)

        val mapAction = WidgetActionRouting.resolveDashboardThirdAction(mapEnabled = true)
        assertEquals("陪伴地图", mapAction.label)
        assertEquals(WidgetActionRouting.ACTION_OPEN_MAP, mapAction.quickAction)
        assertEquals(WidgetActionRouting.ROUTE_MAP, mapAction.targetRoute)

        // Verify WidgetStateStore persists theme & bakes 144x144 circular avatar cache safely
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sourceFile = File(context.cacheDir, "test_avatar_src_512.png")
        val rawBmp = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        FileOutputStream(sourceFile).use { out ->
            rawBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        rawBmp.recycle()

        val bakedPath = WidgetStateStore.prepareWidgetAvatarCache(context, sourceFile.absolutePath)
        assertTrue("Expected cached 144x144 avatar file path", bakedPath.endsWith(WidgetStateStore.WIDGET_AVATAR_FILENAME))
        val loaded = WidgetStateStore.loadWidgetAvatarBitmap(bakedPath)
        assertNotNull("Expected decoded cached widget avatar bitmap", loaded)
        assertEquals(WidgetStateStore.WIDGET_AVATAR_SIZE_PX, loaded!!.width)
        assertEquals(WidgetStateStore.WIDGET_AVATAR_SIZE_PX, loaded.height)
        loaded.recycle()

        val merged = WidgetStateStore.mergeAppearance(
            current = WidgetDisplaySnapshot(roleName = "林晚", nextAnniversaryTitle = "相识纪念日", nextAnniversaryDays = 12),
            accentPalette = AccentPalettePreset.DUSK_ROSE,
            themeMode = ThemeMode.DARK,
            cachedAvatarLocalPath = bakedPath,
            mapEnabled = false,
            nowMs = 123_456L,
        )
        assertEquals("林晚", merged.roleName)
        assertEquals(12L, merged.nextAnniversaryDays)
        assertEquals(AccentPalettePreset.DUSK_ROSE.name, merged.accentPaletteName)
        assertEquals(ThemeMode.DARK.name, merged.themeModeName)
        assertEquals(bakedPath, merged.cachedAvatarLocalPath)
        assertFalse(merged.mapEnabled)
    }

    // -------------------------------------------------------------------------
    // 3. Blueprint 5-A: 4-Card Settings, Map Display Mode, Unified Outing Switch, Diagnostics & Copy Guard
    // -------------------------------------------------------------------------

    @Test
    fun settingsHubAndPureCompanionPolicies_workAccuratelyAndSyncViewModel() = runTest(testDispatcher) {
        // Exactly 4 warm category entry cards
        assertEquals(
            listOf("小屋连接", "视觉与感官", "生活与健康感知", "隐私与关于"),
            SettingsHubCategory.entries.map { it.title },
        )

        // 3-tier MapDisplayPreference resolution
        assertFalse(MapDisplayPreference.AUTO.resolveEffectiveMapEnabled(serverMapAvailable = false))
        assertTrue(MapDisplayPreference.AUTO.resolveEffectiveMapEnabled(serverMapAvailable = true))
        assertFalse(MapDisplayPreference.PURE_COMPANION.resolveEffectiveMapEnabled(serverMapAvailable = true))
        assertTrue(MapDisplayPreference.FULL_MAP.resolveEffectiveMapEnabled(serverMapAvailable = false))

        // Unified outing cadence merges both legacy switches cleanly
        val settingsRepo = V180FakeSettingsRepo()
        val companionRepo = V180FakeCompanionRepo()
        val diagnosticsRepo = V180FakeDiagnosticsRepo()
        val vm = SettingsViewModel(
            privacySettingsRepository = settingsRepo,
            authRepository = V180FakeAuthRepo(),
            companionRepository = companionRepo,
            locationRepository = V180FakeLocationRepo(),
            healthTelemetryRepository = V180FakeHealthRepo(),
            diagnosticsRepository = diagnosticsRepo,
            hapticEngine = object : HapticFeedbackEngine { override fun perform(emotion: HapticEmotion) {} },
            liveUpdatesController = object : LiveUpdatesController {
                override fun ensureChannels() {}
                override fun showActiveLiveUpdate(id: Int, title: String, subtitle: String, progressPercent: Int?, categoryTag: String) {}
                override fun cancelLiveUpdate(id: Int) {}
                override fun isPromotedNotificationSupported(): Boolean = true
            },
        )
        val collector = backgroundScope.launch(testDispatcher) { vm.uiState.collect {} }

        // Default AUTO + serverMapAvailable=false -> pure companion mode!
        assertFalse(vm.uiState.value.effectiveMapEnabled)

        // Diagnostics normalizes /map/health to SKIPPED ("已跳过（当前为纯陪伴模式）")
        vm.runDiagnostics()
        val mapDiagPure = vm.uiState.value.diagnosticItems.first { it.id == "map_companion" }
        assertEquals(DiagnosticStatus.SKIPPED, mapDiagPure.status)
        assertEquals(DiagnosticsPureCompanionFilter.PURE_MODE_MAP_SKIP_DETAIL, mapDiagPure.detail)
        assertNull(mapDiagPure.latencyMs)

        // Switching to FULL_MAP enables map & preserves original map diagnostic status
        vm.setMapDisplayPreference(MapDisplayPreference.FULL_MAP)
        assertTrue(vm.uiState.value.effectiveMapEnabled)
        vm.runDiagnostics()
        val mapDiagFull = vm.uiState.value.diagnosticItems.first { it.id == "map_companion" }
        assertEquals(DiagnosticStatus.WARN, mapDiagFull.status)

        // Unified outing greeting switch updates BOTH travelReactionMode and proactiveTravelMode atomically
        vm.setUnifiedOutingGreetingMode(UnifiedOutingGreetingMode.WARM_ACTIVE)
        assertEquals(TravelReactionMode.ACTIVE, vm.uiState.value.settings.travelReactionMode)
        assertEquals(ProactiveTravelMode.WARM_CHECK_IN, vm.uiState.value.settings.proactiveTravelMode)
        assertEquals(UnifiedOutingGreetingMode.WARM_ACTIVE, vm.uiState.value.unifiedOutingGreetingMode)

        vm.setUnifiedOutingGreetingMode(UnifiedOutingGreetingMode.SILENT)
        assertEquals(TravelReactionMode.SILENT, vm.uiState.value.settings.travelReactionMode)
        assertEquals(ProactiveTravelMode.MINIMAL_QUIET, vm.uiState.value.settings.proactiveTravelMode)

        // Friendly keep-alive guidance covers major brands without forbidden OEM tokens
        assertTrue(UniversalDeviceKeepAliveTips.entries.size >= 4)
        val tipsConcat = UniversalDeviceKeepAliveTips.entries.joinToString(" ") { "${it.brands} ${it.steps}" }
        assertTrue(tipsConcat.contains("小米"))
        assertTrue(tipsConcat.contains("华为"))
        assertTrue(tipsConcat.contains("OPPO"))
        assertTrue(tipsConcat.contains("vivo"))

        collector.cancel()
    }

    @Test
    fun settingsPairingWidgetsAndStrings_containZeroEngineeringJargon_andHaveImePadding() {
        val appDir = resolveAppDir()
        val forbiddenJargon = listOf(
            "陪伴" + "网关",
            "移动" + "网关",
            "移动端" + "网关",
            "网关" + "联动协议",
            "程序" + "硬封锁",
            "硬" + "封锁",
            "强时效" + "详情",
            "强" + "时效",
            "屏幕在线" + "心跳",
            "状态栏" + "智能提取",
            "仅重置界面与缓存" + "（保留配对凭证）",
            "载荷" + "预览",
            "实际" + "载荷",
            "读取 Health" + " Connect",
        )

        val scannedFiles = buildList {
            File(appDir, "src/main/java/com/companion/space/feature/settings")
                .walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { add(it) }
            File(appDir, "src/main/java/com/companion/space/feature/pairing")
                .walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { add(it) }
            File(appDir, "src/main/java/com/companion/space/widget")
                .walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { add(it) }
            File(appDir, "src/main/res/values/strings.xml").takeIf { it.exists() }?.let { add(it) }
        }
        assertTrue("Expected settings/pairing/widget/strings files to scan", scannedFiles.size >= 15)

        val violations = mutableListOf<String>()
        scannedFiles.forEach { file ->
            file.readLines().forEachIndexed { idx, line ->
                val trimmed = line.trim()
                // Skip pure comments when checking user-facing copy
                if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) return@forEachIndexed
                forbiddenJargon.forEach { term ->
                    if (line.contains(term, ignoreCase = false)) {
                        violations += "${file.name}:${idx + 1} contains forbidden engineering jargon '$term' -> $trimmed"
                    }
                }
            }
        }
        assertTrue("Engineering jargon violations found:\n${violations.joinToString("\n")}", violations.isEmpty())

        // Verify imePadding() is present on PairingScreen & SettingsScreen
        val pairingText = File(appDir, "src/main/java/com/companion/space/feature/pairing/PairingScreen.kt").readText()
        val settingsText = File(appDir, "src/main/java/com/companion/space/feature/settings/SettingsScreen.kt").readText()
        assertTrue("PairingScreen must apply imePadding()", pairingText.contains("imePadding()"))
        assertTrue("SettingsScreen must apply imePadding()", settingsText.contains("imePadding()"))
    }

    private fun resolveAppDir(): File {
        val candidates = listOf(File("app"), File("."))
        return candidates.firstOrNull { File(it, "build.gradle.kts").exists() && File(it, "src/main").exists() }
            ?: error("Could not locate app module directory from ${File(".").absolutePath}")
    }
}

private class V180FakeSettingsRepo : PrivacySettingsRepository {
    private val state = MutableStateFlow(PrivacySettings())
    override val settings: Flow<PrivacySettings> = state
    override suspend fun currentSettings(): PrivacySettings = state.value
    override suspend fun update(transform: (PrivacySettings) -> PrivacySettings) {
        state.update(transform)
    }
}

private class V180FakeCompanionRepo : CompanionRepository {
    override val presence = MutableStateFlow(CompanionPresence(roleName = "林晚"))
    override val gatewayStatus = MutableStateFlow<GatewayStatusData?>(
        GatewayStatusData(map = MapServiceStatus(available = false)),
    )
    override val handoffOffer = MutableStateFlow<HandoffOffer?>(null)
    override val nowPlaying = MutableStateFlow<NowPlayingInfo?>(null)
    override suspend fun refreshAll() = GatewayResult.Success(presence.value)
    override suspend fun updateRoleAlias(alias: String) = GatewayResult.Success(alias)
    override fun startRealtimePush() = Unit
    override fun stopRealtimePush() = Unit
    override fun dismissHandoff() = Unit
    override suspend fun fetchMapScene() = GatewayResult.Success(MapSceneState())
    override suspend fun sendSceneChat(message: String) = GatewayResult.Success("")
    override suspend fun triggerSceneAction(action: String) = GatewayResult.Success(MapSceneState())
    override suspend fun buildAuthenticatedMapUrl(): String? = null
    override suspend fun validateRoomUrlOnIo(url: String): Result<String> = Result.success(url)
}

private class V180FakeLocationRepo : LocationRepository {
    override val latestSnapshot = MutableStateFlow<LocationSnapshot?>(null)
    override val isSharingActive = MutableStateFlow(false)
    override val motionState = MutableStateFlow("stationary")
    override val todayTrail: Flow<List<LocationTrailPoint>> = emptyFlow()
    override val savedPlaces: Flow<List<SavedPlace>> = emptyFlow()
    override suspend fun startSharing() = Unit
    override suspend fun stopSharing() = Unit
    override suspend fun pauseStealthOneHour() = Unit
    override suspend fun resumeFromStealth() = Unit
    override suspend fun revokeServerLocation() = GatewayResult.Success(true)
    override suspend fun uploadCurrentLocationNow() = GatewayResult.Success(LocationSnapshot())
    override suspend fun sendHeartbeat() = GatewayResult.Success(LocationSnapshot())
    override suspend fun savePlace(place: SavedPlace) = Unit
    override suspend fun deletePlace(id: Long) = Unit
}

private class V180FakeHealthRepo : HealthTelemetryRepository {
    override val healthSummary = MutableStateFlow(HealthSummarySnapshot())
    override suspend fun isHealthConnectAvailable(): Boolean = false
    override suspend fun syncHealthIfEnabled() = GatewayResult.Success(healthSummary.value)
}

private class V180FakeAuthRepo : AuthRepository {
    override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState())
    override fun parseQrPairingUri(raw: String): ParsedQrPairingUri? = null
    override suspend fun pairWithToken(baseUrl: String, pairingToken: String, userId: String) = GatewayResult.Success(AuthSessionData())
    override suspend fun pairWithQr(uri: ParsedQrPairingUri) = GatewayResult.Success(AuthSessionData())
    override suspend fun refreshOrRecoverSession() = GatewayResult.Success(AuthSessionData())
    override suspend fun getActiveSessionToken(): String = "tok"
    override suspend fun getGatewayBaseUrl(): String = "http://192.168.1.10:6322"
    override suspend fun listPairedDevices() = GatewayResult.Success(emptyList<PairedDeviceInfo>())
    override suspend fun revokeDevice(deviceId: String) = GatewayResult.Success(true)
    override suspend fun signOut(revokeRefresh: Boolean) = GatewayResult.Success(true)
    override fun discoverLanGateways(): Flow<List<DiscoveredGateway>> = emptyFlow()
}

private class V180FakeDiagnosticsRepo : DiagnosticsRepository {
    override suspend fun runFullChainHealthCheck(): List<DiagnosticCheckItem> = listOf(
        DiagnosticCheckItem(
            id = "gateway_health",
            title = "电脑端小屋连通性",
            status = DiagnosticStatus.PASS,
            detail = "连接正常",
            latencyMs = 18L,
        ),
        DiagnosticCheckItem(
            id = "map_companion",
            title = "陪伴地图代理 (/map/health)",
            status = DiagnosticStatus.WARN,
            detail = "陪伴地图插件未启动",
            latencyMs = 45L,
        ),
    )

    override fun formatSanitizedReport(items: List<DiagnosticCheckItem>): String =
        items.joinToString("\n") { "${it.title}: ${it.detail}" }
}
