package com.lifeskill.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifeskill.app.model.DirectionColor
import com.lifeskill.app.model.Entry
import com.lifeskill.app.model.EntryIcon
import com.lifeskill.app.model.HomeStudy
import com.lifeskill.app.model.HomeStudyState
import com.lifeskill.app.model.Progress

internal val LibraryTitle = TextStyle(
    fontWeight = FontWeight.SemiBold, fontSize = 28.sp, lineHeight = 35.sp,
)

private val DirectionCardVerticalPadding = 8.dp

/** 首页卡片上会换挡的文案。只带参与动画的字段，进度变化不会触发重播。 */
private data class StudyCopy(val stage: HomeStudyState?, val title: String, val context: String?)

@Composable
private fun directionHeaderHeight(): Dp = with(LocalDensity.current) {
    maxOf(48.dp, MaterialTheme.typography.titleMedium.lineHeight.toDp() * 2)
}

@Composable
internal fun directionCardHeight(): Dp {
    val typography = MaterialTheme.typography
    val footerHeight = with(LocalDensity.current) {
        maxOf(48.dp, typography.labelMedium.lineHeight.toDp() * 2 + 2.dp)
    }
    return directionHeaderHeight() + footerHeight + DirectionCardVerticalPadding * 2
}

@Composable
internal fun HomeStudyCard(
    study: HomeStudy?, tiltEnabled: Boolean, modifier: Modifier = Modifier, onAction: () -> Unit,
) {
    val colors = studyColors
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val cornerRadius = 26.dp
    val heroShape = RoundedCornerShape(cornerRadius)
    val tilt = rememberHomeCardTilt(tiltEnabled)
    // 卡片内容随学习进度换挡：新学 → 继续 → 已完成。用状态而不是文案做键，
    // 文案排版变化时不会误触发动画。
    val stage = study?.state
    val title = when (study?.state) {
        null -> "想学什么？"
        HomeStudyState.COMPLETED -> study.tree.name
        else -> study.skill.name
    }
    val context = when (study?.state) {
        null -> null
        HomeStudyState.NEXT -> "建议下一课 · ${study.tree.name}"
        HomeStudyState.COMPLETED -> "已完成全部 ${study.progress.total} 节"
        else -> study.tree.name
    }
    val action = when (study?.state) {
        null -> "AI 生成课程"
        HomeStudyState.NEXT -> "开始学习"
        HomeStudyState.LOCKED -> "查看本节课"
        HomeStudyState.COMPLETED -> "查看课程"
        HomeStudyState.RESUME -> "继续学习"
    }
    val completed = stage == HomeStudyState.COMPLETED
    val accent = when (stage) {
        null -> colors.iconViolet
        HomeStudyState.LOCKED -> colors.iconOrange
        HomeStudyState.RESUME -> colors.iconBlue
        else -> colors.iconGreen
    }
    // 插图比卡面多移动一小段，读取传感器只触发绘制，不改变触摸边界。
    val depth = Modifier.graphicsLayer {
        translationX = tilt.value.y / MAX_HOME_TILT_DEGREES * 6.dp.toPx()
        translationY = -tilt.value.x / MAX_HOME_TILT_DEGREES * 5.dp.toPx()
    }
    val copy = remember(stage, title, context) { StudyCopy(stage, title, context) }
    Box(modifier.fillMaxWidth()) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().homeCardTilt(tilt).clip(heroShape)
                .background(Brush.linearGradient(listOf(lerp(colors.hero.first(), accent, .18f), colors.hero.last()))).border(1.dp, colors.heroRim, heroShape)
                .homeCardRefraction(tilt, cornerRadius, colors),
        ) {
            val wideArt = maxWidth >= 350.dp && fontScale < 1.15f
            val compactArt = !wideArt && maxWidth >= 256.dp && fontScale < 1.6f
            val artWidth = minOf(maxWidth * .35f, 200.dp)
            val compactWidth = minOf(maxWidth * (if (fontScale >= 1.6f) .16f else .22f), 92.dp)
            val glyph = when (study?.state) {
                null -> Glyph.TREE
                HomeStudyState.COMPLETED -> Glyph.CHECK
                else -> study.skill.displayIcon.glyph
            }
            if (wideArt) {
                StudyMotif(glyph, accent, Modifier.align(Alignment.CenterEnd).width(artWidth)
                    .height(if (completed) 116.dp else 156.dp).then(depth))
            }
            Column(
                Modifier.fillMaxWidth().heightIn(min = if (completed) 128.dp else 166.dp)
                    .padding(start = 20.dp, end = if (wideArt) artWidth + 8.dp else 20.dp, top = if (completed) 10.dp else 20.dp, bottom = if (completed) 10.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically),
            ) {
                Row(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedContent(
                        targetState = copy,
                        modifier = Modifier.weight(1f),
                        transitionSpec = { contentSwap() },
                        contentAlignment = Alignment.CenterStart,
                        label = "首页学习卡文案",
                    ) { shown ->
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            if (shown.context != null) {
                                val highlighted = shown.stage == HomeStudyState.NEXT || shown.stage == HomeStudyState.COMPLETED
                                Text(
                                    shown.context, style = MaterialTheme.typography.bodyMedium,
                                    color = if (highlighted) Gold else Muted,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                shown.title, style = LibraryTitle.copy(fontSize = 23.sp, lineHeight = 30.sp),
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (compactArt) {
                        // 小插图只与标题同排，进度和按钮仍能使用整张卡片的宽度。
                        StudyMotif(glyph, accent, Modifier.width(compactWidth).height(if (completed) 60.dp else 90.dp).then(depth), emblemSize = 52.dp)
                    }
                }
                if (study != null && stage != HomeStudyState.COMPLETED) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SegmentedProgress(study.progress, Modifier.weight(1f), active = colors.route)
                        ChangingText(study.progress.label, style = MaterialTheme.typography.labelMedium, color = Muted)
                    }
                }
                // 按钮文案会随状态换挡，换的时候整颗按钮一起淡入淡出，读者能看出“主操作变了”。
                AnimatedContent(
                    targetState = action,
                    modifier = Modifier.padding(top = 4.dp).widthIn(max = (if (study == null) 166.dp else 126.dp) * fontScale),
                    transitionSpec = { contentSwap() },
                    contentAlignment = Alignment.CenterStart,
                    label = "首页主操作",
                ) { shown ->
                    LibraryAction(
                        shown, null, onAction, primary = true, trailing = true, primaryColor = Gold,
                    )
                }
            }
        }
    }
}

@Composable
internal fun LibraryAction(
    label: String,
    glyph: Glyph?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    trailing: Boolean = false,
    primaryColor: Color = Ink,
) {
    val content = if (primary) Panel else Ink
    val icon = if (primary) content else Gold
    // 卡片上的主操作是“会真的把人带走”的按钮，按下给一点回弹，比只有水波更有落点。
    val source = remember { MutableInteractionSource() }
    val press by rememberPressScale(source)
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).graphicsLayer { scaleX = press; scaleY = press }
            .semantics { role = Role.Button },
        shape = if (primary && trailing) CircleShape else ControlShape,
        color = when {
            primary -> primaryColor
            trailing -> Raised
            else -> Panel
        },
        contentColor = content,
        interactionSource = source,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (glyph != null) Mark(glyph, icon, Modifier.padding(end = 8.dp).size(19.dp))
            Text(
                label, modifier = if (trailing) Modifier.weight(1f) else Modifier,
                style = MaterialTheme.typography.titleMedium,
            )
            if (trailing) Mark(Glyph.NEXT, icon, Modifier.padding(start = 6.dp).size(18.dp))
        }
    }
}

@Composable
internal fun LibrarySection(
    title: String,
    modifier: Modifier = Modifier,
    action: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        action()
    }
}

@Composable
internal fun DirectionCard(
    entry: Entry, progress: Progress, modifier: Modifier = Modifier, onClick: () -> Unit, createTree: (() -> Unit)?,
) {
    val tint = directionTint(entry.displayIcon, entry.id, entry.directionColor)
    val open = Modifier.clickable(role = Role.Button, onClick = onClick)
    val status = if (progress.total > 0) Modifier.semantics {
        stateDescription = "共 ${progress.total} 节课，已完成 ${progress.lit} 节"
    } else Modifier
    Surface(modifier.fillMaxWidth().directionCardShadows(), color = Panel, contentColor = Ink, shape = PanelShape) {
        Column(
            Modifier.background(Brush.linearGradient(listOf(tint.copy(alpha = .09f), Color.Transparent)))
                .then(if (createTree == null) open.then(status) else Modifier)
                .padding(horizontal = 10.dp, vertical = DirectionCardVerticalPadding),
        ) {
            Row(
                (if (createTree == null) Modifier else open).fillMaxWidth().height(directionHeaderHeight())
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DirectionCardIcon(entry, tint)
                Text(
                    entry.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) {
                // 卡片底部会在“新建课程 / 进度 / 尚未添加”之间换内容，展开与换内容都走同一条节奏。
                AnimatedContent(
                    targetState = when {
                        createTree != null -> 0
                        progress.total > 0 -> 1
                        else -> 2
                    },
                    transitionSpec = { contentSwap() },
                    contentAlignment = Alignment.CenterStart,
                    label = "方向卡底部",
                ) { slot ->
                    when (slot) {
                        0 -> TextButton(onClick = { createTree?.invoke() }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                            Mark(Glyph.ADD, Gold, Modifier.padding(end = 5.dp).size(15.dp))
                            Text(
                                "新建课程",
                                Modifier.clearAndSetSemantics { contentDescription = "为${entry.name}新建课程" },
                                style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        1 -> {
                            val track = studyColors.progressTrack
                            // 自选色也轻染未完成刻度，零进度时仍能看出配色。
                            DirectionProgress(progress, tint, if (entry.directionColor == null) track else lerp(track, tint, .25f))
                        }
                        else -> Text(
                            "尚未添加课时", Modifier.padding(start = 4.dp),
                            color = Muted, style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectionProgress(progress: Progress, tint: Color, track: Color) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ChangingText(
                "${progress.lit}/${progress.total}",
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            )
            if (progress.lit == progress.total) Mark(Glyph.CHECK, tint, Modifier.size(16.dp))
        }
        val fraction by animateFloatAsState(
            progress.fraction, motion(Motion.Gentle), label = "方向进度",
        )
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(track)) {
            Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(tint, CircleShape))
        }
    }
}

@Composable
internal fun directionTint(icon: EntryIcon, id: String?, selected: DirectionColor?): Color =
    selected?.tint() ?: when (icon) {
        EntryIcon.WORK -> studyColors.iconGreen
        EntryIcon.SIDE -> studyColors.iconBlue
        EntryIcon.PRACTICAL -> studyColors.iconOrange
        EntryIcon.EXPLORE -> studyColors.iconViolet
        else -> entryTint(icon, id, null)
    }

@Composable
internal fun entryTint(entry: Entry): Color = entryTint(entry.displayIcon, entry.id, entry.directionColor)

@Composable
internal fun DirectionColor.tint(): Color = when (this) {
    DirectionColor.VIOLET -> studyColors.iconViolet
    DirectionColor.BLUE -> studyColors.iconBlue
    DirectionColor.GREEN -> studyColors.iconGreen
    DirectionColor.ORANGE -> studyColors.iconOrange
}

@Composable
internal fun entryTint(icon: EntryIcon, id: String?, directionColor: DirectionColor?): Color {
    if (directionColor != null) return directionColor.tint()
    val colors = studyColors
    return when (icon) {
        EntryIcon.WORK, EntryIcon.CODE, EntryIcon.CHART, EntryIcon.BOOK -> colors.iconViolet
        EntryIcon.DIAMOND, EntryIcon.TREE, EntryIcon.TARGET, EntryIcon.SPEECH -> colors.iconBlue
        EntryIcon.SIDE, EntryIcon.PRACTICAL, EntryIcon.LEAF, EntryIcon.TOOLS -> colors.iconGreen
        EntryIcon.HOBBY, EntryIcon.MUSIC, EntryIcon.CAMERA -> colors.iconOrange
        EntryIcon.EXPLORE -> listOf(colors.iconBlue, colors.iconViolet, colors.iconGreen, colors.iconOrange)
            .get((id.orEmpty().hashCode() and Int.MAX_VALUE) % 4)
    }
}

@Composable
internal fun SkillTreeCard(
    tree: Entry,
    progress: Progress,
    latest: Boolean,
    certificateIssued: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick, color = if (latest) studyColors.hero.first() else Panel, contentColor = Ink,
        shape = PanelShape, modifier = modifier.fillMaxWidth().panelShadow(),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 86.dp).padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            val tint = entryTint(tree)
            if (!latest) Emblem(tree.displayIcon.glyph, tint = tint, background = tint.copy(alpha = .12f), diameter = 44.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (latest || certificateIssued) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (latest) CourseBadge("上次学习")
                        if (certificateIssued) CourseBadge("已领证书")
                    }
                }
                Text(tree.name, style = if (latest) LibraryTitle else MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (latest && progress.total > 0) SegmentedProgress(progress)
                ChangingText(
                    if (progress.total > 0) progress.label else "尚未添加课时",
                    style = MaterialTheme.typography.labelMedium, color = Muted,
                )
            }
            if (latest) {
                StudyMotif(tree.displayIcon.glyph, Gold, Modifier.size(92.dp), emblemSize = 48.dp)
            } else {
                Mark(Glyph.NEXT, Gold, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun LibraryEmpty(title: String, glyph: Glyph) {
    EmptyState(title) {
        Emblem(glyph, background = Raised, diameter = 40.dp)
    }
}

private val Progress.label get() = "已完成 $lit / $total 节"

@Composable
private fun CourseBadge(label: String) {
    Surface(shape = CircleShape, color = GoldGround) {
        Text(
            label, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
internal fun SegmentedProgress(
    progress: Progress, modifier: Modifier = Modifier, active: Color = Gold, track: Color = Line,
    barHeight: Dp = 5.dp,
) {
    val segments = progress.total.coerceAtMost(12)
    if (segments == 0) return
    // 节点较多时按比例压缩成至多 12 段，精确数量仍由文字呈现。
    val filled = (progress.lit.toLong() * segments / progress.total).toFloat()
    // 返回首页时从这张卡上次呈现的进度起播，首次出现直接显示现有进度；
    // 同一元素在任何卡片里都用同一条曲线，完成任务时进度是“长上去”的。
    var seenFill by rememberSaveable { mutableFloatStateOf(filled) }
    val fill = remember { Animatable(seenFill) }
    LaunchedEffect(filled) {
        if (fill.value != filled) fill.animateTo(filled, motion(Motion.Gentle))
        seenFill = filled
    }
    Canvas(modifier.fillMaxWidth().height(barHeight)) {
        val gap = 3.dp.toPx().coerceAtMost(size.width / (2 * segments))
        val segmentWidth = (size.width - gap * (segments - 1)) / segments
        val shownFill = fill.value
        repeat(segments) { index ->
            drawRoundRect(
                color = lerp(track, active, (shownFill - index).coerceIn(0f, 1f)),
                topLeft = Offset(index * (segmentWidth + gap), 0f),
                size = Size(segmentWidth, size.height),
                cornerRadius = CornerRadius(size.height / 2),
            )
        }
    }
}

@Composable
private fun StudyMotif(glyph: Glyph, accent: Color, modifier: Modifier, emblemSize: Dp = 66.dp) {
    val colors = studyColors
    BoxWithConstraints(modifier.testTag("home-study-motif"), contentAlignment = Alignment.Center) {
        val diameter = minOf(emblemSize, minOf(maxWidth, maxHeight) * .57f)
        val scale = diameter / 66.dp
        Canvas(Modifier.matchParentSize()) {
            // 轨道和叠片随预览尺寸缩放，斜切只作用在玻璃上，保留图标的原始比例。
            val radius = diameter.toPx() / 2
            val mint = lerp(accent, Color.White, .26f)
            drawCircle(Brush.radialGradient(listOf(colors.heroGlow, Color.Transparent)), size.minDimension / 2)
            // 旋转椭圆形成环形光带，沿用卡片视差，不额外启动逐帧动画。
            val orbit = size.minDimension * .47f
            repeat(36) { index ->
                withTransform({
                    rotate(-58f + index * 3.2f)
                    scale(1f, .62f)
                }) {
                    drawCircle(mint.copy(alpha = .38f), orbit, style = Stroke(.65.dp.toPx()))
                }
            }
            withTransform({
                rotate(-35f)
                scale(1.05f, .84f)
            }) {
                for (layer in 2 downTo 0) {
                    val origin = center + Offset(layer * radius * .08f, layer * radius * .15f)
                    drawCircle(Brush.linearGradient(listOf(
                        Color.White, mint, lerp(accent, Color(0xFF103150), .65f), mint,
                    ),
                        origin - Offset(radius, radius), origin + Offset(radius, radius)), radius, origin)
                    val glint = origin - Offset(radius * .45f, radius * .64f)
                    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = .55f), Color.Transparent),
                        glint, radius * .78f), radius, origin)
                    drawCircle(Color.White.copy(alpha = .55f), radius, origin, style = Stroke(.8.dp.toPx()))
                }
            }
        }
        Box(
            Modifier.size(diameter),
            contentAlignment = Alignment.Center,
        ) {
            // 图标随学习状态换（树 → 勾 → 课时图标）。只换图标本身，外圈与卫星点保持不动，
            // 这样换挡读起来是“同一张卡更新了状态”，而不是整块插画重画。
            AnimatedContent(
                targetState = glyph,
                transitionSpec = { contentSwap(sizeAnimation = false) },
                label = "首页插图图标",
            ) { shown ->
                Mark(shown, Color.White, Modifier.size(31.dp * scale))
            }
        }
    }
}
