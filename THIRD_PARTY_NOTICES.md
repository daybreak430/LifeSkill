# 第三方依赖与素材声明

下表列出当前主要运行时依赖。依赖版本以 [app/build.gradle.kts](app/build.gradle.kts) 和 Gradle 实际解析结果为准。

| 组件 | 用途 | 许可来源 |
| --- | --- | --- |
| [Three.js 0.160.1](https://www.npmjs.com/package/three/v/0.160.1) | 离线三维绘制，原包 build/three.min.js | [MIT](app/src/main/assets/licenses/three.txt) |
| [D3 7.9.0](https://www.npmjs.com/package/d3/v/7.9.0) | 离线数据绘图，原包 dist/d3.min.js | [ISC](app/src/main/assets/licenses/d3.txt) |
| [CopilotKit OpenIntelligentUI](https://github.com/CopilotKit/OpenIntelligentUI/blob/a8bb8e3df242056ce5990a52c9429bd305fa04d7/apps/app/src/components/generative-ui/open-generative-ui/trip-animator.ts) | 移植动画时钟并改为通用时间轴 | [MIT](app/src/main/assets/licenses/copilotkit-intelligent-ui.txt) |
| [Thesys Open Intelligent UI](https://github.com/thesysdev/open-intelligent-ui/blob/068982d3135664386641faab7f2c31feebb1969f/src/lib/components/map/map-utils.ts) | 移植 partialLine 折线插值 | [MIT](app/src/main/assets/licenses/thesys-intelligent-ui.txt) |
| Kyant Backdrop 1.0.6、Shapes 1.2.0 | 液态玻璃底栏及底层形状支持 | 发布物 POM 标记为 Apache-2.0，仓库保留[许可证副本](app/src/main/assets/licenses/kyant-apache-2.0.txt) |
| commonmark-java、commonmark-ext-gfm-tables 0.32.0 | 教学消息的 Markdown 和表格解析 | BSD-2-Clause，[版权与许可证原文](docs/licenses/commonmark-bsd-2-clause.txt)来自发布 JAR |
| AndroidX Activity、Compose、Material 3、Lifecycle、Room | 界面、状态和本地存储 | 发布物采用 Apache-2.0，具体声明随各 AndroidX 发布物提供 |
| Calvin-LL Reorderable 3.1.0 | Compose 列表与分组的按住拖放排序 | Apache-2.0，[项目仓库](https://github.com/Calvin-LL/Reorderable)与[许可证副本](app/src/main/assets/licenses/reorderable-apache-2.0.txt) |
| PdfBox-Android | 读取 PDF 文字 | [Apache-2.0](https://github.com/TomRoush/PdfBox-Android/blob/master/LICENSE) |
| Kotlin 标准库、kotlinx.coroutines | Kotlin 运行时和协程 | 发布物采用 Apache-2.0，具体声明随发布物提供 |
| Lucide 图标 | 全应用功能图标、课程图标与附件图标 | [Lucide](https://github.com/lucide-icons/lucide/tree/55782beff3a0133df79c417eb68f96e8f19e2404) 的 ISC 与 Feather 衍生图标 MIT 声明，随 APK 保留[许可证副本](app/src/main/assets/licenses/lucide.txt) |

以下命令显示发布版本的直接和传递依赖。

```sh
./gradlew :app:dependencies --configuration releaseRuntimeClasspath
```

分发 APK 前，按实际打包的版本核对并保留适用的版权和许可声明。表中的第三方许可适用于对应组件。LifeSkill 源码及应用名称、应用图标、启动标记、12 款内置头像的授权范围待项目维护者在首次公开前确认。
