# 陪伴空间 (`com.companion.space`) 发布说明

## v1.2.0 (Build 10200) — 地图四重实景联动 × 107 款星光游戏无缝移动体验 × 离线磁盘缓存与视觉打磨

本版本保持与 `v1.1.1` / `v1.1.2` 完全一致的签名证书，可直接无损覆盖升级（旧版电脑端自动平滑降级，未安装可选扩展时界面保持纯粹零干扰），重点打通地图联动闭环、重塑 107 款游戏移动端操控体验，并补齐离线资源缓存与无障碍对比度细节：

### 核心升级一览
- **地图四重联动完整闭环**：
  - **4×2 拍立得「时光明信片」微件真实联网**：接入 `/map/api/postcards/widget`（支持 `ETag` 增量缓存）与同源明信片缩略图本地缓存，微件真实呈现最新旅途照片、城市、天气、配文与归家玄关暖灯状态。
  - **步数解雾跨日累计不清零**：解析服务端 `step_fog` 累计步数（`cumulative_steps`）、`dual_city_resonance`（含 `porch_light_on` 玄关暖灯）与 `story_arc` 连载剧情，直连首页与健康作息面板，跨过零点进度依旧连续保留。
  - **真实双城天气共鸣**：彻底移除首页通知关键词猜测，直取服务端结构化双城天气与温差数据，精准呈现两城共雨、两城共雪、温差提醒与归家暖灯。
  - **跨城出行坐标单一数据源**：统一 `enrichPresenceWithMapScene` 在旅途/跨城切换时的城市、坐标、天气、距离、地标与房间信息来源，消除出发地与目的地状态错位。
- **地图 WebView 401 无感自愈、48 MiB 离线缓存与主题同步**：
  - **两阶段 Cookie 优先续签**：地图 WebView 遇到 401 时，即使冷启动尚未缓存令牌也可先从安全存储读取当前会话令牌重签 `mc_map_sid`，仅在 Cookie 续签失败时才轮换全局刷新令牌，避免无谓续签风暴；同时新增反代 HTTP `Secure` Cookie 诊断提示。
  - **48 MiB 有界离线磁盘缓存**：为内嵌地图与游戏静态资源新增 48 MiB OkHttp 磁盘缓存，弱网或离线时静态脚本、样式与已缓存瓦片自动回落本地缓存而非报错，同时严格禁止缓存任何私密动态接口。
  - **主题属性完整同步**：向地图 WebView 同步 `data-map-theme` 与 `botanical` / `botanical_dark` 主题标识及衍生边框/表面变量。
- **107 款星光游戏无缝移动端体验**：
  - **双探针精准发现**：联合 `/status` 与 `/extensions` 精准识别全部 94 款互动房间与 13 款日常互动扩展，彻底移除 404 伪装本地暖纸回退，未安装游戏扩展时自动保持干净隐藏。
  - **沉浸全屏与横竖屏锁定**：对局页新增沉浸全屏与方向锁定（自动 / 横屏 / 竖屏，棋类/麻将/桌面宽板智能提示横屏）及悬浮角标胶囊，旋转与全屏切换零重载；离房自动恢复系统栏与屏幕方向。
  - **零重载热切省电特效与音频焦点协同**：省电/星光特效改由 `GameCompanionMobileBridge.setLite()` 热切换不刷新棋盘；新增 Android `USAGE_GAME` 音频焦点管理与 WebAudio 静音桥接，语音播报或来电时自动避让游戏音效。
  - **安全消息通道、细腻触感与后台轮询暂停**：升级为源隔离 `WebMessageCompat`（`CompanionWebMessage`），打通对局触觉反馈（`gc:haptic`）与伙伴评语轻浮层（`gc:chat-preview`）、`/game-assets/` 静态资源磁盘缓存拦截，以及切后台 `onPause`/`onResume` 自动暂停对局轮询。
- **对比度与触控无障碍打磨**：
  - 将浅色主题暖琥珀色（`LightWarmAmber`）提升至 WCAG AA 合规对比度（`5.36–5.75:1`），同时延续温润植物暖纸质感；
  - 将地图页、首页与游戏大厅中多处小于 `44dp` 的交互按钮统一扩展至 `44dp–48dp` 舒适触控区。

---

## v1.1.2 (Build 10102) — 首页卡片精修 × 位置与推窗重塑 × 真实连载剧情与 WebView 缓存自愈

本版本保持与 `v1.1.1` 相同的签名证书，可直接无损覆盖升级，重点围绕 **首页视觉对齐与媒体来源识别、地图画布洁净与合规署名、位置页与「推窗见她」重塑、服务端真实连载剧情接入** 以及 **室内画布优化与 WebView 缓存恢复** 全面打磨体验：

### 核心升级一览
- **首页卡片等高精修与媒体来源识别**：首页「正在收听 / 正在听的歌」与「健康作息」双列卡片严格等高对齐并统一 `28dp` 柔光图标徽章；智能区分视频、播客与音乐播放来源，位置陪伴双操作按钮同步等高对齐。
- **迷你地图无遮挡呈现与合规署名迁移**：移除首页迷你地图左下角黑条遮挡，并将 OpenStreetMap（ODbL 1.0）与 Esri 地图数据合规署名统一迁入「设置 → 关于陪伴空间」及 [第三方声明文档](THIRD_PARTY_NOTICES.md)；同时消除顶部定位状态胶囊右侧多余灰框。
- **「位置」页统一单行顶栏与「推窗见她」重塑**：全模式收口为统一的 48dp 单行顶栏，点击定位胶囊按需弹簧展开完整定位信息，释放更多首屏视口；重塑「推窗见她」交互——修复「此刻小窗」竖排挤字问题、移除无效静音按钮，并将常驻冗余输入框改为按需弹出的轻聊入口。
- **接入服务端真实连载剧情**：彻底移除本地假模板「日常漫游记」，真实对接服务端 `story_arc` 连载剧情；将其从「地图」页移出以保证双城地图首屏直出，并在「场景」页默认收起为简洁的 1 行预览，点击即可展开阅读。
- **「室内」页画布优先重塑与 WebView 分块 404 自愈**：精简为单行空间胶囊、清除重复说明文案并在单层场景下自动隐藏 `1层·在此` 徽标，把视野让给室内平面图；内嵌地图 WebView 新增手动刷新清缓存及静态分块资源 404 自动恢复能力，服务端更新后无需手动清理即可顺畅加载。

---

## v1.1.1 (Build 10101) — 独立游戏页 × 107 款游戏库 × 地图 6 项升级与拍立得微件 × 即时退出同步

本版本在 `v1.1.0` 独立游戏中心与地图体验升级的基础上，进一步消除游戏房间退出的生命周期竞态，实现离房即时同步：

### 核心升级一览
- **独立「游戏」底栏与「时光手记」无损整合**：恢复独立的「游戏」底部导航标签页，同时将「时光手记」无损融合进主导航体系，完整保留全部本地手记、纪念日与附件数据。
- **107 款植物暖纸游戏库**：游戏大厅升级至 107 款目录（含 13 款原生暖纸翻牌与 94 款实时互动房间），并同步修复游戏桥接体验。
- **地图 6 项升级与第 4 套 4×2 拍立得桌面微件**：补充地图协议增量同步（ETag）与交互优化，并新增独立 4×2 拍立得「时光明信片」桌面微件。
- **游戏退房即时同步**：消除退出游戏房间时的 teardown 竞态，补齐幂等清理与兜底释放逻辑，离开房间即刻同步服务端状态。

---

## v1.0.0 (Build 10008) — 正式发布版：流式语音队列 × 隐私撤回闭环 × 稳定导航与品牌启动屏

欢迎来到 **陪伴空间 (`Companion Space`) v1.0.0 正式版**！本版本与 `v1.0.0-beta.1 ~ beta.8` 保持同证书无损覆盖升级，全面清零公测期间发现的语音截断、同屏点评闪退、定位 409 与地图桥接同步隐患，并完成面向大规模正式发布的 UI 抛光与工程门禁收口。

### 核心升级一览
- **全双工流式分句 TTS 顺序队列与音频并发加固**：在 `FullDuplexAudioEngine` 与 `AudioDuckingController` 中引入线程安全 FIFO 编码音频队列（`SequentialAudioQueue`），彻底解决服务端并发分句 TTS 到达时后一句掐断前一句的问题；完整支持 `stream_turn_id` 字幕原地合并、`replace_stream_bubble` 替换与独立 `after_playback_action` 播完温柔退场挂断；加锁保护 `MediaPlayer` 生命周期与 `AudioRecord` 启停，PCM `AudioTrack` 支持动态采样率重建。
- **定位 409 修复、关闭即撤回云端位置与换机零导出闭环**：将 `LocationUploadRequest`（及 `HealthSnapshotUploadRequest`）身份预期字段修正为可空省略序列化，根治冷启未确认态与空角色 ID 触发 HTTP 409 `target_changed`；关闭位置共享与通知栏「暂停共享」同步主动撤回服务端坐标；收紧 Android 12+ `data_extraction_rules.xml` 与 `backup_rules.xml`，全面排除 `files/` 下私密手记照片、语音与书籍。
- **一起看零闪退与丝滑同屏体验**：同屏点评气泡 ID 改用单调递增 `AtomicLong`，彻底消除重连回放或同毫秒连发触发的 `LazyColumn` 重复键闪退，并新增新点评平滑自动滚底。
- **地图 WebView 实时同步与「牢记」记忆分类展示**：补全地图 WebView 对 `presence_update` / `scene_update` / `map_changed` / `ui_prefs_updated` 的实时推送转发并清理已退役的室内 `3d`/`voxel` 指令；「时光」页记忆卡片直观展示「牢记」隐私脱敏后的分类计数胶囊；新增设备与小屋 600 秒时钟偏差实时诊断提醒。
- **正式版体验打磨与发布工程收口**：接入 Android 12–16 官方 `core-splashscreen` 暖纸/深翠双色品牌启动屏；统一底栏导航使开启地图后「时光」Tab 永不消失（游戏常驻「一起 → 一起玩」）；新增首次未配对欢迎引导卡片与首页「正在听的歌」轻量交互面板（与健康卡片对称）；将 `NoteEditorScreen` 附件检查移出主线程并补全 `AboutScreen` 横屏挖孔避让；`Health Connect` 客户端升级至正式稳定版 `1.1.0`，CI/Release 工作流补齐 `lintVitalReleaseLite`、Tag ↔ 版本号强校验与 5.80 MiB 体积门禁。

---

## v1.0.0-beta.8 (Build 10007) — 息屏语音与一起看前台服务 × 地图 6 主题零重载同步 × 冷启动延迟初始化 × 更新镜像容灾与小屋日程胶囊

本版本在保持**单 APK 架构**与全部桌面图标预设（含 `KazusaCompanionIconAlias`）完好无损的前提下，全面强化息屏后台语音与一起看稳定性、地图规范 6 主题同步、冷启动性能、更新容灾校验与桌面日程胶囊体验。

### 核心升级一览
- **R8 序列化保活、合规瓦片缓存与发布基建**：补全 `@Serializable` 与 `-keeppackagenames com.companion.space.**` 规则保留可追溯崩溃帧；Esri 瓦片严格内存缓存且禁用 HTTP 磁盘落盘，OSM 迁移至 `dual_city_tiles_v4_osm` 原子落盘并清理旧目录；Nominatim 全局限速无锁休眠；新增 `.debug` 并存包名后缀与单 APK 签名发布工作流（`≤ 5.80 MiB` 门禁）。
- **息屏语音通话与一起看后台媒体前台服务**：遵循 Android 14–16 前台服务契约（严格 `IMPORTANCE_FOREGROUND` 校验与拒启最小契约收口），保障锁屏点评与远端挂断即时停麦释放 FGS，完整支持蓝牙耳机热拔插、不可恢复断连自动退出重连与音频焦点丢失同步暂停。
- **地图 WebView 规范 6 主题零重载同步**：对齐 `dawn` / `courtyard` / `dusk` / `night` / `walnut` / `contrast` 规范主题与 9 个 inline token 清理契约，冷启/深色切换/强刷统一 `theme=` 与 `uiMode` 防止浅色闪烁，并移除冗余空闲资源拦截器。
- **冷启动 `dagger.Lazy` 延迟初始化与网络层拆分**：将重型监控器与仓库移出 `onCreate` 同步路径，首帧后于 `Dispatchers.IO` 统一拉起并保证 Wi-Fi 锚点懒水合；`GatewayApiClient` 按领域拆分为 6 个高内聚子模块并保持 100% 向后兼容。
- **更新镜像容灾、小屋日程胶囊与全局设置检索门禁**：支持自定义 HTTPS 镜像持久化（`about.custom_update_mirror_url`）与多源回退、修复流读取 EOF 截断与 APK SHA-256 核验；首页与 4×4 小组件接入小屋日程胶囊（跨午夜/离线自动失效、深色高对比、紧凑防裁剪与一键开关）；实现 DataStore 全量双向搜索门禁、内部键精准无泄露匹配与拼音缺字补齐。

---

## v1.0.0-beta.7 (Build 10006) — 零 GPS 隐私模式、健康增量快照与语音/出行加固

- **健康增量补丁与离线体验加固**：支持 `/health/snapshot` `update_fields` 局部增量补丁，完善 `RoomJoinRequest` 原生客户端标识与语音动态回执。
- **配对、定位与离线发件箱一致性增强**：强化配对归属核验、离线手记回执对账与无地图纯陪伴模式降级路径。

---
## v1.0.0-beta.6 (Build 10005) — 安全与 3D 地图冷启加固 × Android 14–16 后台/健康/全双工语音打磨 × CEP v2 生态协同与 Compose 性能重构

本版本为 `v1.0.0-beta.1 ~ beta.5` 的**同签名无损覆盖升级版**，系统性加固安全边界、冷启动与弱网韧性、Android 14–16 后台与健康/语音/WebView 稳定性，全面对齐陪伴地图 `v1.0.0` 与 CEP v2 生态协议，并对核心 Compose 页面完成模块化拆分与绘制性能优化（全部桌面图标预设与视觉样式完整保留）。

### 核心升级一览

#### 1. 安全边界加固、3D 地图冷启生命周期修复与源隔离 WebView 桥接
- **3D 地图冷启动防误杀**：将 `RetainedMapWebViewHost.releaseWebView()`（仅取消子协程）与 `destroy()`（仅在 `MainActivity.onDestroy()` 释放 Activity 作用域）解耦，彻底修复 `/status` 返回前初始态误杀地图初始化协程的问题。
- **跨源重定向凭证防护与零明文 Token URL**：将明文拦截与跨源鉴权剥离拦截器升级为 OkHttp 网络层拦截器（覆盖 `HTTPS → HTTP` 302 跨源跳转并剥离 `Authorization` / `X-Companion-Mobile-Token`），Coil 图像加载同步跨源剥离凭证；彻底取消 `/map/?token=` URL 参数传参，改由安全请求头与同步刷盘的 `HttpOnly` Cookie 认证；拒绝十六进制/八进制/整型伪装公网 IP 并兼容合法下划线局域网主机名。
- **源隔离 WebView 桥接与正式签名护栏**：优先采用 Chromium `WebViewCompat.addWebMessageListener`（`CompanionAndroidChannel`）并严格限制为主框架同源调用，新增「跳转陪伴小屋」与「关闭地图视图」双向桥接；Release Gradle 构建默认拦截静默回退调试签名，并补全备份模块 ProGuard 保留规则。

#### 2. 冷启动可信主机就绪门控、单飞 401 续签与弱网实时通道韧性
- **冷启动可信主机门控与单飞续签**：在 `AuthRepositoryImpl` 中等待持久化可信主机就绪后再发起冷启动请求；`refreshOrRecoverSession(failedSessionToken)` 支持单飞并发去重，在局域网 / Tailscale 切路后始终读取最新 `baseUrl` 重试。
- **令牌保险箱、长连与离线发件箱加固**：`ResilientTokenVault` 在 IO 线程采用同步 `.commit()` 落盘并精准区分永久失效密钥；`CompanionEventsSocket` 忽略信号强度与带宽抖动、拦截过期回调并响应切网重连；离线发件箱清理永久被拒（4xx）条目并保留原始时间戳；`LifeSignalPipeline` 启用 TTL 过期淘汰，局域网 mDNS 发现加锁 `MulticastLock` 并串行化旧版解析调用。

#### 3. Android 14–16 后台定位、Health Connect、全双工语音与 WebView 防 OOM
- **Android 14–16 前台服务安全**：开机恢复 `LocationShareService` 前严格核验 `ACCESS_BACKGROUND_LOCATION` 权限并提供温和通知降级，消除 `ForegroundServiceDidNotStartInTimeException` 崩溃；低功耗传感器与步数写入限频、支持家/公司 Wi-Fi 自动休眠与显著运动唤醒。
- **Health Connect 与跨境坐标精度**：声明静息心率与后台健康读取权限，新增扫描线重叠睡眠去重并将静息心率与 24 小时心率分离；细化深港/珠澳沿海边界顶点与港澳排除多边形，消除约 500m 偏移。
- **全双工语音独立连接与 WebView 防 OOM**：移除 `TogetherSocketClient` 单例限制使通话/同看/共读/导书互不抢占；补全 `AudioFocusRequest`、有线/蓝牙耳机自适应外放路由与兼容 SCO 通道；不再将全部 3D 地图子资源经由堆内存同步拦截，绕过 `.glb`/`.ktx2`/`.wasm`/`.pmtiles` 等大体积 3D/媒体资源并设置 4 MiB 上限，显著降低内存占用。

#### 4. 陪伴地图 `v1.0.0` / CEP v2 生态对齐与 Compose 性能重构
- **地图桥接、共读直达与深浅双色对齐**：打通 `onNavigateToCottage`、`onCloseMapView` 与共读房间邀请链接直达；对齐 `astrbot_plugin_map_companion` `v1.0.0` 纸感深浅双主题 CSS 令牌，并在世界/房间拓扑变更时自动刷新 `/map/api/mobile-bundle?include_bootstrap=1`。
- **CEP v2 生活脉搏与语音动态**：完整保留 `POST /device/life-signals` 规范字段并兼容旧版别名（极简模式下严格剥离应用标识），`POST /moment` 支持语音动态字段（`media_type` / `audio_base64` / `audio_duration_sec` / `transcript`）。
- **Compose 绘制零回写与页面解耦**：消除 `BotanicalGlassSurface` 绘制阶段状态回写并引入引用计数按需录制；将 25 Hz 语音电平隔离至叶子 Canvas 绘制阶段；拆分 `MapStageScreen`、`HomeScreen` 与 `SettingsScreen`（从 2,938 行拆分为 5 个高内聚子模块），显著提升滚动与交互流畅度。

### 升级说明
- 本版本延续与 `v1.0.0-beta.1 ~ beta.5` 相同的签名证书，直接安装 `companion_android-1.0.0-beta.6.apk` 即可无损覆盖升级，完整保留本地手记、纪念日、图标预设与配对状态。

---

## v1.0.0-beta.5 (Build 10004) — 3D 实景地球首屏 Cookie 同步刷盘 × 地图页热更秒生效 × 顶栏定位状态条优雅可折叠

本版本为 `v1.0.0-beta.1 ~ beta.4` 的**同签名无损覆盖升级版**，重点加固实景 3D 地球首屏稳定性、服务端地图更新秒级生效体验以及竖屏地球视口空间利用率：

### 核心升级一览

#### 1. 实景地球首屏 Cookie 同步刷盘 & `/map/` 主文档防陈旧缓存
- **杜绝首屏瓦片 401 竞态**：`RetainedMapWebViewHost` 在写入预热地图会话 Cookie（`mc_map_sid`）后、发起 `WebView.loadUrl` 之前显式调用 `CookieManager.getInstance().flush()`，保障地图引擎独立 Web Worker 发出的第一批瓦片请求稳定携带有效认证 Cookie。
- **服务端地图更新秒级生效，静态与瓦片缓存零受损**：`SafeWebViewResourceInterceptor` 与 `RetainedMapWebViewHost` 仅对 `/map/` 主 HTML 文档附加 `Cache-Control: no-cache` 条件重验与防陈旧缓存头，电脑端地图插件升级后手机重新进入地图即可立刻加载最新页面；带版本参数的 JS/CSS 资源与地图瓦片完整保留原有缓存策略。

#### 2. 实景 3D 地球顶部 GPS 状态条优雅可折叠（额外释放约 40dp 地球视口）
- **更大更纯粹的 3D 地球视口**：进入实景 3D 地球时，原先常驻占满一行的顶部 GPS 状态条默认收折为一颗融入顶栏的紧凑状态药丸（保留定位呼吸状态点、精度/连接摘要与展开箭头），为中小屏手机额外释放约 `40dp` 纵向 3D 地球视野。
- **零重绘弹簧展开与多路径丝滑收起**：轻点顶栏状态药丸即以平滑弹簧动画原地展开完整定位遥测（精度、卫星数、同步时间、Tailscale 状态）与「立即上报定位」按钮（不触发底层 WebGL2 画布重绘）；支持再次点击药丸、轻点地图空白区域、按系统返回键、切换顶栏页签或定位上报完成后自动优雅收起。
- **全尺寸窄屏与无障碍适配**：360dp 窄屏及大字体模式下自动切换顶栏隐私图标紧凑形态，零挤压零截断；切回轻简原生卡片态时保持完整顶部 GPS 状态条直接展示；完整适配浅色/深色主题与屏幕阅读器无障碍描述。

### 升级说明
- 本版本延续与 `v1.0.0-beta.1 ~ beta.4` 相同的签名证书，直接安装 `companion_android-1.0.0-beta.5.apk` 即可无损覆盖升级，完整保留本地手记、纪念日与配对状态。

---

## v1.0.0-beta.4 (Build 10003) — 弱网无感续签 × 中国大陆精准多边形纠偏 × V2 实时状态与幂等动态对齐

本版本为 `v1.0.0-beta.1 ~ beta.3` 的**同签名无损覆盖升级版**，全面对齐最新陪伴小屋移动网关 V2 契约与地理边界精度：

### 核心升级一览

#### 1. 弱网切路无感续签保护（一次性 `retry_nonce`）
- **切网不误吊销整机**：在 `RefreshTokenRequest` 中新增一次性会话级 `retry_nonce` 并随 `device_id` 上送，Wi-Fi ↔ 移动网络切换触发故障转移重试时复用同一次尝试的 `retry_nonce`，精准命中服务端 15 秒单次消费安全宽限窗（严守 RFC 6819 令牌重放吊销语义），告别切网误弹「登录已过期」；下一次独立续签自动签发全新 UUID。

#### 2. 中国大陆精准 67 顶点地理多边形纠偏
- **终结跨境约 500m 误偏**：`CoordinateSystemDetector` 升级为与服务端高精度边界一致的 67 顶点中国大陆轮廓 + 海南轮廓及香港/澳门排除多边形（射线法判定），替代旧版粗略经纬度矩形；北京、上海、深圳、成都、哈尔滨、乌鲁木齐、海口、三亚等大陆及海南城市精准纠偏，香港、澳门、台北、首尔、日本九州/大阪及河内等周边地区保持原坐标零偏移。

#### 3. V2 实时脉搏、桌面微件与幂等动态投递对齐
- **坐标短键与能力协商**：`GeoPoint` 补充 `@JsonNames("lat")` / `@JsonNames("lng")` 短键兼容（向下兼容 `latitude` / `longitude`）；`ServerCapabilityCache.updateFromHealth()` 联合解析 `/health` 返回的 `capabilities` 与 `features` 字段，并支持 `room_available` 状态感知。
- **实时状态推送与无地图优雅降级**：消费节流后的 `/events/ws` `presence_update` 实时推送，同步刷新首页脉搏与 3 款 Jetpack Glance 桌面微件的地图可用态（未安装地图扩展时优雅降级）；WebView 回退 Cookie 名称对齐规范 `mc_map_sid`。
- **动态发布幂等去重**：`POST /moment` 在发送前自动签发 UUID `idempotency_key`，遭遇 `401` 令牌续签重试时沿用同一幂等键防止重复发布，并完整解析 `moment_id` / `delivered_to_chat` / `received_at` 回执。

### 升级说明
- 本版本延续与 `v1.0.0-beta.1 ~ beta.3` 相同的签名证书，直接安装 `companion_android-1.0.0-beta.4.apk` 即可无损覆盖升级，完整保留本地手记、纪念日与配对状态。

---

## v1.0.0-beta.3 (Build 10002) — CI 全绿 × WebView 401 永久自愈 × 零重载竞速漫游 × 流式 `.cspace v2` 胶囊 × 双城天色微件

本版本为 `v1.0.0-beta.1` / `v1.0.0-beta.2` 的同签名无损覆盖升级版，彻底修复全部 CI 迁移与长连单测隐患、消除 Activity 级 WebView 401 锁死与生命周期泄漏，并全面升级 **双端无感共处与零重载漫游、60fps 零瞬移绘本动效、流式分块加密 `.cspace v2` 时光胶囊、服务端与系统权威元数据消费**。

### 核心升级一览

#### 1. 稳定性、鉴权自愈与架构清障
- **WebView 401 滑动窗口自愈 & WS `1006` 续签桥**：`RetainedMapWebViewHost` 401 恢复计数器升级为 60 秒滑动窗口熔断，在页面就绪（`markMapReadyFromJs`）、`forceReload = true` 及静默续签成功后立即归零，彻底杜绝多天常驻后永久 401 锁死；新增 JS 桥 `onAuthExpired()` 配合地图前端 WS `1006` 探测自动无感续签，连续 10 次会话轮换 100% 自愈。
- **会话恢复 `403/404/405` 状态机防假死**：修复 `AuthRepositoryImpl` 在 `/auth/refresh` 遇到 `403`/`404`/`405`（如电脑端撤销配对或网关版本不支持续签）时停留在「网络切换重连中…」的假死问题，现立即切换至「登录已过期，请重新配对」并在设置连接卡展示清晰原因。
- **地图页生命周期与闭包修复**：`MapStageScreen` 修复 `DisposableEffect` 过时定位权限闭包，并在 `onDispose` 完整解绑 Activity 级 `RetainedMapWebViewHost` 回调，彻底杜绝 ViewModel 与 launcher 泄漏；同步补齐 `GamesViewModel.onCleared()` 协程域释放与 `GoldenNavIsland` 单一真相源路由守卫。
- **服务端与 OS 权威元数据消费（全面清理端侧猜词表）**：
  - 游戏目录与结算：全面拆除 `GameCatalogMetadataResolver` 客户端子串词表与 `GameRoomBridge` 中文胜负文案抓取，直接消费服务端权威 `category`/`icon` 与结构化 `outcome`（`win`/`loss`/`draw`），彻底消除 `"go"` 误判 `bingo`/`sushi_go`/`dragon_*`/`gold_*` 等分类错位；
  - 天气与错误码：`CompanionWeather` / `BotanicalAtmosphereCanvas` / 桌面双城天色微件全面优先消费标准 WMO `weather_code`（向下兼容旧后端规范英文枚举）；`NetworkErrorFormatter` / `MomentFallbackPolicy` / `DiagnosticsPureCompanionFilter` 优先消费机器可读 `error_code` 与 `requiresExtensions` 标签；
  - Android 原生元数据优先：`AppActivityClassifier` 优先读取 Android 8+ `ApplicationInfo.category` 并收紧 `qq` 词段边界防误伤；`TravelStateMachine` 优先复用地理围栏 `place_kind` 与高德 POI 编码；`LifeCardRuleRegistry` 优先消费 `Notification.EXTRA_TEMPLATE` / `MessagingStyle` / `Notification.category` / 通知渠道字段。
- **CI 单测与数据迁移加固**：补齐 `MIGRATION_4_5` 幂等索引自愈与迁移测试夹具，`TogetherSocketClient` 入站帧解码升级为 `Dispatchers.IO.limitedParallelism(1)` 严格 FIFO 保序，彻底消除高并发帧乱序竞态。

#### 2. 双端无感共处 & 零重载漫游
- **单程 ETag 聚合包（`/api/mobile-bundle`）**：`GatewayApiClient` 优先通过 `GET /map/api/mobile-bundle` + `If-None-Match`（`304 Not Modified` 零解析命中）单次往返取代原有 3 次串行请求，并对旧版后端自动并发降级兼容。
- **150ms LAN 让步并发竞速换网**：`AuthRepositoryImpl` 新增 `failoverMutex` 并发合并锁与 150ms 局域网优先竞速换网策略（Wi-Fi ↔ 5G 切换迅速切至健康线路，告别 5 秒+ 局域网黑洞卡顿），并打通 `refreshOrRecoverSession` 传输失败自动联动切端点重试。
- **线性马达触感桥 & 桌面「双城天色」微件**：新增 `CompanionAndroidBridge.performHaptic("tick" | "soft" | "arrive")` 系统级触感桥；全面升级 Jetpack Glance `CompanionDualCityWidget`，呈现双城晨曦/晴空/暮色/星夜/细雨/落雪天色分栏、温差/距离徽章、`/api/mobile-bundle?lite=1` 静默刷新与一键直达地图。

#### 3. 统一 4dp 谐波圆角几何体系 & 60fps 绘本级零瞬移动效
- **Botanical 4dp 谐波圆角规范与同心几何**：新增 `BotanicalRadius` 单一圆角真相源并将 `BotanicalShapes` 收口为严格的 `8 / 12 / 16 / 20 / 24 dp` 五阶尺度（`extraSmall` 控件 / `small` 子卡片与分段滑块 / `medium` 面板 / `large` `GlassCard` 默认圆角 / `extraLarge` 弹窗、底部 Sheet 顶角与全 3 套桌面微件外框），全站 41 个页面 468 处手写圆角与全部胶囊全面迁移至 `MaterialTheme.shapes.*` / `CircleShape`（清零全部 `999.dp` 魔法值与碎片化奇数像素），三大 Jetpack Glance 桌面小组件统一 `24dp` 外框与同心嵌套圆角，并内置静态回归契约测试防回归。
- **连续相位累加氛围画布**：重构 `BotanicalAtmosphereCanvas` 为基于 `withFrameNanos` 的连续单调相位累加引擎与边缘羽化淡入淡出，彻底消除原 12 秒周期重启导致的雨雪/云雾/流萤集体瞬移，同步平滑过渡天气与昼夜色彩切换并适配省电模式。

#### 4. 流式 `.cspace v2` 加密时光胶囊
- **流式 ZIP + 64 KiB 分块 AES-256-GCM**：全新 `CSPACE2\0` 流式分块 AEAD 容器彻底告别整包 Base64 内存放大，支持 100 MB 级媒体低峰值堆稳定导出与恢复，同时 100% 向下兼容读取 `v1 (CSPACE01)` 历史备份。
- **原子事务 & 内容寻址去重**：6 组 Room 表写入全程包裹 `database.withTransaction` 原子提交；媒体附件按 SHA-256 内容寻址落盘永不互相覆盖；手记按稳定标识匹配（改标题重导 0 重复），并完整支持导出相册 `content://` URI 媒体。

### 升级说明
- 本版本延续与 `v1.0.0-beta.1` / `v1.0.0-beta.2` 相同的签名证书，直接安装 `companion_android-1.0.0-beta.3.apk` 即可无损覆盖升级。

---

## v1.0.0-beta.2 (Build 10001) — 隐私加固 × 自适应游戏拓展 × 时光胶囊加密备份 × 地图体验升级

本版本为 `v1.0.0-beta.1` 的正式同签名覆盖升级版（可直接无损覆盖安装，保留全部本地手记与配对状态），围绕 **隐私与鉴权底层加固、服务端 V2 7.x 契约对齐、自适应游戏大厅、连接诊断与换网无感续盘、`.cspace` 离线加密时光胶囊备份** 以及 **可选地图扩展体验打磨** 全面升级：

### 核心升级一览

#### 1. 四大隐私、WebView 与鉴权自愈加固
- **健康与定位/听歌开关严格闭环**：关闭健康数据或步数开关后，硬件计步与 Health Connect 立即停采且零上传 `/telemetry`；「仅前台」定位模式杜绝后台/开机/重连静默定位，关闭「正在听什么」后前景活动同步不再间接透出听歌信息。
- **401 鉴权自愈与长连接恢复**：修复手动密钥配对在服务端重启或 `401` 令牌失效后的自动修复链路（一次性扫码登录仍严格不落盘配对密钥），实时事件 WebSocket 遇鉴权过期自动刷新恢复；并清理清单中 4 项冗余历史权限。
- **WebView 同源安全拦截与 1 小时 Cookie 自动续期**：重构内置安全 WebView 资源拦截器，严格仅对可信宿主源站附加鉴权与同步 `Set-Cookie`（自动放行流式端点防阻塞），命中 `401` 时自动静默重新换取地图会话 Cookie。
- **原图相对路径解析与自动重试**：地图灯箱调用原生 `CompanionAndroidBridge.downloadImage` 时，完整支持相对路径自动补全源站、`401` 鉴权刷新后自动重试，以及无后缀画作链接 MIME 精准识别直存相册。

#### 2. 服务端 V2 7.x 契约对齐与自适应 62+ 游戏拓展大厅
- **幂等建房与平滑降级**：全面对齐上游插件 `7.x` 移动端接口契约，所有不确定状态码保留同一 `request_id` 防止重复建房、取消建房保留 30 秒同游戏防抖冷却、再来一局无缝兼容新旧接口，并完整适配标准扩展微内核的此刻与能力协商字段。
- **自适应游戏大厅（`GameFeatureGate`）**：严格遵循零干扰原则——服务端未安装游戏扩展时不展示多余入口；检测到内置及外部游戏扩展后，自动动态发现并智能归类 **62+ 款拓展游戏**（服务端元数据优先 + 中英文关键词补全），支持 `< 2ms` 中文/英文/全拼/拼音首字母秒搜（如 `lrs` → 狼人杀、`wzq` → 五子棋）。
- **对局一键存手记**：在游戏房间内可一键将当前战绩与互动瞬间写入本地「时光」手记草稿（纯本地零额外网络请求），方便随时配图与补充心情。

#### 3. 连接诊断能力雷达与零感换网续盘
- **服务端能力雷达（`DiagnosticsSheet`）**：在「设置 → 小屋连接 → 连接诊断」新增可视化能力雷达，一目了然展示在线网关、实时事件、语音通话、游戏大厅、此刻同步与可选地图 6 大能力就绪状态，并用大白话提示排查步骤。
- **Wi-Fi / 蜂窝 / Tailscale 零感换网续盘**：游玩或浏览地图途中切换网络时，自动探测并切至健康网关端点，无缝重写房间与地图源站并保留路径、访客令牌与锚点，告别掉线重进。

#### 4. `.cspace` 离线加密时光胶囊备份
- **纯本地端到端加密迁移（`TimeCapsuleBackupManager`）**：在保持 `android:allowBackup="false"` 零云端上传隐私红线的前提下，新增由用户自主口令加密的 `.cspace` 时光胶囊导出与导入能力（基于 `PBKDF2` + `AES-256-GCM` AEAD 校验与 GZIP 压缩），完整覆盖手记、纪念日、此刻历史、本地书架、战绩、常用地点及随附图片/语音媒体，支持幂等合并恢复与口令错误/文件篡改精确拦截。

#### 5. 可选地图扩展协同与细节打磨
- **三端零重载即时换肤与丝滑返回栈**：在设置中切换主题或强调色时，已保留的地图 WebView 无需重载即可实时同步外观；同步优化返回栈手势与毛玻璃表面渲染。
- **出行图标与灯箱体验统一**：修正出行计划与地图行程中的骑行图标并补齐骑行选项，无地图扩展的服务端绝不伪造地图可用状态，保持纯净 4-Tab 体验。

### 升级说明
- 本版本与 `v1.0.0-beta.1` 使用同一发布签名证书，Android 用户下载最新 `companion_android-1.0.0-beta.2.apk` 即可直接覆盖升级。

---

## v1.0.0-beta.1 (Build 10000) — 首个公开开源尝鲜版

欢迎来到 **陪伴空间 (`Companion Space`)** 的首个公开开源尝鲜版！本版本基于 Kotlin + Jetpack Compose + Material 3 原生打造，面向自托管 **AstrBot「我会永远陪着你」(`astrbot_plugin_private_companion`)** 用户提供轻量、私密、温润的移动陪伴体验。

### 核心特性一览

#### 1. 纯净陪伴 4-Tab 旗舰架构
- **开箱即用，无需地图插件**：默认提供清爽的 **「陪伴 · 一起 · 时光 · 设置」** 4-Tab 悬浮岛导航；若服务端额外启用了可选的陪伴地图扩展，客户端会自动无缝展现地图与位置能力，并支持在设置中自由切换「自动检测 / 纯净陪伴 / 始终显示」。
- **角色呼吸首页**：动态同步伙伴昵称、头像、心情、语录、实时在线状态与「分享此刻」拍照/语音便签；内置「今日生活默契」卡片（按需开启外卖、取餐码、行程单、居家 Wi-Fi 与耳机/行车静音守护）。

#### 2. 「一起」实时陪伴与「时光」离线手记
- **实时通话与同屏共处**：原生全双工语音/视频通话（回声消除、智能降噪与画中画 PiP）、一起看（Media3 ExoPlayer 伴音智能降音避让）、一起读（本地 `.txt` / `.epub` 导入伴读与划词提问），以及 19 款陪伴小游戏。
- **离线优先时光手记与全站秒搜**：基于 Room 本地持久化，支持心情/标签筛选、本地图片与 `.m4a` 语音备忘、防抖自动草稿、离线入队联网补发、纪念日倒数卡片、此刻回放墙以及零网络依赖的全站即时搜索。

#### 3. 植物学暖纸设计系统与个性化桌面生态
- **Botanical Warm Paper 视觉规范**：浅色暖纸与深翠暗夜双主题严格满足 WCAG AA/AAA 对比度要求，提供 7 套自然强调色板 + 从伙伴头像自动提取动态主题色、硬件毛玻璃效果与细腻线性马达触觉反馈。
- **桌面小组件与多图标定制**：内置 3 套 Jetpack Glance 桌面小组件（`2×2` / `4×2` / `4×4`）、「分享此刻」快捷磁贴，以及 9 套可自由切换的桌面图标预设和「一键将伙伴头像设为桌面图标」。

#### 4. 零门槛扫码配对与隐私安全基线
- **极速配对体验**：全屏 CameraX + ZXing 扫一扫（支持双指缩放、手电筒与相册二维码截图识别）、同局域网 mDNS 自动发现、多端点故障切换与内置一键连接诊断。
- **严苛隐私与安全防护**：100% 自托管直连、零第三方遥测、`AndroidKeyStore` AES-256-GCM 凭证加密、30 天滑动续期、私网明文守卫拦截器、禁用云端备份与换机迁移；定位、通知感知、健康数据与使用统计全部默认关闭，并提供 1 小时隐身与一键清空云端位置。

#### 5. 尝鲜版内置更新检测与轻量构建
- **无缝版本演进**：内置匿名 GitHub Releases SemVer 更新检查器，支持尝鲜版用户无缝检测后续 `beta` / `rc` 及 `v1.0.0` 正式版更新。
- **轻量可复现构建**：支持 `releaseLite` 轻量化打包并关闭第三方依赖信息注入，支持通过 `keystore.properties` 或环境变量注入正式发布签名。

### 尝鲜版说明与反馈
- 本版本为公开尝鲜测试版（`v1.0.0-beta.1`），欢迎在 [GitHub Issues](https://github.com/JosephTian876/companion_android/issues) 反馈适配问题与体验建议。
- 首次配对请参考 [README 零门槛配对指南](README.md#零门槛配对指南仅需-astrbot_plugin_private_companion)，确认服务端已开启 `mobile.enabled` 并直连私网 IP 的 `6322` 端口。
