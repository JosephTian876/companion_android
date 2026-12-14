package com.companion.space.core

import com.companion.space.core.activity.AppActivityClassifier
import com.companion.space.core.activity.GentleRoutineDetector
import com.companion.space.core.activity.RoutineObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppActivityClassifierTest {

    @Test
    fun qqMusicIsClassifiedAsMusicNeverRedactedByQqPrivateMarker() {
        val result = AppActivityClassifier.classify(
            packageName = "com.tencent.qqmusic",
            rawAppLabel = "QQ音乐",
            privacyMode = true,
        )
        val sensitive = AppActivityClassifier.classify("org.example.bank.musicplayer", "测试应用", true)
        assertEquals("private", sensitive.appId)
        assertTrue(sensitive.isPrivateRedacted)
        assertFalse(sensitive.isMusicApp)
        assertEquals("music", result.category)
        assertEquals("QQ音乐", result.appLabel)
        assertEquals("QQ音乐", result.displayTitle)
        assertFalse(result.isPrivateRedacted)
        assertTrue(result.isMusicApp)
    }

    @Test
    fun recognizesMajorMusicVideoGameAndWorkApps() {
        val bili = AppActivityClassifier.classify("tv.danmaku.bili", privacyMode = true)
        assertEquals("video", bili.category)
        assertEquals("B站", bili.appLabel)
        assertFalse(bili.isPrivateRedacted)

        val arknights = AppActivityClassifier.classify("com.hypergryph.arknights", privacyMode = true)
        assertEquals("game", arknights.category)
        assertEquals("明日方舟", arknights.appLabel)

        val deepseek = AppActivityClassifier.classify("com.deepseek.chat", privacyMode = true)
        assertEquals("work", deepseek.category)
        assertEquals("DeepSeek", deepseek.appLabel)

        val xiaoheihe = AppActivityClassifier.classify("com.max.xiaoheihe", privacyMode = true)
        assertEquals("game", xiaoheihe.category)
        assertEquals("小黑盒", xiaoheihe.appLabel)

        val netease = AppActivityClassifier.classify("com.netease.cloudmusic", privacyMode = true)
        assertEquals("music", netease.category)
        assertEquals("网易云音乐", netease.appLabel)

        val spotify = AppActivityClassifier.classify("com.spotify.music", privacyMode = true)
        assertEquals("music", spotify.category)

        val appleMusic = AppActivityClassifier.classify("com.apple.android.music", privacyMode = true)
        assertEquals("music", appleMusic.category)
    }

    @Test
    fun chatAndBankingAppsAreStrictlyRedactedWhenPrivacyModeEnabled() {
        val wechat = AppActivityClassifier.classify("com.tencent.mm", rawAppLabel = "微信", privacyMode = true)
        assertEquals("private", wechat.category)
        assertEquals("私密应用", wechat.displayTitle)
        assertTrue(wechat.isPrivateRedacted)

        val mobileQq = AppActivityClassifier.classify("com.tencent.mobileqq", rawAppLabel = "QQ", privacyMode = true)
        assertEquals("private", mobileQq.category)
        assertEquals("私密应用", mobileQq.displayTitle)
        assertTrue(mobileQq.isPrivateRedacted)

        val bank = AppActivityClassifier.classify("com.icbc.androidclient", rawAppLabel = "工商银行", privacyMode = true)
        assertEquals("private", bank.category)
        assertTrue(bank.isPrivateRedacted)
    }

    @Test
    fun gentleRoutineDetectorRespectsOptInAndEmitsBedtimeAndMorningAwake() {
        val detector = GentleRoutineDetector()
        val nightHomeCharging = RoutineObservation(
            hourOfDay = 23,
            isInsideHomeGeofence = true,
            isCharging = true,
            isScreenOn = false,
            isDeviceUnlocked = false,
            screenOffDurationMs = 25L * 60L * 1000L,
            nowMs = 1_700_000_000_000L,
        )

        // Strictly disabled -> MUST return null
        assertNull(detector.evaluate(enabled = false, observation = nightHomeCharging))

        // Enabled -> emits bedtime_likely
        assertEquals(
            GentleRoutineDetector.SIGNAL_BEDTIME_LIKELY,
            detector.evaluate(enabled = true, observation = nightHomeCharging),
        )

        // Morning unplug + screen unlock -> emits morning_awake
        val morningUnplug = RoutineObservation(
            hourOfDay = 8,
            isInsideHomeGeofence = true,
            isCharging = false,
            isScreenOn = true,
            isDeviceUnlocked = true,
            screenOffDurationMs = 0L,
            nowMs = 1_700_030_000_000L,
        )
        assertEquals(
            GentleRoutineDetector.SIGNAL_MORNING_AWAKE,
            detector.evaluate(enabled = true, observation = morningUnplug),
        )
        val retried = morningUnplug.copy(nowMs = morningUnplug.nowMs + 2 * 60_000)
        assertNull(detector.evaluate(enabled = true, observation = morningUnplug))
        assertEquals(GentleRoutineDetector.SIGNAL_MORNING_AWAKE, detector.evaluate(true, retried))
        detector.confirm(GentleRoutineDetector.SIGNAL_MORNING_AWAKE, retried.nowMs)
        assertNull(detector.evaluate(true, retried.copy(nowMs = retried.nowMs + 2 * 60_000)))
        detector.reset()
        detector.evaluate(true, nightHomeCharging)
        detector.evaluate(true, morningUnplug)
        assertNull(detector.evaluate(true, retried.copy(hourOfDay = 13, nowMs = retried.nowMs + 5 * 3_600_000)))
        assertFalse(detector.canRetry(retried.nowMs + 5 * 3_600_000))
    }
}
