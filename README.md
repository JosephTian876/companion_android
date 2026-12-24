# 🌿 陪伴空间 (Companion Space)

> **把细腻温暖的日常陪伴装进口袋——100% 开源、原生自研的 Android 陪伴客户端。**
>
> [![License: MIT](https://img.shields.io/badge/License-MIT-2D6A4F.svg)](LICENSE)
> [![Android API 26+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84.svg)](#)
> [![Kotlin + Compose](https://img.shields.io/badge/Kotlin-2.0%20%2B%20Jetpack%20Compose-7F52FF.svg)](#)
> [![Zero Telemetry](https://img.shields.io/badge/Privacy-Zero%20Cloud%20%26%20Zero%20Telemetry-1B4332.svg)](PRIVACY.md)

**陪伴空间 (`com.companion.space`)** 基于 Kotlin + Jetpack Compose + Material 3 原生构建，直连你自托管的 **AstrBot「我会永远陪着你」(`astrbot_plugin_private_companion`)** 移动网关，零第三方服务器、零遥测追踪；单插件开箱即享完整日常陪伴，检测到可选的**陪伴地图 / 游戏伴侣 / 记忆伴侣**扩展时自动平滑点亮对应页面与桌面微件。

<p align="center">
  <img src="docs/screenshots/hero-trio-banner.webp" alt="陪伴空间三屏主视觉：陪伴首页与时光手记、独立 107 款暖纸游戏大厅、位置与陪伴地图" width="100%" />
</p>
<p align="center">
  <sub>原生 Jetpack Compose 实机渲染：<b>陪伴首页 + 统一时光手记</b> · <b>107 款植物暖纸独立游戏大厅</b> · <b>Apple 地图风双城陪伴视野</b>（演示画面中的「冬马和纱」与「有所思」均为原创矢量与虚构示例数据）</sub>
</p>

---

## 🖼️ 界面实机画廊

| 🌗 植物暖纸 × 深翠暗夜双主题与同心圆角 | 🃏 13 款日常暖纸翻牌 × 实时对局「存进时光」 |
| :---: | :---: |
| ![浅色暖纸与深翠暗夜双主题对比](docs/screenshots/theme-light-dark.webp) | ![13款原生日常暖纸翻牌与五子棋终局存进时光](docs/screenshots/games-room-and-cards.webp) |
| Botanical Warm Paper 与 Deep Emerald Slate 双主题均达 WCAG AA/AAA 对比度，严格遵循 4dp 谐波同心圆角（`24dp → 20dp → 12dp`） | 13 款零加载原生 Compose 暖纸翻牌直连陪伴互动；94 款实时房间对局结束可一键「🌿 存进时光」写入离线手记 |

| 📮 Android 4×2 拍立得时光明信片桌面微件 | ⚡ 30 秒极速配对 × 全绿服务端能力诊断雷达 |
| :---: | :---: |
| ![Android 4x2 拍立得时光明信片桌面小组件](docs/screenshots/home-postcard-widget.webp) | ![30秒扫码与局域网发现配对及全绿连接诊断雷达](docs/screenshots/connect-and-diagnostics.webp) |
| 独立第 4 套 Jetpack Glance `4×2` 拍立得桌面微件，浅/深双主题自适应、ETag `304` 省电同步并支持一键「寄此刻」 | 扫码 / 相册识别 / 同一 Wi-Fi 自动发现 30 秒连上个人电脑，内置可视化能力雷达与全绿链路诊断面板 |

---

## 🏗️ 系统架构总览

<p align="center">
  <img src="docs/architecture.png" alt="陪伴空间 Android 原生客户端系统架构图" width="100%" />
</p>

> 架构源码见 [`docs/architecture.html`](docs/architecture.html)。客户端采用离线优先 Room 数据库与零信任安全边界，仅直连运行在你个人电脑上的 Companion Mobile Gateway，并按服务端能力雷达无侵入热挂载 AstrBot 陪伴生态。

---

## ✨ 核心亮点

### 1. 自适应悬浮导航岛与核心体验
底部悬浮导航岛根据已安装的生态扩展自动在 **4-Tab（`陪伴 · 一起 · 游戏 · 设置`）** 与 **5-Tab（`陪伴 · 一起 · 游戏 · 位置 · 设置`）** 之间平滑切换（也可在设置中手动调整）：

| 标签页 | 核心体验 |
| :--- | :--- |
| **陪伴** | 动态氛围角色首页（伙伴昵称、头像、心情、小屋日程胶囊、语录与在线脉搏）、**推窗见TA**隔空轻互动条（递热饮 / 轻轻碰TA / 寄此刻，直连私聊余韵）、今日生活动态（正在听的歌 / 健康作息与步数迷雾），以及离线优先的统一 **「时光手记」** 卡片（富文本草稿、照片与 `.m4a` 语音、纪念日倒数、离线自动同步与 `.cspace` 加密时光胶囊）。 |
| **一起** | 全双工流式语音 / 视频通话（FIFO 顺序语音队列、回声消除、智能降噪与画中画 PiP）、一起看（Media3 ExoPlayer 智能避让降音与后台媒体前台服务）、一起读（导入本地 `.txt`/`.epub` 伴读与划词提问）。 |
| **游戏** | 独立底栏入口的 **107 款植物暖纸游戏大厅**（`94 款`实时 WebUI 棋类/策略/派对/街机/推理房间 + `13 款`零加载原生暖纸日常翻牌），支持 **「星穹随机摇一局」**、全拼 / 首字母毫秒秒搜、LAN/Tailscale 零感换网续盘，以及终局一键 **「🌿 存进时光」**。 |
| **位置** | 按需自动开启的 **Apple 地图风格移动陪伴视野**：双城距离与晴雨天光共鸣、推窗见TA氛围小窗、3–5 天连载微剧情弧、电子围栏归途暖灯，以及按需展开的常驻安全 3D 实景地球 WebView（未部署地图插件时自动零干扰隐藏）。 |
| **设置** | 4 张清爽分类卡片（小屋连接 / 视觉与感官 / 生活与健康感知 / 隐私与关于）、**可视化服务端能力雷达与一键连接诊断**、通用后台常驻引导、全站拼音检索，以及 9 套内置桌面图标与一键伙伴头像图标。 |

### 2. 植物学暖纸视觉、桌面微件与零云端隐私铁壁
- **Botanical Warm Paper 设计系统**：浅色暖纸与深翠暗夜双主题均通过 WCAG AA/AAA 对比度校验；内置 7 套自然色板 + 从伙伴头像自动提取动态主题色，全站统一 4dp 谐波同心圆角几何与 60fps 硬件层绘制隔离。
- **4 套 Jetpack Glance 桌面小组件与快捷磁贴**：内置 `2×2` 迷你、`4×2` 双城天色、`4×4` 陪伴仪表盘与独立第 4 套 **`4×2` 拍立得「时光明信片」**（`CompanionPostcardWidgetReceiver`）桌面微件，配合通知栏「分享此刻」快捷磁贴。
- **安全与隐私优先**：`AndroidKeyStore` AES-GCM 硬件密库保护滑动刷新令牌、私网明文守卫与跨源重定向凭证剥离、全量禁用 Android 云端备份与换机迁移，所有定位 / 健康 / 听歌感知权限严格默认关闭，详见 [隐私说明 (PRIVACY.md)](PRIVACY.md)。
- **轻巧流畅**：精简发布构建（`releaseLite`）体积极致轻量，支持 Android 8.0+ 全品牌手机与折叠屏。

---

## ⚡ 零门槛配对指南（仅需 `astrbot_plugin_private_companion`）

你**只需要**在自己的 AstrBot 中安装并启用上游插件 **「我会永远陪着你」(`astrbot_plugin_private_companion`)**，无需额外安装任何地图或游戏插件即可完成连接：

### 第 1 步：在电脑端开启手机连接服务
打开 AstrBot WebUI → 插件管理 → 找到 **「我会永远陪着你」(`astrbot_plugin_private_companion`)** 配置项：

1. 将 **`mobile.enabled`** 设为 **`true`**；
2. 将 **`mobile.host`** 绑定为电脑的**私网 IP**（二选一）：
   - **远程随时连（强烈推荐）**：填写电脑的 **Tailscale / WireGuard 私网 IP**（例如 `100.64.0.1`，即 `100.x.x.x` 段）；
   - **同一 Wi-Fi 局域网连**：填写电脑的 **局域网 IP**（例如 `192.168.1.10`，即 `192.168.x.x` 段）；
   - ⚠️ **切勿填写 `0.0.0.0` 或 `127.0.0.1`**：手机无法通过电脑回环地址访问服务，且绑定 `0.0.0.0` 可能将端口意外暴露至不可信网络；
3. 确认手机连接端口为 **`6322`**（并在电脑系统防火墙放行 TCP `6322` 入站端口）。
   - ⚠️ **请直连 `6322` 端口，不要填成 AstrBot WebUI 的 `6185` 端口！**

### 第 2 步：在手机端一键扫码配对
1. 打开电脑端插件生成的配对二维码页面（或获取一次性配对码）；
2. 在手机上打开 **陪伴空间**，点击 **「扫一扫」** 对准二维码即可自动完成配对（也支持从相册选择二维码截图识别、同一 Wi-Fi 自动发现，或手动填写如 `http://192.168.1.10:6322` 与配对码）。

> 遇到连不上时，可在 App 配对页或「设置 → 小屋连接 → 连接诊断」中一键排查网络、端口与防火墙状态。

---

## 📦 安装 APK 与自编译指南

### 方式一：直接安装 Release APK（推荐普通用户）
1. 前往 [GitHub Releases](https://github.com/JosephTian876/companion_android/releases) 下载最新版本的 `.apk` 安装包（尝鲜版用户后续也可在 App 内「设置 → 关于陪伴空间 → 检查更新」无缝检测新测试版与正式版更新）；
2. 在 Android 手机上允许安装来源后直接安装；
3. 若后续开启通知栏听歌或生活动态感知，按 App 内「后台常驻与系统权限引导」在系统设置中放行即可。

### 方式二：从源码本地自编译
环境要求：**JDK 17+** 与 **Android SDK 36**（Android Gradle Plugin `8.9.1`）。

```bash
# 运行全部单元测试与 Debug Lint 检查
./gradlew :app:testDebugUnitTest :app:lintDebug

# 本地测试自编译与 ReleaseLite Vital Lint（显式启用本地 debug 签名）
./gradlew :app:lintVitalReleaseLite :app:assembleReleaseLite -PallowDebugReleaseSigning=true

# 已配置正式签名密钥（keystore.properties 或环境变量）时编译正式发布版 APK
./gradlew :app:lintVitalReleaseLite :app:assembleReleaseLite
```

Windows PowerShell 示例：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug --no-daemon
.\gradlew.bat :app:lintVitalReleaseLite :app:assembleReleaseLite -PallowDebugReleaseSigning=true --no-daemon
```

输出产物路径：
- 精简发布版 APK：`app/build/outputs/apk/releaseLite/`
- 标准发布版 APK：`app/build/outputs/apk/release/`
- 调试版 APK：`app/build/outputs/apk/debug/app-debug.apk`

#### 正式签名配置与安全护栏
为防止正式发版意外打入调试签名，Release 构建**默认拦截无正式签名配置的任务**；仅在本地验证时可显式传入 `-PallowDebugReleaseSigning=true`。如需使用自己的正式 Keystore 签名，任选以下一种方式（均已被 `.gitignore` 忽略，绝不入库）：

1. 在仓库根目录创建本地 `keystore.properties`：
   ```properties
   storeFile=/path/to/your-release.jks
   storePassword=your_store_password
   keyAlias=your_key_alias
   keyPassword=your_key_password
   ```
2. 或通过环境变量注入：`RELEASE_STORE_FILE`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`。

---

## 📄 更多文档与开源协议

- [发版说明 (RELEASE_NOTES.md)](RELEASE_NOTES.md)
- [隐私承诺与权限说明 (PRIVACY.md)](PRIVACY.md)
- [第三方开源组件声明 (THIRD_PARTY_NOTICES.md)](THIRD_PARTY_NOTICES.md)
- **地图数据署名（Geospatial Data Attributions）**：地图瓦片与地理编码数据源自 **OpenStreetMap & Nominatim**（ODbL 1.0，`© OpenStreetMap contributors`）及 **Esri World Imagery / Street Map**（`Tiles © Esri`），完整声明见[第三方声明](THIRD_PARTY_NOTICES.md)与 App 内「设置 → 关于陪伴空间」。
- 本项目源代码采用 [MIT License](LICENSE)，第三方库及随附数据的许可见[第三方声明](THIRD_PARTY_NOTICES.md)。欢迎 Star、Issue 与 Pull Request。
