package com.lifeskill.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.webkit.*
import android.view.ViewGroup
import android.widget.FrameLayout
import android.view.MotionEvent
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import android.util.Base64
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lifeskill.app.ai.TeachingBlockProtocol
import com.lifeskill.app.model.TeachingTool
import com.lifeskill.app.model.TeachingGame
import com.lifeskill.app.model.ExperimentQuestion
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

// 卡片与弹层共享一个运行页面。切换显示位置只更换父容器，不重放程序或重置进度。
internal class GameSession {
    var view by mutableStateOf<TeachingGameWebView?>(null)
        private set
    var epoch by mutableIntStateOf(0)
    var failed by mutableStateOf(false)

    fun player(context: Context, block: TeachingGame): TeachingGameWebView =
        view ?: TeachingGameWebView(context, block = block) { failed = true }.also { view = it }

    fun release() {
        view?.disposeGame()
        view = null
    }

    fun restart() {
        release()
        failed = false
        epoch++
    }
}

@Composable
internal fun InlineGame(
    block: TeachingGame, session: GameSession, expanded: Boolean, enabled: Boolean,
    onAsk: ((String) -> Unit)?, onInteract: () -> Unit,
) {
    Text(block.goal, color = Ink, style = MaterialTheme.typography.bodyMedium)
    if (!enabled) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, session) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) session.view?.pauseGame()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.release()
        }
    }
    // 演示课在一条消息内含多个画布，滚动到画布才开始计时。放大时保留原位置。
    var seen by remember(session) { mutableStateOf(false) }
    val controls = if (block.isSimulation) 196.dp else 116.dp
    BoxWithConstraints(Modifier.fillMaxWidth().onGloballyPositioned {
        if (!seen && !it.boundsInWindow().isEmpty) seen = true
    }) {
        val height = maxWidth.coerceAtMost(480.dp) + controls
        Column(Modifier.fillMaxWidth().height(height)) {
            if (seen && !expanded) TeachingGamePlayer(block, session, Modifier.fillMaxWidth().weight(1f), onAsk, onInteract)
        }
    }
}

@Composable
internal fun TeachingGamePlayer(
    block: TeachingGame, session: GameSession, modifier: Modifier, onAsk: ((String) -> Unit)?,
    onInteract: (() -> Unit)? = null,
) {
    key(block.id, session.epoch) {
        val failed = session.failed
        if (failed) Box(modifier.padding(24.dp)) {
            Text("${block.activityName}暂时无法运行，请重新开始。", color = Ink)
        } else AndroidView(
            factory = { context ->
                FrameLayout(context).apply {
                    try {
                        val player = session.player(context, block)
                        (player.parent as? ViewGroup)?.removeView(player)
                        addView(player, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    } catch (_: Exception) { session.failed = true }
                }
            },
            update = { (it.getChildAt(0) as? TeachingGameWebView)?.onInteraction = onInteract },
            modifier = modifier.testTag(if (onInteract == null) "game-webview" else "game-inline-${block.id}"),
            onRelease = { it.removeAllViews() },
        )
        if (block.isSimulation && onAsk != null && !failed) {
            var reading by remember { mutableStateOf(false) }
            var unavailable by remember { mutableStateOf(false) }
            val currentAsk by rememberUpdatedState(onAsk)
            TextButton(enabled = !reading && session.view != null, modifier = Modifier.fillMaxWidth().testTag("ask-${block.id}"),
                onClick = {
                    reading = true
                    session.view?.readSimulation(block) { snapshot ->
                        reading = false
                        unavailable = snapshot == null
                        if (snapshot != null) currentAsk(snapshot)
                    }
                }) { Text(if (unavailable) "暂时无法读取，点此重试" else "问 AI") }
        }
    }
}

// 游戏与原生工具使用 Worker，自由场景使用不共享来源的沙箱子页面；不向网页添加任何JavaScript宿主接口。
@SuppressLint("SetJavaScriptEnabled")
@Suppress("DEPRECATION")
internal class TeachingGameWebView(context: Context, block: TeachingGame? = null, tool: TeachingTool? = null, probe: Boolean = false, sceneDark: Boolean = false, onFailure: () -> Unit) : WebView(context) {
    private var disposed = false
    var onInteraction: (() -> Unit)? = null
    private var interacted = false
    private var draggingScene = false
    private var dragAreas = emptyList<android.graphics.RectF>()

    // 同一次轮询取得内容高度和可拖动范围，按当前视图尺寸命中，不依赖屏幕密度。
    var hasMetrics = false
        private set

    suspend fun sceneSize(): Int? {
        val raw = evaluate("[window.sceneHeight || 0,window.dragAreas || [],window.hasMetrics===true]")
        return runCatching {
            val state = JSONArray(raw)
            hasMetrics = state.optBoolean(2)
            val zones = state.getJSONArray(1)
            dragAreas = List(zones.length().coerceAtMost(32)) { index ->
                val rect = zones.getJSONArray(index)
                android.graphics.RectF(rect.getInt(0).toFloat(), rect.getInt(1).toFloat(),
                    rect.getInt(2).toFloat(), rect.getInt(3).toFloat())
            }
            state.getInt(0)
        }.getOrNull()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && !interacted && onInteraction != null) {
            interacted = true
            onInteraction?.invoke()
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            draggingScene = width > 0 && height > 0 && dragAreas.any {
                it.contains(event.x * 10000f / width, event.y * 10000f / height)
            }
        }
        val handled = super.onTouchEvent(event)
        // 仅在拖动区域按下时独占这一串触摸，越出图形仍继续拖，抬手或取消后恢复课时滚动。
        if (draggingScene) {
            draggingScene = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
            parent?.requestDisallowInterceptTouchEvent(draggingScene)
        }
        return handled
    }

    init {
        if (tool?.scene != null) setBackgroundColor(android.graphics.Color.TRANSPARENT)
        if (block != null) contentDescription = "${block.activityName}互动区域"
        settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            domStorageEnabled = false
            databaseEnabled = false
            blockNetworkLoads = true
            blockNetworkImage = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
                WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(byteArrayOf()))
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                disposeGame()
                onFailure()
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                callback.invoke(origin, false, false)
            }
            override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean {
                result.cancel(); return true
            }
            override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean {
                result.cancel(); return true
            }
            override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String, result: JsPromptResult): Boolean {
                result.cancel(); return true
            }
        }
        setDownloadListener { _, _, _, _, _ -> }
        if (Build.VERSION.SDK_INT >= 29) setWebViewRenderProcessClient(object : WebViewRenderProcessClient() {
            override fun onRenderProcessResponsive(view: WebView, renderer: WebViewRenderProcess?) = Unit
            override fun onRenderProcessUnresponsive(view: WebView, renderer: WebViewRenderProcess?) {
                renderer?.terminate()
                onFailure()
            }
        })
        // Base64内容不含HTML定界符，代码中的引号或闭合script标签不会逃逸到受信页面。
        val payload = JSONObject().put("code", tool?.code ?: requireNotNull(block).code)
            .apply {
                tool?.scene?.let { scene ->
                    put("library", sceneLibraries(context, tool.code))
                    put("html", scene.html).put("css", scene.css).put("probe", probe).put("dark", sceneDark)
                }
            }
            .put("instructions", block?.instructions)
            .apply { block?.simulation?.let { put("params", TeachingBlockProtocol.encodeParameters(it)) } }
        val encoded = Base64.encodeToString(payload.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val asset = when {
            tool?.scene != null -> "scene-runtime.html"
            tool != null -> "tool-runtime.html"
            else -> "game-runtime.html"
        }
        val document = context.assets.open("teaching/$asset").bufferedReader().use { it.readText() }
            .replace("/*__SIMULATION__*/", if (block?.isSimulation == true) {
                context.assets.open("teaching/simulation.js").bufferedReader().use { it.readText() }
            } else "")
            .replace("/*__SCENE_SDK__*/", if (tool?.scene != null) {
                context.assets.open("teaching/scene-sdk.js").bufferedReader().use { it.readText() }
                    .replace("/*__FIGURE__*/", context.assets.open("teaching/scene-figure.js").bufferedReader().use { it.readText() })
            } else "")
            .replace("/*__SCENE_CHECKS__*/", if (probe) {
                context.assets.open("teaching/scene-checks.js").bufferedReader().use { it.readText() }
            } else "")
            .replace("/*__SCENE_THEME__*/", if (tool?.scene != null) {
                context.assets.open("teaching/scene-theme.css").bufferedReader().use { it.readText() }
            } else "")
            .replace("__PAYLOAD__", encoded)
        loadDataWithBaseURL("https://lifeskill-game.invalid/", document, "text/html", "UTF-8", null)
    }

    // 单次读取受信宿主控件，Worker 没有向 Android 主动推送任何消息的接口。
    fun readSimulation(block: TeachingGame, callback: (String?) -> Unit) {
        evaluateJavascript("document.body.dataset.state === 'ready' ? lab.snapshot() : null") { raw ->
            if (!disposed && isAttachedToWindow) callback(runCatching {
                val values = JSONArray(raw)
                ExperimentQuestion.snapshot(block, values.getDouble(0), (1 until values.length()).map(values::getDouble))
            }.getOrNull())
        }
    }

    fun pauseGame() {
        if (!disposed) evaluateJavascript("window.pauseGame && window.pauseGame()", null)
    }

    fun disposeGame() {
        if (disposed) return
        disposed = true
        (parent as? ViewGroup)?.removeView(this)
        removeAllViews()
        destroy()
    }
}

// 只装入应用自带的脚本，模型不能指定资源路径。脚本随隔离子文档加载，不写入消息。
private fun sceneLibraries(context: Context, code: String): String {
    val libraries = buildList {
        if (Regex("""\bTHREE\b|SceneKit\s*\.\s*space\b""").containsMatchIn(code)) {
            add("three.min.js")
            add("scene-space.js")
        }
        if (Regex("""\bd3\b""").containsMatchIn(code)) add("d3.min.js")
    }
    return libraries.joinToString("\n;") { file ->
        context.assets.open("teaching/$file").bufferedReader().use { it.readText() }
    }
}
