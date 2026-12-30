# AGENTS.md — 陪伴空间 (`companion_android`) 开发协作指引

欢迎人类贡献者与 AI 编程助手参与本项目。这里汇总了常用验证命令、测试建议与基础约定，帮助改动顺畅合入。

## 常用验证命令

- **环境**：JDK 17+、Android SDK 36（AGP `8.9.1`）、Python 3（仅标准库）。
- **空白与隐私检查**：
  ```bash
  git diff --check
  python3 scripts/check_tracked_privacy.py --selftest && python3 scripts/check_tracked_privacy.py
  ```
  *(Windows PowerShell 5.1 请使用 `;` 分隔命令。)*
- **单元测试与 Debug Lint**：
  ```bash
  ./gradlew :app:testDebugUnitTest :app:lintDebug --no-daemon
  ```
- **ReleaseLite 关键检查与体积门禁**（涉及依赖、资源、R8 或打包改动时）：
  ```bash
  ./gradlew :app:lintVitalReleaseLite :app:assembleReleaseLite -PallowDebugReleaseSigning=true --no-daemon
  ```
  产物 `app-releaseLite.apk` 需满足 `<= 5.80 MiB`（`6,081,740` bytes），并保留 `okhttp3/internal/publicsuffix/NOTICE`。

## 测试建议（按风险写测试）

- **修 Bug**：补 1 个精准回归测试，复现问题并验证修复。
- **新功能**：补 ≤ 3 个聚焦核心行为的测试即可，不必堆砌无意义的纯 mock。
- **高风险模块**（鉴权/网络边界、`.cspace` 加密备份、Room 迁移）：不受数量限制，欢迎充分覆盖。
- 请保持既有测试有效，勿为通过 CI 跳过或削弱已有断言。

## 基础约定

- **单 APK 架构**：不拆分 `productFlavors`；修改 `app/build.gradle.kts` 的 `versionName` 时请同步更新 `RELEASE_NOTES.md` 顶节。
- **依赖与协议**：避免引入 GPL / AGPL 强传染性依赖；新增非测试依赖请同步登记到 `THIRD_PARTY_NOTICES.md`（由 `ThirdPartyNoticesSyncTest` 检查）。
- **隐私与整洁**：请勿提交真实局域网/Tailscale IP、配对码、Token、签名文件（`*.keystore`/`*.jks`/`keystore.properties`）、本机绝对路径、`*_SUMMARY.md`/`REPORT.md` 或无关的全文件格式化。
