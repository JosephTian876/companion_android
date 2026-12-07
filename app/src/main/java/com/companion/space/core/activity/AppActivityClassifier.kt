package com.companion.space.core.activity

import android.content.pm.ApplicationInfo
import java.util.Locale

data class ClassifiedAppActivity(
    val appId: String,
    val appLabel: String,
    val displayTitle: String,
    val category: String,
    val isPrivateRedacted: Boolean = false,
    val isMusicApp: Boolean = false,
) {
    val isNavigationOrTravelApp: Boolean
        get() = category == "navigation" || category == "travel"
}

/**
 * Classifies foreground Android apps into safe high-level categories, prioritizing OS-native
 * Android 8+ [ApplicationInfo.category] metadata (`CATEGORY_GAME`, `CATEGORY_AUDIO`,
 * `CATEGORY_VIDEO`, `CATEGORY_MAPS`, `CATEGORY_PRODUCTIVITY`, `CATEGORY_NEWS`, `CATEGORY_SOCIAL`)
 * while enforcing A-class privacy redaction boundaries.
 *
 * CRITICAL ORDERING INVARIANT:
 * Music allowlist (`com.tencent.qqmusic`, `qqmusic`, NetEase, Spotify, Apple Music, etc.)
 * is ALWAYS evaluated BEFORE private markers (`mobileqq`, `wechat`, `bank`, segment-bounded `qq`)
 * so QQ音乐 is NEVER falsely redacted, and unrelated packages containing `"qq"` inside another word
 * (e.g., `com.example.qqbar`) are NEVER falsely flagged.
 */
object AppActivityClassifier {

    private data class KnownAppRule(
        val packageMatch: String,
        val label: String,
        val category: String,
    )

    private val MUSIC_PACKAGE_RULES = listOf(
        KnownAppRule("com.tencent.qqmusic", "QQ音乐", "music"),
        KnownAppRule("com.netease.cloudmusic", "网易云音乐", "music"),
        KnownAppRule("com.spotify.music", "Spotify", "music"),
        KnownAppRule("com.apple.android.music", "Apple Music", "music"),
        KnownAppRule("app.podcast.cosmos", "小宇宙", "music"),
    )

    private val MUSIC_KEYWORDS = listOf(
        "qqmusic",
        "cloudmusic",
        "spotify",
        "apple.android.music",
        "kugou",
        "kuwo",
        "musicplayer",
        "podcast.cosmos",
    )

    // Minimal brand-label & travel-category overrides (Android lacks ApplicationInfo.CATEGORY_TRAVEL;
    // general games/video/audio/maps/work/news/social apps are classified automatically via OS metadata).
    private val MINIMAL_BRAND_AND_TRAVEL_OVERRIDES = listOf(
        KnownAppRule("tv.danmaku.bili", "B站", "video"),
        KnownAppRule("com.hypergryph.arknights", "明日方舟", "game"),
        KnownAppRule("com.max.xiaoheihe", "小黑盒", "game"),
        KnownAppRule("com.deepseek.chat", "DeepSeek", "work"),
        // Navigation
        KnownAppRule("com.autonavi.minimap", "高德地图", "navigation"),
        KnownAppRule("com.baidu.baidumap", "百度地图", "navigation"),
        KnownAppRule("com.google.android.apps.maps", "Google Maps", "navigation"),
        KnownAppRule("com.tencent.map", "腾讯地图", "navigation"),
        // Travel (rail, airline, ride-hailing, OTA — not represented in Android ApplicationInfo.category)
        KnownAppRule("com.umetrip.android.msky.app", "航旅纵横", "travel"),
        KnownAppRule("com.veryzhun.pro", "飞常准", "travel"),
        KnownAppRule("com.feeyo.vz.pro.shadow", "飞常准", "travel"),
        KnownAppRule("com.mobileticket", "铁路12306", "travel"),
        KnownAppRule("com.sdu.didi.psnger", "滴滴出行", "travel"),
        KnownAppRule("com.xiaojukeji.didi.global.customer", "滴滴出行", "travel"),
        KnownAppRule("ctrip.android.view", "携程旅行", "travel"),
    )

    // A-class privacy hard boundary: banking, IM, SMS, password/2FA managers
    private val PRIVATE_EXACT_PACKAGES = setOf(
        "com.tencent.mm",
        "com.tencent.mobileqq",
        "com.tencent.tim",
        "com.eg.android.alipaygphone",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "com.whatsapp",
        "com.discord",
        "com.slack",
        "com.larksuite.suite",
        "com.ss.android.lark",
        "com.alibaba.android.rimet",
        "com.tencent.wework",
        "com.unionpay",
        "com.icbc",
        "cmb.pb",
        "com.chinamworld.main",
        "com.bankcomm.bankcomm",
        "com.android.mms",
        "com.google.android.apps.messaging",
        "com.onepassword.android",
        "com.x8bit.bitwarden",
        "com.google.android.apps.authenticator2",
    )

    private val PRIVATE_MARKERS = listOf(
        "mobileqq",
        "wechat",
        "weixin",
        "alipay",
        "telegram",
        "whatsapp",
        "bank",
        "wallet",
        "pay",
        "authenticator",
        "password",
        "keepass",
        "bitwarden",
        "keychain",
    )

    // Segment-bounded "qq" match (matches `com.tencent.qq` or `org.qq.chat`, NEVER `com.foo.qqbar`!)
    private val PRIVATE_QQ_SEGMENT_REGEX = Regex("""(?:^|[._-])qq(?:$|[._-])""")

    /**
     * Maps Android 8+ [ApplicationInfo.category] integer constants to canonical Companion categories.
     */
    fun mapAndroidApplicationCategory(applicationCategory: Int): String? = when (applicationCategory) {
        ApplicationInfo.CATEGORY_GAME -> "game"
        ApplicationInfo.CATEGORY_AUDIO -> "music"
        ApplicationInfo.CATEGORY_VIDEO -> "video"
        ApplicationInfo.CATEGORY_MAPS -> "navigation"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "work"
        ApplicationInfo.CATEGORY_NEWS -> "reading"
        ApplicationInfo.CATEGORY_SOCIAL -> "social"
        else -> null
    }

    fun classify(
        packageName: String,
        rawAppLabel: String = "",
        privacyMode: Boolean = true,
        applicationCategory: Int = ApplicationInfo.CATEGORY_UNDEFINED,
    ): ClassifiedAppActivity {
        val pkg = packageName.trim()
        val pkgLower = pkg.lowercase(Locale.ROOT)
        val fallbackLabel = rawAppLabel.trim().ifBlank { pkg }

        // 1. ALWAYS check Music allowlist FIRST so qqmusic is NEVER caught by private markers!
        MUSIC_PACKAGE_RULES.firstOrNull { pkgLower == it.packageMatch || pkgLower.startsWith("${it.packageMatch}.") }
            ?.let { rule ->
                return ClassifiedAppActivity(
                    appId = pkg,
                    appLabel = rule.label,
                    displayTitle = rule.label,
                    category = rule.category,
                    isPrivateRedacted = false,
                    isMusicApp = true,
                )
            }

        if (MUSIC_KEYWORDS.any { pkgLower.contains(it) }) {
            val label = if (pkgLower.contains("qqmusic")) "QQ音乐" else fallbackLabel
            return ClassifiedAppActivity(
                appId = pkg,
                appLabel = label,
                displayTitle = label,
                category = "music",
                isPrivateRedacted = false,
                isMusicApp = true,
            )
        }

        // 2. Check minimal explicit brand & travel overrides (for Chinese display labels & travel sub-category)
        MINIMAL_BRAND_AND_TRAVEL_OVERRIDES.firstOrNull {
            pkgLower == it.packageMatch || pkgLower.startsWith("${it.packageMatch}.")
        }?.let { rule ->
            return ClassifiedAppActivity(
                appId = pkg,
                appLabel = rule.label,
                displayTitle = rule.label,
                category = rule.category,
                isPrivateRedacted = false,
                isMusicApp = false,
            )
        }

        // 3. A-class privacy hard boundary: banking / IM / password manager packages & bounded markers
        val isPrivateApp = PRIVATE_EXACT_PACKAGES.any { pkgLower == it || pkgLower.startsWith("$it.") } ||
            PRIVATE_MARKERS.any { marker -> pkgLower.contains(marker) } ||
            PRIVATE_QQ_SEGMENT_REGEX.containsMatchIn(pkgLower)

        if (isPrivateApp) {
            return if (privacyMode) {
                ClassifiedAppActivity(
                    appId = "private",
                    appLabel = "私密应用",
                    displayTitle = "私密应用",
                    category = "private",
                    isPrivateRedacted = true,
                    isMusicApp = false,
                )
            } else {
                ClassifiedAppActivity(
                    appId = pkg,
                    appLabel = fallbackLabel,
                    displayTitle = fallbackLabel,
                    category = "private",
                    isPrivateRedacted = false,
                    isMusicApp = false,
                )
            }
        }

        // 4. OS-native Android 8+ ApplicationInfo.category (handles ALL arbitrary games/video/music/maps/work/news/social apps!)
        val osCategory = mapAndroidApplicationCategory(applicationCategory)
        if (osCategory != null) {
            return ClassifiedAppActivity(
                appId = pkg,
                appLabel = fallbackLabel,
                displayTitle = fallbackLabel,
                category = osCategory,
                isPrivateRedacted = false,
                isMusicApp = osCategory == "music",
            )
        }

        // 5. Generic safe fallback
        return ClassifiedAppActivity(
            appId = pkg,
            appLabel = fallbackLabel,
            displayTitle = fallbackLabel,
            category = "other",
            isPrivateRedacted = false,
            isMusicApp = false,
        )
    }
}
