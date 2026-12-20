package com.lifeskill.app.model

import kotlin.math.roundToInt

// 工具源码随消息快照保存，运行中的输入和临时值不写入对话。
data class TeachingTool(
    override val id: String, override val title: String, val goal: String, val code: String,
    val scene: SceneMarkup? = null,
) : TeachingBlock

data class SceneMarkup(val html: String, val css: String)

internal enum class SceneFailure(val reason: String) {
    VISUAL("滑杆没有改变指定图形。data-visual 应指向可见的 svg 或 g 的 id，input 时同步改变主体形状、位置或颜色，不能只更新文字"),
    ROLLING("data-roll 只能写在 circle 上，不能放在 g 上。定轴外切圆必须有稳定且唯一的 id，同组两个圆相切，节圆随轮组同步旋转，单步小于半圈，角位移方向相反且半径乘角位移的绝对值相等"),
    TOTAL("分项之和与约定总量不符。data-total 容器只放参与求和的纯数字 output，检查初值、边界与舍入，确保最后一项补足余量"),
    CONTACT("同组 data-contact 必须标在两个相接的 SVG 实体上，调整参数和单步后依然要相接，请重算中心距"),
    MOTION("机构动画缺失或单步图形不变。用 SceneKit.player(svg,p=>绘图(p),8000)，让 p 实际改变图形位置或旋转角度"),
    EFFECT("滑杆与结果关系错误。让主滑杆用 input 同步更新实际计算出的因变量，若结果是颜色或波形等图形变化，改用 data-visual 指向 SVG 的 id 并去掉 data-effect 和 data-trend。禁止回显滑杆原值。data-effect 必须等于纯数字 output 的 id。核对最小值、中间和最大值，非单调关系省略 data-trend，正数比值 A÷B 随 A 增大为 up，随 B 增大为 down，不能把比值和它的倒数混用"),
    GRAPHICS("设备不支持三维渲染，改用二维 SVG 示意并保留交互"),
    UNAVAILABLE("运行环境不可用"),
    REFERENCE("变量尚未初始化或未定义。把变量、函数声明放在前面，最后用 SceneKit.ready 初始化，首次绘制只读回调形参"),
    INITIALIZATION("初始化或异步执行异常，检查元素引用和 API"),
    SYNTAX("JavaScript 语法错误"),
    EMPTY("没有可见的初始内容"),
    OVERFLOW("窄屏横向溢出"),
    HEIGHT("内容高度异常"),
    INTERACTION("连续操作时执行异常，请检查状态更新和事件回调"),
    CLIPPED("可操作控件被容器裁切或移出画面"),
    LABEL("图中文字严重重叠或被裁掉，请调整标签位置和留白"),
    FEEDBACK("操作没有更新指定的反馈区域，请核对目标 ID 和事件绑定"),
    CALCULATION("显示的计算结果不正确或不是有限数，请核对算式和边界值"),
    TIMEOUT("预运行超时或中断"),
}

sealed interface TeachingBlock {
    val id: String
    val title: String
}

// 暂停的组件仍保留旧快照编解码，避免升级改写用户记录；展示、模型输入输出和交互统一使用此门槛。
internal val TeachingBlock.isAvailable: Boolean
    get() = this !is TeachingClassification && this !is TeachingStepTrace && this !is TeachingQuadrant &&
        this !is TeachingComparison && this !is TeachingFlow && this !is TeachingRange

// 纯展示块没有互动状态，工具栏不提供重置，也不需要放大。
internal val TeachingBlock.isStaticVisual: Boolean
    get() = this is TeachingFigure || this is TeachingMatrix || this is TeachingRange ||
        this is TeachingFunnel || this is TeachingFormula

// 面板只描述同一条消息内的排列，子项仍按原 id 保存交互状态。
data class TeachingPanel(
    override val id: String, override val title: String, val rows: List<List<String>>,
) : TeachingBlock

data class TeachingText(override val id: String, override val title: String, val text: String) : TeachingBlock
data class TimelineEvent(val id: String, val date: String, val title: String, val detail: String)
data class TeachingTimeline(
    override val id: String, override val title: String, val events: List<TimelineEvent>,
) : TeachingBlock
data class TeachingFlow(
    override val id: String, override val title: String, val diagram: String, val details: Map<String, String>,
) : TeachingBlock {
    internal val flow: LessonFlow? get() = LessonFlow.parse(diagram, mermaidFence = true)
}
data class ComparisonDimension(val id: String, val title: String, val values: List<String>)
enum class ComparisonPalette { BLUE_AMBER, VIOLET_TEAL, ROSE_SAGE }

data class TeachingComparison(
    override val id: String, override val title: String, val columns: List<String>, val dimensions: List<ComparisonDimension>,
    val palette: ComparisonPalette = ComparisonPalette.BLUE_AMBER,
) : TeachingBlock

/** 结构图的语义色只用于区分类别，不承载对错。 */
enum class FigureTone { BLUE, AMBER, ROSE, TEAL }

/**
 * 结构图的节点：标题必填，数字、限定说明和要点都可选。
 * 列数由所在行决定，节点不绑定固定版式，同一套字段可以拼出层级、并列和带数字的面板。
 */
data class FigureItem(
    val title: String,
    val value: String? = null,
    val note: String? = null,
    val items: List<String> = emptyList(),
    val tone: FigureTone? = null,
)

/** 行只有两种：一排并列节点，或一句关系说明。关系说明不画箭头，避免和流程图混淆。 */
sealed interface FigureRow {
    data class Nodes(val items: List<FigureItem>) : FigureRow
    data class Relation(val text: String) : FigureRow
}

data class TeachingFigure(
    override val id: String, override val title: String,
    val rows: List<FigureRow>, val caption: String? = null,
) : TeachingBlock

/** 热力矩阵：行×列的分数网格。分数只表示高低，颜色不承载对错。 */
data class TeachingMatrix(
    override val id: String, override val title: String,
    val rows: List<String>, val columns: List<String>, val values: List<List<Double>>,
    val caption: String? = null,
) : TeachingBlock

/** 区间条：一个值落在某段范围内的位置，用于预估、置信度和风险档位。 */
data class TeachingRange(
    override val id: String, override val title: String,
    val label: String, val minimum: Double, val maximum: Double,
    val low: Double, val high: Double, val value: Double? = null,
    val unit: String = "", val caption: String? = null,
) : TeachingBlock

enum class FunnelMode { FUNNEL, PYRAMID }
data class FunnelStage(val label: String, val value: String? = null, val ratio: Int)

/** 漏斗强调逐级流失，金字塔强调层级依赖，靠 mode 区分而不用两个组件。 */
data class TeachingFunnel(
    override val id: String, override val title: String,
    val mode: FunnelMode, val stages: List<FunnelStage>, val caption: String? = null,
) : TeachingBlock

/** 公式只接受受限记号，由应用排版；不执行任何表达式。 */
data class TeachingFormula(
    override val id: String, override val title: String,
    val lines: List<String>, val caption: String? = null,
) : TeachingBlock

data class QuadrantPoint(
    val id: String, val label: String, val x: Double, val y: Double, val detail: String? = null,
)

/** 四象限：坐标定位而非打分，x、y 都是 0–100；四个象限名按左上、右上、左下、右下排列。 */
data class TeachingQuadrant(
    override val id: String, override val title: String,
    val xLabel: String, val yLabel: String, val quadrants: List<String>,
    val points: List<QuadrantPoint>, val caption: String? = null,
) : TeachingBlock
enum class TeachingChartStyle { LINE, BAR, AREA, SCATTER, WATERFALL }
enum class TeachingChartMode { DATA, LINEAR_DEMAND }
// 散点图用 x 表示自变量；折线、柱状和面积图省略 x，横轴按顺序排列。
// total=true 的柱表示首尾合计，其余为增减量；只有瀑布图使用这个标记。
data class TeachingPoint(val label: String, val value: Double, val x: Double? = null, val total: Boolean = false)
data class TeachingQuestion(
    val question: String, val options: List<String>, val answer: Int, val explanation: String, val hint: String,
    // 提示阶梯：由浅入深，最多三级。旧快照只有单个 hint，读取时回退为一级，避免升级后丢提示。
    val hints: List<String> = emptyList(),
) {
    val hintLevels: List<String>
        get() = hints.ifEmpty { if (hint.isBlank()) emptyList() else listOf(hint) }
}
data class TeachingChart(
    override val id: String, override val title: String, val xLabel: String, val yLabel: String,
    val points: List<TeachingPoint> = emptyList(), val mode: TeachingChartMode = TeachingChartMode.DATA,
    val prediction: TeachingQuestion? = null,
    val quantityUnit: String = "单位",
    val style: TeachingChartStyle = TeachingChartStyle.LINE,
) : TeachingBlock {
    // 模板只允许应用实现并验证过的函数，不接收模型返回的表达式或可执行代码。
    fun demandAt(price: Double): Double = (120.0 - 10.0 * price.coerceIn(2.0, 10.0)).coerceAtLeast(0.0)
}
data class TeachingQuiz(
    override val id: String, override val title: String, val question: TeachingQuestion,
) : TeachingBlock

data class TeachingFlipCard(
    override val id: String, override val title: String, val prompt: String, val answer: String, val hint: String,
    val hints: List<String> = emptyList(),
) : TeachingBlock {
    val hintLevels: List<String>
        get() = hints.ifEmpty { if (hint.isBlank()) emptyList() else listOf(hint) }
}

data class TeachingSortItem(val id: String, val text: String)
data class TeachingSorting(
    override val id: String, override val title: String, val prompt: String, val items: List<TeachingSortItem>,
    val correctOrder: List<String>, val hint: String, val explanation: String,
) : TeachingBlock

data class ClassificationCategory(val id: String, val title: String)
data class ClassificationItem(
    val id: String, val text: String, val categoryId: String, val explanation: String,
)
data class TeachingClassification(
    override val id: String, override val title: String, val prompt: String,
    val categories: List<ClassificationCategory>, val items: List<ClassificationItem>,
    val hint: String, val explanation: String,
) : TeachingBlock

enum class TeachingHotspotImage { PLANT_CELL }
data class ImageHotspot(
    val id: String, val label: String, val horizontalPercent: Double, val verticalPercent: Double, val detail: String,
)
data class TeachingHotspot(
    override val id: String, override val title: String, val prompt: String,
    val image: TeachingHotspotImage, val hotspots: List<ImageHotspot>, val hint: String,
) : TeachingBlock

data class TeachingTraceStep(
    val id: String, val title: String, val checkpoint: TeachingQuestion, val result: String,
)
data class TeachingStepTrace(
    override val id: String, override val title: String, val introduction: String,
    val steps: List<TeachingTraceStep>, val summary: String,
) : TeachingBlock

data class TeachingState(
    val selection: String? = null, val value: Double? = null, val submitted: Boolean = false,
    val attempts: Int = 0, val prediction: Int? = null, val revealed: Boolean = false,
    val order: List<String> = emptyList(), val placements: Map<String, String> = emptyMap(), val step: Int = 0,
    // 参数实验台的当前参数；旧记录只在协议层映射，不在这里保留旧字段。
    val experiment: ExperimentValues? = null,
    val gameOpened: Boolean = false,
    // 已展开的提示层级：0 表示只用第 1 条，1 表示已看到第 2 条，以此类推。
    val hintLevel: Int = 0,
    // 四象限拖动后的坐标，键是点 id，值是 [x, y]；未拖动时为空，显示模型给的位置。
    val positions: Map<String, List<Double>> = emptyMap(),
)

sealed interface TeachingAction {
    data class Select(val key: String) : TeachingAction
    data class SetValue(val value: Double) : TeachingAction
    data class SetExperimentValue(val parameter: String, val value: Double) : TeachingAction
    data class Place(val key: String, val x: Double, val y: Double) : TeachingAction
    data class Predict(val index: Int) : TeachingAction
    data class Move(val key: String, val toIndex: Int) : TeachingAction
    data class Classify(val key: String, val category: String) : TeachingAction
    data object OpenGame : TeachingAction
    data object Flip : TeachingAction
    data object Advance : TeachingAction
    data object Reveal : TeachingAction
    /** 再展开一级提示，不直接给出答案。 */
    data object Hint : TeachingAction
    data object Submit : TeachingAction
    data object Reset : TeachingAction
}

internal object TeachingInteractions {
    fun apply(block: TeachingBlock, previous: TeachingState, action: TeachingAction): TeachingState = when (action) {
        TeachingAction.Reset -> TeachingState()
        TeachingAction.OpenGame -> {
            if (block !is TeachingGame) invalid()
            previous.copy(gameOpened = true)
        }
        is TeachingAction.Place -> {
            if (block !is TeachingQuadrant) invalid()
            if (block.points.none { it.id == action.key }) invalid()
            if (action.x !in 0.0..100.0 || action.y !in 0.0..100.0) invalid()
            previous.copy(positions = previous.positions + (action.key to listOf(action.x, action.y)))
        }
        is TeachingAction.Select -> {
            val quizCorrect = block is TeachingQuiz && previous.submitted &&
                previous.selection?.toIntOrNull() == block.question.answer
            val traceCorrect = block is TeachingStepTrace && previous.currentStepCorrect(block)
            val valid = when (block) {
                is TeachingTimeline -> block.events.any { it.id == action.key }
                is TeachingFlow -> action.key in block.details
                is TeachingComparison -> block.dimensions.any { it.id == action.key }
                is TeachingChart -> block.mode == TeachingChartMode.DATA && action.key.toIntOrNull() in block.points.indices
                is TeachingQuiz -> action.key.toIntOrNull() in block.question.options.indices && !previous.revealed
                is TeachingStepTrace -> {
                    val checkpoint = block.steps.getOrNull(previous.step)?.checkpoint
                    val index = action.key.toIntOrNull()
                    checkpoint != null && index != null && index in checkpoint.options.indices &&
                        !previous.revealed
                }
                is TeachingHotspot -> block.hotspots.any { it.id == action.key }
                is TeachingTool, is TeachingPanel, is TeachingText, is TeachingFlipCard, is TeachingSorting, is TeachingClassification, is TeachingExperiment,
                is TeachingGame, is TeachingFigure, is TeachingMatrix, is TeachingRange, is TeachingFunnel, is TeachingFormula,
                is TeachingQuadrant,
                -> false
            }
            if (!valid) invalid()
            when {
                quizCorrect -> previous
                traceCorrect && action.key == previous.selection -> previous
                else -> previous.copy(selection = action.key, submitted = false)
            }
        }
        is TeachingAction.SetValue -> {
            if (block !is TeachingChart || block.mode != TeachingChartMode.LINEAR_DEMAND ||
                !action.value.isFinite() || action.value !in 2.0..10.0 || block.prediction != null && !previous.revealed
            ) invalid()
            previous.copy(value = action.value.roundToInt().toDouble())
        }
        is TeachingAction.SetExperimentValue -> {
            if (block !is TeachingExperiment) invalid()
            // 提交值必须落在模型登记的取值与步长上；预览阶段的吸附不代替这里的校验。
            val parameter = block.parameters.firstOrNull { it.id == action.parameter } ?: invalid()
            if (!parameter.isValid(action.value)) invalid()
            // 单个参数在仓库事务内合并，避免快速调整不同滑块时旧快照覆盖刚保存的其他参数。
            val current = previous.experiment ?: block.initial
            previous.copy(experiment = ExperimentMath.update(current, block.parameters, action.parameter, action.value))
        }
        is TeachingAction.Predict -> {
            if (block !is TeachingChart || block.prediction == null || action.index !in block.prediction.options.indices ||
                previous.revealed
            ) invalid()
            previous.copy(prediction = action.index)
        }
        is TeachingAction.Move -> {
            if (block !is TeachingSorting || previous.revealed || previous.sortComplete(block)) invalid()
            val order = previous.sortOrder(block)
            val from = order.indexOf(action.key)
            if (from < 0 || action.toIndex !in order.indices) invalid()
            previous.copy(order = order.toMutableList().apply {
                add(action.toIndex, removeAt(from))
            }, submitted = false)
        }
        is TeachingAction.Classify -> {
            if (block !is TeachingClassification || block.items.none { it.id == action.key } ||
                block.categories.none { it.id == action.category }
            ) invalid()
            if (previous.placements[action.key] == action.category) return previous
            // 改选会退出完整答案视图，并恢复本次分类提交能力。
            previous.copy(
                placements = previous.placements.filterValues { category ->
                    block.categories.any { it.id == category }
                } + (action.key to action.category),
                submitted = false,
                revealed = false,
            )
        }
        TeachingAction.Flip -> {
            if (block !is TeachingFlipCard) invalid()
            previous.copy(selection = if (previous.selection == "back") null else "back", submitted = false)
        }
        TeachingAction.Advance -> {
            if (block !is TeachingStepTrace || previous.revealed || previous.step !in block.steps.indices ||
                !previous.currentStepCorrect(block) || previous.step >= block.steps.lastIndex
            ) invalid()
            previous.copy(selection = null, submitted = false, step = previous.step + 1)
        }
        TeachingAction.Hint -> {
            val levels = when (block) {
                is TeachingQuiz -> block.question.hintLevels
                is TeachingFlipCard -> block.hintLevels
                else -> emptyList()
            }
            // 提示只能逐级展开；已看完整答案或没有下一级时拒绝，避免重复点击把层级推高。
            if (previous.revealed || previous.hintLevel >= levels.lastIndex) invalid()
            previous.copy(hintLevel = previous.hintLevel + 1)
        }
        TeachingAction.Reveal -> {
            val valid = when (block) {
                is TeachingChart -> block.prediction != null && previous.prediction in block.prediction.options.indices
                is TeachingQuiz -> previous.submitted && previous.selection?.toIntOrNull() != block.question.answer
                is TeachingSorting -> previous.submitted && !previous.sortComplete(block)
                is TeachingClassification -> previous.submitted && !previous.classificationComplete(block)
                is TeachingStepTrace -> previous.submitted && !previous.currentStepCorrect(block)
                is TeachingHotspot -> true
                is TeachingTool, is TeachingPanel, is TeachingText, is TeachingTimeline, is TeachingFlow, is TeachingComparison, is TeachingFlipCard,
                is TeachingExperiment, is TeachingGame, is TeachingFigure, is TeachingMatrix, is TeachingRange,
                is TeachingFunnel, is TeachingFormula, is TeachingQuadrant,
                -> false
            }
            if (!valid) invalid()
            previous.copy(revealed = true)
        }
        TeachingAction.Submit -> {
            val valid = when (block) {
                is TeachingQuiz -> previous.selection?.toIntOrNull() in block.question.options.indices && !previous.revealed
                is TeachingSorting -> !previous.revealed
                is TeachingClassification -> !previous.revealed && block.items.all { previous.placements[it.id] != null }
                is TeachingStepTrace -> {
                    val checkpoint = block.steps.getOrNull(previous.step)?.checkpoint
                    checkpoint != null && !previous.revealed &&
                        previous.selection?.toIntOrNull() in checkpoint.options.indices
                }
                else -> false
            }
            if (!valid) invalid()
            // 重复点击提交不增加次数；更换顺序、分类或答案后才进入下一次尝试。
            if (previous.submitted) previous else previous.copy(
                submitted = true, attempts = (previous.attempts + 1).coerceAtMost(1_000),
            )
        }
    }

    private fun invalid(): Nothing = throw RuleViolation("这个互动操作已失效，请重新打开课时。")
}

internal fun TeachingState.sortOrder(block: TeachingSorting): List<String> {
    val validIds = block.items.map(TeachingSortItem::id).toSet()
    return order.distinct().filter(validIds::contains) +
        block.items.map(TeachingSortItem::id).filterNot(order::contains)
}

internal fun TeachingState.sortComplete(block: TeachingSorting): Boolean =
    submitted && sortOrder(block) == block.correctOrder

internal fun TeachingState.classificationComplete(block: TeachingClassification): Boolean =
    submitted && block.items.all { placements[it.id] == it.categoryId }

internal fun TeachingState.currentStepCorrect(block: TeachingStepTrace): Boolean {
    val checkpoint = block.steps.getOrNull(step)?.checkpoint ?: return false
    return submitted && selection?.toIntOrNull() == checkpoint.answer
}

internal fun TeachingBlock.markdown(): String = buildString {
    appendLine("### $title")
    when (val block = this@markdown) {
        is TeachingTool -> append(block.goal)
        is TeachingPanel -> Unit
        is TeachingText -> append(block.text)
        is TeachingTimeline -> block.events.forEach { appendLine("- ${it.date} · ${it.title}：${it.detail}") }
        is TeachingFlow -> {
            appendLine("```mermaid\n${block.diagram}\n```")
            block.details.forEach { (id, detail) -> appendLine("- ${block.flow?.labels?.get(id) ?: id}：$detail") }
        }
        is TeachingComparison -> block.dimensions.forEach { dimension ->
            appendLine("**${dimension.title}**")
            block.columns.zip(dimension.values).forEach { (column, value) -> appendLine("- $column：$value") }
        }
        is TeachingFigure -> {
            block.rows.forEach { row ->
                when (row) {
                    is FigureRow.Nodes -> appendLine(row.items.joinToString(" ｜ ") { item ->
                        listOfNotNull(item.title, item.value, item.note).joinToString("：")
                    })
                    is FigureRow.Relation -> appendLine("（${row.text}）")
                }
            }
            block.caption?.let { appendLine(it) }
        }
        is TeachingMatrix -> {
            appendLine("｜ " + block.columns.joinToString(" ｜ "))
            block.rows.forEachIndexed { index, row ->
                appendLine("$row ｜ " + block.values.getOrNull(index).orEmpty().joinToString(" ｜ ") { score ->
                    if (score == score.toLong().toDouble()) score.toLong().toString()
                    else String.format(java.util.Locale.ROOT, "%.1f", score)
                })
            }
            block.caption?.let { appendLine(it) }
        }
        is TeachingRange -> {
            appendLine("${block.label}：${block.low}–${block.high}${block.unit}")
            block.value?.let { appendLine("当前 ${it}${block.unit}，范围 ${block.minimum}–${block.maximum}${block.unit}") }
            block.caption?.let { appendLine(it) }
        }
        is TeachingFunnel -> {
            block.stages.forEach { stage ->
                appendLine("- ${stage.label}${stage.value?.let { "：$it" }.orEmpty()}（${stage.ratio}%）")
            }
            block.caption?.let { appendLine(it) }
        }
        is TeachingFormula -> {
            block.lines.forEach { line -> appendLine("公式：$line") }
            block.caption?.let { appendLine(it) }
        }
        is TeachingQuadrant -> {
            appendLine("横轴：${block.xLabel}；纵轴：${block.yLabel}")
            block.quadrants.chunked(2).forEachIndexed { row, labels ->
                appendLine(labels.joinToString(" ｜ "))
            }
            block.points.forEach { point -> appendLine("- ${point.label}（${point.x}, ${point.y}）${point.detail?.let { "：$it" }.orEmpty()}") }
            block.caption?.let { appendLine(it) }
        }
        is TeachingChart -> if (block.mode == TeachingChartMode.LINEAR_DEMAND) {
            appendLine("教学模型：Q = 120 − 10P，价格 P 为 2–10 元，需求量 Q 的单位为${block.quantityUnit}，其他条件不变。")
        } else block.points.forEach { appendLine("- ${it.label}：${it.value}（${block.yLabel}）") }
        is TeachingGame -> {
            appendLine(block.goal)
            appendLine(if (block.isSimulation) "操作：${block.instructions}" else "玩法：${block.instructions}")
            appendLine(if (block.isSimulation) "可在对话内操作，不计正式评估。" else "可在对话内游玩；小游戏反馈不计正式评估。")
        }
        is TeachingExperiment -> {
            appendLine(block.prompt)
            appendLine("参数由拖动调整，结果按组件给出的算式在本地计算，不生成代码。")
            appendLine("初始状态：${ExperimentMath.summary(block, block.initial)}")
        }
        is TeachingQuiz -> {
            appendLine(block.question.question)
            block.question.options.forEachIndexed { index, option -> appendLine("- ${choiceAnswer(index, option)}") }
        }
        is TeachingFlipCard -> appendLine(block.prompt)
        is TeachingSorting -> {
            appendLine(block.prompt)
            block.items.forEachIndexed { index, item -> appendLine("${index + 1}. ${item.text}") }
        }
        is TeachingClassification -> {
            appendLine(block.prompt)
            appendLine("分类：${block.categories.joinToString("、") { it.title }}")
            block.items.forEach { appendLine("- ${it.text}") }
        }
        is TeachingHotspot -> {
            appendLine(block.prompt)
            block.hotspots.forEach { appendLine("- ${it.label}") }
        }
        is TeachingStepTrace -> {
            appendLine(block.introduction)
            block.steps.forEach { appendLine("**${it.title}**：${it.checkpoint.question}") }
        }
    }
}.trim()

internal fun TeachingBlock.interactionSummary(state: TeachingState): String = when (val block = this) {
    is TeachingTimeline -> block.events.find { it.id == state.selection }?.let { "查看 ${it.date} ${it.title}" }.orEmpty()
    is TeachingFlow -> state.selection?.let { "查看步骤 ${block.flow?.labels?.get(it) ?: it}" }.orEmpty()
    is TeachingComparison -> block.dimensions.find { it.id == state.selection }?.let { "比较维度：${it.title}" }.orEmpty()
    is TeachingChart -> if (block.mode == TeachingChartMode.LINEAR_DEMAND) {
        val price = state.value ?: 6.0
        val prediction = state.prediction?.let { block.prediction?.options?.getOrNull(it) }
        if (block.prediction != null && !state.revealed) "预测：${prediction ?: "尚未选择"}，尚未验证"
        else "预测：${prediction ?: "无"}；已观察价格 ${price.roundToInt()} 元，需求量 ${block.demandAt(price).roundToInt()} ${block.quantityUnit}"
    } else {
        val predicted = state.prediction?.let { block.prediction?.options?.getOrNull(it) }
        val viewed = state.selection?.toIntOrNull()?.let { block.points.getOrNull(it) }?.let { "查看 ${it.label}：${it.value}" }.orEmpty()
        when {
            block.prediction == null -> viewed
            !state.revealed -> "预测：${predicted ?: "尚未选择"}，尚未验证"
            else -> "预测：${predicted ?: "无"}；已揭晓数据" + if (viewed.isEmpty()) "" else "，$viewed"
        }
    }
    is TeachingQuiz -> state.selection?.toIntOrNull()?.let { index ->
        val hint = if (state.hintLevel > 0) "；已展开 ${state.hintLevel + 1} 级提示" else ""
        "随堂作答：${block.question.options.getOrNull(index).orEmpty()}；" + when {
            !state.submitted -> "未提交" + hint
            state.revealed -> "已查看完整答案，正确选项为 ${choiceAnswer(block.question.answer, block.question.options[block.question.answer])}" + hint
            index == block.question.answer -> "答对" + hint
            else -> "这次没答对。已尝试 ${state.attempts} 次。这道题不计入课时完成进度。" + hint
        }
    }.orEmpty()
    is TeachingFlipCard -> (if (state.selection == "back") "已翻看答案" else "仍在回忆") +
        if (state.hintLevel > 0) "；已展开 ${state.hintLevel + 1} 级提示" else ""
    is TeachingSorting -> when {
        state.revealed -> "已查看正确顺序"
        !state.submitted -> "已调整顺序，尚未提交"
        else -> "${if (state.sortComplete(block)) "顺序正确" else "顺序仍需调整"}，尝试 ${state.attempts} 次"
    }
    is TeachingClassification -> when {
        state.revealed -> "已查看完整分类答案"
        !state.submitted -> "已归类 ${state.placements.keys.count { key -> block.items.any { it.id == key } }} / ${block.items.size} 项"
        else -> "${if (state.classificationComplete(block)) "分类正确" else "分类仍需调整"}，尝试 ${state.attempts} 次"
    }
    is TeachingHotspot -> if (state.revealed) "已查看全部热点解释" else block.hotspots.find {
        it.id == state.selection
    }?.let { "查看热点：${it.label}" }.orEmpty()
    is TeachingStepTrace -> {
        val current = block.steps.getOrNull(state.step)
        if (state.revealed) "已查看完整推演与结论" else current?.let {
            "推演 ${state.step + 1}/${block.steps.size}：${it.title}；" + when {
                state.currentStepCorrect(block) -> "预测正确"
                state.submitted -> "预测错误，等待重试"
                else -> "尚未提交"
            }
        }.orEmpty()
    }
    is TeachingExperiment -> ExperimentMath.summary(block, state.experiment ?: block.initial)
    is TeachingFigure -> ""
    is TeachingMatrix, is TeachingRange, is TeachingFunnel, is TeachingFormula -> ""
    is TeachingQuadrant -> state.positions.entries.joinToString("；") { (id, xy) ->
        block.points.firstOrNull { it.id == id }?.let { "${it.label} 移到 ${xy.getOrNull(0)?.roundToInt()}, ${xy.getOrNull(1)?.roundToInt()}" }.orEmpty()
    }
    is TeachingGame -> if (block.isSimulation) {
        if (state.gameOpened) "已打开动态实验：${block.goal}" else "尚未打开动态实验"
    } else if (state.gameOpened) "已打开小游戏：${block.goal}；游戏反馈不计正式评估" else "尚未打开小游戏"
    is TeachingTool, is TeachingPanel, is TeachingText -> ""
}
