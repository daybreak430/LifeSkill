package com.lifeskill.app.ui

import android.webkit.WebView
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
    Text(block.goal, Modifier.onGloballyPositioned {
        if (!visible && !it.boundsInWindow().isEmpty) visible = true
    }, color = Ink)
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
            AndroidView(
                factory = { context ->
                    FrameLayout(context).apply {
                        val runtime = runCatching {
                            TeachingGameWebView(context, tool = block) { failed = true }
                        }.getOrNull()
                        if (runtime == null) failed = true else {
                            view = runtime
                            addView(runtime)
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().height(height.coerceAtLeast(1).dp)
                    .testTag(if (painted) "scene-${block.id}" else "scene-loading"),
                onRelease = { view?.disposeGame() },
            )
            // DOM 完成布局不代表 WebView 已合成首帧，等实际尺寸生效后再撤掉加载提示。
            LaunchedEffect(height > 0) {
                val runtime = view ?: return@LaunchedEffect
                if (height == 0) return@LaunchedEffect
                withFrameNanos { }
                runtime.postVisualStateCallback(1L, object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        runtime.postOnAnimation { painted = true }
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
                        runtime.evaluate("window.sceneHeight || 0").toIntOrNull()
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
