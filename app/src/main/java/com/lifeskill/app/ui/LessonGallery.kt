package com.lifeskill.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lifeskill.app.data.attachmentBitmap
import com.lifeskill.app.data.AttachmentDraft
import com.lifeskill.app.model.ChatAttachment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

private class Zoom {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)

    fun update(target: Float, point: Offset = Offset.Zero, pan: Offset = Offset.Zero) {
        val next = target.coerceIn(1f, 5f)
        val moved = point + (offset - point) * (next / scale) + pan
        val bound = (next - 1f) / 2f
        offset = Offset(moved.x.coerceIn(-bound, bound), moved.y.coerceIn(-bound, bound))
        scale = next
    }
}

@Composable
internal fun LessonGallery(
    images: List<ChatAttachment>, index: Int, origin: androidx.compose.ui.geometry.Rect,
    select: (Int) -> Unit, load: suspend (ChatAttachment) -> AttachmentDraft, dismiss: () -> Unit,
) {
    var linked by rememberSaveable { mutableStateOf(false) }
    val zooms = remember(images) { images.map { Zoom() } }
    val entrance = remember { Animatable(if (origin.isEmpty) 1f else 0f) }
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        LaunchedEffect(Unit) { entrance.animateTo(1f, motion(Motion.Base)) }
        BoxWithConstraints(Modifier.fillMaxSize().background(Ground).safeDrawingPadding()) {
            val pair = images.size == 2 && maxWidth >= 560.dp
            val shown = if (pair) images.indices else index..index
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (pair) "对比查看" else "${index + 1} / ${images.size}", Modifier.weight(1f), color = Ink)
                    if (pair) TextButton({
                        linked = !linked
                        zooms.forEach { it.update(1f) }
                    }) { Text(if (linked) "独立缩放" else "同步缩放") }
                    TextButton(dismiss) { Text("关闭") }
                }
                Row(Modifier.weight(1f).fillMaxWidth().graphicsLayer {
                    alpha = entrance.value
                    val remaining = 1f - entrance.value
                    scaleX = 1f - (1f - (origin.width / size.width).coerceIn(.15f, 1f)) * remaining
                    scaleY = scaleX
                    translationX = (origin.center.x - size.width / 2f) * remaining
                    translationY = (origin.center.y - size.height / 2f - 88.dp.toPx()) * remaining
                }) {
                    shown.forEach { position ->
                        key(images[position].id) {
                            val image = images[position]
                            val credit = requireNotNull(image.imageCredit)
                            val zoom = zooms[if (pair && linked) 0 else position]
                            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 6.dp)) {
                                var finished by remember { mutableStateOf(false) }
                                val bitmap by produceState<android.graphics.Bitmap?>(null, image.id) {
                                    value = withContext(Dispatchers.IO) {
                                        try { attachmentBitmap(load(image).bytes, 1800) }
                                        catch (error: Exception) {
                                            if (error is CancellationException) throw error
                                            null
                                        }
                                    }
                                    finished = true
                                }
                                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("gallery-$position"),
                                    contentAlignment = Alignment.Center) {
                                    val current = bitmap
                                    if (current != null) {
                                        Image(current.asImageBitmap(), credit.title,
                                            Modifier.fillMaxSize().zoomInput(zoom, dismiss) { direction ->
                                                if (!pair) select((position + direction).coerceIn(images.indices))
                                            }.graphicsLayer {
                                                scaleX = zoom.scale
                                                scaleY = zoom.scale
                                                translationX = zoom.offset.x * size.width
                                                translationY = zoom.offset.y * size.height
                                            }, contentScale = ContentScale.Fit)
                                    } else if (!finished) Loading(Modifier.size(32.dp))
                                    else Text(if (credit.expiresAt <= System.currentTimeMillis() && credit.previewUrl != null)
                                        "预览已过期，可查看来源" else "图片暂无法显示，可查看来源", color = Muted)
                                }
                                Column(Modifier.heightIn(max = 96.dp).verticalScroll(rememberScrollState()).padding(6.dp)) {
                                    Text(credit.label.ifBlank { credit.title }, color = Ink, style = MaterialTheme.typography.titleSmall)
                                    IllustrationCredit(credit)
                                }
                                if (bitmap != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                                    TextButton({ zoom.update(if (zoom.scale > 1f) 1f else 2f) }) {
                                        Text(if (zoom.scale > 1f) "还原" else "放大")
                                    }
                                }
                            }
                        }
                    }
                }
                if (!pair && images.size > 1) Row(Modifier.fillMaxWidth()) {
                    images.forEachIndexed { page, image ->
                        FilterChip(selected = page == index, onClick = { select(page) },
                            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                            label = { Text(image.imageCredit?.label.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
                if (images.any { it.imageCredit?.previewUrl != null }) {
                    Text("搜图预览有效期为 7 天。点域名可查看原网页。", color = Muted,
                        style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(10.dp))
                }
            }
        }
    }
}

// 只有整次操作都处于原始比例且只有一根手指时才换图或关闭，避免双指松开时误触。
private fun Modifier.zoomInput(zoom: Zoom, dismiss: () -> Unit, switch: (Int) -> Unit) =
    pointerInput(zoom) {
        detectTapGestures(onDoubleTap = { point ->
            zoom.update(if (zoom.scale > 1f) 1f else 2.5f,
                Offset(point.x / size.width - .5f, point.y / size.height - .5f))
        })
    }.pointerInput(zoom) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var navigate = zoom.scale == 1f
            var travel = Offset.Zero
            var transformed = false
            do {
                val event = awaitPointerEvent()
                if (event.changes.size > 1) {
                    navigate = false
                    transformed = true
                }
                val pan = event.calculatePan()
                travel += pan
                if (travel.getDistance() > viewConfiguration.touchSlop) transformed = true
                if (!navigate && transformed && event.changes.any { it.pressed && it.previousPressed }) {
                    val point = event.calculateCentroid(useCurrent = false)
                    zoom.update(zoom.scale * event.calculateZoom(),
                        Offset(point.x / size.width - .5f, point.y / size.height - .5f),
                        Offset(pan.x / size.width, pan.y / size.height))
                }
                if (transformed) event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
            if (navigate) {
                if (travel.y > 90.dp.toPx() && travel.y > abs(travel.x)) dismiss()
                else if (abs(travel.x) > 58.dp.toPx() && abs(travel.x) > abs(travel.y)) switch(if (travel.x < 0) 1 else -1)
            }
        }
    }
