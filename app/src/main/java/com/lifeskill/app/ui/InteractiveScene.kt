package com.lifeskill.app.ui

import android.webkit.WebView
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import com.lifeskill.app.model.ExperimentQuestion
import kotlinx.coroutines.launch
import android.view.ViewGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.widget.FrameLayout
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.lifeskill.app.model.TeachingTool
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun InteractiveScene(block: TeachingTool, enabled: Boolean, onRegenerate: ((String) -> Unit)?, onAsk: ((String) -> Unit)?) {
    var visible by remember(block) { mutableStateOf(false) }
    var session by remember(block) { mutableIntStateOf(0) }
    var expanded by remember(block, enabled, session) { mutableStateOf(false) }
    var ready by remember(block, session) { mutableStateOf(false) }
    var menu by remember(block, enabled, session) { mutableStateOf(false) }
    var showGoal by remember(block) { mutableStateOf(false) }
    var firstHint by androidx.compose.runtime.saveable.rememberSaveable(block.id) { mutableStateOf(true) }
    LaunchedEffect(ready, firstHint) {
        if (ready && firstHint) {
            kotlinx.coroutines.delay(4200)
            firstHint = false
        }
    }
    // 标题栏始终在卡片内，操作说明按需展开，不改变运行实例或全屏状态。
    Row(Modifier.fillMaxWidth().onGloballyPositioned {
        if (!visible && !it.boundsInWindow().isEmpty) visible = true
    }, verticalAlignment = Alignment.CenterVertically) {
        Text(block.title, Modifier.weight(1f).padding(start = 4.dp), color = Ink,
            style = if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360) {
                MaterialTheme.typography.titleMedium
            } else MaterialTheme.typography.titleLarge,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        if (enabled && session >= 0) {
            GlyphButton(Glyph.EXPAND, "全屏查看${block.title}", { expanded = true },
                Modifier.testTag("scene-expand-${block.id}"), enabled = ready)
            Box {
                GlyphButton(Glyph.MORE, "更多操作：${block.title}", { menu = true },
                    Modifier.testTag("scene-menu-${block.id}"))
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(if (showGoal) "收起说明" else "操作说明") },
                        onClick = { menu = false; showGoal = !showGoal })
                    DropdownMenuItem(text = { Text("重新开始") }, onClick = { menu = false; session++ })
                    DropdownMenuItem(text = { Text("结束操作") }, onClick = { menu = false; session = -1 })
                }
            }
        }
    }
    if (showGoal || !enabled || session < 0) {
        Text(block.goal, Modifier.padding(horizontal = 4.dp), color = Muted)
    }
    if (!enabled || !visible) return
    if (session < 0) {
        Button({ session = 0 }) { Text("开始操作") }
        return
    }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (!lifecycle.isAtLeast(Lifecycle.State.STARTED)) return
    key(block, session) {
        var failed by remember { mutableStateOf(false) }
        var painted by remember { mutableStateOf(false) }
        var height by remember { mutableIntStateOf(0) }
        var view by remember { mutableStateOf<TeachingGameWebView?>(null) }
        var canShare by remember { mutableStateOf(false) }
        val currentAsk by rememberUpdatedState(onAsk)
        val scope = rememberCoroutineScope()
        var reading by remember { mutableStateOf(false) }
        var unavailable by remember { mutableStateOf(false) }
        @Composable fun AskScene() {
            val runtime = view ?: return
            if (!canShare || onAsk == null || failed || !painted) return
            TextButton(enabled = !reading, modifier = Modifier.testTag("scene-ask-${block.id}"), onClick = {
                reading = true
                scope.launch {
                    try {
                        // 主动点按后才读取，复用实验追问草稿，绝不在此直接发起模型请求。
                        val snapshot = withTimeoutOrNull(1200) {
                            runtime.evaluate("window.requestMetrics()")
                            var raw = "null"
                            while (raw == "null" && !failed) {
                                delay(40)
                                if (!failed) raw = runtime.evaluate("window.metrics")
                            }
                            ExperimentQuestion.sceneSnapshot(block.title, raw)
                        }
                        unavailable = snapshot == null
                        if (snapshot != null && !failed) {
                            expanded = false
                            currentAsk?.invoke(snapshot)
                        }
                    } finally {
                        reading = false
                    }
                }
            }) { Text(if (unavailable) "重试读取" else "问 AI") }
        }
        if (!failed) {
            // 首帧前只显示加载状态，尺寸由受信页面报告，纵向滚动留给课时列表。
            if (!painted) LinearProgressIndicator(Modifier.fillMaxWidth())
            val dark = Panel.luminance() < .5f
            val context = androidx.compose.ui.platform.LocalContext.current
            DisposableEffect(block) {
                val runtime = runCatching {
                    TeachingGameWebView(context, tool = block, sceneDark = dark) { failed = true }
                }.getOrNull()
                view = runtime
                if (runtime == null) failed = true
                onDispose {
                    ready = false
                    expanded = false
                    runtime?.disposeGame()
                }
            }
            // 放大时原卡保留占位高度。只移交同一 WebView，避免重载导致拖动位置和进度丢失。
            var inlineHeight by remember { mutableIntStateOf(1) }
            if (!expanded) SideEffect { inlineHeight = height.coerceAtLeast(1) }
            val player = view
            if (expanded && player != null) {
                Spacer(Modifier.height(inlineHeight.dp))
                Dialog({ expanded = false }, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                    androidx.activity.compose.BackHandler { expanded = false }
                    Surface(Modifier.fillMaxSize().testTag("scene-fullscreen"), color = Ground) {
                        Column(Modifier.safeDrawingPadding().imePadding()) {
                            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(block.title, Modifier.weight(1f), color = Ink, style = MaterialTheme.typography.titleMedium)
                                AskScene()
                                GlyphButton(Glyph.CLOSE, "退出全屏", { expanded = false })
                            }
                            // 长画布两侧保留滚动手势入口，避免画布占满整屏后无法向下阅读。
                            Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.TopCenter) {
                                ScenePlayer(player, height, "scene-full-${block.id}")
                            }
                        }
                    }
                }
            } else if (player != null) {
                ScenePlayer(player, height, if (painted) "scene-${block.id}" else "scene-loading")
            }
            // DOM 完成布局不代表 WebView 已合成首帧，等实际尺寸生效后再撤掉加载提示。
            LaunchedEffect(height > 0) {
                val runtime = view ?: return@LaunchedEffect
                if (height == 0) return@LaunchedEffect
                withFrameNanos { }
                runtime.postVisualStateCallback(1L, object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        runtime.postOnAnimation { painted = true; ready = true }
                    }
                })
                delay(5000)
                if (!painted) failed = true
            }
            LaunchedEffect(view, dark, painted) {
                if (painted) view?.evaluate("window.setSceneTheme($dark)")
            }
            LaunchedEffect(view) {
                val runtime = view ?: return@LaunchedEffect
                var attempts = 0
                while (!failed) {
                    delay(if (height == 0) 60L else 350L)
                    val size = withTimeoutOrNull(2500) {
                        runtime.sceneSize()
                    }
                    when {
                        size == null || size !in 0..4096 -> failed = true
                        size > 0 -> {
                            height = size
                            canShare = runtime.hasMetrics
                        }
                        ++attempts >= 80 -> failed = true
                    }
                }
            }
        } else {
            Text("场景未能运行，可重试或继续阅读。", color = Muted)
            if (onRegenerate != null) Button({
                onRegenerate("互动场景「${block.title}」无法运行。请围绕「${block.goal}」重新生成一个简洁的 scene，检查脚本能否启动、初始画面能否显示。")
            }) { Text("发送重做请求给 AI") }
        }
        if (failed) TextButton({ session++ }) { Text("在本机重试") }
        else if (!expanded) AskScene()
    }
    // 把提示放在画布下方，收起时不移动手指正在操作的对象。
    if (firstHint && ready && !showGoal && enabled && session >= 0) {
        Text("在图中操作，滑动标题可继续阅读。", Modifier.padding(horizontal = 4.dp),
            color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ScenePlayer(player: TeachingGameWebView, height: Int, tag: String) {
    AndroidView(
        factory = { context ->
            FrameLayout(context).apply {
                (player.parent as? ViewGroup)?.removeView(player)
                addView(player, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
        },
        // 与场景主题的 16px 圆角对齐，连同 WebView 默认底色一起裁切，内嵌和全屏共用。
        modifier = Modifier.fillMaxWidth().height(height.coerceAtLeast(1).dp)
            .clip(RoundedCornerShape(16.dp)).testTag(tag),
        onRelease = { it.removeAllViews() },
    )
}
