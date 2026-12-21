# 陪伴空间 (Companion Space)

[![License: MIT](https://img.shields.io/badge/License-MIT-2D6A4F.svg)](LICENSE)
[![Android API 26+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84.svg)](#)
[![Kotlin + Compose](https://img.shields.io/badge/Kotlin-2.0%20%2B%20Jetpack%20Compose-7F52FF.svg)](#)

**陪伴空间 (`com.companion.space`)** 是一款 100% 开源、原生自研的 Android 陪伴客户端（Kotlin + Jetpack Compose + Material 3），直连你自托管的 **AstrBot「我会永远陪着你」(`astrbot_plugin_private_companion`)** 插件，把细腻温暖的日常陪伴装进口袋。

- **零第三方服务器、零遥测追踪**：所有互动与同步仅直连你自己的电脑服务，详见 [隐私说明 (PRIVACY.md)](PRIVACY.md)。
- **开箱即用、无需地图插件**：只需安装上游 `astrbot_plugin_private_companion` 即可享受完整 4-Tab 纯净陪伴体验；可选地图扩展按需自动识别开启。
- **轻巧流畅**：精简发布构建（`releaseLite`）体积极致轻量，支持 Android 8.0+ 全品牌手机与折叠屏。

---

## 核心亮点

### 1. 纯净陪伴 4-Tab 沉浸体验
默认采用清爽舒展的 **「陪伴 · 一起 · 时光 · 设置」** 底部悬浮岛导航，让日常互动专注而温润：

| 标签页 | 核心体验 |
| :--- | :--- |
| **陪伴** | 动态角色呼吸首页（伙伴昵称、头像、心情、语录、在线脉搏）、一键「分享此刻」拍照/语音便签、今日生活默契胶囊（外卖/取餐码/行程/居家 Wi-Fi 守护，均按需开启）、快捷手记入口。 |
| **一起** | 实时语音/视频通话（回声消除 + 智能降噪 + 画中画 PiP）、一起看（Media3 ExoPlayer 智能避让降音）、一起读（导入本地 `.txt`/`.epub` 伴读与划词提问）、自适应游戏大厅（动态发现服务端内置与外部 **62+ 款**可选游戏拓展，支持全拼/首字母秒搜、零感换网续盘与对局一键存手记）。 |
| **时光** | 离线优先的植物暖纸手记本（富文本草稿自动保存、心情/标签筛选、配图与 `.m4a` 语音备忘、离线入队联网同步）、纪念日倒数卡片、此刻回放墙、全站离线秒搜，以及口令加密的 `.cspace` 离线时光胶囊备份与恢复。 |
| **设置** | 4 张清爽分类卡片（小屋连接 / 视觉与感官 / 生活与健康感知 / 隐私与关于）、可视化服务端能力雷达与一键连接诊断、通用后台常驻引导、9 套内置桌面图标 + 一键使用伙伴头像设为图标。 |

> 当你额外部署可选的陪伴地图扩展时，App 也会自动平滑切换为完整 5-Tab 模式（也可在设置中随时切换「自动检测 / 纯净陪伴 / 始终显示」）。

### 2. 植物学暖纸视觉与现代 Android 打磨
- **Botanical Warm Paper 设计系统**：浅色暖纸与深翠暗夜双主题均满足 WCAG AA/AAA 对比度标准；内置 7 套自然色板 + 从伙伴头像自动提取动态主题色，支持跟随系统、手动深浅色与昼夜氛围模式。
- **桌面小组件与快捷入口**：内置 3 套 Jetpack Glance 桌面小组件（`2×2` / `4×2` / `4×4`）、通知栏快捷磁贴（「分享此刻」），以及 9 套可切换桌面图标预设。
- **安全与隐私优先**：`AndroidKeyStore` AES-256-GCM 密库保护凭证、30 天滑动刷新令牌、私网明文守卫拦截器（公网默认强制 HTTPS）、全量禁用云端备份与换机迁移，所有敏感感知权限严格默认关闭。

---

## 零门槛配对指南（仅需 `astrbot_plugin_private_companion`）

你**只需要**在自己的 AstrBot 中安装并启用上游插件 **「我会永远陪着你」(`astrbot_plugin_private_companion`)**，无需额外安装任何地图插件即可完成连接：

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

## 安装 APK 与自编译指南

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

## 更多文档与开源协议

- [发版说明 (RELEASE_NOTES.md)](RELEASE_NOTES.md)
- [隐私承诺与权限说明 (PRIVACY.md)](PRIVACY.md)
- [第三方开源组件声明 (THIRD_PARTY_NOTICES.md)](THIRD_PARTY_NOTICES.md)
- 本项目源代码采用 [MIT License](LICENSE)，第三方库及随附数据的许可见[第三方声明](THIRD_PARTY_NOTICES.md)。欢迎 Star、Issue 与 Pull Request。
