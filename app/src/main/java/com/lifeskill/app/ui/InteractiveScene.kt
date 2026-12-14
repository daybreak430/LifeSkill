package com.lifeskill.app.ui

import android.webkit.WebView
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
internal fun InteractiveScene(block: TeachingTool, enabled: Boolean, onRegenerate: ((String) -> Unit)?) {
    var visible by remember(block) { mutableStateOf(false) }
    var session by remember(block) { mutableIntStateOf(0) }
    var expanded by remember(block, enabled, session) { mutableStateOf(false) }
    var ready by remember(block, session) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(block.goal, Modifier.weight(1f).onGloballyPositioned {
            if (!visible && !it.boundsInWindow().isEmpty) visible = true
        }, color = Ink)
        if (enabled && session >= 0) GlyphButton(Glyph.EXPAND, "全屏查看${block.title}", { expanded = true },
            Modifier.testTag("scene-expand-${block.id}"), enabled = ready)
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
        if (!failed) {
            // 首帧前只显示加载状态，尺寸由受信页面报告，纵向滚动留给课时列表。
            if (!painted) LinearProgressIndicator(Modifier.fillMaxWidth())
            val context = androidx.compose.ui.platform.LocalContext.current
            DisposableEffect(block) {
                val runtime = runCatching {
                    TeachingGameWebView(context, tool = block) { failed = true }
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
                        size > 0 -> height = size
                        ++attempts >= 80 -> failed = true
                    }
                }
            }
        } else {
            Text("场景未能运行，可重试或继续阅读。", color = Muted)
            if (onRegenerate != null) Button({
                onRegenerate("互动场景「${block.title}」无法运行，请重新生成简洁的 scene，检查脚本和初始画面。目标：${block.goal}")
            }) { Text("发送给 AI 重做") }
        }
        Row {
            TextButton({ session++ }) { Text(if (failed) "本地重试" else "重新开始") }
            TextButton({ session = -1 }) { Text("结束操作") }
        }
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
        modifier = Modifier.fillMaxWidth().height(height.coerceAtLeast(1).dp).testTag(tag),
        onRelease = { it.removeAllViews() },
    )
}
