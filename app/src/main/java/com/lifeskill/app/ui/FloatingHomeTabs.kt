package com.lifeskill.app.ui

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val HomeTabClearance = 94.dp
internal val liveTabGlass get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Composable
internal fun FloatingHomeTabs(page: Page, backdrop: Backdrop, dark: Boolean, select: (Page) -> Unit, modifier: Modifier) {
    val shape = CircleShape
    val tint = Panel.copy(alpha = if (liveTabGlass) { if (dark) .64f else .57f } else .96f)
    val edge = if (dark) Color.White.copy(alpha = .13f) else Color.White.copy(alpha = .64f)
    val glass = if (liveTabGlass) {
        Modifier.drawBackdrop(
            backdrop = backdrop, shape = { shape },
            effects = {
                vibrancy()
                blur(9.dp.toPx())
                lens(16.dp.toPx(), 19.dp.toPx(), depthEffect = true, chromaticAberration = true)
            },
            shadow = { Shadow(radius = 16.dp, color = Color.Black.copy(alpha = .16f)) },
            onDrawSurface = { drawRect(tint) },
        )
    } else Modifier.shadow(6.dp, shape).background(tint, shape)
    val indicator = listOf(Color.White.copy(alpha = if (dark) .21f else .66f),
        GoldGround.copy(alpha = if (liveTabGlass) .32f else .65f))
    val learning = remember { MutableInteractionSource() }
    val personal = remember { MutableInteractionSource() }
    val learningPressed by learning.collectIsPressedAsState()
    val personalPressed by personal.collectIsPressedAsState()
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    var velocity by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val slide = remember { Animatable(if (page == Page.ME) 1f else 0f) }
    LaunchedEffect(page, dragging) {
        if (!dragging) {
            val release = velocity
            velocity = 0f
            slide.animateTo(if (page == Page.ME) 1f else 0f,
                motionSpring(dampingRatio = .66f), initialVelocity = release)
        }
    }
    val lifted = dragging || learningPressed || personalPressed
    val lift by animateFloatAsState(if (lifted) 1f else 0f,
        motionSpring(dampingRatio = .55f, stiffness = Spring.StiffnessMedium), label = "玻璃浮起")
    // 拖动速度按每秒跨越的标签数归一化，快速划动时限制形变以免遮挡邻项。
    val stretch by animateFloatAsState(if (dragging) abs(velocity).coerceAtMost(5f) * .018f else 0f,
        motionSpring(dampingRatio = .52f, stiffness = Spring.StiffnessMedium), label = "玻璃拉伸")
    val lensLayer = if (liveTabGlass) Modifier.drawBackdrop(
        backdrop = backdrop, shape = { shape },
        effects = {
            vibrancy()
            blur(6.dp.toPx())
            lens(12.dp.toPx(), (13f + 6f * lift).dp.toPx(), depthEffect = true, chromaticAberration = true)
        },
        shadow = { Shadow(radius = 6.dp, color = Color.Black.copy(alpha = .12f)) },
        onDrawSurface = { drawRect(tint.copy(alpha = if (dark) .68f else .52f)) },
    ) else Modifier
    BoxWithConstraints(
        modifier.padding(horizontal = 24.dp, vertical = 10.dp).widthIn(max = 222.dp).fillMaxWidth()
            .then(glass).border(1.dp, edge, shape),
    ) {
        val tabWidth = (maxWidth - 10.dp) / 2
        val tabWidthPx = with(LocalDensity.current) { tabWidth.toPx().coerceAtLeast(1f) }
        Box(Modifier.matchParentSize().padding(5.dp)) {
            Box(Modifier.offset { IntOffset((tabWidthPx * if (dragging) dragPosition else slide.value.coerceIn(-.04f, 1.04f)).toInt(), 0) }.width(tabWidth).fillMaxHeight()
                .graphicsLayer {
                    scaleX = 1f + lift * .045f + stretch
                    scaleY = 1f + lift * .10f - stretch
                    translationY = -lift * 1.5.dp.toPx()
                }.then(lensLayer)
                .background(Brush.verticalGradient(indicator), shape)
                .border(1.dp, Brush.linearGradient(listOf(edge, Color.Transparent, edge)), shape))
        }
        // 横向手势超过触摸阈值后才接管，普通点击仍由各标签处理。
        Row(Modifier.fillMaxWidth().padding(5.dp).pointerInput(page, tabWidthPx, direction) {
            val tracker = VelocityTracker()
            var idle: Job? = null
            fun settle(cancelled: Boolean) {
                idle?.cancel()
                val position = dragPosition
                // 松手只预测很短的惯性距离，取消手势时始终回到原页。
                if (cancelled) velocity = 0f
                val target = if (position + velocity * .055f >= .5f) Page.ME else Page.HOME
                scope.launch {
                    slide.snapTo(position)
                    dragging = false
                    if (!cancelled && target != page) select(target)
                }
            }
            try {
                detectHorizontalDragGestures(
                    onDragStart = {
                        tracker.resetTracking()
                        velocity = 0f
                        dragPosition = slide.value.coerceIn(0f, 1f)
                        dragging = true
                    },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        // 手指停在中途时不再沿用最后一次快速移动的惯性。
                        idle?.cancel()
                        idle = scope.launch {
                            delay(90)
                            velocity = 0f
                        }
                        tracker.addPosition(change.uptimeMillis, change.position)
                        velocity = (direction * tracker.calculateVelocity().x / tabWidthPx).coerceIn(-5f, 5f)
                        dragPosition = (dragPosition + direction * amount / tabWidthPx).coerceIn(0f, 1f)
                    },
                    onDragEnd = { settle(false) },
                    onDragCancel = { settle(true) },
                )
            } finally {
                idle?.cancel()
                if (dragging) {
                    velocity = 0f
                    dragging = false
                }
            }
        }.selectableGroup()) {
            HomeTab("学习", Glyph.BOOK, "tab-learning", learning, page == Page.HOME) { select(Page.HOME) }
            HomeTab("我的", Glyph.PERSON, "tab-personal", personal, page == Page.ME) { select(Page.ME) }
        }
    }
}

@Composable
private fun RowScope.HomeTab(label: String, icon: Glyph, tag: String, source: MutableInteractionSource, selected: Boolean, onClick: () -> Unit) {
    // 胶囊先滑到位置，文字和图标再同时变色；两者同一条曲线，看起来是一次“选中”。
    val color by animateColorAsState(if (selected) Gold else Ink, motion(Motion.Quick), label = "标签选中色")
    Column(
        Modifier.weight(1f).heightIn(min = 52.dp).clip(CircleShape)
            .selectable(selected, interactionSource = source, indication = null, role = Role.Tab, onClick = onClick).testTag(tag).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Mark(icon, color, Modifier.size(21.dp))
        Text(label, color = color, style = MaterialTheme.typography.labelMedium)
    }
}
