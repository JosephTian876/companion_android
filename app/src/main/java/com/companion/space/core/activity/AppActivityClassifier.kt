package com.companion.space.core.activity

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
 * Classifies foreground Android apps into safe high-level categories.
 *
 * CRITICAL ORDERING INVARIANT:
 * Music allowlist (`com.tencent.qqmusic`, `qqmusic`, NetEase, Spotify, Apple Music, etc.)
 * is ALWAYS evaluated BEFORE private markers (`"qq"`, `"wechat"`, `"bank"`, etc.) so
 * QQ音乐 is NEVER falsely redacted as a private chat app!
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
        KnownAppRule("com.kugou.android", "酷狗音乐", "music"),
        KnownAppRule("cn.kuwo.player", "酷我音乐", "music"),
        KnownAppRule("com.luna.music", "汽水音乐", "music"),
        KnownAppRule("com.google.android.apps.youtube.music", "YouTube Music", "music"),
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

    private val EXPLICIT_APP_RULES = listOf(
        // Video & Streaming
        KnownAppRule("tv.danmaku.bili", "B站", "video"),
        KnownAppRule("com.bilibili.app.in", "B站", "video"),
        KnownAppRule("com.google.android.youtube", "YouTube", "video"),
        KnownAppRule("com.ss.android.ugc.aweme", "抖音", "video"),
        KnownAppRule("com.qiyi.video", "爱奇艺", "video"),
        KnownAppRule("com.tencent.qqlive", "腾讯视频", "video"),
        KnownAppRule("com.youku.phone", "优酷", "video"),
        // Games & Gaming Communities
        KnownAppRule("com.hypergryph.arknights", "明日方舟", "game"),
        KnownAppRule("com.yostaren.arknights", "明日方舟", "game"),
        KnownAppRule("com.max.xiaoheihe", "小黑盒", "game"),
        KnownAppRule("com.mihoyo.yuanshen", "原神", "game"),
        KnownAppRule("com.mihoyo.hkrpg", "崩坏：星穹铁道", "game"),
        KnownAppRule("com.mihoyo.nap", "绝区零", "game"),
        KnownAppRule("com.kurogame.mingchao", "鸣潮", "game"),
        KnownAppRule("com.valvesoftware.android.steam.community", "Steam", "game"),
        KnownAppRule("com.taptap", "TapTap", "game"),
        // Work, AI & Study
        KnownAppRule("com.deepseek.chat", "DeepSeek", "work"),
        KnownAppRule("com.openai.chatgpt", "ChatGPT", "work"),
        KnownAppRule("com.github.android", "GitHub", "work"),
        KnownAppRule("notion.id", "Notion", "work"),
        KnownAppRule("cn.wps.moffice_eng", "WPS Office", "work"),
        KnownAppRule("com.microsoft.office.word", "Word", "work"),
        KnownAppRule("com.microsoft.office.excel", "Excel", "work"),
        // Reading & Knowledge
        KnownAppRule("com.tencent.weread", "微信读书", "reading"),
        KnownAppRule("com.amazon.kindle", "Kindle", "reading"),
        KnownAppRule("com.zhihu.android", "知乎", "reading"),
        KnownAppRule("com.xingin.xhs", "小红书", "social"),
        KnownAppRule("com.sina.weibo", "微博", "social"),
        // Navigation (strictly package-category only, zero route/search content)
        KnownAppRule("com.autonavi.minimap", "高德地图", "navigation"),
        KnownAppRule("com.baidu.baidumap", "百度地图", "navigation"),
        KnownAppRule("com.google.android.apps.maps", "Google Maps", "navigation"),
        KnownAppRule("com.tencent.map", "腾讯地图", "navigation"),
        KnownAppRule("com.waze", "Waze", "navigation"),
        // Travel, Airline, Rail & Ride-hailing (strictly package-category only, zero ticket/booking content)
        KnownAppRule("com.umetrip.android.msky.app", "航旅纵横", "travel"),
        KnownAppRule("com.veryzhun.pro", "飞常准", "travel"),
        KnownAppRule("com.feeyo.vz.pro.shadow", "飞常准", "travel"),
        KnownAppRule("com.mobileticket", "铁路12306", "travel"),
        KnownAppRule("com.sdu.didi.psnger", "滴滴出行", "travel"),
        KnownAppRule("com.xiaojukeji.didi.global.customer", "滴滴出行", "travel"),
        KnownAppRule("com.ubercab", "Uber", "travel"),
        KnownAppRule("ctrip.android.view", "携程旅行", "travel"),
        KnownAppRule("com.qunar", "去哪儿旅行", "travel"),
        KnownAppRule("com.taobao.trip", "飞猪旅行", "travel"),
    )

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
        "qq",
    )

    fun classify(
        packageName: String,
        rawAppLabel: String = "",
        privacyMode: Boolean = true,
    ): ClassifiedAppActivity {
        val pkg = packageName.trim()
        val pkgLower = pkg.lowercase(Locale.ROOT)
        val fallbackLabel = rawAppLabel.trim().ifBlank { pkg }

        // 1. ALWAYS check Music allowlist FIRST so qqmusic is NEVER caught by "qq" private marker!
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

        // 2. Check explicit known public apps (B站, 明日方舟, DeepSeek, 小黑盒, 微信读书, etc.)
        EXPLICIT_APP_RULES.firstOrNull { pkgLower == it.packageMatch || pkgLower.startsWith("${it.packageMatch}.") }
            ?.let { rule ->
                return ClassifiedAppActivity(
                    appId = pkg,
                    appLabel = rule.label,
                    displayTitle = rule.label,
                    category = rule.category,
                    isPrivateRedacted = false,
                    isMusicApp = false,
                )
            }

        // 3. Check private banking / IM / password manager packages & markers
        val isPrivateApp = PRIVATE_EXACT_PACKAGES.any { pkgLower == it || pkgLower.startsWith("$it.") } ||
            PRIVATE_MARKERS.any { marker -> pkgLower.contains(marker) }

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

        // 4. Generic safe fallback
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
