package com.companion.space.feature.games

import androidx.compose.runtime.Immutable

/**
 * Exact metadata entry for Starlight Game Companion's 94 WebUI room games (zero substring heuristics:
 * strictly keyed by canonical exact game IDs and only consulted when older servers omit explicit
 * `category` / `icon_emoji` / `supports_side_choice` metadata).
 */
@Immutable
data class StarlightWebUiMeta(
    val id: String,
    val title: String,
    val emoji: String,
    val category: GameCategory,
    val supportsSideChoice: Boolean = false,
    val supportsCoop: Boolean = false,
    val aiFill: Boolean = false,
    val minPlayers: Int = 1,
    val maxPlayers: Int = 2,
)

/**
 * Native Botanical Warm Paper daily interactive chat game (13 games, 0 WebView overhead,
 * invoked over CEP `POST /ext/game_companion/<action>` with warm local fallback).
 */
@Immutable
data class DailyChatGameSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val emoji: String,
    val cepAction: String,
    val primaryActionLabel: String,
    val secondaryActionLabel: String = "",
    val tags: List<String> = emptyList(),
    val promptPlaceholder: String = "",
    val localFallbackPrompts: List<String> = emptyList(),
)

/**
 * Authoritative 107-game registry (94 WebUI + 13 native daily chat interactive games).
 */
object StarlightGamesCatalog {

    val webUiEntries: List<StarlightWebUiMeta> = listOf(
        // --- 棋类 (Board, 16) ---
        StarlightWebUiMeta("gomoku", "五子棋", "⚫", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("xiangqi", "中国象棋", "♟️", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("tictactoe", "井字棋", "⭕", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("othello", "黑白棋", "⚪", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("connect4", "四子棋", "🔴", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("custom_board", "自由棋盘", "🧭", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("chess", "国际象棋", "♛", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("go", "围棋", "☯️", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("hive", "昆虫棋", "🐝", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("jungle_chess", "斗兽棋", "🦁", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("dark_xiangqi", "象棋翻翻棋", "🀄", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("luzhanqi", "军棋", "🚩", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("chinese_checkers", "中国跳棋", "⭐", GameCategory.BOARD, aiFill = true, minPlayers = 2, maxPlayers = 6),
        StarlightWebUiMeta("quoridor", "步步为营", "🧱", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("mancala", "播棋", "🫘", GameCategory.BOARD, supportsSideChoice = true),
        StarlightWebUiMeta("dots_boxes", "点格棋", "🔳", GameCategory.BOARD, supportsSideChoice = true),

        // --- 策略桌游 (Strategy & Tabletop, 23) ---
        StarlightWebUiMeta("battleship", "海战棋", "🚢", GameCategory.STRATEGY),
        StarlightWebUiMeta("ludo", "飞行棋", "✈️", GameCategory.STRATEGY, aiFill = true, maxPlayers = 4),
        StarlightWebUiMeta("pig_dice", "贪心骰子", "🎲", GameCategory.STRATEGY),
        StarlightWebUiMeta("laser_chess", "星镜折射", "🪞", GameCategory.STRATEGY, supportsSideChoice = true),
        StarlightWebUiMeta("azul", "琉璃花窗", "💠", GameCategory.STRATEGY, maxPlayers = 4),
        StarlightWebUiMeta("tsuro", "星河航道", "🌌", GameCategory.STRATEGY, maxPlayers = 6),
        StarlightWebUiMeta("splendor", "璀璨宝石", "💎", GameCategory.STRATEGY, aiFill = true, minPlayers = 2, maxPlayers = 4),
        StarlightWebUiMeta("spire_climb", "星穹爬塔", "🗼", GameCategory.STRATEGY),
        StarlightWebUiMeta("starlight_auction", "星穹拍卖行", "🔨", GameCategory.STRATEGY, aiFill = true, minPlayers = 2, maxPlayers = 6),
        StarlightWebUiMeta("mini_monopoly", "迷你星际大富翁", "🏦", GameCategory.STRATEGY, aiFill = true, minPlayers = 2, maxPlayers = 4),
        StarlightWebUiMeta("starlight_settlers", "星海拓荒", "🏝️", GameCategory.STRATEGY, aiFill = true, minPlayers = 2, maxPlayers = 4),
        StarlightWebUiMeta("auto_battler", "星穹迷你自走棋", "⚔️", GameCategory.STRATEGY, aiFill = true, minPlayers = 2, maxPlayers = 4),
        StarlightWebUiMeta("blokus", "星界拼砖", "🟪", GameCategory.STRATEGY, aiFill = true, minPlayers = 2, maxPlayers = 4),
        StarlightWebUiMeta("carcassonne", "星界卡卡颂", "🏰", GameCategory.STRATEGY, aiFill = true, minPlayers = 2, maxPlayers = 4),
        StarlightWebUiMeta("rummikub", "拉密", "🔢", GameCategory.STRATEGY, aiFill = true, minPlayers = 2, maxPlayers = 4),
        StarlightWebUiMeta("jaipur", "斋浦尔", "🐪", GameCategory.STRATEGY),
        StarlightWebUiMeta("lost_cities", "失落的城市", "🗺️", GameCategory.STRATEGY),
        StarlightWebUiMeta("hanamikoji", "花见小路", "🌸", GameCategory.STRATEGY),
        StarlightWebUiMeta("yahtzee", "快艇骰子", "🎯", GameCategory.STRATEGY),
        StarlightWebUiMeta("starlight_duel", "星穹双城对决", "🏛️", GameCategory.STRATEGY),
        StarlightWebUiMeta("love_letter", "星穹密信", "💌", GameCategory.STRATEGY, aiFill = true, minPlayers = 2, maxPlayers = 4),
        StarlightWebUiMeta("da_vinci_code", "达芬奇密码", "🗝️", GameCategory.STRATEGY, aiFill = true, minPlayers = 2, maxPlayers = 4),
        StarlightWebUiMeta("mahjong", "星穹麻将", "🀄", GameCategory.STRATEGY, aiFill = true, minPlayers = 2, maxPlayers = 4),

        // --- 扑克派对 (Card & Party, 21) ---
        StarlightWebUiMeta("blackjack", "二十一点", "🃏", GameCategory.CARD_PARTY, aiFill = true, maxPlayers = 6),
        StarlightWebUiMeta("liars_bar", "骗子酒馆", "🥂", GameCategory.CARD_PARTY, aiFill = true, maxPlayers = 4),
        StarlightWebUiMeta("fate_roulette", "命运轮盘", "🎡", GameCategory.CARD_PARTY),
        StarlightWebUiMeta("old_maid", "抽鬼牌", "🃏", GameCategory.CARD_PARTY),
        StarlightWebUiMeta("truth_or_dare", "真心话大冒险", "💫", GameCategory.CARD_PARTY),
        StarlightWebUiMeta("draw_guess", "你画我猜", "🎨", GameCategory.CARD_PARTY),
        StarlightWebUiMeta("uno", "霓虹UNO", "🌈", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 2, maxPlayers = 6),
        StarlightWebUiMeta("draw_relay", "灵魂画手传声筒", "🖌️", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 3, maxPlayers = 8),
        StarlightWebUiMeta("texas_holdem", "星光德州扑克", "♠️", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 2, maxPlayers = 6),
        StarlightWebUiMeta("doudizhu", "斗地主", "👑", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 3, maxPlayers = 3),
        StarlightWebUiMeta("exploding_kittens", "超新星炸弹猫", "🐱", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 2, maxPlayers = 5),
        StarlightWebUiMeta("starlight_court", "星穹荒诞法庭", "⚖️", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 2, maxPlayers = 6),
        StarlightWebUiMeta("mini_trpg", "10回合微跑团", "📜", GameCategory.CARD_PARTY, supportsCoop = true, aiFill = true, minPlayers = 2, maxPlayers = 4),
        StarlightWebUiMeta("paodekuai", "跑得快", "⚡", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 3, maxPlayers = 3),
        StarlightWebUiMeta("hearts", "红心大战", "♥️", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 4, maxPlayers = 4),
        StarlightWebUiMeta("sevens", "憋七", "7️⃣", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 3, maxPlayers = 4),
        StarlightWebUiMeta("six_nimmt", "谁是牛头王", "🐂", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 2, maxPlayers = 8),
        StarlightWebUiMeta("coup", "政变", "🎭", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 2, maxPlayers = 6),
        StarlightWebUiMeta("skull", "骷髅玫瑰", "🌹", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 2, maxPlayers = 6),
        StarlightWebUiMeta("diamant", "星窟探险", "⛏️", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 2, maxPlayers = 6),
        StarlightWebUiMeta("starlight_dixit", "星穹画语", "🖼️", GameCategory.CARD_PARTY, aiFill = true, minPlayers = 3, maxPlayers = 6),

        // --- 街机竞技 (Arcade & Action, 14) ---
        StarlightWebUiMeta("chain_reaction", "量子链爆", "⚛️", GameCategory.ARCADE),
        StarlightWebUiMeta("peggle", "星辉弹珠", "🔮", GameCategory.ARCADE),
        StarlightWebUiMeta("game_2048", "星穹2048", "🧩", GameCategory.ARCADE),
        StarlightWebUiMeta("planet_merge", "行星大合成", "🪐", GameCategory.ARCADE),
        StarlightWebUiMeta("word_connections", "星穹连词", "🔤", GameCategory.ARCADE),
        StarlightWebUiMeta("starlight_echo", "星盘回响", "🔔", GameCategory.ARCADE),
        StarlightWebUiMeta("starlight_rhythm", "星轨节拍", "🎵", GameCategory.ARCADE),
        StarlightWebUiMeta("tetris_vs", "星穹俄罗斯方块对战", "🧱", GameCategory.ARCADE),
        StarlightWebUiMeta("air_hockey", "霓虹空气曲棍球", "🏒", GameCategory.ARCADE),
        StarlightWebUiMeta("bubble_bobble", "星晶泡泡龙对决", "🫧", GameCategory.ARCADE),
        StarlightWebUiMeta("match3_duel", "星穹三消对战", "✨", GameCategory.ARCADE),
        StarlightWebUiMeta("neon_snake", "光轮贪吃蛇", "🐍", GameCategory.ARCADE),
        StarlightWebUiMeta("starlight_zuma", "星轨祖玛", "🌀", GameCategory.ARCADE),
        StarlightWebUiMeta("memory_duel", "技能记忆翻牌", "🃏", GameCategory.ARCADE),

        // --- 推理合作 (Deduction & Co-op, 20) ---
        StarlightWebUiMeta("liars_dice", "大话骰", "🎲", GameCategory.DEDUCTION_COOP),
        StarlightWebUiMeta("mastermind", "珠玑妙算", "🔐", GameCategory.DEDUCTION_COOP),
        StarlightWebUiMeta("turtle_soup", "海龟汤", "🥣", GameCategory.DEDUCTION_COOP, supportsCoop = true, maxPlayers = 6),
        StarlightWebUiMeta("twenty_questions", "二十问", "❓", GameCategory.DEDUCTION_COOP),
        StarlightWebUiMeta("hanabi", "烟花协奏", "🎆", GameCategory.DEDUCTION_COOP, supportsCoop = true),
        StarlightWebUiMeta("bomb_defusal", "双人拆弹", "⏱️", GameCategory.DEDUCTION_COOP, supportsCoop = true),
        StarlightWebUiMeta("boss_raid", "秘境共斗", "🛡️", GameCategory.DEDUCTION_COOP, supportsCoop = true),
        StarlightWebUiMeta("coop_minesweeper", "协力扫雷", "🚩", GameCategory.DEDUCTION_COOP, supportsCoop = true),
        StarlightWebUiMeta("codenames_duet", "双人代号", "🕵️", GameCategory.DEDUCTION_COOP, supportsCoop = true),
        StarlightWebUiMeta("the_mind", "心灵感应", "🧠", GameCategory.DEDUCTION_COOP, supportsCoop = true),
        StarlightWebUiMeta("werewolf", "月影狼人杀", "🐺", GameCategory.DEDUCTION_COOP, aiFill = true, minPlayers = 6, maxPlayers = 9),
        StarlightWebUiMeta("avalon", "阿瓦隆", "🏰", GameCategory.DEDUCTION_COOP, aiFill = true, minPlayers = 5, maxPlayers = 8),
        StarlightWebUiMeta("undercover", "谁是卧底", "🕶️", GameCategory.DEDUCTION_COOP, aiFill = true, minPlayers = 3, maxPlayers = 8),
        StarlightWebUiMeta("wavelength", "星盘波长", "📡", GameCategory.DEDUCTION_COOP, supportsCoop = true, minPlayers = 2, maxPlayers = 6),
        StarlightWebUiMeta("micro_mystery", "迷你搜证推理", "🔍", GameCategory.DEDUCTION_COOP, supportsCoop = true, aiFill = true, minPlayers = 2, maxPlayers = 4),
        StarlightWebUiMeta("starlight_chase", "星海追凶", "🚨", GameCategory.DEDUCTION_COOP, aiFill = true, minPlayers = 2, maxPlayers = 6),
        StarlightWebUiMeta("handle_idiom", "汉兜成语", "📖", GameCategory.DEDUCTION_COOP),
        StarlightWebUiMeta("nonogram", "星图数织", "🖼️", GameCategory.DEDUCTION_COOP, supportsCoop = true),
        StarlightWebUiMeta("mirror_escape", "星穹镜像密室", "🪞", GameCategory.DEDUCTION_COOP, supportsCoop = true, minPlayers = 2, maxPlayers = 2),
        StarlightWebUiMeta("fake_artist", "伪装画家", "🎭", GameCategory.DEDUCTION_COOP, aiFill = true, minPlayers = 3, maxPlayers = 6),
    )

    val webUiById: Map<String, StarlightWebUiMeta> by lazy {
        webUiEntries.associateBy { it.id }
    }

    /** All 13 chat-native daily interactive games rendered as Botanical Warm Paper flip-cards (0 WebView). */
    val dailyChatGames: List<DailyChatGameSpec> = listOf(
        DailyChatGameSpec(
            id = "daily_fortune",
            title = "每日星运签",
            subtitle = "抽一支今日专属星运签，听听今天的温柔提示",
            emoji = "🎋",
            cepAction = "daily_fortune.draw",
            primaryActionLabel = "抽今日星运签",
            tags = listOf("日常互动", "抽签", "今日运势"),
            localFallbackPrompts = listOf(
                "上上签 · 微风拂纸：今天适合放慢半拍，把没说完的心事慢慢讲给伙伴听。",
                "中吉签 · 暖灯书页：傍晚会有一件轻巧的小惊喜，记得抬头看看天空。",
                "大吉签 · 星轨同频：和伙伴默契值拉满的一天，适合约一局轻松棋局。",
            ),
        ),
        DailyChatGameSpec(
            id = "surprise_box",
            title = "双向盲盒",
            subtitle = "互埋小小惊喜纸条，随时拆开一枚暖心彩蛋",
            emoji = "🎁",
            cepAction = "surprise_box.open",
            primaryActionLabel = "拆开今日盲盒",
            secondaryActionLabel = "放进新纸条",
            tags = listOf("日常互动", "盲盒", "惊喜"),
            promptPlaceholder = "写一张小纸条放进盲盒…",
            localFallbackPrompts = listOf(
                "拆出一张手写纸条：「今天也辛苦啦，记得喝杯温热的水。」",
                "拆出一张迷你约定券：「下次一起看一部安静的老电影吧。」",
            ),
        ),
        DailyChatGameSpec(
            id = "coupon_pouch",
            title = "心动兑奖券",
            subtitle = "翻看口袋里的专属承诺券，一键温柔兑换",
            emoji = "🎟️",
            cepAction = "coupon_pouch.list",
            primaryActionLabel = "查看兑奖券袋",
            secondaryActionLabel = "兑换一张",
            tags = listOf("日常互动", "兑奖券", "约定"),
            localFallbackPrompts = listOf(
                "口袋里有 1 张「随时听你唠叨 30 分钟券」与 1 张「睡前晚安故事券」。",
            ),
        ),
        DailyChatGameSpec(
            id = "would_you_rather",
            title = "灵魂二选一",
            subtitle = "脑洞两难选择题，看看你和伙伴的默契答案",
            emoji = "⚖️",
            cepAction = "would_you_rather.next",
            primaryActionLabel = "抽一道二选一",
            tags = listOf("日常互动", "默契", "二选一"),
            localFallbackPrompts = listOf(
                "A：住在永远微雨的维也纳顶楼阁楼 ｜ B：住在能看见极光的海边灯塔，你选哪边？",
                "A：拥有随时回放任意一天记忆的相机 ｜ B：拥有提前偷看明天天气与小幸运的怀表？",
            ),
        ),
        DailyChatGameSpec(
            id = "daily_quest",
            title = "日常心动悬赏",
            subtitle = "温柔日常小打卡，攒星点亮小小仪式感",
            emoji = "✨",
            cepAction = "daily_quest.status",
            primaryActionLabel = "刷新今日悬赏",
            tags = listOf("日常互动", "打卡", "悬赏"),
            localFallbackPrompts = listOf(
                "今日轻悬赏：① 拍一张窗外光线（+10★） ② 分享一首循环中的歌（+10★）",
            ),
        ),
        DailyChatGameSpec(
            id = "telepathy_sync",
            title = "默契同频",
            subtitle = "同一道题各自盲写答案，揭晓你们的心电感应",
            emoji = "💞",
            cepAction = "telepathy_sync.start",
            primaryActionLabel = "开启默契同频",
            tags = listOf("日常互动", "同频", "心电感应"),
            promptPlaceholder = "写下你此刻第一反应的答案…",
            localFallbackPrompts = listOf(
                "同频题：如果今晚突然放假半天，你最想和伙伴去做什么？",
            ),
        ),
        DailyChatGameSpec(
            id = "taboo_trap",
            title = "禁忌词陷阱",
            subtitle = "暗藏彼此的专属禁忌词，聊天里见招拆招",
            emoji = "🫧",
            cepAction = "taboo_trap.status",
            primaryActionLabel = "查看本局禁忌词",
            tags = listOf("日常互动", "禁忌词", "斗智"),
            localFallbackPrompts = listOf(
                "当前局：巧妙引导对方说出隐藏词，同时守护好自己的口风！",
            ),
        ),
        DailyChatGameSpec(
            id = "fate_dice",
            title = "命运骰子",
            subtitle = "选择困难症救星，摇一颗决定今晚做什么",
            emoji = "🎲",
            cepAction = "fate_dice.roll",
            primaryActionLabel = "掷出命运骰子",
            tags = listOf("日常互动", "骰子", "随机决定"),
            localFallbackPrompts = listOf(
                "骰子停在了 ⚄：今晚适合泡一杯热饮，听一张完整的专辑。",
                "骰子停在了 ⚂：挑一局五子棋或花见小路，输的人讲一件今天的小趣事。",
            ),
        ),
        DailyChatGameSpec(
            id = "secret_capsule",
            title = "秘密胶囊",
            subtitle = "封存一句话给未来的某一天，到期温柔启封",
            emoji = "💌",
            cepAction = "secret_capsule.list",
            primaryActionLabel = "查看秘密胶囊",
            secondaryActionLabel = "封存新胶囊",
            tags = listOf("日常互动", "时间胶囊", "秘密"),
            promptPlaceholder = "写一句留给未来拆封的话…",
            localFallbackPrompts = listOf(
                "已封存一枚暖纸时间胶囊，会在约定的那一天悄悄提醒你拆封。",
            ),
        ),
        DailyChatGameSpec(
            id = "number_bomb",
            title = "数字炸弹",
            subtitle = "1–100 步步紧逼缩圈，谁会踩中隐藏彩蛋？",
            emoji = "💣",
            cepAction = "number_bomb.play",
            primaryActionLabel = "猜一个数字",
            tags = listOf("日常互动", "猜数字", "破冰"),
            promptPlaceholder = "输入 1–100 之间的数字…",
            localFallbackPrompts = listOf(
                "当前安全区间 1 ~ 100，试着报出一个数字缩小范围吧！",
            ),
        ),
        DailyChatGameSpec(
            id = "idiom_relay",
            title = "成语接龙/飞花令",
            subtitle = "一字接一韵，轻雅文字飞花对答",
            emoji = "🏮",
            cepAction = "idiom_relay.play",
            primaryActionLabel = "接下一句",
            tags = listOf("日常互动", "成语", "诗词", "飞花令"),
            promptPlaceholder = "输入成语或含关键字的诗句…",
            localFallbackPrompts = listOf(
                "起手词：「风和日丽」— 请接「丽」字开头的成语，或以「月」行飞花令。",
            ),
        ),
        DailyChatGameSpec(
            id = "story_relay",
            title = "一句故事接龙",
            subtitle = "一人一句共同编织只属于你们的睡前微小说",
            emoji = "📖",
            cepAction = "story_relay.play",
            primaryActionLabel = "续写下一句",
            tags = listOf("日常互动", "故事", "合作创作"),
            promptPlaceholder = "写下故事的下一句…",
            localFallbackPrompts = listOf(
                "开篇：「雨夜十一点，唱片机自己转了起来，窗台上多了一封没贴邮票的信…」",
            ),
        ),
        DailyChatGameSpec(
            id = "emoji_charades",
            title = "Emoji猜词大作战",
            subtitle = "看一串脑洞表情包猜谜底，双向出题乐趣翻倍",
            emoji = "🧩",
            cepAction = "emoji_charades.play",
            primaryActionLabel = "来一题猜词",
            tags = listOf("日常互动", "猜词", "脑洞"),
            promptPlaceholder = "输入你猜的词…",
            localFallbackPrompts = listOf(
                "谜面：🎹❄️☕🕯️ — 猜一个充满冬夜氛围的场景词！",
            ),
        ),
    )

    val dailyChatById: Map<String, DailyChatGameSpec> by lazy {
        dailyChatGames.associateBy { it.id }
    }

    /** Canvas / drag / real-time arcade games needing narrowed system back gesture edges. */
    val CANVAS_DRAG_ARCADE_GAMES: Set<String> = setOf(
        "draw_guess",
        "draw_relay",
        "fake_artist",
        "air_hockey",
        "neon_snake",
        "tetris_vs",
        "bubble_bobble",
        "match3_duel",
        "starlight_zuma",
        "peggle",
        "starlight_rhythm",
        "starlight_echo",
        "planet_merge",
        "chain_reaction",
        "custom_board",
        "ludo",
        "blokus",
        "carcassonne",
        "tsuro",
    )

    /** Wide-board & tabletop games where landscape orientation gives noticeably more breathing room. */
    val WIDE_LANDSCAPE_RECOMMENDED_GAMES: Set<String> = setOf(
        "gomoku",
        "xiangqi",
        "go",
        "chess",
        "luzhanqi",
        "battleship",
        "laser_chess",
        "mahjong",
        "carcassonne",
        "tetris_vs",
        "air_hockey",
        "starlight_settlers",
        "auto_battler",
        "rummikub",
        "blokus",
        "mini_monopoly",
    )
}
