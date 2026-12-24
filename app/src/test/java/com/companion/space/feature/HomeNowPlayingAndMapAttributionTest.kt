package com.companion.space.feature

import com.companion.space.core.model.NowPlayingInfo
import com.companion.space.core.network.AboutMetadata
import com.companion.space.feature.home.NowPlayingCardPresentation
import com.companion.space.feature.home.NowPlayingFooterTone
import com.companion.space.feature.home.NowPlayingMediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeNowPlayingAndMapAttributionTest {

    private fun resolveProjectRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(4) {
            if (File(dir, "app/src/main/java").isDirectory) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }

    @Test
    fun nowPlayingPresentation_labelsBilibiliBackgroundAudioAsListeningAndSeparatesArtistFromApp() {
        val model = NowPlayingCardPresentation.resolve(
            enabled = true,
            hasNotificationListenerPermission = true,
            nowPlaying = NowPlayingInfo(
                title = "官方“外挂”！自瞄辅助黑科技解析",
                artist = "兵器工业集团·后台听视频",
                app = "B站",
                isPlaying = true,
            ),
        )

        assertEquals("正在收听", model.cardTitle)
        assertEquals(NowPlayingMediaKind.BACKGROUND_AUDIO, model.mediaKind)
        assertTrue(model.hasActiveMedia)
        assertTrue(model.isPlaying)
        assertEquals("兵器工业集团", model.secondaryText)
        assertFalse(model.secondaryText.contains("后台听视"))
        assertEquals("播放中 · B站", model.footerLabel)
        assertEquals(NowPlayingFooterTone.LIVE_ACCENT, model.footerTone)
    }

    @Test
    fun nowPlayingPresentation_labelsVideoPodcastAndMusicAppropriatelyWithPlayingAndPausedStates() {
        val youtubePlaying = NowPlayingCardPresentation.resolve(
            enabled = true,
            hasNotificationListenerPermission = true,
            nowPlaying = NowPlayingInfo(
                title = "Chopin Nocturne Op.9 No.2 Live",
                artist = "Vienna Concert Hall",
                app = "YouTube",
                isPlaying = true,
            ),
        )
        assertEquals("正在播放", youtubePlaying.cardTitle)
        assertEquals(NowPlayingMediaKind.VIDEO, youtubePlaying.mediaKind)
        assertEquals("Vienna Concert Hall", youtubePlaying.secondaryText)
        assertEquals("播放中 · YouTube", youtubePlaying.footerLabel)
        assertEquals(NowPlayingFooterTone.LIVE_ACCENT, youtubePlaying.footerTone)

        val bilibiliPaused = NowPlayingCardPresentation.resolve(
            enabled = true,
            hasNotificationListenerPermission = true,
            nowPlaying = NowPlayingInfo(
                title = "钢琴指法练习合集",
                artist = "和纱琴房",
                app = "哔哩哔哩",
                isPlaying = false,
            ),
        )
        assertEquals("正在播放", bilibiliPaused.cardTitle)
        assertEquals("已暂停 · 哔哩哔哩", bilibiliPaused.footerLabel)
        assertEquals(NowPlayingFooterTone.PAUSED_WARM, bilibiliPaused.footerTone)

        val podcastListening = NowPlayingCardPresentation.resolve(
            enabled = true,
            hasNotificationListenerPermission = true,
            nowPlaying = NowPlayingInfo(
                title = "第 42 期：城市漫步与声音记录",
                artist = "晚风电台",
                app = "小宇宙",
                isPlaying = true,
            ),
        )
        assertEquals("正在收听", podcastListening.cardTitle)
        assertEquals(NowPlayingMediaKind.PODCAST, podcastListening.mediaKind)
        assertEquals("播放中 · 小宇宙", podcastListening.footerLabel)

        val musicPlaying = NowPlayingCardPresentation.resolve(
            enabled = true,
            hasNotificationListenerPermission = true,
            nowPlaying = NowPlayingInfo(
                title = "届かない恋",
                artist = "上原れな",
                app = "网易云音乐",
                isPlaying = true,
            ),
        )
        assertEquals("正在听的歌", musicPlaying.cardTitle)
        assertEquals(NowPlayingMediaKind.MUSIC, musicPlaying.mediaKind)
        assertEquals("上原れな", musicPlaying.secondaryText)
        assertEquals("播放中 · 网易云音乐", musicPlaying.footerLabel)
    }

    @Test
    fun nowPlayingPresentation_handlesDisabledPermissionMissingAndIdleStatesCleanly() {
        val disabled = NowPlayingCardPresentation.resolve(
            enabled = false,
            hasNotificationListenerPermission = false,
            nowPlaying = null,
        )
        assertEquals("正在听的歌", disabled.cardTitle)
        assertFalse(disabled.hasActiveMedia)
        assertEquals("点此开启", disabled.footerLabel)
        assertEquals(NowPlayingFooterTone.MUTED, disabled.footerTone)

        val noPerm = NowPlayingCardPresentation.resolve(
            enabled = true,
            hasNotificationListenerPermission = false,
            nowPlaying = null,
        )
        assertEquals("需要媒体读取权限", noPerm.primaryText)
        assertEquals("前往系统授权", noPerm.footerLabel)
        assertEquals(NowPlayingFooterTone.PAUSED_WARM, noPerm.footerTone)

        val idle = NowPlayingCardPresentation.resolve(
            enabled = true,
            hasNotificationListenerPermission = true,
            nowPlaying = null,
        )
        assertEquals("此刻静悄悄", idle.primaryText)
        assertEquals("自动同步就绪", idle.footerLabel)
        assertEquals(NowPlayingFooterTone.MUTED, idle.footerTone)
    }

    @Test
    fun aboutMetadataAndOffCanvasDocs_containOsmNominatimAndEsriAttributions() {
        val root = resolveProjectRoot()
        val attributions = AboutMetadata.GEOSPATIAL_ATTRIBUTIONS.toMap()
        assertTrue(attributions.keys.any { it.contains("OpenStreetMap") && it.contains("Nominatim") })
        assertTrue(attributions.values.any { it.contains("ODbL 1.0") && it.contains("© OpenStreetMap contributors") })
        assertTrue(attributions.keys.any { it.contains("Esri") })
        assertTrue(attributions.values.any { it.contains("Tiles © Esri") })

        val readme = File(root, "README.md").readText()
        assertTrue("README.md must credit OpenStreetMap & Nominatim", readme.contains("© OpenStreetMap contributors"))
        assertTrue("README.md must credit Esri", readme.contains("Tiles © Esri"))

        val notices = File(root, "THIRD_PARTY_NOTICES.md").readText()
        assertTrue("THIRD_PARTY_NOTICES.md must include Geospatial Data Attributions", notices.contains("Geospatial Data Attributions"))
        assertTrue(notices.contains("© OpenStreetMap contributors"))
        assertTrue(notices.contains("Tiles © Esri"))

        val aboutScreen = File(root, "app/src/main/java/com/companion/space/feature/settings/AboutScreen.kt").readText()
        assertTrue("AboutScreen.kt must render GEOSPATIAL_ATTRIBUTIONS", aboutScreen.contains("AboutMetadata.GEOSPATIAL_ATTRIBUTIONS"))
        assertTrue("AboutScreen.kt must include 地图数据署名 heading", aboutScreen.contains("地图数据署名"))
    }

    @Test
    fun homeBentoMapCanvasAndGpsHud_preserveEqualHeightAndRemoveBlackAndGrayOverlayDefects() {
        val root = resolveProjectRoot()
        val mainJava = File(root, "app/src/main/java/com/companion/space")

        val homeSrc = File(mainJava, "feature/home/HomeScreen.kt").readText()
        assertTrue("HomeScreen 2-col Bento row must use IntrinsicSize.Min", homeSrc.contains("height(IntrinsicSize.Min)"))
        assertTrue("HomeScreen 2-col Bento cards must fillMaxHeight()", homeSrc.contains(".fillMaxHeight()"))
        assertTrue("HomeScreen feedback row must use Arrangement.spacedBy(10.dp)", homeSrc.contains("Arrangement.spacedBy(10.dp)"))

        val homeCardsSrc = File(mainJava, "feature/home/HomeCardsAndOverlays.kt").readText()
        assertTrue("Shared Bento header badge must use 28.dp + BotanicalRadius.ControlShape", homeCardsSrc.contains(".size(28.dp)") && homeCardsSrc.contains("BotanicalRadius.ControlShape"))
        assertTrue("LocationStatusCard FlowRows must center-align items vertically", homeCardsSrc.contains("align(Alignment.CenterVertically)"))
        assertTrue("LocationStatusCard CTA pills must harmonize to 42.dp", homeCardsSrc.contains("heightIn(min = 42.dp)"))

        val mapCanvasSrc = File(mainJava, "feature/map/DualCityTileMapCanvas.kt").readText()
        assertFalse("DualCityTileMapCanvas must NOT render black bottom-left attribution bar", mapCanvasSrc.contains("Color.Black.copy(alpha = 0.75f)"))
        assertFalse("DualCityTileMapCanvas must NOT render 本地示意图 overlay", mapCanvasSrc.contains("本地示意图"))

        val gpsChipSrc = File(mainJava, "ui/components/LiveGpsStatusChip.kt").readText()
        assertTrue("LiveGpsStatusChip must suppress boxy Material ripple indication over empty gutters", gpsChipSrc.contains("indication = null"))
        assertTrue("QuickLocationUploadButton must harmonize height to 42.dp", gpsChipSrc.contains("heightIn(min = 42.dp)"))

        val hudSrc = File(mainJava, "feature/map/MapStageHudComponents.kt").readText()
        assertTrue("MapTopGpsHudBar must wrap LiveGpsStatusChip in Alignment.CenterStart Box", hudSrc.contains("contentAlignment = Alignment.CenterStart"))
    }
}
