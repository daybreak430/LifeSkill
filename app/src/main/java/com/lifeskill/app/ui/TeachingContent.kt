package com.lifeskill.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.lifeskill.app.model.*

@Composable
internal fun TeachingContent(turn: Turn, enabled: Boolean, onAsk: ((String) -> Unit)? = null, onRegenerate: ((String) -> Unit)? = null, onAction: (String, TeachingAction) -> Unit) {
    val sessions = remember(turn.id) { mutableMapOf<String, GameSession>() }
    fun session(id: String) = sessions.getOrPut(id) { GameSession() }
    var expandedId by rememberSaveable(turn.id) { mutableStateOf<String?>(null) }
    val availableBlocks = turn.teachingBlocks.filter { it.isAvailable }
    if (availableBlocks.isEmpty()) return
    // 卡片按内容撑开，纵向手势交给消息列表；全屏浮层仍独立滚动。
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 只解析一层引用。缺失、停用或被预算过滤的子项不影响其余内容，未编排的卡片仍按原序显示。
        val children = availableBlocks.filterNot { it is TeachingPanel }.associateBy { it.id }
        val panel = availableBlocks.filterIsInstance<TeachingPanel>().firstOrNull()
        val rows = panel?.rows.orEmpty().map { row -> row.mapNotNull(children::get) }.filter { it.isNotEmpty() }
        val grouped = rows.flatten().takeIf { it.size >= 2 }.orEmpty().map { it.id }.toSet()
        @Composable fun renderBlock(block: TeachingBlock, embedded: Boolean, showTitle: Boolean) {
            key(block.id) {
                TeachingCard(block, turn.teachingStates[block.id] ?: TeachingState(), enabled,
                    { action -> onAction(block.id, action) }, onAsk = onAsk, onRegenerate = onRegenerate, embedded = embedded, showTitle = showTitle,
                    game = if (block is TeachingGame) session(block.id) else null, expanded = expandedId == block.id, onExpand = {
                        if (block is TeachingGame) onAction(block.id, TeachingAction.OpenGame)
                        expandedId = block.id
                    })
            }
        }
        availableBlocks.forEach { block ->
            if (block is TeachingPanel && block == panel && grouped.isNotEmpty()) {
                TeachingPanelContent(turn.id, block, rows) { child, showTitle ->
                    renderBlock(child, true, showTitle)
                }
            } else if (block !is TeachingPanel && block.id !in grouped) {
                renderBlock(block, false, true)
            }
        }
    }
    val expanded = availableBlocks.find { it.id == expandedId }
    if (expanded != null) {
        // 放大图示是一个全屏浮层：遮罩与卡片一起长出来，关闭时先收回去再真正移除，
        // 关闭动画进行中也不再接受第二次关闭。
        val appear = remember(expanded.id) { Animatable(0f) }
        var closing by remember(expanded.id) { mutableStateOf(false) }
        val dismiss = { if (!closing) closing = true }
        LaunchedEffect(expanded.id) { appear.animateTo(1f, motion(Motion.Gentle)) }
        LaunchedEffect(expanded.id, closing) {
            if (closing) {
                appear.animateTo(0f, motion(Motion.Base, Motion.Accelerate))
                expandedId = null
            }
        }
        Dialog(
            onDismissRequest = dismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            // WebView 内控件获取焦点后仍由当前弹层消费系统返回。
            if (expanded is TeachingGame) androidx.activity.compose.BackHandler { dismiss() }
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            SideEffect {
                window?.let {
                    // 遮罩与缩放由这里统一控制，关掉窗口自带的淡入淡出，避免两层透明度叠加。
                    it.setWindowAnimations(0)
                    it.setDimAmount(0f)
                }
            }
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = .42f * appear.value))
                    .safeDrawingPadding().padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    Modifier.fillMaxSize().testTag("teaching-expanded").graphicsLayer {
                        val scale = .94f + .06f * appear.value
                        scaleX = scale
                        scaleY = scale
                        alpha = appear.value
                    },
                    shape = RoundedCornerShape(28.dp),
                    color = Ground,
                    tonalElevation = 6.dp,
                    shadowElevation = 18.dp,
                ) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 22.dp, end = 8.dp, top = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(expanded.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Ink)
                            if (expanded !is TeachingText && expanded.isStaticVisual.not()) {
                                GlyphButton(Glyph.RESTART, if (expanded is TeachingGame) "重新开始${expanded.activityName}" else "重置${expanded.title}",
                                    { if (expanded is TeachingGame) session(expanded.id).restart() else onAction(expanded.id, TeachingAction.Reset) },
                                    enabled = enabled && !closing)
                            }
                            GlyphButton(Glyph.CLOSE, "关闭互动图示", dismiss, enabled = !closing)
                        }
                        val ask = onAsk?.takeUnless { closing }?.let { insert ->
                            { snapshot: String -> insert(snapshot); dismiss() }
                        }
                        if (expanded is TeachingGame) TeachingGamePlayer(expanded, session(expanded.id), Modifier.weight(1f).fillMaxWidth(), ask)
                        else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp)) {
                            TeachingBlockBody(
                                expanded, turn.teachingStates[expanded.id] ?: TeachingState(), enabled,
                                { action -> onAction(expanded.id, action) }, expanded = true, onAsk = ask,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeachingPanelContent(
    turnId: String, panel: TeachingPanel, rows: List<List<TeachingBlock>>,
    content: @Composable (TeachingBlock, Boolean) -> Unit,
) {
    Surface(Modifier.fillMaxWidth().testTag("teaching-panel-${panel.id}"), shape = PanelShape,
        color = Panel, border = BorderStroke(1.dp, aiColors.outline)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(panel.title, style = MaterialTheme.typography.titleMedium, color = Ink)
            rows.forEach { row ->
                key(row.first().id) {
                    var selected by rememberSaveable(turnId, panel.id) { mutableStateOf(row.first().id) }
                    val current = row.find { it.id == selected } ?: row.first()
                    if (row.size > 1) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { item ->
                                FilterChip(current == item, { selected = item.id }, { Text(item.title) },
                                    modifier = Modifier.testTag("panel-tab-${item.id}"))
                            }
                        }
                    }
                    content(current, row.size == 1)
                }
            }
        }
    }
}

@Composable
private fun TeachingCard(
    block: TeachingBlock, state: TeachingState, enabled: Boolean, onAction: (TeachingAction) -> Unit,
    onAsk: ((String) -> Unit)?,
    onRegenerate: ((String) -> Unit)?,
    embedded: Boolean, showTitle: Boolean, game: GameSession?, expanded: Boolean,
    onExpand: (() -> Unit)? = null,
) {
    Surface(Modifier.fillMaxWidth().testTag("teaching-block-${block.id}"), shape = if (embedded) androidx.compose.ui.graphics.RectangleShape else PanelShape,
        color = Panel, border = if (embedded) null else BorderStroke(1.dp, aiColors.outline)) {
        // 时间轴由每行协调展开，其余组件由卡片协调高度，避免嵌套尺寸动画互相追赶。
        Column(Modifier.then(if (block is TeachingTimeline) Modifier else Modifier.animateContentSize(motion(Motion.Base)))
            .padding(if (embedded) 0.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val canReset = block !is TeachingTool && block !is TeachingText && block !is TeachingGame && !block.isStaticVisual
            if ((showTitle && (block !is TeachingTool || block.scene == null)) || canReset || game != null) Row(verticalAlignment = Alignment.CenterVertically) {
                if (!showTitle) Spacer(Modifier.weight(1f)) else Text(block.title, Modifier.weight(1f), color = Ink, style = MaterialTheme.typography.titleSmall)
                if (block is TeachingGame && game != null && onExpand != null && !expanded) {
                    GlyphButton(Glyph.EXPAND, "放大${block.title}", onExpand,
                        modifier = Modifier.testTag("game-open-${block.id}"), enabled = enabled, tint = aiColors.accent)
                    GlyphButton(Glyph.RESTART, "重新开始${block.activityName}", game::restart, enabled = enabled)
                }
                if (canReset) {
                    if ((block is TeachingChart || block is TeachingExperiment) && onExpand != null) {
                        GlyphButton(Glyph.EXPAND, "放大${block.title}", onExpand, tint = aiColors.accent)
                    }
                    GlyphButton(Glyph.RESTART, "重置${block.title}", { onAction(TeachingAction.Reset) },
                        enabled = enabled, background = Panel)
                }
            }
            if (block is TeachingGame) InlineGame(block, requireNotNull(game), expanded, enabled, onAsk) {
                if (!state.gameOpened) onAction(TeachingAction.OpenGame)
            }
            else TeachingBlockBody(block, state, enabled, onAction, onAsk = onAsk, onRegenerate = onRegenerate)
        }
    }
}

@Composable
private fun TeachingBlockBody(
    block: TeachingBlock, state: TeachingState, enabled: Boolean, onAction: (TeachingAction) -> Unit,
    expanded: Boolean = false, onAsk: ((String) -> Unit)? = null, onRegenerate: ((String) -> Unit)? = null,
) {
    when (block) {
        is TeachingPanel, is TeachingGame -> Unit
        is TeachingTool -> if (block.scene != null) InteractiveScene(block, enabled, onRegenerate, onAsk)
            else GeneratedTool(block, enabled, onRegenerate)
        is TeachingText -> LessonMarkdown(block.text)
        is TeachingTimeline -> TimelineContent(block, state, enabled, onAction)
        is TeachingFlow -> InteractiveFlowContent(block, state, enabled, onAction)
        is TeachingComparison -> ComparisonContent(block, state, enabled, onAction)
        is TeachingExperiment -> TeachingExperimentContent(block, state, enabled, onAction, expanded, onAsk)
        is TeachingChart -> TeachingChartContent(block, state, enabled, onAction)
        is TeachingQuiz -> PracticeContent(block, state, enabled, onAction)
        is TeachingFlipCard -> TeachingFlipCardContent(block, state, enabled, onAction)
        is TeachingSorting -> TeachingSortingContent(block, state, enabled, onAction)
        is TeachingClassification -> Unit
        is TeachingHotspot -> TeachingHotspotContent(block, state, enabled, onAction)
        is TeachingFigure -> TeachingFigureContent(block)
        is TeachingMatrix -> TeachingMatrixContent(block)
        is TeachingRange -> TeachingRangeContent(block)
        is TeachingFunnel -> TeachingFunnelContent(block)
        is TeachingFormula -> TeachingFormulaContent(block)
        is TeachingQuadrant -> TeachingQuadrantContent(block, state, enabled, onAction)
        is TeachingStepTrace -> Unit
    }
}

@Composable
private fun TimelineContent(block: TeachingTimeline, state: TeachingState, enabled: Boolean, onAction: (TeachingAction) -> Unit) {
    val selected = state.selection ?: block.events.first().id
    val accent = aiColors.accent
    val rail = accent.copy(alpha = .25f)
    Column {
        block.events.forEachIndexed { index, event ->
            val active = event.id == selected
            // 轴线在整行高度上绘制，详情展开后仍连续；首尾只连接到各自节点。
            Row(Modifier.fillMaxWidth().drawBehind {
                val horizontal = 10.dp.toPx()
                val center = 25.dp.toPx()
                drawLine(rail, Offset(horizontal, if (index == 0) center else 0f),
                    Offset(horizontal, if (index == block.events.lastIndex) center else size.height), 2.dp.toPx())
                if (active) drawCircle(accent.copy(alpha = .15f), 9.dp.toPx(), Offset(horizontal, center))
                drawCircle(accent, if (active) 5.dp.toPx() else 3.dp.toPx(), Offset(horizontal, center))
            }.padding(start = 28.dp, bottom = 8.dp)) {
                Surface(onClick = { onAction(TeachingAction.Select(event.id)) }, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().testTag("timeline-${event.id}").semantics { this.selected = active },
                    shape = ControlShape, color = if (active) aiColors.chip else Ground,
                    border = if (active) BorderStroke(1.dp, accent.copy(alpha = .4f)) else null) {
                    Column(Modifier.animateContentSize(motion(Motion.Base)).heightIn(min = 52.dp).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(event.date, color = accent, style = MaterialTheme.typography.labelMedium)
                        Text(event.title, style = MaterialTheme.typography.titleSmall, color = Ink)
                        if (active) Text(event.detail, style = MaterialTheme.typography.bodyMedium, color = Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun InteractiveFlowContent(block: TeachingFlow, state: TeachingState, enabled: Boolean, onAction: (TeachingAction) -> Unit) {
    val flow = remember(block) { block.flow } ?: return
    val selection = state.selection ?: flow.labels.keys.first()
    FlowBlock(flow, selection, if (enabled) ({ id -> onAction(TeachingAction.Select(id)) }) else null)
    Text(flow.labels.getValue(selection), style = MaterialTheme.typography.titleSmall, color = Ink)
    Text(block.details.getValue(selection), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium, color = Muted)
    val next = (flow.arrows + flow.returnArrows).filter { it.from == selection }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        next.forEach { edge ->
            OutlinedButton(onClick = { onAction(TeachingAction.Select(edge.to)) }, enabled = enabled) {
                Text(listOfNotNull(edge.label, flow.labels[edge.to]).joinToString(" → "))
            }
        }
    }
}

@Composable
private fun ComparisonContent(block: TeachingComparison, state: TeachingState, enabled: Boolean, onAction: (TeachingAction) -> Unit) {
    val dimension = block.dimensions.find { it.id == state.selection } ?: block.dimensions.first()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        block.dimensions.forEach {
            TeachingOption(it.title, it.id == dimension.id, enabled, Modifier, { onAction(TeachingAction.Select(it.id)) })
        }
    }
    val accents = when (block.palette) {
        ComparisonPalette.BLUE_AMBER -> listOf(Color(0xFF276B91), Color(0xFFAD6422), Color(0xFF6674A6))
        ComparisonPalette.VIOLET_TEAL -> listOf(Color(0xFF8060BD), Color(0xFF168479), Color(0xFFB17D3D))
        ComparisonPalette.ROSE_SAGE -> listOf(Color(0xFFB35777), Color(0xFF588167), Color(0xFF577EAC))
    }
    val dark = Panel.luminance() < .3f
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        block.columns.forEachIndexed { index, label ->
            val accent = if (dark) lerp(accents[index], Color.White, .35f) else accents[index]
            Surface(Modifier.weight(1f).fillMaxHeight().testTag("comparison-${block.id}-column-$index"), shape = ControlShape,
                color = lerp(Panel, accent, if (dark) .17f else .09f), border = BorderStroke(1.dp, accent.copy(alpha = .3f))) {
                Column {
                    Box(Modifier.fillMaxWidth().height(3.dp).drawBehind { drawRect(accent) })
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(label, color = accent, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(dimension.values[index], color = Ink, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun PracticeContent(block: TeachingQuiz, state: TeachingState, enabled: Boolean, onAction: (TeachingAction) -> Unit) {
    val question = block.question
    val correct = state.submitted && state.selection?.toIntOrNull() == question.answer
    Text(question.question, style = MaterialTheme.typography.bodyLarge, color = Ink)
    question.options.forEachIndexed { index, text ->
        TeachingOption(choiceAnswer(index, text), state.selection == index.toString(),
            enabled && !correct && !state.revealed,
            Modifier.fillMaxWidth().testTag("practice-choice-$index"), { onAction(TeachingAction.Select(index.toString())) },
            result = if (state.submitted && state.selection == index.toString()) correct else null)
    }
    // 提交后判分卡由卡片高度带出，文字淡入，和排序题用的是同一套反馈节奏。
    AnimatedVisibility(visible = state.submitted, enter = appearFade(), exit = disappearFade()) {
        Surface(shape = ControlShape, color = feedbackTint(correct, state.revealed).copy(alpha = .13f)) {
            Column(Modifier.fillMaxWidth().padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FeedbackHeading(correct, state.revealed)
                if (correct || state.revealed) {
                    Text(question.explanation, color = Ink, style = MaterialTheme.typography.bodyMedium)
                } else {
                    // 逐级提示：先给方向，再给关键条件；学生可停在任何一级自行重试。
                    val levels = question.hintLevels
                    val shown = levels.take((state.hintLevel + 1).coerceAtMost(levels.size))
                    shown.forEach { hint ->
                        Text(hint, color = Ink, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (state.hintLevel < levels.lastIndex) TextButton(
                        onClick = { onAction(TeachingAction.Hint) }, enabled = enabled,
                        modifier = Modifier.fillMaxWidth().testTag("quiz-hint-${block.id}"),
                    ) { Text(if (state.hintLevel == 0) "再给一点提示" else "最后一点提示") }
                }
                if (!correct && state.revealed) {
                    Text("正确选项：${choiceAnswer(question.answer, question.options[question.answer])}",
                        color = Ink, style = MaterialTheme.typography.bodyMedium)
                }
                if (!correct && !state.revealed) {
                    TextButton(onClick = { onAction(TeachingAction.Reveal) }, enabled = enabled,
                        modifier = Modifier.fillMaxWidth()) { Text("查看完整答案") }
                }
            }
        }
    }
    if (!state.submitted && !state.revealed) Button(onClick = { onAction(TeachingAction.Submit) },
        enabled = enabled && state.selection != null && !state.submitted && !state.revealed,
        modifier = Modifier.fillMaxWidth()) {
        Text("提交随堂答案")
    }
}

@Composable
internal fun TeachingOption(text: String, active: Boolean, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit,
    result: Boolean? = null,
) {
    val tint = result?.let { feedbackTint(it, false) } ?: aiColors.accent
    val interactions = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val scale = rememberPressScale(interactions)
    val background by animateColorAsState(if (result != null) tint.copy(alpha = .13f) else if (active) aiColors.chip else Ground, motion(Motion.Quick), label = "教学选项颜色")
    // 底色和描边必须同一拍变化，否则会出现“底色先变、边框后到”的错位感。
    val outline by animateColorAsState(if (active) tint else Line, motion(Motion.Quick), label = "教学选项描边")
    Surface(onClick = onClick, enabled = enabled, shape = ControlShape,
        color = background,
        border = BorderStroke(1.dp, outline),
        interactionSource = interactions,
        modifier = modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value }.semantics { selected = active }) {
        // 最小高度属于容器，文字只按自身行高测量，再在容器内居中；不能把最小高度直接加在 Text 上。
        Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = if (active) tint else Ink)
        }
    }
}

@Composable
internal fun feedbackTint(correct: Boolean, revealed: Boolean): Color {
    val dark = Ground.luminance() < .4f
    return when {
        correct -> if (dark) Color(0xFF93E6B2) else Color(0xFF12633A)
        revealed -> aiColors.accent
        dark -> Color(0xFFFFCA8A)
        else -> Color(0xFF884200)
    }
}

@Composable
internal fun FeedbackHeading(correct: Boolean, revealed: Boolean) {
    val tint = feedbackTint(correct, revealed)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Mark(if (correct) Glyph.CHECK else if (revealed) Glyph.BOOK else Glyph.THINK, tint, Modifier.size(18.dp))
        Text(if (correct) "回答正确" else if (revealed) "完整答案" else "这次没答对",
            color = tint, style = MaterialTheme.typography.titleSmall)
    }
}
