向主仓库提交贡献并请求合入，默认表示认可本项目的 [MIT 开源许可](https://github.com/JosephTian876/companion_android/blob/main/LICENSE)，并按该许可授权贡献。所有采纳的贡献均会保留原始提交记录或标注 `Co-authored-by` 署名；若因方向或质量暂未合入，维护者也会在评论中说明原因。[项目许可](https://github.com/JosephTian876/companion_android/blob/main/LICENSE) · [项目说明](https://github.com/JosephTian876/companion_android/blob/main/README.md) · [开发指引](https://github.com/JosephTian876/companion_android/blob/main/AGENTS.md)

## 背景

<!-- 关联 Issue（如 Fixes #123），并说明真实使用场景、Bug 复现步骤或改动动机。
     较大的新功能、UI 改版或架构调整建议先开 Issue 对齐方向再提交 PR。 -->

## 改动内容

<!-- 描述可观察到的行为变化及受影响模块；单个 PR 请聚焦一个明确主题，避免混入无关格式化或无复现依据的过度防御。 -->

## 验证

- [ ] 已运行 `git diff --check`
- [ ] 已运行单元测试与 Lint（`./gradlew :app:testDebugUnitTest :app:lintDebug`，请附上简要结果）
- [ ] 涉及 UI / 交互改动，已在真机或模拟器实测确认（请附截图/录屏或简述验证路径），或不涉及 UI
- [ ] 涉及依赖、资源或打包流程改动时，已确认 `ReleaseLite` 构建通过且满足 `<= 5.80 MiB` 体积门禁，或不适用

## 兼容与数据

- 本地存储、配置、权限或与 PC 端网关接口的兼容影响：
- 升级、迁移和回退说明（无则填“无”）：

## 隐私与交付

- [ ] 未包含个人服务器地址、配对码、Token、密钥、签名文件（`keystore`）或本机专属路径
- [ ] 依赖、清单和构建配置变更符合仓库流程
- [ ] 已逐行审阅提交的代码并理解其行为（如使用 AI 工具辅助编写，已自行核验并跑通测试）

## 审阅备注

<!-- 说明需要重点审阅的设计决策、边界条件、已知限制或暂未覆盖的测试。 -->
