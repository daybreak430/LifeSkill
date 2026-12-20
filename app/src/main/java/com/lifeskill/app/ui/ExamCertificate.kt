package com.lifeskill.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.lifeskill.app.data.UsageTotal
import com.lifeskill.app.model.CertificateStyle
import com.lifeskill.app.model.CollectedCertificate
import com.lifeskill.app.model.DEFAULT_PROFILE_NAME
import com.lifeskill.app.model.ProfileAvatar
import com.lifeskill.app.model.RuleViolation
import com.lifeskill.app.model.validatedNickname
import java.time.OffsetDateTime

private val CertificateNight = Color(0xFF0B1E26)
private val CertificatePaper = Color(0xFFFFF3DA)
private val CertificateGold = Color(0xFFD0A65E)
private val CertificateInk = Color(0xFF214437)
private val CertificateViewerEnter = CubicBezierEasing(.18f, .72f, .25f, 1f)
private val CertificateViewerExit = CubicBezierEasing(.4f, 0f, .6f, 1f)

internal data class CertificateViewerControls(
    val status: AssessmentStatus, val destroy: () -> Unit, val toggleVisibility: (() -> Unit)? = null,
    val hidden: Boolean = false,
)

@Composable
internal fun IssuedCertificateDialog(
    certificate: CollectedCertificate, controls: CertificateViewerControls,
    usage: UsageTotal?, animateViewer: Boolean = false, source: Rect? = null, onClose: () -> Unit,
) {
    ExamCertificateDialog(certificate.treeName, certificate.style, certificate.recipient, certificate.avatar,
        controls = controls, collectedAt = certificate.collectedAt, isSample = certificate.isSample, usage = usage,
        animateViewer = animateViewer, source = source, onClose = onClose)
}

@Composable
internal fun ExamCertificateDialog(
    treeName: String, style: CertificateStyle, recipient: String?, avatar: ProfileAvatar, collected: Boolean = false,
    status: AssessmentStatus = AssessmentStatus(), onCollect: ((String?) -> Unit)? = null,
    controls: CertificateViewerControls? = null, collectedAt: OffsetDateTime? = null, isSample: Boolean = false,
    usage: UsageTotal? = null, animateViewer: Boolean = false, source: Rect? = null,
    onClose: () -> Unit,
) {
    var destination by remember { mutableStateOf<Offset?>(null) }
    val viewing = onCollect == null
    var opened by rememberSaveable { mutableStateOf(viewing) }
    var closing by rememberSaveable { mutableStateOf(false) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var enteringNickname by rememberSaveable { mutableStateOf(false) }
    var confirmingDestruction by rememberSaveable { mutableStateOf(false) }
    var nickname by rememberSaveable { mutableStateOf("") }
    val exiting = closing || (!viewing && collected)
    var drag by remember { mutableFloatStateOf(0f) }
    val opening = remember { Animatable(if (opened) 1f else 0f) }
    val exit = remember { Animatable(0f) }
    var viewerOpened by rememberSaveable { mutableStateOf(false) }
    val viewer = remember { Animatable(if (viewerOpened || !animateViewer) 1f else 0f) }
    val certificateScroll = rememberScrollState()
    val close by rememberUpdatedState(onClose)
    val showEnvelope by remember { derivedStateOf { opening.value < .86f } }
    val showCertificate by remember { derivedStateOf { opening.value > .32f } }
    val canCollect by remember { derivedStateOf { opening.value >= 1f } }
    val viewerActionsReady by remember { derivedStateOf { viewer.value >= .85f } }

    // 同一条时间轴先翻开封口，再抽出证书。重建页面时直接恢复已拆开的状态。
    LaunchedEffect(opened) {
        if (opened) opening.animateTo(1f, tween(720))
    }
    LaunchedEffect(exiting, animateViewer) {
        if (animateViewer) {
            // 打开与关闭共用纸面进度，刚打开就返回时从当前画面收拢。
            if (exiting) {
                viewer.animateTo(0f, tween(230, easing = CertificateViewerExit))
                close()
            } else {
                viewerOpened = true
                viewer.animateTo(1f, tween(360, easing = CertificateViewerEnter))
            }
        } else if (exiting) {
            exit.animateTo(1f, tween(240))
            close()
        }
    }

    Dialog(
        onDismissRequest = {
            if (!status.busy && controls?.status?.busy != true && !exiting) {
                when {
                    confirmingDestruction -> confirmingDestruction = false
                    enteringNickname -> enteringNickname = false
                    else -> closing = true
                }
            }
        },
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.let {
                it.setWindowAnimations(0)
                it.setDimAmount(0f)
                WindowCompat.getInsetsController(it, it.decorView).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
        }
        Box(
            Modifier.fillMaxSize().testTag("exam-certificate")
                .drawBehind { drawRect(CertificateNight.copy(alpha = .90f * viewer.value * (1f - exit.value))) }
                .safeDrawingPadding().imePadding().padding(horizontal = 24.dp, vertical = 12.dp)
                // 展柜和全屏弹窗分属不同窗口，用屏幕坐标对齐动画起点。
                .onGloballyPositioned { destination = it.positionOnScreen() + it.size.toSize().center }
                .graphicsLayer {
                    val remaining = 1f - viewer.value
                    alpha = (1f - exit.value) * motionPhase(viewer.value, 0f, .76f)
                    val origin = source?.center
                    val target = destination
                    val delta = if (origin != null && target != null) origin - target else Offset.Zero
                    translationX = delta.x * remaining
                    scaleX = 1f - (if (origin == null) .11f else .68f) * remaining - .07f * exit.value
                    scaleY = scaleX
                    translationY = (if (origin == null) 18.dp.toPx() else delta.y) * remaining + 32.dp.toPx() * exit.value
                },
            contentAlignment = Alignment.Center,
        ) {
            if (showEnvelope) {
                val interaction = if (opened || exiting) {
                    Modifier.clearAndSetSemantics { hideFromAccessibility() }
                } else {
                    Modifier.clickable(role = Role.Button, onClickLabel = "拆开信封") {
                        opened = true
                    }.pointerInput(Unit) {
                        val threshold = 32.dp.toPx()
                        detectDragGestures(
                            onDragStart = { drag = 0f },
                            onDragCancel = { drag = 0f },
                            onDragEnd = {
                                if (drag <= -threshold) opened = true
                                drag = 0f
                            },
                            onDrag = { _, delta -> drag += delta.y },
                        )
                    }
                }
                Column(
                    Modifier.widthIn(max = 244.dp).fillMaxWidth().then(interaction).graphicsLayer {
                        translationY = drag.coerceIn(-48.dp.toPx(), 0f) * .55f +
                            54.dp.toPx() * motionPhase(opening.value, .30f, .86f)
                        alpha = 1f - motionPhase(opening.value, .48f, .86f)
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CertificateEnvelope { opening.value }
                    Text("点击或上滑拆开", color = CertificatePaper, style = MaterialTheme.typography.labelLarge)
                }
            }
            val certificateBody: @Composable () -> Unit = {
                Column(
                    Modifier.widthIn(max = 360.dp).fillMaxWidth().graphicsLayer {
                        val reveal = motionPhase(opening.value, .32f, 1f)
                        alpha = motionPhase(reveal, 0f, .55f)
                        scaleX = .66f + .34f * reveal
                        scaleY = scaleX
                        translationY = 50.dp.toPx() * (1f - reveal)
                    }.verticalScroll(certificateScroll),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    CertificateCard(treeName, style, recipient ?: DEFAULT_PROFILE_NAME, avatar, collectedAt, isSample)
                    Column(
                        if (animateViewer) Modifier.graphicsLayer { alpha = motionPhase(viewer.value, .66f, 1f) } else Modifier,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (!isSample) AiUsageSummary(
                            usage, Modifier.padding(horizontal = 8.dp).testTag("certificate-ai-usage"), color = CertificatePaper,
                        )
                        if (onCollect != null) {
                            if (requested && status.error != null) AssessmentStatusText(status)
                            if (recipient != null) Text("领取后，这张证书上的署名和头像不能更改", color = CertificatePaper,
                                style = MaterialTheme.typography.bodySmall)
                            Action("领取证书", Glyph.CHECK, {
                                if (recipient == null) {
                                    enteringNickname = true
                                } else {
                                    requested = true
                                    onCollect.invoke(null)
                                }
                            }, Modifier.fillMaxWidth(), primary = true, enabled = canCollect && !exiting && !status.busy)
                        }
                    }
                }
            }
            // 证书 → 填写署名 → 删除确认是一次换内容：旧面板淡出、新面板淡入，尺寸一起过渡，
            // 不会出现两层卡片叠在一起或按钮瞬间换位置的错觉。
            val panel = when {
                enteringNickname && !exiting -> 2
                confirmingDestruction && controls != null -> 3
                showCertificate -> 1
                else -> 0
            }
            AnimatedContent(
                targetState = panel,
                transitionSpec = { contentSwap() },
                label = "证书面板",
            ) { shown ->
                when (shown) {
                    1 -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (controls != null) {
                            CertificateViewerActions(controls, exiting || !viewerActionsReady, { confirmingDestruction = true }) {
                                closing = true
                            }
                        }
                        certificateBody()
                    }
                    2 -> CertificateNicknameForm(avatar, nickname, { nickname = it }, status, cancel = { enteringNickname = false }) {
                        requested = true
                        onCollect?.invoke(it)
                    }
                    3 -> controls?.let {
                        CertificateDestructionConfirmation(isSample, it.status, it.destroy) { confirmingDestruction = false }
                    }
                }
            }
        }
    }
}

@Composable
private fun CertificateViewerActions(
    controls: CertificateViewerControls, exiting: Boolean, confirmDestruction: () -> Unit, close: () -> Unit,
) {
    val enabled = !exiting && !controls.status.busy
    var secondaryExpanded by rememberSaveable { mutableStateOf(false) }
    controls.status.error?.let { Text(it, color = CertificatePaper, style = MaterialTheme.typography.bodySmall) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            TextButton(
                onClick = { secondaryExpanded = true },
                enabled = enabled,
            ) {
                Text("更多", color = CertificatePaper)
            }
            DropdownMenu(expanded = secondaryExpanded, onDismissRequest = { secondaryExpanded = false }) {
                if (controls.toggleVisibility != null) {
                    DropdownMenuItem(
                        text = { Text(if (controls.hidden) "取消隐藏" else "隐藏该证书") },
                        onClick = {
                            secondaryExpanded = false
                            controls.toggleVisibility()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text("永久删除证书", color = MaterialTheme.colorScheme.error) },
                    onClick = {
                        secondaryExpanded = false
                        confirmDestruction()
                    },
                )
            }
        }
        TextButton(onClick = close, enabled = enabled) { Text("关闭", color = CertificatePaper) }
    }
}

@Composable
private fun CertificateDestructionConfirmation(
    isSample: Boolean, status: AssessmentStatus, destroy: () -> Unit, cancel: () -> Unit,
) {
    var submitted by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.widthIn(max = 360.dp).fillMaxWidth(), shape = DialogShape, color = Panel) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("永久删除证书？", style = MaterialTheme.typography.titleLarge)
            Text(
                if (isSample) "示例证书将从我的证书中移除，此操作无法撤销。"
                else "证书将从我的证书和已领取证书统计中移除，无法恢复或重新领取。",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (submitted) AssessmentStatusText(status)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = cancel, enabled = !status.busy) { Text("取消") }
                Button(
                    onClick = {
                        submitted = true
                        destroy()
                    },
                    enabled = !status.busy,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError),
                ) { Text("永久删除") }
            }
        }
    }
}

@Composable
private fun CertificateNicknameForm(
    avatar: ProfileAvatar,
    nickname: String, change: (String) -> Unit, status: AssessmentStatus, cancel: () -> Unit, submit: (String) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var validationError by rememberSaveable { mutableStateOf<String?>(null) }
    Surface(Modifier.widthIn(max = 360.dp).fillMaxWidth(), shape = DialogShape, color = Panel) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("填写证书署名", style = MaterialTheme.typography.titleLarge)
            NicknameField(nickname, { change(it); validationError = null }, !status.busy,
                Modifier.focusRequester(focus).testTag("certificate-nickname"))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ProfileAvatarImage(avatar, 40.dp)
                Text(nickname.trim().ifBlank { "证书署名" }, style = MaterialTheme.typography.titleMedium)
            }
            Text("保存后，昵称会改为此署名。这张证书上的署名和头像将无法更改。", color = Muted, style = MaterialTheme.typography.bodySmall)
            AssessmentStatusText(AssessmentStatus(error = validationError ?: status.error))
            Action("保存并领取", Glyph.CHECK, {
                try {
                    val valid = checkNotNull(validatedNickname(nickname, required = true))
                    keyboard?.hide()
                    submit(valid)
                } catch (error: RuleViolation) {
                    validationError = error.message
                }
            }, Modifier.fillMaxWidth(), primary = true, enabled = !status.busy)
            TextButton({ keyboard?.hide(); cancel() }, Modifier.align(Alignment.CenterHorizontally), enabled = !status.busy) {
                Text("取消")
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun CertificateEnvelope(progress: () -> Float) {
    Canvas(Modifier.fillMaxWidth().height(200.dp)) {
        val flap = motionPhase(progress(), 0f, .42f)
        val top = size.height * .27f
        val fold = Offset(center.x, top + size.height * .25f)
        val bottom = size.height - 1.dp.toPx()
        val left = 2.dp.toPx()
        val right = size.width - left
        drawRoundRect(
            CertificateInk, Offset(left, top), Size(right - left, bottom - top), CornerRadius(12.dp.toPx()),
        )
        val seam = CertificateGold.copy(alpha = .48f)
        drawLine(seam, Offset(left + 8.dp.toPx(), bottom - 4.dp.toPx()), fold, 1.dp.toPx())
        drawLine(seam, Offset(right - 8.dp.toPx(), bottom - 4.dp.toPx()), fold, 1.dp.toPx())
        val tip = Offset(fold.x, top + (fold.y - top) * (1f - 2f * flap))
        val lid = Path().apply {
            moveTo(left, top)
            lineTo(tip.x, tip.y)
            lineTo(right, top)
            close()
        }
        drawPath(lid, Color(0xFF376252))
        drawLine(seam, Offset(left, top), tip, 1.dp.toPx())
        drawLine(seam, tip, Offset(right, top), 1.dp.toPx())
        val seal = 1f - motionPhase(flap, 0f, .5f)
        drawCircle(CertificateGold.copy(alpha = seal), 11.dp.toPx() * seal, tip)
        drawCircle(CertificateInk.copy(alpha = .42f * seal), 6.dp.toPx() * seal, tip)
    }
}
