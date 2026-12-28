package com.lifeskill.app.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lifeskill.app.model.Speaker
import com.lifeskill.app.model.Turn
import com.lifeskill.app.model.TurnKind

@Composable
internal fun LessonDirectory(history: List<Turn>, dismiss: () -> Unit, jump: (Int) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("课时目录") }, text = {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            itemsIndexed(history, key = { _, turn -> turn.id }) { index, turn ->
                if (turn.speaker == Speaker.ASSISTANT) {
                    val label = when {
                        turn.kind == TurnKind.EXERCISE -> "课后练习"
                        turn.kind == TurnKind.PASSED || turn.kind == TurnKind.RETRY -> "练习反馈"
                        turn.teachingBlocks.isNotEmpty() -> "互动教学"
                        turn.attachments.any { it.imageCredit != null } -> "图片示例"
                        else -> "讲解"
                    }
                    Column(Modifier.fillMaxWidth().clickable { jump(index) }.padding(vertical = 10.dp)) {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(turn.text.trimStart('#', ' ', '*'), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }, confirmButton = { TextButton(dismiss) { Text("关闭") } })
}

@Composable
internal fun PassageQuestion(turn: Turn, dismiss: () -> Unit, insert: (String) -> Unit) {
    var excerpt by remember(turn.id) { mutableStateOf(TextFieldValue(turn.text)) }
    val range = excerpt.selection
    val selected = if (range.collapsed) turn.text else turn.text.substring(range.min, range.max)
    AlertDialog(onDismissRequest = dismiss, title = { Text("选段追问") }, text = {
        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
            Text("长按选择片段，未选择时引用整段。问题会先放入输入框。")
            OutlinedTextField(excerpt, { excerpt = it }, readOnly = true, maxLines = 6,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
            listOf("解释这段话", "举个例子", "换一种讲法", "出一道相关练习").forEach { prompt ->
                TextButton({ insert("请${prompt}：\n「$selected」") }, Modifier.fillMaxWidth()) { Text(prompt) }
            }
        }
    }, confirmButton = { TextButton(dismiss) { Text("取消") } })
}
