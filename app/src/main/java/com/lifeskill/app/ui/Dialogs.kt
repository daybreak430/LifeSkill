package com.lifeskill.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.lifeskill.app.model.Entry
import com.lifeskill.app.model.DirectionColor
import com.lifeskill.app.model.EntryIcon
import com.lifeskill.app.model.EntryKind
import com.lifeskill.app.model.GenerationLevel
import com.lifeskill.app.model.GenerationOptions
import com.lifeskill.app.model.Library
import com.lifeskill.app.model.LibraryRules
import com.lifeskill.app.data.ConversationRepository

@Composable
internal fun EditorDialog(editor: Editor, library: Library, app: AppViewModel) {
    val initial = editor.initial
    val skill = initial.kind == EntryKind.SKILL
    val direction = initial.kind == EntryKind.DIRECTION
    val siblings = if (skill) library.childrenOf(initial.parentId).filterNot { it.id == initial.id } else emptyList()
    var name by remember(initial) { mutableStateOf(initial.name) }
    var goal by remember(initial) { mutableStateOf(initial.goal) }
    var shortName by remember(initial) { mutableStateOf(initial.shortName) }
    var selected by remember(initial) { mutableStateOf(initial.prerequisites) }
    var showPrerequisites by remember(initial) { mutableStateOf(false) }
    var showIcons by remember(initial) { mutableStateOf(false) }
    var directionColor by rememberSaveable(initial) { mutableStateOf(initial.directionColor) }
    var showColors by remember(initial) { mutableStateOf(false) }
    val nameTooLong = name.trim().length > LibraryRules.NAME_LIMIT
    val goalTooLong = goal.trim().length > LibraryRules.GOAL_LIMIT
    val invalidShortName = skill && runCatching { LibraryRules.shortName(shortName) }.isFailure
    val activeIcon = editor.icon ?: EntryIcon.default(initial.kind, initial.id)
    val iconTint = if (direction) directionTint(activeIcon, initial.id, directionColor) else Gold
    val canSave = !editor.saving && !editor.suggesting && name.isNotBlank() && !nameTooLong && !invalidShortName &&
        (!skill || goal.isNotBlank() && !goalTooLong)
    Dialog(onDismissRequest = app::closeEditor) {
        val focus = LocalFocusManager.current
        Surface(Modifier.fillMaxWidth(), shape = DialogShape, color = Panel) {
            Column {
                Text(
                    when {
                        initial.id != null -> "编辑${initial.kind.label}"
                        initial.kind == EntryKind.TREE -> "新建课程"
                        skill -> "添加一节课"
                        else -> "新增方向"
                    },
                    Modifier.padding(horizontal = 20.dp, vertical = 16.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                // 只滚动表单内容，键盘弹出和选择区展开时，底部操作仍可见。
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                        .animateContentSize(motion(Motion.Base))
                        .testTag("entry-form").padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    EditorField(
                        name, { name = it }, "${initial.kind.label}名称", !editor.saving,
                        error = if (nameTooLong) "名称最多 ${LibraryRules.NAME_LIMIT} 个字符" else null,
                        imeAction = if (skill) ImeAction.Next else ImeAction.Done,
                    )
                    if (skill) {
                        EditorField(
                            goal, { goal = it }, "学习目标", !editor.saving, minLines = 2, maxLines = 5,
                            error = if (goalTooLong) "学习目标最多 ${LibraryRules.GOAL_LIMIT} 个字符" else null,
                        )
                        EditorField(
                            shortName, { shortName = it }, "大纲简称（选填）", !editor.saving,
                            placeholder = "2–5 个字", error = if (invalidShortName) "请输入 2–5 个字" else null,
                            imeAction = ImeAction.Done,
                        )
                        if (siblings.isNotEmpty()) {
                            EditorPickerRow(
                                title = "先修课", value = if (selected.isEmpty()) "未选择" else "已选 ${selected.size} 节",
                                expanded = showPrerequisites, enabled = !editor.saving,
                                onClick = {
                                    focus.clearFocus()
                                    showPrerequisites = !showPrerequisites
                                },
                            )
                        }
                        // 展开区只负责淡入淡出，高度由表单容器统一过渡，避免两层尺寸动画互相追赶。
                        AnimatedVisibility(showPrerequisites, enter = appearFade(), exit = disappearFade()) {
                            val choices = remember(library, initial, selected) {
                                library.prerequisiteChoices(initial.parentId, initial.id, selected)
                            }
                            siblings.forEach { entry ->
                                val checked = entry.id in selected
                                val canSelect = entry.id in choices
                                val fill by androidx.compose.animation.animateColorAsState(
                                    if (checked) GoldGround else Ground, motion(Motion.Quick), label = "先修课勾选底色",
                                )
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(ControlShape)
                                        .background(fill)
                                        .toggleable(checked, enabled = canSelect && !editor.saving, role = Role.Checkbox) {
                                            selected = if (it) selected + entry.id else selected - entry.id
                                        }.padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked, onCheckedChange = null, enabled = canSelect && !editor.saving)
                                    Text(
                                        entry.name, Modifier.weight(1f).padding(start = 10.dp),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    if (!canSelect) {
                                        val reason = if (entry.id !in initial.prerequisites &&
                                            library.remainingBranches(entry.id) == 0
                                        ) "后续课时已达上限" else "不可选"
                                        Text(reason, color = Muted, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                    EditorPickerRow(
                        title = "选择图标", value = activeIcon.label, expanded = showIcons,
                        enabled = !editor.saving && !editor.suggesting,
                        onClick = {
                            focus.clearFocus()
                            showIcons = !showIcons
                            showColors = false
                        },
                        leading = {
                            Emblem(activeIcon.glyph, iconTint,
                                if (direction) iconTint.copy(alpha = .12f) else GoldGround, diameter = 32.dp)
                        },
                    )
                    AnimatedVisibility(showIcons, enter = appearFade(), exit = disappearFade()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SelectionChip(
                                label = "默认",
                                selected = editor.icon == null, onClick = {
                                    app.chooseIcon(null)
                                    showIcons = false
                                },
                                enabled = !editor.saving && !editor.suggesting,
                            )
                            EntryIcon.entries.forEach { icon ->
                                SelectionChip(
                                    label = icon.label,
                                    selected = editor.icon == icon, onClick = {
                                        app.chooseIcon(icon)
                                        showIcons = false
                                    },
                                    enabled = !editor.saving && !editor.suggesting,
                                    leadingIcon = { Mark(icon.glyph, if (editor.icon == icon) Gold else Muted, Modifier.size(16.dp)) },
                                )
                            }
                        }
                    }
                    if (direction) {
                        val canChooseColor = !editor.saving && !editor.suggesting
                        EditorPickerRow(
                            title = "图标颜色", value = directionColor?.label ?: "自动", expanded = showColors,
                            enabled = canChooseColor,
                            onClick = {
                                focus.clearFocus()
                                showColors = !showColors
                                showIcons = false
                            },
                        )
                        AnimatedVisibility(showColors, enter = appearFade(), exit = disappearFade()) {
                            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SelectionChip("自动", directionColor == null, {
                                    directionColor = null
                                    showColors = false
                                }, enabled = canChooseColor)
                                for (color in DirectionColor.entries) {
                                    SelectionChip(color.label, directionColor == color, {
                                        directionColor = color
                                        showColors = false
                                    }, enabled = canChooseColor, leadingIcon = {
                                        Box(Modifier.size(14.dp).background(color.tint(), CircleShape))
                                    })
                                }
                            }
                        }
                    }
                    AiAction(
                        label = if (editor.suggesting) "正在推荐…" else "AI 推荐图标",
                        onClick = {
                            focus.clearFocus()
                            app.suggestIcon(name, goal)
                        },
                        modifier = Modifier.align(Alignment.End),
                        enabled = name.isNotBlank() && !nameTooLong && !editor.saving && !editor.suggesting,
                    )
                    editor.iconError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                }
                HorizontalDivider(color = Line.copy(alpha = .55f))
                editor.error?.let {
                    Text(
                        it, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = app::closeEditor, enabled = !editor.saving) { Text("取消") }
                    Button(
                        onClick = {
                            focus.clearFocus()
                            app.saveEntry(initial.copy(
                                name = name, goal = goal, prerequisites = selected, icon = editor.icon, shortName = shortName,
                                directionColor = directionColor,
                            ))
                        },
                        modifier = Modifier.heightIn(min = 48.dp), enabled = canSave, shape = ControlShape,
                    ) { Text(if (editor.saving) "正在保存" else "保存") }
                }
            }
        }
    }
}

@Composable
private fun EditorField(
    value: String, onChange: (String) -> Unit, label: String, enabled: Boolean,
    minLines: Int = 1, maxLines: Int = 1, placeholder: String? = null, error: String? = null,
    imeAction: ImeAction = ImeAction.Default, keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = maxLines == 1, minLines = minLines, maxLines = maxLines, enabled = enabled,
        isError = error != null, supportingText = error?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(imeAction = imeAction, keyboardType = keyboardType), shape = ControlShape,
        colors = fieldColors(),
    )
}

private enum class CourseCountOption(val label: String, val range: IntRange?) {
    OVERVIEW("快速了解（3–5 节）", GenerationOptions.OVERVIEW),
    DETAILED("详细讲解（8–12 节）", GenerationOptions.DETAILED),
    CUSTOM("自定义", null),
}

@Composable
internal fun TreeGenerationDialog(onDismiss: () -> Unit, onConfirm: (GenerationOptions) -> Unit) {
    var level by rememberSaveable { mutableStateOf<GenerationLevel?>(null) }
    var countOption by rememberSaveable { mutableStateOf<CourseCountOption?>(null) }
    var customCount by rememberSaveable { mutableStateOf("") }
    val validCustom = customCount.toIntOrNull()?.takeIf { it in 1..GenerationOptions.COURSE_LIMIT }
    val count = if (countOption == CourseCountOption.CUSTOM) validCustom?.let { it..it } else countOption?.range
    val options = level?.let { selected -> count?.let { GenerationOptions(selected, it) } }

    AlertDialog(
        onDismissRequest = onDismiss, shape = DialogShape, containerColor = Panel,
        title = { Text("生成课程") },
        text = {
            val focus = LocalFocusManager.current
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("你的基础", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                    GenerationLevel.entries.forEach { choice ->
                        DialogRadioChoice(choice.label, level == choice) {
                            focus.clearFocus()
                            level = choice
                        }
                    }
                }
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("课时数量", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                    CourseCountOption.entries.forEach { choice ->
                        DialogRadioChoice(choice.label, countOption == choice) {
                            focus.clearFocus()
                            countOption = choice
                        }
                    }
                }
                // 选“自定义”后多出一个输入框：这里没有父级尺寸动画，所以由它自己撑开高度。
                AnimatedVisibility(countOption == CourseCountOption.CUSTOM, enter = expandFade(), exit = shrinkFade()) {
                    EditorField(
                        customCount, { customCount = it }, "课时数量（1–${GenerationOptions.COURSE_LIMIT} 节）", enabled = true,
                        error = if (customCount.isNotEmpty() && validCustom == null) {
                            "请输入 1–${GenerationOptions.COURSE_LIMIT} 的整数"
                        } else null,
                        imeAction = ImeAction.Done, keyboardType = KeyboardType.Number,
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { options?.let(onConfirm) }, enabled = options != null, shape = ControlShape) {
                Text("确认生成")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun EditorPickerRow(
    title: String, value: String, expanded: Boolean, enabled: Boolean, onClick: () -> Unit,
    leading: (@Composable () -> Unit)? = null,
) {
    val angle by animateFloatAsState(if (expanded) 90f else 0f, motion(Motion.Quick), label = "表单展开")
    Surface(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { role = Role.Button },
        shape = ControlShape, color = Raised,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Text(value, color = Muted, style = MaterialTheme.typography.labelMedium)
            Mark(Glyph.NEXT, if (enabled) Gold else Line, Modifier.rotate(angle))
        }
    }
}

@Composable
internal fun DeletionDialog(entry: Entry, library: Library, busy: Boolean, app: AppViewModel) {
    val affected = when (entry.kind) {
        EntryKind.DIRECTION -> "该方向下的 ${library.childrenOf(entry.id).size} 门课程、${library.progress(entry.id).total} 节课及相关对话和考试记录"
        EntryKind.TREE -> "课程内的 ${library.progress(entry.id).total} 节课及相关对话和考试记录"
        EntryKind.SKILL -> "本节的先修关系、完成记录和学习对话"
    }
    val retention = if (entry.kind == EntryKind.SKILL) "" else "已领取的证书会保留。"
    AlertDialog(
        onDismissRequest = app::cancelDelete,
        shape = DialogShape, containerColor = Panel,
        title = { Text("删除${entry.kind.label}") },
        text = { Text("删除「${entry.name}」将一并移除$affected。${retention}此操作无法撤销。") },
        confirmButton = {
            Button(
                onClick = app::deleteEntry, enabled = !busy, shape = ControlShape,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError),
            ) {
                Text(if (busy) "正在删除" else "删除")
            }
        },
        dismissButton = { TextButton(onClick = app::cancelDelete, enabled = !busy) { Text("取消") } },
    )
}

@Composable
internal fun ClearConversationDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = DialogShape, containerColor = Panel,
        title = { Text("清空当前会话？") },
        text = { Text("聊天记录和未添加的草稿将被永久删除。已添加的课程和学习进度会保留。") },
        confirmButton = {
            Button(
                onClick = onConfirm, shape = ControlShape,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError),
            ) { Text("清空") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun RestartLessonDialog(onDismiss: () -> Unit, onStart: (String) -> Unit) {
    var requirements by remember { mutableStateOf("") }
    val exceedsLimit = requirements.trim().length > ConversationRepository.INPUT_LIMIT
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = DialogShape, containerColor = Panel,
        title = { Text("重新学习") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("将删除本节的旧学习对话，无法恢复。已完成的进度会保留。")
                OutlinedTextField(
                    requirements, { requirements = it }, Modifier.fillMaxWidth().testTag("restart-requirements"),
                    label = { Text("本次学习要求（选填）") },
                    placeholder = { Text("例如：按零基础讲，用一个实例演示") },
                    maxLines = 4, isError = exceedsLimit, shape = ControlShape, colors = fieldColors(),
                    supportingText = if (exceedsLimit) {
                        { Text("最多 ${ConversationRepository.INPUT_LIMIT} 个字符") }
                    } else null,
                )
            }
        },
        confirmButton = {
            Button(onClick = { onStart(requirements) }, enabled = !exceedsLimit, shape = ControlShape) { Text("删除旧对话并重新学习") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
