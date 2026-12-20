# LifeSkill

LifeSkill 是一款原生 Android 学习应用。你可以按学习方向整理课程，也可以让 AI 根据学习目标和已有基础规划课程。沿课程大纲逐节学习、完成练习，通过结业考试后领取证书。

学习时，AI 可以为当前问题现场绘制交互场景。新场景可用引线标注、渐变材质和自动取景展示对象，也可以沿曲线逐步展示运动方向。球体受光场景可同步展示亮面和面积比例。对标记了节圆的定轴外切双轮，应用会检查相切与转动关系。对标记了图形反馈的滑杆，应用会抽查操作前后图形是否变化。对明确标记的读数，应用会抽查变化趋势和分项总量。在卡片标题栏可以全屏查看，更多菜单提供操作说明、重新开始和结束操作。接入动画播放器的场景可以暂停、单步观察和复位。使用内置三维画布时，可单指旋转、双指缩放。比如拖动需求曲线，直接观察均衡价格和数量变化。采用新主题的场景跟随应用深浅色。支持数值追问的场景可点「问 AI」将当前结果放入可编辑草稿，确认后再发送。新生成的场景先在本机用两份副本分别尝试最多三次操作，发现错误最多自动重做一次。从绘图区起手可拖动图中对象，从卡片说明处滑动课时。点说明右侧的全屏按钮可放大操作，退出后保留当前进度。图示和计算仍需核对。离线示例「贝塞尔曲线」在「交互教学体验 → 图像与综合」末尾。

## 安装

LifeSkill 支持 Android 8.0（API 26）及以上。当前源码版本为 0.32.1，本地签名安装包路径为 `release/LifeSkill-0.32.1-release.apk`。已发布的安装包可在 [GitHub Releases](https://github.com/daybreak430/LifeSkill/releases) 下载，克隆仓库后也可以自行构建 Debug 安装包。

手动管理课程无需模型账户。要使用 AI 功能，在「我的 → 设置 → 模型设置」填入自己的服务商 API Key。自定义服务使用 HTTPS Base URL、模型名和 API Key。详见 [使用指南](docs/user-guide.md)。

「新领域 → 交互教学体验」预置四个可离线操作的学习会话：结构与过程、数据图表、互动练习、图像与综合。同类组件集中在一个会话中，覆盖时间轴、结构图、评分矩阵、漏斗、瀑布图、公式、图表、答题、翻卡、排序及参数实验台。需要探索图中位置、模拟连续变化或做策略选择时，AI 可根据本课内容现场设计交互场景。旧会话中的小游戏、动态实验和图片热点仍可操作。点击实验里的「问 AI」可以把参数带入输入框，检查或修改问题后再发送。若删除了演示课，可回到「新领域」点击「恢复演示课」，无需卸载应用。以后新增同类组件时继续归入现有会话，只有新交互类别才增加课时节点，详见[交互教学与扩展约定](docs/interactive-teaching.md)。

## 从源码运行

用 Android Studio 打开仓库根目录。通过 SDK Manager 安装 Android SDK Platform 37.0、Build-Tools 36.0.0 和 Platform-Tools。使用 Android Studio 内置 JDK 作为 Gradle JDK。当前构建已在 JBR 25.0.3 上验证，源码兼容级别设为 Java 17。Gradle 由仓库中的 Wrapper 提供。

在命令行构建前，将 `ANDROID_HOME` 指向本机 Android SDK，`JAVA_HOME` 指向 Gradle 使用的 JDK，并将 SDK 的 `platform-tools` 加入 `PATH`。连接 Android 设备或启动模拟器后，在仓库根目录运行以下命令。Windows 上用 `gradlew.bat`。

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Debug 构建使用本机调试签名。如果设备已装同包名、不同签名的版本，可用独立模拟器运行，或按[二开指南](docs/customization.md)为 Fork 设置独立应用 ID。

## 验证改动

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug
./gradlew :app:connectedDebugAndroidTest
```

第二条命令需要已连接的测试设备或模拟器。仪器测试使用本地数据库和可控的 AI 响应，无需 API Key。建议使用专门的测试设备或模拟器。构建、选测和提交说明见[贡献指南](CONTRIBUTING.md)。

## 开发文档

- [架构与代码导航](docs/architecture.md)覆盖页面入口、数据流、关键文件和持久化约束。
- [动效语言](docs/motion.md)规定状态变化的时长、曲线与各场景做法，新增动效按此取值。
- [二次开发指南](docs/customization.md)包含模型接入、证书主题、验收规则和 Fork 配置。
- [MVP 技术设计](docs/mvp.md)记录完整业务规则和实现决策。
- [Agent 交接基线](docs/agent-handoff.md)记录当前版本、发布提交、验证证据、已知限制和后续接手步骤。
- [第三方依赖与素材声明](THIRD_PARTY_NOTICES.md)列出主要依赖及其许可来源。

课程、学习进度、聊天记录、个人资料和证书保存在设备上。调用 AI 时，当前任务所需内容会发送给所选模型服务，并使用该服务商账户的额度。内容可能包括对话、课程资料和附件。遇到无法计价的请求时，累计费用和明细仅显示可计价部分的估算，并标明费用缺口。联网查找图片案例时，公共主题关键词会发送给维基共享资源。卸载或清除应用数据会删除本地记录。

开发、覆盖升级和 GitHub 发布命令见[自动化工作流](docs/workflow.md)。
