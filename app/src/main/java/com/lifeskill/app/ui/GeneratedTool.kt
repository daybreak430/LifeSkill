package com.lifeskill.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.lifeskill.app.model.TeachingTool
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.math.roundToInt

private enum class ToolFailure(val message: String) {
    UNAVAILABLE("互动环境未能启动，请重试。"),
    TIMEOUT("互动工具运行超时，请重试。"),
    INVALID("这张互动卡暂时无法运行。"),
}

// 首次进入视口即生成可操作界面。退出后保持收起，避免自动重新创建。
@Composable
internal fun GeneratedTool(block: TeachingTool, enabled: Boolean, onRegenerate: ((String) -> Unit)?) {
    var session by remember(block) { mutableIntStateOf(0) }
    var visible by remember(block) { mutableStateOf(false) }
    Text(block.goal, Modifier.onGloballyPositioned {
        if (!visible && !it.boundsInWindow().isEmpty) visible = true
    }, color = Ink)
    if (!visible || !enabled) return
    if (session < 0) {
        Button({ session++ }, enabled = enabled, modifier = Modifier.testTag("tool-start-${block.id}")) { Text("开始操作") }
        return
    }
    key(session) {
        val context = LocalContext.current
        var failure by remember { mutableStateOf<ToolFailure?>(null) }
        var view by remember { mutableStateOf<TeachingGameWebView?>(null) }
        var event by remember { mutableStateOf<JSONArray?>(null) }
        var busy by remember { mutableStateOf(false) }
        var nodes by remember { mutableStateOf<JSONArray?>(null) }
        if (failure == null) {
            DisposableEffect(block) {
                val runtime = runCatching { TeachingGameWebView(context, tool = block) { failure = ToolFailure.UNAVAILABLE } }.getOrNull()
                view = runtime
                if (runtime == null) failure = ToolFailure.UNAVAILABLE
                onDispose { runtime?.disposeGame() }
            }
            val runtime = view
            LaunchedEffect(runtime, event) {
                if (runtime == null) return@LaunchedEffect
                val pending = event
                // 传输只使用 JSON 编码的数据，模型代码不会拼进宿主的执行上下文。
                if (pending != null && runtime.evaluate("dispatch($pending)") != "true") {
                    failure = ToolFailure.UNAVAILABLE
                    return@LaunchedEffect
                }
                repeat(100) {
                    delay(45)
                    val raw = runtime.evaluate("typeof result==='undefined'?null:result")
                    if (raw != "null") {
                        val next = runCatching { validatedNodes(raw) }.getOrNull()
                        when {
                            next != null -> nodes = next
                            raw == "\"timeout\"" -> failure = ToolFailure.TIMEOUT
                            else -> failure = ToolFailure.INVALID
                        }
                        busy = false
                        return@LaunchedEffect
                    }
                }
                failure = ToolFailure.TIMEOUT
            }
            val tree = nodes
            if (tree == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else ToolNodes(tree, enabled) { id, value ->
                // 同一时刻只接受一个动作，避免连续触摸覆盖未完成的状态更新。
                if (!busy) {
                    busy = true
                    event = JSONArray().put(id).put(value ?: JSONObject.NULL)
                }
            }
        } else {
            val canRegenerate = onRegenerate != null && failure != ToolFailure.UNAVAILABLE
            val guidance = when {
                failure != ToolFailure.INVALID || !enabled -> ""
                canRegenerate -> "可在本机重试，或请 AI 重新生成。"
                else -> "可在本机重试。"
            }
            Text(failure?.message.orEmpty() + guidance, color = Muted)
            // 仅用户主动发起普通教学追问，保留原消息，不发送运行脚本或输入值。
            if (onRegenerate != null && failure != ToolFailure.UNAVAILABLE) {
                Button({
                    onRegenerate("互动卡「${block.title}」无法运行，请重新生成一张更简单的交互卡。目标：${block.goal}。请检查每个按钮的操作和结果。")
                }) { Text("发送重做请求给 AI") }
            }
        }
        Row {
            TextButton({ session++ }, enabled = enabled) { Text(if (failure == null) "重新开始" else "在本机重试") }
            TextButton({ session = -1 }) { Text("结束操作") }
        }
    }
}

internal suspend fun TeachingGameWebView.evaluate(script: String): String = suspendCancellableCoroutine { waiting ->
    evaluateJavascript(script) { result -> if (waiting.isActive) waiting.resume(result ?: "null") }
}

// 先验证整棵树再交给 Compose。限制总数、深度和数值范围，避免异常布局或不可用的滑块。
internal fun validatedNodes(raw: String): JSONArray {
    require(raw.length <= 32_000)
    val ids = mutableSetOf<String>()
    val identifier = Regex("[a-zA-Z][a-zA-Z0-9_-]{0,39}")
    var count = 0
    fun checkGroup(nodes: JSONArray, depth: Int) {
        require(depth <= 3 && nodes.length() in 1..64)
        repeat(nodes.length()) { index ->
            val node = nodes.getJSONArray(index)
            require(++count <= 64)
            val type = node.getString(0)
            if (type in listOf("button", "toggle", "input", "slider", "choice")) {
                val id = node.getString(1)
                require(identifier.matches(id) && ids.add(id))
                require(node.getString(2).length in 1..100)
            }
            when (type) {
                "row", "box" -> {
                    val children = node.getJSONArray(1)
                    checkGroup(children, depth + 1)
                }
                "choice" -> {
                    val options = node.getJSONArray(4)
                    require(options.length() in 1..12)
                    repeat(options.length()) { require(options.getString(it).length in 1..80) }
                }
                "slider" -> {
                    val low = node.getDouble(4)
                    val high = node.getDouble(5)
                    val step = node.getDouble(6)
                    require(low in -1e7..1e7 && high in -1e7..1e7 && low.toFloat() < high.toFloat())
                    require((high-low)/step in 1.0..1000.0 && node.getDouble(3).isFinite())
                }
                "bar" -> require(node.getDouble(2).isFinite())
                "draw" -> {
                    if (node.length() > 3) {
                        val target = node.getString(3)
                        require(identifier.matches(target) && ids.add(target))
                    }
                    val shapes = node.getJSONArray(2)
                    require(shapes.length() <= 100)
                    repeat(shapes.length()) { position ->
                        val shape = shapes.getJSONArray(position)
                        val size = when (shape.getString(0)) {
                            "circle" -> 3
                            "rect", "line" -> 4
                            else -> error("未知图元")
                        }
                        for (field in 1..size) require(shape.getDouble(field) in -100.0..200.0)
                    }
                }
                "button", "toggle", "input", "text", "title", "metric" -> Unit
                else -> error("未知控件")
            }
        }
    }
    return JSONArray(raw).also { checkGroup(it, 1) }
}

private typealias Change = (String, Any?) -> Unit

@Composable
private fun ToolNodes(nodes: JSONArray, enabled: Boolean, send: Change) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(nodes.length()) { ToolNode(nodes.getJSONArray(it), enabled, send) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolNode(node: JSONArray, enabled: Boolean, send: Change) {
    val type = node.getString(0)
    val id = node.optString(1)
    val label = node.optString(2)
    val control = Modifier.fillMaxWidth().testTag("tool-$id")
    when (type) {
        "text" -> Text(id, color = Ink)
        "title" -> Text(id, style = MaterialTheme.typography.titleSmall, color = Ink)
        "metric" -> Column {
            Text(id, color = Muted)
            Text(label, style = MaterialTheme.typography.headlineSmall, color = aiColors.accent)
        }
        "bar" -> {
            Text(id, color = Ink)
            LinearProgressIndicator({ node.getDouble(2).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
        }
        "row" -> {
            val children = node.getJSONArray(1)
            // 模型可能把所有候选操作放在一行。按原顺序换行，保留原始事件 ID 和状态。
            for (start in 0 until children.length() step 2) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (index in start until minOf(start + 2, children.length())) {
                        Column(Modifier.weight(1f)) { ToolNode(children.getJSONArray(index), enabled, send) }
                    }
                }
            }
        }
        "box" -> Surface(shape = PanelShape, color = Ground) {
            Box(Modifier.padding(12.dp)) { ToolNodes(node.getJSONArray(1), enabled, send) }
        }
        "button" -> Button({ send(id, null) }, control, enabled = enabled) { Text(label) }
        "toggle" -> Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = Ink)
            Switch(node.optBoolean(3), { send(id, it) }, Modifier.testTag("tool-$id").semantics { contentDescription = label }, enabled = enabled)
        }
        "choice" -> {
            Text(label, color = Ink)
            FlowRow(control, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val options = node.getJSONArray(4)
                repeat(options.length()) { index ->
                    val option = options.getString(index)
                    FilterChip(node.optString(3) == option, { send(id, option) }, { Text(option) }, enabled = enabled)
                }
            }
        }
        "input" -> {
            var draft by remember(id, node.optString(3)) { mutableStateOf(node.optString(3)) }
            OutlinedTextField(draft, { draft = it.take(600) }, control, enabled = enabled, label = { Text(label) }, maxLines = 4)
            TextButton({ send(id, draft) }, enabled = enabled) { Text("应用修改") }
        }
        "slider" -> {
            val low = node.getDouble(4).toFloat()
            val high = node.getDouble(5).toFloat()
            val step = node.getDouble(6).toFloat()
            var current by remember(id, node) { mutableFloatStateOf(node.getDouble(3).toFloat().coerceIn(low, high)) }
            Text("$label · ${current.toString().removeSuffix(".0")}", color = Ink)
            Slider(current, { current = it }, control.semantics { contentDescription = label }, enabled = enabled, valueRange = low..high,
                steps = ((high-low)/step).roundToInt().coerceIn(1, 1000)-1,
                onValueChangeFinished = { send(id, current) })
        }
        "draw" -> {
            Text(id, color = Muted)
            val accent = aiColors.accent
            val shapes = node.getJSONArray(2)
            val target = node.optString(3)
            // 只处理点按，拖动交给外层对话列表。图元与手势使用相同的归一化坐标。
            val touch = if (!enabled || target.isBlank()) Modifier else Modifier.testTag("tool-$target")
                .pointerInput(target) {
                    detectTapGestures { point ->
                        val position = JSONObject()
                            .put("x", (100.0 * point.x / size.width).coerceIn(0.0, 100.0))
                            .put("y", (100.0 * point.y / size.height).coerceIn(0.0, 100.0))
                        send(target, position)
                    }
                }
            Canvas(Modifier.fillMaxWidth().aspectRatio(1f).then(touch)) {
                repeat(shapes.length()) { index ->
                    val shape = shapes.getJSONArray(index)
                    val kind = shape.getString(0)
                    val tint = shape.optString(if (kind == "circle") 4 else 5)
                    val color = if (tint.matches(Regex("#[0-9a-fA-F]{6}"))) Color(android.graphics.Color.parseColor(tint)) else accent
                    fun length(field: Int) = shape.getDouble(field).toFloat() * size.width / 100f
                    val origin = Offset(length(1), length(2))
                    when (kind) {
                        "circle" -> drawCircle(color, length(3).coerceAtLeast(0f), origin)
                        "line" -> drawLine(color, origin, Offset(length(3), length(4)), 2.dp.toPx())
                        "rect" -> drawRect(color, origin, Size(length(3).coerceAtLeast(0f), length(4).coerceAtLeast(0f)))
                    }
                }
            }
        }
    }
}
