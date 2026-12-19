# 贡献指南

先按 [README](README.md#从源码运行) 构建并安装 Debug 版。想了解功能对应的文件，可以从[架构与代码导航](docs/architecture.md)开始。

## 提报问题与提交改动

- Issue 请附上应用版本、Android 版本、设备或模拟器型号、复现步骤、预期和实际结果。AI 相关问题可补充服务商和模型名。截图或日志请先移除 API Key、个人资料和真实对话。
- PR 请说明问题、涉及的用户流程和验证结果。界面改动可以附截图或录屏。涉及数据库或持久化格式时，说明旧版本数据如何读取或迁移。
- 改动保持在同一目的内。提交信息使用中文，格式如「修复：保留重考后的证书状态」。AI 协作要求见 [AGENTS.md](AGENTS.md)。

## 选择测试

在仓库根目录运行以下命令。

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

在专用模拟器或测试设备上运行仪器测试。可以按类选择与变更相关的用例。以下命令运行模型请求与响应的测试。

```sh
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.lifeskill.app.AiGatewayTest
```

去掉类筛选参数可运行整套仪器测试。测试运行器使用 [FixtureApplication](app/src/androidTest/java/com/lifeskill/app/Fixtures.kt) 注入内存数据库和脚本化 AI 响应。迁移测试使用独立的临时数据库。测试无需真实 API Key。

| 改动范围 | 相关测试 |
| --- | --- |
| 技能前置、有效点亮、地图和续学 | `RulesTest`、`SkillMapLayoutTest`、`LessonFlowTest`、`RepositoryTest` |
| 模型接入和结构化回复 | `AiGatewayTest`、`AiProtocolTest`、`RepositoryTest` |
| 教学组件、随堂互动和内置展示课 | `TeachingInteractionsTest`、`LeverExperimentTest`、`TeachingStorageTest`、`TeachingUiTest`、`TeachingGameTest`、`TeachingGameStorageTest`、`TeachingGameUiTest`，扩展步骤见[交互教学](docs/interactive-teaching.md) |
| 考试、挑战和发证 | `TreeAssessmentTest`、`MvpFlowTest` |
| 资料、证书档案和数据库迁移 | `PersonalStorageTest`、`MvpFlowTest` |

Compose 改动按影响范围验证触控、滚动、键盘和系统返回。Room 结构变更时，随提交保留 [导出的 schema](app/schemas/com.lifeskill.app.data.LifeSkillDatabase)，并用旧版本数据库样本验证迁移和数据保留。

## 构建发布包

推荐使用[分阶段工作流](docs/workflow.md)的 `accept`，它调用下方签名入口并生成后续验收记录。脚本依赖 Python 3.11+，已有同名包时不覆盖。

```sh
./scripts/build-release.sh
```

脚本会读取 `app/build.gradle.kts` 的版本号，构建 Release、zipalign、用既有发布证书签名，输出 `release/LifeSkill-<版本>-release.apk`，并打印大小与 SHA-256。证书默认取本机 `~/.android/debug.keystore`（当前发布一直使用该证书以保证覆盖升级）；如需换证书，通过 `RELEASE_KEYSTORE`、`RELEASE_KEY_ALIAS`、`RELEASE_KEYSTORE_PASS` 覆盖，且必须先确认老用户升级路径。

手工流程等价于：`./gradlew :app:assembleRelease` 后用 Android SDK 的 `apksigner sign` 签名，再用 `apksigner verify --verbose --print-certs` 校验并与上一发布包比对证书 SHA-256。发布前须递增 `versionCode`，验证旧包覆盖升级，再把签名包保存为 `release/LifeSkill-<版本>-release.apk`。签名密钥留在本机，不得提交。

首次公开仓库前，确认项目授权范围，核对[第三方声明](THIRD_PARTY_NOTICES.md)，并检查当前提交和 Git 历史中的密钥、签名文件、真实用户数据及仅供内部使用的内容。发布时也检查 README 中的版本和安装入口。

小游戏运行验证需要实际WebView：检查只在放大后启动、真实画布/按钮触控、重开/关闭、语法错误、无限循环超时、网络与HTML注入隔离。模型代码样本使用可公开的教学内容，不将Key写入参数、日志或测试资产。小游戏的胜负不进入正式评估。

## 智能场景批量回放

安装 debug 应用和 androidTest 后，用测试入口导出八个合成课题的实际提示词。此步骤不访问用户数据或模型。

```sh
adb shell am instrument -w -e scenePrompts true -e class com.lifeskill.app.SceneBatchTest#exportPrompts com.lifeskill.app.test/com.lifeskill.app.LifeSkillTestRunner
adb exec-out run-as com.lifeskill.app cat cache/scene-prompts.json > /tmp/scene-prompts.json
```

仅在已授权使用模型时，按数组顺序将 prompt、text 分别作为系统消息、用户消息独立请求。记录模型、参数、失败和补试次数。原始回复按序保存为 JSON 字符串数组，网络失败保留空位。不要把凭据或原始回复提交到仓库。

```sh
adb shell 'run-as com.lifeskill.app sh -c "cat >cache/scene-batch.json"' < /tmp/scene-batch.json
adb shell am instrument -w -e sceneBatch true -e class com.lifeskill.app.SceneBatchTest#evaluateBatch com.lifeskill.app.test/com.lifeskill.app.LifeSkillTestRunner
adb exec-out run-as com.lifeskill.app cat cache/scene-report.json
```

报告顺序与输入相同。分别统计无效回复、未生成场景、预检失败和通过。首轮、补试和同一批次重放分开记录。预检通过后还要检查图形、数值、文字是否共同表达学习目标，并验证关键手势。单个样本可用 InteractiveSceneTest 的 previewGeneratedScene 和 sceneIndex 参数截图。
