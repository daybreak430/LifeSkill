package com.lifeskill.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lifeskill.app.data.UsageTotal
import com.lifeskill.app.model.CertificateStyle
import com.lifeskill.app.model.EXAM_MAX_SCORE
import com.lifeskill.app.model.EXAM_PASS_SCORE
import com.lifeskill.app.model.Entry
import com.lifeskill.app.model.EntryIcon
import com.lifeskill.app.model.ExamAnswer
import com.lifeskill.app.model.ExamAttempt
import com.lifeskill.app.model.ExamQuestion
import com.lifeskill.app.model.ExamQuestionType
import com.lifeskill.app.model.SkillState
import kotlinx.coroutines.launch

/**
 * 考试页的阶段快照。
 *
 * 阶段切换（进考场 → 答题 → 出分 → 错题集）是一次大内容替换，用 AnimatedContent 交代。
 * 快照自带当时的答卷，退场的那一帧不会拿到新阶段的数据，因此不会出现“分数还没出来就先读分”的空值。
 */
private data class ExamStage(
    val kind: Kind,
    val attempt: ExamAttempt? = null,
    val graded: Boolean = false,
) {
    enum class Kind { REVIEW, RESULT, PAPER, LOADING, INTRO }
}

@Composable
internal fun ExamScreen(
    tree: Entry, ready: Boolean, app: AppViewModel, model: TreeAssessmentViewModel, active: Boolean,
    usage: UsageTotal?,
) {
    val attempts by model.attempts.collectAsStateWithLifecycle()
    val status by model.examStatus.collectAsStateWithLifecycle()
    val draft by model.examDraft.collectAsStateWithLifecycle()
    val certificate by model.certificate.collectAsStateWithLifecycle()
    val latest = attempts?.firstOrNull()
    val best = attempts.orEmpty().mapNotNull(ExamAttempt::score).maxOrNull()
    var reviewing by rememberSaveable { mutableStateOf(false) }
    val close = { if (reviewing) reviewing = false else app.back() }
    val stage = when {
        reviewing -> ExamStage(ExamStage.Kind.REVIEW)
        latest?.score != null -> ExamStage(ExamStage.Kind.RESULT, latest, graded = true)
        latest != null -> ExamStage(ExamStage.Kind.PAPER, latest)
        attempts == null -> ExamStage(ExamStage.Kind.LOADING)
        else -> ExamStage(ExamStage.Kind.INTRO)
    }

    BackHandler(enabled = active && reviewing) { reviewing = false }
    Column(Modifier.fillMaxSize().imePadding()) {
        PageHeader(if (reviewing) "错题集" else "结业考试", close, subtitle = tree.name) {
            if (!reviewing && latest != null && latest.score == null && best != null) {
                GlyphButton(Glyph.BOOK, "查看错题集", { reviewing = true })
            }
        }
        AnimatedContent(
            targetState = stage,
            modifier = Modifier.fillMaxWidth().weight(1f),
            // 只有阶段变化才换场；答题过程中答卷内容的更新不应该重播转场。
            contentKey = { it.kind },
            transitionSpec = {
                fadeIn(motionIn(Motion.Quick, delayMillis = Motion.Instant)) togetherWith
                    fadeOut(motionOut(Motion.Instant))
            },
            label = "考试阶段",
        ) { shown ->
            when (shown.kind) {
                ExamStage.Kind.REVIEW -> ExamReview(attempts.orEmpty(), Modifier.fillMaxSize())
                ExamStage.Kind.RESULT -> {
                    val attempt = shown.attempt
                    val score = attempt?.score
                    if (attempt != null && score != null && shown.graded) key(attempt.id) {
                        ExamResult(
                            tree.name, score, CertificateStyle.forTree(tree), certificate,
                            attempts.orEmpty().any { (it.score ?: EXAM_MAX_SCORE) < EXAM_MAX_SCORE },
                            best ?: 0, ready, status, active, model::startExam, { reviewing = true },
                            { nickname -> model.collectCertificate(attempt.id, nickname) },
                            model::destroyCertificate, usage,
                        )
                    }
                }
                ExamStage.Kind.PAPER -> shown.attempt?.let { attempt ->
                    val answers = draft?.takeIf { it.attemptId == attempt.id }?.answers ?: attempt.answers
                    key(attempt.id) {
                        ExamPaper(attempt, answers, status, { index, answer -> model.updateAnswer(attempt, index, answer) },
                            { model.submitExam(attempt) })
                    }
                }
                ExamStage.Kind.LOADING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (status.error == null) Loading() else AssessmentStatusText(status)
                }
                ExamStage.Kind.INTRO -> ExamIntro(ready, status, model::startExam)
            }
        }
    }
}

@Composable
private fun ExamIntro(ready: Boolean, status: AssessmentStatus, start: () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            EmptyState(
                if (ready) "10 道题 · 满分 $EXAM_MAX_SCORE · $EXAM_PASS_SCORE 分通过"
                else "完成全部课时后可参加考试",
            ) {
                AssessmentMedallion(EntryIcon.BOOK, 76.dp, if (ready) SkillState.AVAILABLE else SkillState.LOCKED)
            }
        }
        if (ready) item {
            Action(if (status.busy) "正在出题" else "开始考试", Glyph.BOOK, start, Modifier.fillMaxWidth(),
                primary = true, enabled = !status.busy)
        }
        item { AssessmentStatusText(status) }
    }
}

private enum class CertificateMode { COLLECT, VIEW }

@Composable
private fun ExamResult(
    treeName: String, score: Int, style: CertificateStyle, certificate: ExamCertificateContext?,
    hasMistakes: Boolean, best: Int, ready: Boolean,
    status: AssessmentStatus, active: Boolean,
    retake: () -> Unit, review: () -> Unit, collectCertificate: (String?) -> Unit, destroyCertificate: () -> Unit,
    usage: UsageTotal?,
) {
    val passed = score >= EXAM_PASS_SCORE
    val issued = certificate?.state?.issued
    val destroyed = certificate?.state?.destroyed == true
    var certificateMode by rememberSaveable { mutableStateOf<CertificateMode?>(null) }
    LaunchedEffect(destroyed) {
        if (destroyed) certificateMode = null
    }
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Surface(shape = PanelShape, color = Panel, modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AssessmentMedallion(EntryIcon.BOOK, 96.dp, score = score)
                    Text("$score 分", style = MaterialTheme.typography.headlineLarge)
                    Text(when (score) {
                        EXAM_MAX_SCORE -> "满分"
                        in EXAM_PASS_SCORE until EXAM_MAX_SCORE -> "考试通过"
                        else -> "未通过"
                    }, style = MaterialTheme.typography.titleMedium)
                    if (score != best) Text("最高 $best 分", color = Muted, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val canCollect = passed && certificate != null && !destroyed && issued == null
        if (passed && certificate != null && !destroyed) item {
            Action(
                if (issued == null) "领取结业证书" else "查看结业证书", Glyph.DIAMOND,
                { certificateMode = if (issued == null) CertificateMode.COLLECT else CertificateMode.VIEW },
                Modifier.fillMaxWidth(), primary = canCollect || !hasMistakes, enabled = !status.busy,
            )
        }
        if (hasMistakes) item {
            Action("查看错题集", Glyph.BOOK, review, Modifier.fillMaxWidth(), primary = !canCollect)
        }
        if (best < EXAM_MAX_SCORE) item {
            Action(if (status.busy) "正在出题" else "再考一次", Glyph.RESTART, retake, Modifier.fillMaxWidth(),
                enabled = ready && !status.busy)
            if (!ready) Text("完成全部课时后可再考。", color = Muted, style = MaterialTheme.typography.bodyMedium)
        }
        item { AssessmentStatusText(status) }
    }
    if (active && certificate != null && !destroyed) when (certificateMode) {
        CertificateMode.COLLECT -> ExamCertificateDialog(
            issued?.treeName ?: treeName, issued?.style ?: style, issued?.recipient ?: certificate.profile.nickname,
            issued?.avatar ?: certificate.profile.avatar,
            collected = issued != null, status = status, onCollect = collectCertificate, collectedAt = issued?.collectedAt,
            usage = usage,
        ) { certificateMode = null }
        CertificateMode.VIEW -> issued?.let {
            IssuedCertificateDialog(it, CertificateViewerControls(status, destroyCertificate), usage) { certificateMode = null }
        }
        null -> Unit
    }
}

@Composable
private fun ExamPaper(
    attempt: ExamAttempt, answers: List<ExamAnswer>, status: AssessmentStatus,
    update: (Int, ExamAnswer) -> Unit, submit: () -> Unit,
) {
    val answered = answers.map { it.selected.isNotEmpty() || it.text.isNotBlank() }
    val completed = answered.count { it }
    val firstBlank = answered.indexOf(false)
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var navigation by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    var confirm by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().testTag("exam-questions"), state = list,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(attempt.questions) { index, question ->
                ExamQuestionCard(index, question, answers[index], !status.busy) { update(index, it) }
            }
        }
        Surface(color = Panel, shadowElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AssessmentStatusText(status)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChangingText("已答 $completed / ${answers.size}", Modifier.weight(1f), color = Muted,
                        style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = { keyboard?.hide(); navigation = true }, enabled = !status.busy) {
                        Text("答题卡")
                    }
                    Action(if (status.busy) "正在批阅" else "交卷", Glyph.CHECK, {
                        keyboard?.hide()
                        confirm = true
                    }, primary = true, enabled = !status.busy)
                }
            }
        }
    }
    if (navigation) AlertDialog(
        onDismissRequest = { navigation = false },
        title = { Text("答题卡") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                answered.indices.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { index ->
                            val label = if (answered[index]) "已答" else "未答"
                            Surface(
                                onClick = {
                                    navigation = false
                                    scope.launch { list.scrollToItem(index) }
                                },
                                color = if (answered[index]) GoldGround else Raised,
                                shape = ControlShape,
                                modifier = Modifier.weight(1f).semantics { contentDescription = "第 ${index + 1} 题，$label" },
                            ) {
                                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                                    Text("${index + 1} · $label", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { navigation = false }) { Text("关闭") } },
    )
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("确认交卷？") },
        text = {
            Text(if (completed == answers.size) "交卷后，本次答案无法修改。"
                else "还有 ${answers.size - completed} 题未作答，空白题计 0 分。交卷后，本次答案无法修改。")
        },
        confirmButton = { TextButton(onClick = { confirm = false; submit() }) { Text("确认交卷") } },
        dismissButton = {
            TextButton(onClick = {
                confirm = false
                if (firstBlank >= 0) scope.launch { list.scrollToItem(firstBlank) }
            }) { Text(if (firstBlank >= 0) "去答第 ${firstBlank + 1} 题" else "继续答题") }
        },
    )
}

@Composable
private fun ExamQuestionCard(
    index: Int, question: ExamQuestion, answer: ExamAnswer, enabled: Boolean, update: (ExamAnswer) -> Unit,
) {
    Surface(shape = PanelShape, color = Panel, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${index + 1} · ${question.type.label} · ${question.type.points} 分",
                color = Gold, style = MaterialTheme.typography.labelLarge)
            Text(question.prompt, style = MaterialTheme.typography.titleSmall)
            if (question.choices.isEmpty()) {
                val legacyShort = question.type == ExamQuestionType.SHORT
                OutlinedTextField(
                    answer.text, { update(ExamAnswer(text = it)) }, Modifier.fillMaxWidth().testTag("exam-answer-$index"),
                    label = { Text("第 ${index + 1} 题答案") }, enabled = enabled,
                    minLines = if (legacyShort) 3 else 1, maxLines = if (legacyShort) 6 else 2,
                    shape = ControlShape,
                )
            } else {
                val single = question.type == ExamQuestionType.SINGLE
                Column(if (single) Modifier.selectableGroup() else Modifier) {
                    question.choices.forEachIndexed { choiceIndex, choice ->
                        val number = choiceIndex + 1
                        val selected = number in answer.selected
                        val onChange = {
                            val selection = if (single) setOf(number)
                            else if (selected) answer.selected - number else answer.selected + number
                            update(ExamAnswer(selected = selection))
                        }
                        val interaction = if (single) Modifier.selectable(selected, enabled, Role.RadioButton, onClick = onChange)
                        else Modifier.toggleable(selected, enabled, Role.Checkbox) { onChange() }
                        Row(
                            interaction.fillMaxWidth().heightIn(min = 48.dp).testTag("exam-choice-$index-$choiceIndex"),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (single) RadioButton(selected, onClick = null, enabled = enabled)
                            else Checkbox(selected, onCheckedChange = null, enabled = enabled)
                            Text("${'A' + choiceIndex}. $choice", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExamReview(attempts: List<ExamAttempt>, modifier: Modifier) {
    val graded = attempts.filter { it.score != null }
    var allRounds by rememberSaveable { mutableStateOf(false) }
    // 满分轮次没有可复习的题，默认打开最近一次有错题的考试，保留原始轮次编号。
    val latest = graded.indexOfFirst { it.score != EXAM_MAX_SCORE }
    val mistakes = graded.flatMapIndexed { index, attempt ->
        if (!allRounds && index != latest) return@flatMapIndexed emptyList()
        attempt.questions.indices.filter { attempt.marks[it].points < attempt.questions[it].type.points }
            .map { Triple(graded.size - index, attempt, it) }
    }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (graded.count { it.score != EXAM_MAX_SCORE } > 1) item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionChip("最近错题", !allRounds, { allRounds = false })
                SelectionChip("全部轮次", allRounds, { allRounds = true })
            }
        }
        if (mistakes.isEmpty()) item {
            EmptyState("暂无错题") { Emblem(Glyph.CHECK) }
        }
        itemsIndexed(mistakes, key = { _, (_, attempt, index) -> "${attempt.id}:$index" }) { _, (round, attempt, index) ->
            val question = attempt.questions[index]
            val answer = attempt.answers[index]
            val mark = attempt.marks[index]
            val selected = answer.selected.sorted().joinToString("、") { question.choices[it - 1] }
            val referenceChoices = question.correctChoices.sorted().joinToString("、") { question.choices[it - 1] }
            Surface(shape = PanelShape, color = Panel, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("第 $round 次 · 第 ${index + 1} 题 · ${mark.points}/${question.type.points} 分",
                        color = Gold, style = MaterialTheme.typography.labelLarge)
                    Text(question.prompt, style = MaterialTheme.typography.titleMedium)
                    val response = selected.ifBlank { answer.text.ifBlank { "未作答" } }
                    val reference = listOf(referenceChoices, question.reference).filter { it.isNotBlank() }
                        .distinct().joinToString("\n")
                    ReviewText("你的答案", response)
                    ReviewText("参考答案", reference)
                    val feedback = mark.feedback.trim().trimEnd('。', '.')
                    if (feedback.isNotBlank() && feedback != response.trimEnd('。', '.') && feedback != reference.trimEnd('。', '.')) {
                        ReviewText("答题反馈", mark.feedback)
                    }
                    if (question.choices.isNotEmpty()) {
                        var expanded by rememberSaveable { mutableStateOf(false) }
                        TextButton(onClick = { expanded = !expanded }) {
                            Text(if (expanded) "收起选项" else "查看全部选项")
                        }
                        if (expanded) question.choices.forEachIndexed { choice, text ->
                            Text("${'A' + choice}. $text", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewText(title: String, value: String) {
    Text(title, color = Muted, style = MaterialTheme.typography.labelMedium)
    Text(value, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun AssessmentStatusText(status: AssessmentStatus) {
    status.error?.let {
        Text(it, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}
