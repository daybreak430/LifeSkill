package com.lifeskill.app.data

import androidx.room.withTransaction
import com.lifeskill.app.ai.AiProtocol
import com.lifeskill.app.ai.missingMechanismMotion
import com.lifeskill.app.ai.ModelMessage
import com.lifeskill.app.ai.ModelSettings
import com.lifeskill.app.ai.RecoverableReply
import com.lifeskill.app.ai.SettingsStore
import com.lifeskill.app.ai.TutorReply
import com.lifeskill.app.ai.TeachingBlockProtocol
import com.lifeskill.app.model.isAvailable
import com.lifeskill.app.model.BuiltInTeaching
import com.lifeskill.app.model.SceneFailure
import com.lifeskill.app.model.TeachingTool
import com.lifeskill.app.model.TeachingAction
import com.lifeskill.app.model.TeachingInteractions
import com.lifeskill.app.model.TeachingState
import com.lifeskill.app.ai.searchInstructions
import com.lifeskill.app.ai.searchQuery
import com.lifeskill.app.ai.searchSources
import com.lifeskill.app.model.CHAT_ATTACHMENT_LIMIT
import com.lifeskill.app.model.COURSE_ATTACHMENT_TEXT_LIMIT
import com.lifeskill.app.model.ChatAttachment
import com.lifeskill.app.model.ChatMode
import com.lifeskill.app.model.ChatScope
import com.lifeskill.app.model.ConversationExport
import com.lifeskill.app.model.Entry
import com.lifeskill.app.model.EntryKind
import com.lifeskill.app.model.Exercise
import com.lifeskill.app.model.GenerationDestination
import com.lifeskill.app.model.GenerationLevel
import com.lifeskill.app.model.GenerationOptions
import com.lifeskill.app.model.GenerationPreview
import com.lifeskill.app.model.ImageCredit
import com.lifeskill.app.model.LessonTranscript
import com.lifeskill.app.model.SkillGraph
import com.lifeskill.app.model.SkillState
import com.lifeskill.app.model.SkippedPrerequisiteTier
import com.lifeskill.app.model.Speaker
import com.lifeskill.app.model.Turn
import com.lifeskill.app.model.TurnKind
import com.lifeskill.app.model.TutorRules
import com.lifeskill.app.model.RuleViolation
import com.lifeskill.app.model.conversationExport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal class ConversationRepository(
    private val database: LifeSkillDatabase,
    private val library: LibraryRepository,
    private val settings: SettingsStore,
    private val usage: AiUsageRepository,
    private val secret: SecretBox,
    private val attachments: ChatAttachments,
    imageSearch: LessonImageSearch,
    private val inspectScene: suspend (TeachingTool) -> SceneFailure?,
) {
    private val dao = database.skills()
    private val illustrations = LessonIllustrations(imageSearch, usage)

    fun watchLatestStudySkillId() = dao.watchLatestStudySkillId()

    fun watch(scope: ChatScope) = dao.watchTurns(scope.id)
        .map { turns -> turns.map { it.toTurn() } }
        .flowOn(Dispatchers.IO)

    suspend fun interact(scope: ChatScope, turnId: String, blockId: String, action: TeachingAction) = withContext(Dispatchers.IO) {
        database.withTransaction {
            val owner = requireOwner(scope)
            requireUnlockedLesson(scope, owner)
            val row = dao.turn(scope.id, turnId) ?: throw RuleViolation("这条教学消息已不存在。")
            if (scope.mode != ChatMode.TUTOR || row.speaker != Speaker.ASSISTANT.name || row.contentVersion != owner?.contentVersion) {
                throw RuleViolation("这条教学内容已更新，请重新学习。")
            }
            val turn = row.toTurn()
            val block = turn.teachingBlocks.find { it.id == blockId } ?: throw RuleViolation("这个教学组件已不存在。")
            if (!block.isAvailable) throw RuleViolation("这个教学组件已停用。")
            val updated = TeachingInteractions.apply(block, turn.teachingStates[blockId] ?: TeachingState(), action)
            val states = turn.teachingStates + (blockId to updated)
            dao.updateTurn(row.copy(teachingStates = secret.seal(TeachingBlockProtocol.encodeStates(states), "$turnId:interactions")))
        }
    }

    suspend fun exportConversation(entryId: String): ConversationExport = withContext(Dispatchers.IO) {
        val (entry, lessons, turns) = database.withTransaction {
            // 标题、课时顺序和消息取自同一份数据库快照，避免导出时的编辑打乱分节。
            val snapshot = library.snapshot()
            val entry = snapshot.byId[entryId] ?: throw RuleViolation("课程或课时已删除。")
            val lessons = when (entry.kind) {
                EntryKind.SKILL -> listOf(entry)
                EntryKind.TREE -> snapshot.childrenOf(entry.id)
                EntryKind.DIRECTION -> throw RuleViolation("请在课程或课时内导出对话。")
            }
            Triple(entry, lessons, dao.tutorTurnsForExport(entry.id).groupBy(TurnRow::chatId))
        }
        val transcripts = lessons.mapNotNull { lesson ->
            turns[ChatScope(ChatMode.TUTOR, lesson.id).id]?.let { rows ->
                LessonTranscript(lesson.name, rows.map { it.toTurn() })
            }
        }
        if (transcripts.isEmpty()) throw RuleViolation("暂无对话可导出。")
        conversationExport(entry, transcripts)
    }

    suspend fun send(
        scope: ChatScope, text: String, check: Boolean = false, webSearch: Boolean = false,
        files: List<AttachmentDraft> = emptyList(),
        deepThinking: Boolean = false,
        onRequestQueued: (String) -> Unit = {},
    ) {
        val input = text.trim()
        if (check && scope.mode != ChatMode.TUTOR) throw RuleViolation("请在 AI 老师页面做课后练习。")
        if (!check && (input.length > INPUT_LIMIT || input.isEmpty() && files.isEmpty())) {
            throw RuleViolation("请输入内容或添加附件。文字最多 ${INPUT_LIMIT} 个字符。")
        }
        if (files.size > CHAT_ATTACHMENT_LIMIT || check && files.isNotEmpty()) throw RuleViolation("本次无法添加这些附件。")
        if (files.any { it.attachment.isImage } && !withContext(Dispatchers.IO) { settings.active().supportsImages }) {
            throw RuleViolation(IMAGE_ATTACHMENT_MODEL_REQUIRED)
        }
        val kind = if (check) TurnKind.CHECK else TurnKind.MESSAGE
        queueAndRespond(
            scope, kind, if (check && input != TutorRules.EXAM_REPLY) "开始课后练习" else input,
            onRequestQueued = onRequestQueued,
            webSearch = webSearch && !check && input.isNotEmpty(),
            files = files,
            deepThinking = deepThinking,
        )
    }

    suspend fun restartLesson(
        scope: ChatScope, requirements: String, webSearch: Boolean = false, deepThinking: Boolean = false,
        onRequestQueued: (String) -> Unit = {},
    ) {
        if (scope.mode != ChatMode.TUTOR) throw RuleViolation("请在 AI 老师页面重新学习。")
        val input = requirements.trim()
        if (input.length > INPUT_LIMIT) throw RuleViolation("本次学习要求最多 ${INPUT_LIMIT} 个字符。")
        queueAndRespond(scope, TurnKind.RESTART, input, onRequestQueued = onRequestQueued, webSearch = webSearch,
            deepThinking = deepThinking)
    }

    suspend fun generateTree(
        scope: ChatScope, offerId: String, options: GenerationOptions, deepThinking: Boolean = false,
        onRequestQueued: (String) -> Unit = {},
    ) {
        if (scope.mode != ChatMode.GENERATE) throw RuleViolation("请在 AI 生成对话中确认。")
        // 与待处理消息一起加密保存，自动补试、手动重试和重启都使用已确认的设置。
        val input = JSONObject()
            .put("level", options.level.name)
            .put("minimum", options.courseCount.first)
            .put("maximum", options.courseCount.last)
            .toString()
        queueAndRespond(scope, TurnKind.GENERATE_TREE, input, offerId, onRequestQueued, deepThinking = deepThinking)
    }

    private suspend fun queueAndRespond(
        scope: ChatScope, kind: TurnKind, input: String, offerId: String? = null,
        onRequestQueued: (String) -> Unit,
        webSearch: Boolean = false,
        files: List<AttachmentDraft> = emptyList(),
        deepThinking: Boolean = false,
    ) {
        val id = database.withTransaction {
            val owner = requireOwner(scope)
            requireUnlockedLesson(scope, owner)
            if (dao.chat(scope.id) == null) dao.insertChat(ChatRow(scope.id, scope.ownerId))
            if (kind == TurnKind.RESTART) {
                // 清空和新请求一起提交，旧请求的标识也随之失效，迟到的回复无法写回。
                dao.clearTurns(scope.id)
            } else {
                val last = dao.recentTurns(scope.id, 1).firstOrNull()
                if (last?.speaker == Speaker.USER.name) throw RuleViolation("请先处理上一条待回复消息。")
                if (kind == TurnKind.GENERATE_TREE && (owner?.kind == EntryKind.TREE || last == null ||
                        last.id != offerId || last.kind != TurnKind.TREE_OFFER.name ||
                        last.contentVersion != (owner?.contentVersion ?: 0L))
                ) {
                    throw RuleViolation("上次的课程生成方案已失效，请重新说明学习要求。")
                }
                if (kind == TurnKind.CHECK) {
                    checkNotNull(owner)
                    val lastReply = last?.takeIf { it.speaker == Speaker.ASSISTANT.name && it.contentVersion == owner.contentVersion }
                        ?.let { TurnKind.valueOf(it.kind) }
                    if (input == TutorRules.EXAM_REPLY) {
                        val rounds = dao.teachingReplies(scope.id, owner.contentVersion,
                            TutorRules.teachingReplyKinds.map { it.name }, TutorRules.EXAM_TEACHING_ROUNDS)
                        if (!TutorRules.canStartExam(lastReply, rounds)) {
                            throw RuleViolation("请先完成 ${TutorRules.EXAM_TEACHING_ROUNDS} 轮讲解，或答完当前练习后再开始课后练习。")
                        }
                    } else if (lastReply != TurnKind.CHECK_OFFER) {
                        throw RuleViolation("等 AI 老师提示后再做课后练习。")
                    }
                }
            }
            val turn = Turn(newId(), Speaker.USER, kind, input, owner?.contentVersion ?: 0, attachments = files.map { it.attachment })
            // 空串标记本条消息需要搜索，成功后换成加密结果，旧消息与普通消息仍为 null。
            // 请求入队时记录开关，自动补试、重试和进程恢复都沿用发送时的选择。
            dao.insertTurn(turn.row(scope).copy(searchContext = "".takeIf { webSearch }, deepThinking = deepThinking))
            for (file in files) attachments.save(turn.id, file)
            turn.id
        }
        // 先把待处理消息标识交给界面，成功回复覆盖旧历史时才能立即隐藏重试和撤回操作。
        onRequestQueued(id)
        respond(scope, id)
    }

    suspend fun retry(scope: ChatScope, expectedId: String? = null) {
        val pending = lastPending(scope)?.takeIf { expectedId == null || it.id == expectedId } ?: return
        respond(scope, pending.id)
    }

    suspend fun discardPending(scope: ChatScope, id: String) = database.withTransaction {
        if (lastPending(scope)?.id == id) dao.deleteTurn(scope.id, id)
    }

    suspend fun clearGeneration(scope: ChatScope) {
        if (scope.mode != ChatMode.GENERATE) throw RuleViolation("请在 AI 生成对话中清空会话。")
        // 同一条 SQL 移除所有消息及待处理请求，旧回复会因请求标识失效而无法写回。
        dao.clearTurns(scope.id)
    }

    suspend fun confirmDraft(scope: ChatScope, id: String, destination: GenerationDestination) = database.withTransaction {
        if (scope.mode != ChatMode.GENERATE) throw RuleViolation("请在 AI 生成对话中确认添加。")
        val row = dao.turn(scope.id, id) ?: throw RuleViolation("这份草稿已不存在。")
        if (row.kind == TurnKind.CREATED.name) return@withTransaction
        if (row.kind != TurnKind.DRAFT.name) throw RuleViolation("这条消息没有可添加的草稿。")
        requireOwner(scope)
        val resolved = checkNotNull(AiProtocol.generation(secret.open(row.text, "$id:turn"), savedDraft = true).draft)
            .prepareNewTrees()
        val draft = resolved.draft
        val selected = when (destination) {
            is GenerationDestination.Existing -> draft.copy(directionId = destination.id, directionName = null)
            is GenerationDestination.New -> draft.copy(directionId = null, directionName = destination.name)
        }
        // 以用户选中的方向为准，写入内容和更新草稿状态一次提交。
        val result = library.applyDraft(null, selected)
        if (result.entry.kind == EntryKind.TREE) usage.attachDraft(id, result.entry.id)
        val created = Turn(id, Speaker.ASSISTANT, TurnKind.CREATED, result.summary + resolved.notice,
            row.contentVersion, resultId = result.entry.id)
        dao.updateTurn(created.row(scope).copy(sequence = row.sequence, searchContext = row.searchContext))
    }

    private suspend fun respond(scope: ChatScope, requestId: String) {
        val replyId = "reply:$requestId"
        val context = database.withTransaction {
            if (dao.turn(scope.id, replyId) != null) return@withTransaction null
            val owner = requireOwner(scope)
            val input = lastPending(scope)?.takeIf { it.id == requestId } ?: return@withTransaction null
            requireUnlockedLesson(scope, owner)
            if (owner != null && owner.contentVersion != input.contentVersion) {
                throw RuleViolation("学习内容已编辑，请重新发送这条消息。")
            }
            val recent = TutorRules.currentLesson(
                dao.recentTurns(scope.id, CONTEXT_TURNS).asReversed()
                    .filter { it.contentVersion == input.contentVersion }
                    .map { it.toTurn() },
            )
            val pending = if (scope.mode == ChatMode.TUTOR) {
                val last = dao.latestTutorTurn(scope.id, input.contentVersion)?.toTurn()
                val original = last?.exerciseId?.let { dao.exercise(scope.id, it)?.toTurn() }
                TutorRules.pendingExercise(listOfNotNull(original, last))
            } else null
            // 练习题可能已超出近期对话窗口，按待答题序号读取本轮题干。
            val askedQuestions = pending?.let {
                dao.recentTeaching(scope.id, input.contentVersion, listOf(TurnKind.EXERCISE.name), it.number)
                    .asReversed().map { row -> row.toTurn().text }
            }.orEmpty()
            val reissue = TutorRules.reissuesExercise(input, pending)
            val prompt = if (scope.mode == ChatMode.TUTOR) {
                checkNotNull(owner)
                AiProtocol.tutorPrompt(owner, pending, askedQuestions, reissue, input)
            } else {
                val current = library.snapshot()
                val candidates = current.childrenOf(owner?.id)
                val remaining = if (owner?.kind == EntryKind.TREE) {
                    candidates.associate { it.id to current.remainingBranches(it.id) }
                } else emptyMap()
                val levels = if (owner?.kind == EntryKind.TREE) {
                    SkillGraph.levels(candidates.map(Entry::id), current.edges)
                } else emptyMap()
                AiProtocol.generationPrompt(owner, candidates, remaining, levels, input.generationOptions)
            }
            val history = if (scope.mode == ChatMode.GENERATE && owner?.kind != EntryKind.TREE) {
                newTreeHistory(recent, input)
            } else recent
            val courseFiles = if (scope.mode == ChatMode.GENERATE && owner?.kind != EntryKind.TREE) {
                val lastPlan = recent.indexOfLast {
                    it.speaker == Speaker.ASSISTANT && it.kind != TurnKind.TREE_OFFER && it.kind != TurnKind.TREE_QUESTION
                }
                recent.drop(lastPlan + 1).flatMap(Turn::attachments)
            } else emptyList()
            val searchContext = dao.turn(scope.id, requestId)?.searchContext.takeIf { pending == null }
            Request(owner, input, pending, askedQuestions, reissue, searchContext,
                ModelMessage("system", prompt), history, courseFiles)
        } ?: return

        val config = withContext(Dispatchers.IO) { settings.active() }.validated()
        if (context.input.deepThinking && !config.supportsDeepThinking) {
            throw RuleViolation("当前模型不支持深度思考。请换用支持此功能的模型后重试，或撤回消息、关闭深度思考后再发送。")
        }
        val history = messageWindow(scope, context.history, config, context.courseFiles)
        val owner = context.owner
        val target = when (owner?.kind) {
            EntryKind.SKILL -> UsageTarget(courseId = owner.parentId, lessonId = owner.id)
            EntryKind.TREE -> UsageTarget(courseId = owner.id, generation = true)
            else -> UsageTarget(
                draftId = replyId.takeIf { context.input.kind == TurnKind.GENERATE_TREE },
                generation = context.input.kind == TurnKind.GENERATE_TREE,
            )
        }
        val canIllustrate = scope.mode == ChatMode.TUTOR && context.pending == null &&
            context.input.kind == TurnKind.MESSAGE && context.input.attachments.isEmpty() &&
            !declinesLessonImage(context.input.text) &&
            context.searchContext != null && config.supportsWebSearch && config.supportsImages
        // 明确只要图片的追问直接搜图，避免先用整句重复执行网页搜索。
        val imageOnly = canIllustrate && asksForLessonImage(context.input.text) &&
            Regex("图|照片|image|photo|picture", RegexOption.IGNORE_CASE).containsMatchIn(context.input.text) &&
            !Regex("最新|来源|出处|核实|网页|新闻|资料|链接").containsMatchIn(context.input.text)
        val searchResults = context.searchContext?.takeUnless { imageOnly && it.isEmpty() }?.let { saved ->
            if (!config.supportsWebSearch) throw RuleViolation("请切回 DeepSeek 后重试，或撤回后重新发送。")
            if (saved.isNotEmpty()) JSONArray(secret.open(saved, "$requestId:search"))
            else {
                val lessonName = owner?.name.takeIf { scope.mode == ChatMode.TUTOR }
                // 学习快捷回复只有操作意图，未填写重学要求时也用课时主题搜索。
                val question = when (context.input.text) {
                    TutorRules.START_REPLY, TutorRules.CONTINUE_REPLY -> lessonName ?: context.input.text
                    else -> context.input.text.ifBlank { lessonName.orEmpty() }
                }
                val query = searchQuery(question, lessonName)
                val results = usage.search(config, query, target).results
                // 搜索成功即保存证据，回复失败时复用这次结果，避免再次付费搜索。
                val stillPending = database.withTransaction {
                    val row = dao.recentTurns(scope.id, 1).firstOrNull()?.takeIf { it.id == requestId }
                        ?: return@withTransaction false
                    dao.updateTurn(row.copy(searchContext = secret.seal(results.toString(), "$requestId:search")))
                    true
                }
                if (!stillPending) return
                results
            }
        }
        val system = context.system.copy(text = buildString {
            append(context.system.text)
            if (canIllustrate) {
                append("\n\n$LESSON_IMAGE_REQUEST")
                if (imageOnly) {
                    append("\n本轮索要实拍案例。返回 teach 的 JSON，填写 reply 和 imageQuery，不生成 blocks、scene 或图片链接。")
                }
                if (asksForComparison(context.input.text)) {
                    append("\n本轮若展示实物差异，必须同时填写 imageQuery 和 compareQuery，分别对应用户所说的两个对象。")
                }
            }
            if (searchResults != null) append("\n\n${searchResults.searchInstructions()}")
        })
        val messages = listOf(system) + history
        val sources = searchResults?.searchSources()
        var fallback: TutorReply? = null
        suspend fun save(raw: String, retryInvalidScene: Boolean = false) {
            var tutor = if (scope.mode == ChatMode.TUTOR) AiProtocol.tutor(raw) else null
            if (tutor != null) {
                val tool = tutor.blocks.singleOrNull() as? TeachingTool
                if (tool?.scene != null) {
                    if (lastPending(scope)?.id != requestId) return
                    val error = if (context.input.text == TutorRules.START_REPLY && owner != null &&
                        missingMechanismMotion(owner.name, owner.goal, tool.code)
                    ) SceneFailure.MOTION else inspectScene(tool)
                    if (error != null) {
                        tutor = tutor.copy(blocks = emptyList())
                        if (retryInvalidScene && error != SceneFailure.UNAVAILABLE) {
                            fallback = tutor
                            throw RecoverableReply("场景预运行未通过。", "上次场景未通过检查（${error.reason}）。保持教学目标，用 SceneKit 简化并重新生成完整 teach 回复，含一个 scene。")
                        }
                    }
                } else if (retryInvalidScene && tutor.invalidScene) {
                    fallback = tutor
                    throw RecoverableReply("互动场景格式不完整。", "请重新生成一个完整 scene，确保 id、title、goal、html、css、js 非空，移除外部资源、内联事件和 script/style 标签。")
                }
            }
            val planVisual = asksForLessonImage(context.input.text) ||
                (isVisualQuestion(context.input.text) && tutor?.blocks.isNullOrEmpty())
            val example = if (canIllustrate && tutor != null && tutor.kind in TutorRules.teachingReplyKinds &&
                (tutor.imageQuery != null || planVisual) && lastPending(scope)?.id == requestId
            ) {
                val queryContext = if (publicImageQuery(tutor.imageQuery) == null && planVisual) {
                    // 模型漏填关键词时，对明确索图或需要观察外观的问题补做检索规划。
                    JSONObject().put("lesson", owner?.name).put("goal", owner?.goal)
                        .put("recent", JSONArray(history.takeLast(4).map { it.text.take(1_500) }))
                        .put("question", context.input.text).toString()
                } else null
                illustrations.illustrate(tutor, context.input.text, config, target, queryContext)
            } else null
            persistResponse(scope, requestId, context, raw, sources, tutor, example)
        }
        try {
            val raw = usage.complete(config, messages, structured = true, target = target,
                deepThinking = context.input.deepThinking)
            save(raw, retryInvalidScene = true)
        } catch (error: RecoverableReply) {
            // 只补试一次。沿用原请求标识，撤回、重学或已完成的请求无需再发。
            if (lastPending(scope)?.id != requestId) return
            val system = messages.first()
            val retryMessages = listOf(system.copy(text = "${system.text}\n\n${error.retryInstruction}")) + messages.drop(1)
            try {
                val corrected = usage.complete(config, retryMessages, structured = true, target = target,
                    useJsonMode = !error.retryWithoutJsonMode, deepThinking = context.input.deepThinking)
                save(corrected)
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                val readable = fallback
                if (readable != null && (failure is RuleViolation || failure is java.io.IOException)) {
                    persistResponse(scope, requestId, context, "", sources, readable, null)
                    return
                }
                if (failure !is RecoverableReply) throw failure
                throw RuleViolation(if (scope.mode == ChatMode.GENERATE) "这次没能生成可用的内容，请重试。"
                    else if (context.pending != null) "未能完成评估。答案已保留，本次还没有评估结果。"
                    else "这次没能完成回复，请重试。")
            }
        }
    }

    private suspend fun persistResponse(
        scope: ChatScope, requestId: String, context: Request, raw: String, sources: String?,
        tutor: TutorReply?, example: IllustratedLesson?,
    ) {
        val replyId = "reply:$requestId"
        database.withTransaction {
            // 请求、回复标识固定。并发重试与取消都不能二次落库或复活已删除的内容。
            if (dao.turn(scope.id, replyId) != null || lastPending(scope)?.id != requestId) return@withTransaction
            val current = requireOwner(scope)
            if (current?.contentVersion != context.owner?.contentVersion) {
                throw RuleViolation("当前项目已编辑，请重新发送这条消息。")
            }
            val turn = when (scope.mode) {
                ChatMode.GENERATE -> generationTurn(raw, current, replyId, context.input)
                ChatMode.TUTOR -> tutorTurn(checkNotNull(tutor), context, replyId)
            }
            if (context.reissue) {
                // 旧题保留在对话里，但只有替换后的题参与本轮题序和判分。
                val original = checkNotNull(dao.exercise(scope.id, checkNotNull(context.pending).id))
                dao.updateTurn(original.copy(kind = TurnKind.MESSAGE.name, exerciseId = null, exerciseNumber = null))
            }
            val images = example?.images.orEmpty()
            val reply = turn.copy(
                text = example?.text ?: turn.text, searchSources = sources,
                attachments = images.map { it.attachment },
            )
            dao.insertTurn(reply.row(scope))
            // 案例和图片原子写入，撤回或清空后不会留下孤立文件。
            images.forEach { attachments.save(replyId, it) }
        }
    }

    private suspend fun generationTurn(raw: String, owner: Entry?, id: String, input: Turn): Turn {
        val version = input.contentVersion
        val options = input.generationOptions
        val reply = AiProtocol.generation(raw)
        if (reply.kind == TurnKind.TREE_OFFER || reply.kind == TurnKind.TREE_QUESTION) {
            if (options != null || owner?.kind == EntryKind.TREE) {
                throw RecoverableReply("这次生成的课程方案不符合要求，请重试。", "请按当前入口和确认状态回答，不要返回 offer_tree 或 clarify_tree。")
            }
            return Turn(id, Speaker.ASSISTANT, reply.kind, reply.reply, version)
        }
        val draft = reply.draft ?: return Turn(id, Speaker.ASSISTANT, TurnKind.MESSAGE, reply.reply, version)
        if (owner?.kind == EntryKind.TREE) {
            val result = try {
                library.applyDraft(owner, draft)
            } catch (error: SkippedPrerequisiteTier) {
                throw RecoverableReply(
                    checkNotNull(error.message),
                    "上一版追加方案包含跨阶段的先修关系。为每节新课选择同一学习阶段的先修课，并重新输出完整 JSON。",
                )
            }
            return Turn(id, Speaker.ASSISTANT, TurnKind.CREATED, result.summary, version, resultId = result.entry.id)
        }
        if (options == null && draft.trees.isNotEmpty()) {
            throw RecoverableReply(
                "请先确认课程的生成设置。",
                "用户还未确认学习基础和课时数量。主题清楚时仅返回 offer_tree，主题不清楚时用 clarify_tree 追问。",
            )
        }
        if (options != null) {
            val courseCount = draft.trees.singleOrNull()?.skills?.size ?: 0
            if (courseCount !in options.courseCount) {
                val expected = "1 门课程，包含 ${options.courseCountLabel}课"
                throw RecoverableReply(
                    "请生成$expected。",
                    "上一版没有满足用户确认的课程数量或课时数量。请重新生成$expected，并输出完整 JSON。",
                )
            }
        }
        if (draft.skills.isNotEmpty() || (owner != null && (draft.directionId != null || draft.directionName != null)) ||
            (draft.trees.isEmpty() && (owner != null || draft.directionName == null || draft.directionId != null))
        ) {
            throw RecoverableReply("这份草稿不适用于当前操作，请重新生成。",
                "草稿与当前入口不匹配。按当前入口和确认状态重新输出完整 JSON，检查 directionId、directionName、trees 和 skills。")
        }
        try {
            library.validateNewTrees(draft.prepareNewTrees().draft.trees)
        } catch (error: RuleViolation) {
            throw RecoverableReply(
                error.message ?: "生成的课程存在冲突，请重试。",
                "上一版课程没有通过校验。${error.message.orEmpty()} 请重新生成，核对名称和各门课程的先修关系后输出完整 JSON。",
            )
        }
        return Turn(id, Speaker.ASSISTANT, TurnKind.DRAFT, raw, version, resultId = owner?.id)
    }

    private suspend fun tutorTurn(reply: TutorReply, context: Request, id: String): Turn {
        if (!context.reissue) {
            try {
                TutorRules.validateVerdict(reply.kind, reply.exerciseId, context.pending, context.input)
            } catch (error: RuleViolation) {
                // 让模型结合当前题干重新判断原答案，避免仅替换标识后接受可能评错题的结果。
                val correction = context.pending?.takeIf { context.input.kind == TurnKind.MESSAGE }?.let {
                    "请只针对当前第 ${it.number} 题重新评估最后一条用户答案。若返回判定，exerciseId 必须原样填写 ${it.id}。"
                } ?: "最后一条用户消息不是当前练习的答案。按当前状态讲解或出第 1 题，禁止返回判定。"
                throw RecoverableReply(checkNotNull(error.message), correction)
            }
        }
        val earlierQuestions = if (context.reissue) context.askedQuestions.dropLast(1) else context.askedQuestions
        val question = reply.reply.filterNot(Char::isWhitespace)
        val correction = when {
            context.reissue && reply.kind != TurnKind.EXERCISE -> "重新出本题时只返回 exercise 和完整 question。"
            (reply.kind == TurnKind.NEXT_EXERCISE || context.reissue) &&
                earlierQuestions.any { it.filterNot(Char::isWhitespace).equals(question, ignoreCase = true) } ->
                "下一题的题干重复了，请用不同知识点或情境出题。"
            context.reissue -> null
            else -> TutorRules.assessmentCorrection(reply.kind, context.pending)
        }
        if (correction != null) {
            throw RecoverableReply("AI 的练习题序或内容有误，请重试。", correction)
        }
        if (context.input.kind == TurnKind.CHECK && reply.kind != TurnKind.EXERCISE) {
            throw RecoverableReply("AI 暂未给出练习题，请重试。", "用户已开始练习，只返回 exercise 和完整的第 1 题。")
        }
        var text = if (reply.kind == TurnKind.OFF_TOPIC) {
            "我们先回到「${context.owner?.name}」。你想继续哪个知识点，或试试一个小练习？"
        } else reply.reply
        var kind = if (reply.kind == TurnKind.NEXT_EXERCISE) TurnKind.EXERCISE else reply.kind
        if (kind == TurnKind.PASSED) {
            when (library.lightFromAssessment(checkNotNull(context.owner))) {
                AssessmentLight.LIT -> text = "练习通过\n$text"
                AssessmentLight.LOCKED -> {
                    kind = TurnKind.MESSAGE
                    text = "这次练习已通过，本节暂未完成。请先完成先修课，再重新通过本节练习。\n\n$text"
                }
                AssessmentLight.UNCHANGED -> kind = TurnKind.MESSAGE
            }
        }
        val exerciseId = when (kind) {
            TurnKind.EXERCISE -> id
            TurnKind.RETRY, TurnKind.PASSED -> context.pending?.id
            else -> null
        }
        val exerciseNumber = when (reply.kind) {
            TurnKind.EXERCISE -> if (context.reissue) checkNotNull(context.pending).number else 1
            TurnKind.NEXT_EXERCISE -> checkNotNull(context.pending).number + 1
            else -> null
        }
        return Turn(id, Speaker.ASSISTANT, kind, text, context.input.contentVersion, exerciseId,
            choices = reply.choices, exerciseNumber = exerciseNumber,
            teachingBlocks = reply.blocks.takeIf { context.pending == null && kind in TutorRules.teachingReplyKinds }.orEmpty())
    }

    private suspend fun requireOwner(scope: ChatScope): Entry? {
        val id = scope.ownerId ?: return null
        val entry = library.entry(id) ?: throw RuleViolation("当前项目已删除。")
        if ((scope.mode == ChatMode.TUTOR) != (entry.kind == EntryKind.SKILL)) {
            throw RuleViolation("此对话与当前项目层级不匹配。")
        }
        return entry
    }

    private suspend fun requireUnlockedLesson(scope: ChatScope, owner: Entry?) {
        if (scope.mode == ChatMode.TUTOR && library.snapshot().skillState(checkNotNull(owner).id) == SkillState.LOCKED) {
            throw RuleViolation("完成全部先修课后才能学习本节。")
        }
    }

    private suspend fun lastPending(scope: ChatScope): Turn? =
        dao.recentTurns(scope.id, 1).firstOrNull { it.speaker == Speaker.USER.name }?.toTurn()

    private fun newTreeHistory(recent: List<Turn>, input: Turn): List<Turn> {
        val latestOffer = recent.getOrNull(recent.lastIndex - 1)?.takeIf { it.kind == TurnKind.TREE_OFFER }
        val boundary = recent.indexOfLast {
            it.speaker == Speaker.ASSISTANT && it.kind != TurnKind.TREE_QUESTION && it.id != latestOffer?.id
        }
        // 保留本轮要求和连续追问。紧接提议的补充仍可引用原主题，旧规划的用户消息不再参与。
        return recent.drop(boundary + 1).filter { turn ->
            turn.speaker == Speaker.USER || turn.kind == TurnKind.TREE_QUESTION ||
                (input.kind == TurnKind.GENERATE_TREE && turn.id == latestOffer?.id)
        }
    }

    private suspend fun messageWindow(
        scope: ChatScope, recent: List<Turn>, config: ModelSettings, courseFiles: List<ChatAttachment>,
    ): List<ModelMessage> {
        val messages = recent.map {
            val role = if (it.speaker == Speaker.USER) "user" else "assistant"
            val text = when {
                scope.mode == ChatMode.TUTOR && it.speaker == Speaker.ASSISTANT -> AiProtocol.tutorHistory(it)
                scope.mode == ChatMode.GENERATE && it.speaker == Speaker.ASSISTANT -> AiProtocol.generationHistory(it)
                it.kind == TurnKind.CHECK -> "【App 发起课后练习】请出本节课后练习的第 1 题。"
                it.kind == TurnKind.RESTART -> "【App 发起重新学习】请按本节学习目标重新组织这节课，并使用当前教学组件能力选择适合的主表达。旧课程的创建时间和旧格式不限制当前组件。" +
                    if (it.text.isNotEmpty()) "\n本次学习要求：${it.text}" else ""
                else -> it.modelText
            }
            ModelMessage(role, text)
        }
        var remaining = CONTEXT_CHARS
        val window = messages.takeLastWhile {
            remaining -= it.text.length
            remaining >= 0
        }.dropWhile { it.role != "user" }
        if (window.isEmpty()) return window
        val attachmentTurn = recent.indexOfLast { it.speaker == Speaker.USER && it.attachments.isNotEmpty() }
        if (courseFiles.isNotEmpty()) {
            // 连续提议可能收窄文本历史。资料单独汇总，供补充要求和确认生成复用。
            val supplied = courseFiles.takeLast(COURSE_ATTACHMENT_LIMIT)
            val result = window.toMutableList()
            val index = (attachmentTurn - (recent.size - window.size)).coerceAtLeast(0)
            result[index] = attachments.addToMessage(
                scope.id, result[index], supplied, config,
                required = attachmentTurn == recent.lastIndex || recent.last().kind == TurnKind.GENERATE_TREE,
                textBudget = COURSE_ATTACHMENT_TEXT_LIMIT, omittedFiles = supplied.size < courseFiles.size,
            )
            return result
        }
        // 普通教学和追加课时只附最近一条资料消息，避免反复发送整段历史原件。
        val index = attachmentTurn - (recent.size - window.size)
        if (index !in window.indices) return window
        return window.toMutableList().apply {
            this[index] = attachments.addToMessage(scope.id, this[index], recent[attachmentTurn].attachments,
                config, required = attachmentTurn == recent.lastIndex)
        }
    }

    private fun Turn.row(scope: ChatScope) = TurnRow(
        id = id, chatId = scope.id, speaker = speaker.name, kind = kind.name,
        text = secret.seal(text, "$id:turn"), contentVersion = contentVersion,
        exerciseId = exerciseId, resultId = resultId,
        choices = choices.takeIf(List<String>::isNotEmpty)?.let { secret.seal(JSONArray(it).toString(), "$id:choices") },
        exerciseNumber = exerciseNumber,
        searchContext = searchSources?.let { secret.seal(it, "$id:search") },
        attachments = attachments.takeIf { it.isNotEmpty() }?.let { files ->
            val metadata = JSONArray()
            files.forEach {
                val file = JSONObject().put("id", it.id).put("name", it.name).put("mimeType", it.mimeType)
                if (it.partial) file.put("partial", true)
                it.imageCredit?.let { credit ->
                    file.put("credit", JSONObject().put("title", credit.title).put("sourceUrl", credit.sourceUrl)
                        .put("author", credit.author).put("license", credit.license).put("licenseUrl", credit.licenseUrl)
                        .put("previewUrl", credit.previewUrl).put("expiresAt", credit.expiresAt).put("label", credit.label))
                }
                metadata.put(file)
            }
            secret.seal(metadata.toString(), "$id:attachments")
        },
        teachingBlocks = teachingBlocks.takeIf { it.isNotEmpty() }?.let {
            secret.seal(TeachingBlockProtocol.encode(it).toString(), "$id:blocks")
        },
        teachingStates = teachingStates.takeIf { it.isNotEmpty() }?.let {
            secret.seal(TeachingBlockProtocol.encodeStates(it), "$id:interactions")
        },
    )

    private fun TurnRow.toTurn(): Turn {
        val body = secret.open(text, "$id:turn")
        val turnKind = TurnKind.valueOf(kind)
        val sources = searchContext?.takeIf { speaker == Speaker.ASSISTANT.name }
            ?.let { secret.open(it, "$id:search") }
        if (turnKind == TurnKind.DRAFT) {
            val response = AiProtocol.generation(body, savedDraft = true)
            val draft = checkNotNull(response.draft)
            val preview = GenerationPreview(
                draft.trees.map { it.name }, draft.trees.sumOf { it.skills.size },
                resultId ?: draft.directionId, draft.directionName,
            )
            val summary = when {
                draft.trees.isEmpty() -> "已生成方向草稿"
                draft.trees.any { tree -> tree.skills.any { it.sourceNotes != null } } ->
                    response.reply
                else -> "已生成课程草稿"
            }
            return Turn(id, Speaker.ASSISTANT, turnKind, summary + draft.prepareNewTrees().notice,
                contentVersion, preview = preview, searchSources = sources)
        }
        if (turnKind == TurnKind.GENERATE_TREE) {
            val data = JSONObject(body)
            val options = GenerationOptions(
                GenerationLevel.valueOf(data.getString("level")), data.getInt("minimum")..data.getInt("maximum"),
            )
            return Turn(id, Speaker.USER, turnKind, options.confirmation, contentVersion, generationOptions = options,
                deepThinking = deepThinking)
        }
        return Turn(id, Speaker.valueOf(speaker), turnKind, BuiltInTeaching.exampleText(id, body), contentVersion, exerciseId, resultId, choices?.let {
            val values = JSONArray(secret.open(it, "$id:choices"))
            List(values.length()) { index -> values.getString(index) }
        }.orEmpty(), exerciseNumber = exerciseNumber, searchSources = sources,
            attachments = attachments?.let {
                val metadata = JSONArray(secret.open(it, "$id:attachments"))
                List(metadata.length()) { index ->
                    val file = metadata.getJSONObject(index)
                    val credit = file.optJSONObject("credit")?.let { image ->
                        ImageCredit(image.getString("title"), image.getString("sourceUrl"), image.getString("author"),
                            image.getString("license"), image.optString("licenseUrl").takeIf { !image.isNull("licenseUrl") },
                            image.opt("previewUrl") as? String, image.optLong("expiresAt"), image.optString("label"))
                    }
                    ChatAttachment(file.getString("id"), file.getString("name"), file.getString("mimeType"),
                        file.optBoolean("partial"), credit)
                }
            }.orEmpty(), deepThinking = deepThinking,
            teachingBlocks = teachingBlocks?.let {
                BuiltInTeaching.visibleExamples(chatId, id, TeachingBlockProtocol.decode(JSONArray(secret.open(it, "$id:blocks"))))
            }.orEmpty(),
            teachingStates = TeachingBlockProtocol.decodeStates(teachingStates?.let { secret.open(it, "$id:interactions") }))
    }

    private data class Request(
        val owner: Entry?,
        val input: Turn,
        val pending: Exercise?,
        val askedQuestions: List<String>,
        val reissue: Boolean,
        val searchContext: String?,
        val system: ModelMessage,
        val history: List<Turn>,
        val courseFiles: List<ChatAttachment>,
    )

    companion object {
        const val INPUT_LIMIT = 4_000
        private const val CONTEXT_TURNS = 16
        private const val CONTEXT_CHARS = 16_000
        private const val COURSE_ATTACHMENT_LIMIT = 6
    }
}
