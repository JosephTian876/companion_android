# 安全策略 (Security Policy)

感谢你关心 **陪伴空间 (`companion_android`)** 的安全与隐私。

## 支持的版本

- `main` 分支及最新正式发布版本（例如 `v1.2.x`）均会及时跟进安全修复。

## 如何私密报告安全漏洞

如果发现涉及以下方面的潜在安全或隐私问题，请优先通过私密通道联系我们，避免在公开 Issue 中提前披露细节：

- 配对码、一次性二维码、会话/刷新令牌（Token）或鉴权绕过
- 明文传输放行、跨源重定向凭证泄露、WebView 桥接或 Cookie 隔离问题
- 本机密库（`AndroidKeyStore`）、`.cspace` 加密备份或隐私开关边界

👉 **私密上报入口**：[GitHub Private Security Advisory](https://github.com/JosephTian876/companion_android/security/advisories/new)

## 反馈建议

- 上报时附上受影响版本和简明复现步骤即可，注意不要粘贴真实私网 IP、配对码或个人凭据。
- 我们通常会在 **72 小时内** 确认并跟进修复，待新版本发布后再协同公开说明。
