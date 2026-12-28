# 架构与代码导航

0.29.0 起，AiProtocol 负责新回复准入，TeachingBlockProtocol 保留历史解码。BuiltInTeaching 区分当前安装项和退役原件，ConversationRepository 读取指定内置消息时过滤完全匹配的原件，LibraryRepository 映射未修改的旧目标。普通历史消息不走示例过滤，旧交互状态继续按原 ID 存取。

LifeSkill 是单模块原生 Android 应用。Kotlin 和 Compose 负责客户端，Room 保存本地记录。AI 功能由客户端直接访问用户选择的模型服务。生成式教学工具的程序随原教学快照加密保存。运行时独立于正式判题，旧面板只用于兼容。详见[教学协议](interactive-teaching.md)。本页描述长期结构；当前版本、发布提交、验证证据和临时限制见[Agent 交接基线](agent-handoff.md)。

## 生成式教学工具

0.32.0 在离屏副本内复用 scene-checks.js 的 drawing 采样，验证 SVG 滑杆和播放器单步。VISUAL 对应 -18，沿用单次纠错。采样数据留在子页面中。批量提示导出和原始回复复测只存在于 androidTest，普通用户不会触发批量请求。

0.31.0 将球体受光投影与亮面比例统一在 scene-figure.js。scene-checks.js 在离屏副本读取标记节圆的实际 SVG 变换，scene-runtime.html 负责触发单步和参数采样。ROLLING 错误码 -17 沿用一次纠错流程。未新增课型和快照字段。

0.30.0 在隔离副本内采样滑杆，检查声明的趋势与分项总量。TOTAL 通过固定错误码 -16 进入原有一次纠错流程，宿主不接收计算内容。scene-figure.js 使用 SVG 自带的弧长测量与坐标变换，动画只更新进度和方向，不新增库、课型、安装标记或持久化字段。

0.28.0 的 scene-figure.js 随 scene-sdk.js 一同注入隔离子页面。studio 脚本运行于局部函数作用域，避免与浏览器保留名称冲突。旧版无 studio 标记的脚本仍在原作用域执行。初始化时的变量引用错误以固定分类进入原有一次补试，不传错误正文或网页数据。

0.27.0 由 InteractiveScene 统一负责场景标题栏和菜单，TeachingCard 跳过重复标题。展开说明和切换全屏保留原运行实例。重新开始或结束操作通过会话标识销毁旧实例。新样式在 scene-theme.css 内按 data-scene 属性值限定，不修改历史消息，不改变场景协议字段。

0.26.0 在原有 scene 内增加 SVG 播放器和三维等高线，无新增快照字段或课型。默认开课命中机构运动关键词、未要求静态图且返回 scene 时，ConversationRepository 先检查常见动画入口。具体单步与接触检查在隔离副本内执行。失败沿用一次补试和正文回退。入口检查为启发式，可能漏判自定义动画或误判不相关调用。

0.25.0 起，普通教学请求按当前问题、名称、目标依次匹配绘制建议。客户端不按课题选择模板。TeachingGameWebView 仅从打包资源按代码引用装入 Three.js 或 D3，模型不能指定脚本路径。库在隔离子文档中执行，预检与实际展示共用相同脚本，不增加网络权限、服务或快照字段。SceneKit.space 负责镜头、首帧取景、灯光和触控，具体模型、状态和知识关系仍由场景脚本决定。

参考 [Thesys](https://github.com/thesysdev/open-intelligent-ui) 的基础元素组合与 [CopilotKit](https://github.com/CopilotKit/OpenIntelligentUI) 的隔离执行方式，采用项目自己的协议。无新依赖。0.20.0 的 scene 复用 TeachingTool 快照，附加 SceneMarkup。InteractiveScene 在课时内加载本地 scene-runtime.html，生成的 HTML、CSS 和 JS 只在 sandbox="allow-scripts" 的独立来源子页面解析。父页面只接受子窗口传入的整数高度或失败信号，Compose 等待首帧绘制，退到后台或离开组合时释放页面。场景不获得原生接口或应用数据，仍需防范生成内容的错误信息及资源耗尽。

0.21.0 起，AppContainer 向 ConversationRepository 注入 ScenePreflight.inspect。保存新场景前在主线程创建一次性离屏 WebView，复用正式沙箱，完成、取消或超时均销毁。预运行子页面只传有限状态码和尺寸，仓库用 SceneFailure 区分错误，复用现有一次纠错预算。不会把异常文本、页面内容或试操作回传模型。重做失败保留可用正文，落库仍检查请求和课时版本。

0.22.0 在同一个预运行副本内逐步操作，保留 4.5 秒轮询预算。父页面收到固定的切换信号后将子页面从 320 调至 360 CSS 像素。页面只报告尺寸和检查状态。场景子页面内置 scene-sdk.js。从 CopilotKit 移植动画时钟，从 Thesys 移植路径插值，来源及许可见[第三方声明](../THIRD_PARTY_NOTICES.md)。不加载远程脚本或 React 依赖。

0.23.0 的 InteractiveScene 独立管理 WebView 生命周期。进入全屏后课时保留原高度占位，Dialog 接管同一实例，关闭和系统返回时交还。子页面上报最多 32 个归一化拖动矩形，父页面过滤数值，Android 在高度轮询时一起读取。按下命中后限制父列表拦截，抬手或取消即释放。离屏检查逻辑 scene-checks.js 只加载到预运行副本，不回传反馈文字或计算内容。

0.24.0 的离屏检查在同一个 WebView 内并行加载两个隔离子页面，分别从第一个和最后一个控件开始，浅色、深色各一份。两个页面在相同位置布局，避免下方页面被计时器节流。两份都成功才通过，共享 4.5 秒轮询预算。

正式场景通过 scene-theme.css 的 data-scene 样式接收应用主题。常规轮询只报告是否有数值可读。用户点「问 AI」后父页面请求一次带序号的数值快照，ExperimentQuestion 二次过滤后交给现有追问草稿入口，不持久化操作轨迹，不读取自由文本，不自动发送。数值仍是模型生成代码提供的材料，不赋予指令权限。

简单任务继续使用 tool。工具进入视野后，每次事件由本地 tool-runtime.html 启动一次性 Worker 计算，状态留在受信页面内存。应用只拉取界面节点，GeneratedTool.kt 验证节点并由 Compose 渲染。复用 TeachingGameWebView 的网络、文件和权限限制，未添加原生 JS 接口。程序不接触宿主业务操作。

## 启动与数据流

[MainActivity](../app/src/main/java/com/lifeskill/app/MainActivity.kt) 挂载 Compose。[LifeSkillApplication](../app/src/main/java/com/lifeskill/app/LifeSkillApplication.kt) 的 `AppContainer` 负责创建 Room、加密组件、模型网关和各个仓库。[LifeSkillApp](../app/src/main/java/com/lifeskill/app/ui/LifeSkillApp.kt) 根据路由显示页面和首页底栏。

```text
用户操作 → Compose 页面 → ViewModel → Repository → Room
                                               └→ AiGateway → 模型服务
页面刷新 ← Compose 观察状态 ← ViewModel ← Repository 读取结果
```

- `ui` 渲染页面、转发交互并管理页面状态。持久化操作经仓库执行。
- `model` 定义领域数据和可独立验证的规则，如前置图、有效点亮、考试结果和证书样式。
- `data` 管理 DAO、加密存储和写入事务。模型响应在事务外请求，写入时重新校验本地条件。
- `ai` 管理服务商设置、Chat Completions 请求、提示词和结构化响应校验。

## 从功能找代码

| 功能 | 入口文件 |
| --- | --- |
| 动效语言与统一时长曲线 | [Motion.kt](../app/src/main/java/com/lifeskill/app/ui/Motion.kt)，规则见[动效语言](motion.md) |
| 首页、导航和「学习 / 我的」 | [LifeSkillApp.kt](../app/src/main/java/com/lifeskill/app/ui/LifeSkillApp.kt)、[ViewModels.kt](../app/src/main/java/com/lifeskill/app/ui/ViewModels.kt) |
| 课程、先修关系和课程大纲 | [LibraryRepository.kt](../app/src/main/java/com/lifeskill/app/data/LibraryRepository.kt)、[Library.kt](../app/src/main/java/com/lifeskill/app/model/Library.kt)、[SkillMapLayout.kt](../app/src/main/java/com/lifeskill/app/model/SkillMapLayout.kt)、[SkillTreeScreen.kt](../app/src/main/java/com/lifeskill/app/ui/SkillTreeScreen.kt) |
| AI 生成、草稿确认、课时教学和重学遮罩 | [ConversationRepository.kt](../app/src/main/java/com/lifeskill/app/data/ConversationRepository.kt)、[AiProtocol.kt](../app/src/main/java/com/lifeskill/app/ai/AiProtocol.kt)、[ChatScreen.kt](../app/src/main/java/com/lifeskill/app/ui/ChatScreen.kt)、[RestartLoading.kt](../app/src/main/java/com/lifeskill/app/ui/RestartLoading.kt) |
| 交互教学与内置系列课 | [TeachingBlocks.kt](../app/src/main/java/com/lifeskill/app/model/TeachingBlocks.kt)、[TeachingBlockProtocol.kt](../app/src/main/java/com/lifeskill/app/ai/TeachingBlockProtocol.kt)、[TeachingContent.kt](../app/src/main/java/com/lifeskill/app/ui/TeachingContent.kt)、[TeachingActiveContent.kt](../app/src/main/java/com/lifeskill/app/ui/TeachingActiveContent.kt)、[BuiltInTeaching.kt](../app/src/main/java/com/lifeskill/app/model/BuiltInTeaching.kt) |
| 模型设置和网络请求 | [ModelSettings.kt](../app/src/main/java/com/lifeskill/app/ai/ModelSettings.kt)、[AiGateway.kt](../app/src/main/java/com/lifeskill/app/ai/AiGateway.kt)、[LocalSettings.kt](../app/src/main/java/com/lifeskill/app/data/LocalSettings.kt) |
| AI 用量与费用 | [ModelUsage.kt](../app/src/main/java/com/lifeskill/app/ai/ModelUsage.kt)、[AiUsageRepository.kt](../app/src/main/java/com/lifeskill/app/data/AiUsageRepository.kt) |
| 结业考试和课后复习 | [TreeAssessment.kt](../app/src/main/java/com/lifeskill/app/model/TreeAssessment.kt)、[TreeAssessmentProtocol.kt](../app/src/main/java/com/lifeskill/app/ai/TreeAssessmentProtocol.kt)、[TreeAssessmentRepository.kt](../app/src/main/java/com/lifeskill/app/data/TreeAssessmentRepository.kt)、[ExamScreen.kt](../app/src/main/java/com/lifeskill/app/ui/ExamScreen.kt) |
| 个人资料、学习统计和证书展柜 | [PersonalScreens.kt](../app/src/main/java/com/lifeskill/app/ui/PersonalScreens.kt)、[PersonalViewModel.kt](../app/src/main/java/com/lifeskill/app/ui/PersonalViewModel.kt)、[ProfileRepository.kt](../app/src/main/java/com/lifeskill/app/data/ProfileRepository.kt)、[CertificateRepository.kt](../app/src/main/java/com/lifeskill/app/data/CertificateRepository.kt) |

参数实验台（`experiment`）是通用组件：AI 当场给出 1–4 个参数、1–3 个结果表达式与初始值，应用只用受限求值器算数值，不做物理仿真也没有预置模型分支。纯计算与参数校验见[TeachingExperiments.kt](../app/src/main/java/com/lifeskill/app/model/TeachingExperiments.kt)，原生预览与滑块见[实验台UI](../app/src/main/java/com/lifeskill/app/ui/TeachingExperiments.kt)。可选的布局由 [ExperimentLayout](../app/src/main/java/com/lifeskill/app/model/ExperimentLayout.kt) 描述，控件、指标和曲线只引用本实验的参数与结果。三种联动示例在 [LinkedExperiments](../app/src/main/java/com/lifeskill/app/model/LinkedExperiments.kt)。复用教学图表绘制和单参数事务，派生值与曲线不入库，旧快照无需迁移。长消息转为摘要时保留组件类型与互动记录。

[ExperimentQuestion](../app/src/main/java/com/lifeskill/app/model/ExperimentQuestion.kt) 负责构建可编辑的追问快照，沿用普通聊天的长度、入队、加密和重试机制。原生实验取当前预览值，动态实验由应用单次读取受信页面的数字数组，校验参数个数、范围和步长。页面不向 Worker 暴露 Android 接口。只有用户发送后，仓库才把本轮输入交给 AiProtocol 选择教学提示词。正式练习优先，追问使用精简提示词，不增加路由模型调用。

历史小游戏与动态实验通过 GameSession 在消息和放大层之间移交同一 WebView，自动显示不记打开，首次触摸或放大才记录。动态实验 `simulation` 与小游戏共用 `TeachingGame`、打开记录和运行边界。空参数列表表示无滑块的动态实验，null 表示旧小游戏。实验使用应用内置的 HTML 和 Canvas，`assets/teaching/simulation.js` 负责等比例画布、视角变换和模拟时钟。参数由协议层校验，滑块变化合并后传给 Worker。应用不接受模型提供的整页 HTML。详见[交互教学协议](interactive-teaching.md)。

小游戏的模型与预算在 `model/TeachingGames.kt`，原生启动/销毁和WebView能力限制在 `ui/TeachingGames.kt`，共用画布与Worker运行器在 `assets/teaching/game-runtime.html`。代码不进入原生业务层，不注册JS宿主接口；后台与退出终止运行。

## 修改时需要保留的行为

**课程。** 产品按学习方向、课程、课时组织。存储继续使用 `DIRECTION`、`TREE`、`SKILL` 三级标识。Room v9 为方向增加可空的配色字段，升级时现有方向沿用自动配色。前置关系限制在同一棵树内，须保持无环。新连接需满足相邻逻辑层和分叉限制。有效点亮依赖整条前置链，改动前置后要重新计算进度。地图的视觉换行独立于逻辑层级。

**AI 与本地写入。** 模型生成的课程先作为草稿保存，用户确认后才写入课程库。方向选择框中的课程名和课时总数从草稿解析，取消或关闭不写入课程库。课后练习的题号随消息保存，旧题没有题号时按第 1 题处理。模型判断作答质量，应用校验回复匹配当前题、至少答对两题且最多出三题，并在完成课时的同一事务中复核前置。清空会话或删除归属后，迟到的回复不能重建已删除记录。结业考试由应用核算选择题和总分，模型负责填空判断和反馈。

**用量。** DeepSeek 和 MiniMax 的官方回执转换为统一格式，写入请求用量表。表内保存模型、时间、Token 分项、归属及当次费用估算。Room v6 增加回执总数，兼容仅有总数的回执，旧记录继续按分项求和。先存用量再解析回复正文，避免漏计带回执的补试。联网搜索成功返回结果后保存独立用量记录，汇总时将模型费用与搜索费用相加，并沿用历史搜索记录的单次估算值。网页搜索证据与对应消息一同加密保存，回复重试复用已有结果。课程生成请求先关联草稿，确认添加时在同一事务内转入课程。用量与对话和证书快照分离，删除课程或清空会话后仍可统计支出。

**教学配图。** DeepSeek 图片和网页搜索共用官方入口与用量记录。图片请求使用 text_to_image，只在内存筛选结果。预览只从核实过的 DeepSeek 图片服务域名读取，不带密钥、不跟随跳转，限制为 2 MiB。缺少可用候选时查询维基共享资源，沿用署名和许可筛选。选中图的来源、编号与预览有效期随消息附件元数据加密保存，旧记录按维基共享资源读取。网页图仅在内存缓存，重新打开时可在 7 天内重取，过期后保留原网页链接与文字。维基共享资源图片继续分块加密保存。导出对话只引用来源页。无需修改 Room 表结构。

**数据、加密与迁移。** [LifeSkillDatabase.kt](../app/src/main/java/com/lifeskill/app/data/LifeSkillDatabase.kt) 使用 Room v13，保留 v1 到 v13 的逐版本自动迁移和[导出 schema](../app/schemas/com.lifeskill.app.data.LifeSkillDatabase)。v12 在消息上记录发出时的深度思考选项，旧消息按关闭读取。v13 增加可空的加密教学组件和互动状态，旧消息按无组件读取。[SecretBox.kt](../app/src/main/java/com/lifeskill/app/data/SecretBox.kt) 通过 Android Keystore 加密用户内容和 API Key。索引需要的标识、关系和状态独立保存。系统备份与设备迁移的数据提取已关闭。

**交互教学。** 原生组件由模型的可选 `blocks` 驱动，正文始终作为独立可读的降级内容。纯领域状态转换与仓库事务负责校验选择、预测、固定计算模板和互动反馈，UI 不直接写数据库。随堂组件不能点亮课时或绕过正式练习。内置「交互教学体验」按四类学习任务组织，同类组件共用一个会话和稳定分类 ID，每个组件保留独立安装标记；升级只向对应会话追加缺少的组件，不覆盖编辑或复活删除。分类与分步推演已停用，统一可用性门槛过滤展示、AI输入输出和互动请求；旧快照保留兼容，不迁移删除。变量实验由 `TeachingExperiments.kt` 中的受限求值器与参数校验驱动（AI 定义参数与结果，应用只算数值），UI只管理预览；单字段动作经仓库事务合并并写入已有加密JSON，不新增数据库列。协议、迁移和扩展步骤见[交互教学](interactive-teaching.md)。

演示课程被删除后保持删除状态。用户可在「新领域」主动选择「恢复演示课」；仓库只清除该内置课程自己的安装标记并重建四个分类会话，其他方向、课程、进度、对话和证书不参与删除或覆盖。

**模型设置。** 区分已生效模型、正在编辑的服务商与该服务商加载时的配置。切换前检查输入是否改动，退出前还要检查是否切换了服务商。测试连接不会保存设置。余额只属于当前输入的 DeepSeek 账户。

**附件阅读。** 展开阅读只展示本地已提取的文本，部分提取提示沿用附件的 partial 标记。预览字符数不代表模型收到的文本长度。系统返回先收起阅读面板，再关闭附件预览。

**证书。** 正式证书是领取时冻结的课程名、昵称、头像、主题和领取日期。证书档案独立于课程，删除课程后仍可查看。隐藏只影响展柜展示，销毁则替换档案内容并保留禁止重签的标记。示例证书带展示日期，可隐藏和销毁。课程列表的「已领证书」与已领取证书统计均基于未销毁的正式证书。

**动效。** 时长、曲线与各场景做法统一取 [Motion.kt](../app/src/main/java/com/lifeskill/app/ui/Motion.kt) 的令牌，规格见[动效语言](motion.md)。同一类状态变化只允许一种节奏；换内容、展开区块、全屏浮层的尺寸动画只保留一个主人（`animateContentSize` 或 `SizeTransform`，不叠加）；新动效只动透明度与变换，不触发重新测量。

**考试与资料编辑。** 错题集默认展示最近一次有错题的记录，多轮错题可切换查看全部。未答与答错按实际答案区分。 答题卡和交卷前的首道漏答定位共用当前答案，兼容历史文本题，跳转不提交。资料编辑保留打开时的头像、昵称快照，系统返回和页头返回都按保存时的昵称空白处理规则判断是否需要确认放弃。

**学习路径。** 方向内只将最近学习的课程置顶，其余课程维持已有顺序。列表新增定位必须计入可选的恢复演示课入口。地图底部学习按钮和焦点节点共用同一个可学习课时，优先最近学习项，再按图上行列选取。无可学节点时隐藏按钮，点击节点仍打开详情。课时详情优先显示已完成课时的回顾入口，最近学习且可学的课时显示继续学习，锁定课时不可直接进入教学。AI 老师仅对普通讲解去掉外层卡片，练习、判题和建课保留操作容器。

**首页底栏。** `FloatingHomeTabs.kt` 使用 Backdrop 绘制玻璃，Android 12 及以上采样下方页面并提供模糊和透镜效果，旧系统使用半透明降级样式。标签支持点击和水平拖动，松手按位置吸附，并保留标签无障碍语义与页面各自的滚动状态。

业务细节见 [MVP 技术设计](mvp.md)，扩展步骤见[二次开发指南](customization.md)。

**对话附件。** Room 保存加密的附件元数据和分块原件，附件外键随所属消息删除。预览在本机读取。内置 DeepSeek Flash 和 MiniMax M3.1 Flash 接收缩放后的图片，文档在本机提取有限长度的正文，PDF 使用 PDFBox。新课规划与确认生成复用本轮近期上传的附件，提取或请求预算导致正文不完整时标记为 `partial`。Room v11 为课时增加可空的加密 `sourceNotes`，保存生成时整理的章节与事实要点，供教学和课后练习使用。清空生成对话会删除原附件，课时要点随课程保留，旧课时无此字段时沿用原教学逻辑。

重新学习状态由ChatViewModel在请求排队前标记restarting（含重试），ChatScreen显示独立遮罩模态加载而隐藏消息流中的等待横条。成功/失败统一收敛状态；返回离开页面，不只隐藏工作中的遮罩。所有课程均调用同一tutorPrompt，无创建时间或课程版本门槛。

WebView渲染器异常处理参考[Android官方管理WebView对象](https://developer.android.com/develop/ui/views/layout/webapps/managing-webview)与[WebViewRenderProcessClient](https://developer.android.com/reference/android/webkit/WebViewRenderProcessClient)。Worker隔离与网络/文件/宿主接口限制共同构成此处的运行边界。
