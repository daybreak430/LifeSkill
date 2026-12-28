package com.lifeskill.app.model

internal data class ConversationExport(val fileName: String, val markdown: String)

internal data class LessonTranscript(val name: String, val turns: List<Turn>)

private val invalidFileNameCharacters = Regex("""[<>:"/\\|?*\p{Cntrl}]""")

internal fun conversationExport(entry: Entry, transcripts: List<LessonTranscript>): ConversationExport {
    val fileName = entry.name.replace(invalidFileNameCharacters, "_").trim().trimStart('.').ifBlank { "学习" }
    val markdown = buildString {
        appendLine("# ${entry.name.markdownInline()}")
        for (lesson in transcripts) {
            if (entry.kind == EntryKind.TREE) {
                appendLine()
                appendLine("## ${lesson.name.markdownInline()}")
            }
            for (turn in lesson.turns) {
                appendLine()
                val label = when {
                    turn.kind == TurnKind.RESTART -> "我 · 新一轮学习"
                    turn.kind == TurnKind.EXERCISE -> "AI 老师 · 课后练习 · 第 ${turn.exerciseNumber ?: 1} 题"
                    turn.speaker == Speaker.USER -> "我"
                    else -> "AI 老师"
                }
                appendLine("**$label**")
                if (turn.text.isNotEmpty() || turn.choices.isNotEmpty() || turn.searchSources != null ||
                    turn.attachments.isNotEmpty() || turn.teachingBlocks.isNotEmpty()
                ) {
                    appendLine()
                    // 用引用保留每条消息的 Markdown 结构，消息中的标题不会混入课时分节。
                    if (turn.text.isNotEmpty()) appendQuoted(turn.text)
                    turn.teachingBlocks.forEach { block ->
                        appendLine(">")
                        appendQuoted(block.markdown())
                        turn.teachingStates[block.id]?.let { state ->
                            block.interactionSummary(state).takeIf(String::isNotBlank)?.let { appendQuoted("互动记录：$it") }
                        }
                    }
                    for (attachment in turn.attachments) {
                        val credit = attachment.imageCredit
                        if (credit == null) appendLine("> 附件：${attachment.name.markdownInline()}")
                        else {
                            val title = credit.label.ifBlank { credit.title }.markdownInline()
                            val attribution = listOf(credit.author, credit.license).filter(String::isNotBlank)
                                .joinToString(" · ") { it.markdownInline() }
                            appendLine("> 图片案例：[$title](<${credit.sourceUrl}>) · $attribution")
                        }
                    }
                    if (turn.text.isNotEmpty() && turn.choices.isNotEmpty()) appendLine(">")
                    turn.choices.forEachIndexed { index, choice ->
                        appendLine("> - ${choiceAnswer(index, choice).markdownInline()}")
                    }
                    turn.searchSources?.let {
                        if (turn.text.isNotEmpty() || turn.choices.isNotEmpty()) appendLine(">")
                        appendQuoted(it)
                    }
                }
            }
        }
    }
    return ConversationExport("$fileName-对话.md", markdown)
}

private fun StringBuilder.appendQuoted(markdown: String) {
    markdown.lineSequence().forEach { appendLine(if (it.isEmpty()) ">" else "> $it") }
}

private fun String.markdownInline(): String = buildString {
    for (character in this@markdownInline) {
        if (character in "\\`*_[]<>&#~") append('\\')
        append(character)
    }
}
