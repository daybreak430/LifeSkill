package com.lifeskill.app.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lifeskill.app.AppContainer
import com.lifeskill.app.ai.ModelMessage
import com.lifeskill.app.ai.AiProtocol
import com.lifeskill.app.ai.DeepSeekBalance
import com.lifeskill.app.ai.ModelSettings
import com.lifeskill.app.ai.Provider
import com.lifeskill.app.data.EntryEdit
import com.lifeskill.app.data.AttachmentDraft
import com.lifeskill.app.data.AppearanceMode
import com.lifeskill.app.data.AppearanceSettings
import com.lifeskill.app.data.cacheConversationShare
import com.lifeskill.app.model.ChatMode
import com.lifeskill.app.model.CHAT_ATTACHMENT_LIMIT
import com.lifeskill.app.model.ChatAttachment
import com.lifeskill.app.model.ChatScope
import com.lifeskill.app.model.Entry
import com.lifeskill.app.model.EntryIcon
import com.lifeskill.app.model.EntryKind
import com.lifeskill.app.model.GenerationDestination
import com.lifeskill.app.model.GenerationOptions
import com.lifeskill.app.model.Library
import com.lifeskill.app.model.LibraryRules
import com.lifeskill.app.model.RuleViolation
import com.lifeskill.app.model.SkillState
import com.lifeskill.app.model.SkillUnlock
import com.lifeskill.app.model.Turn
import com.lifeskill.app.model.TurnKind
import com.lifeskill.app.model.TeachingAction
import com.lifeskill.app.model.unlocksSince
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal enum class Page {
    HOME, ME, PROFILE_EDIT, DIRECTION, TREE, SKILL, GENERATE, TUTOR, SETTINGS, EXAM, DIAGNOSTIC, FEYNMAN,
}

internal data class Route(val page: Page, val id: String? = null) {
    fun encode() = "${page.name}:${id.orEmpty()}"

    companion object {
        fun decode(value: String) = Route(
            Page.valueOf(value.substringBefore(':')), value.substringAfter(':').ifEmpty { null },
        )
        fun entry(entry: Entry) = Route(
            when (entry.kind) {
                EntryKind.DIRECTION -> Page.DIRECTION
                EntryKind.TREE -> Page.TREE
                EntryKind.SKILL -> Page.SKILL
            },
            entry.id,
        )
    }
}

internal data class NavigationFrame(val route: Route, val depth: Int)

internal data class Editor(
    val initial: EntryEdit,
    val saving: Boolean = false,
    val error: String? = null,
    val icon: EntryIcon? = initial.icon,
    val suggesting: Boolean = false,
    val iconError: String? = null,
)

internal class AppViewModel(
    private val container: AppContainer,
    private val state: SavedStateHandle,
    private val appearanceSettings: AppearanceSettings,
) : ViewModel() {
    private val _appearance = MutableStateFlow(appearanceSettings.load())
    val appearance = _appearance.asStateFlow()
    private val routes = state.apply {
        // 升级前停在收藏夹二级页时，从「我的」恢复展柜。
        if (get<ArrayList<String>>("routes")?.lastOrNull() == "CERTIFICATES:") {
            set("routes", arrayListOf(Route(Page.HOME).encode(), Route(Page.ME).encode()))
        }
    }.getStateFlow("routes", arrayListOf(Route(Page.HOME).encode()))
    val navigation = routes.map { NavigationFrame(Route.decode(it.last()), it.size) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, NavigationFrame(Route.decode(routes.value.last()), routes.value.size))
    private val _library = MutableStateFlow<Library?>(null)
    val library = _library.asStateFlow()
    val latestStudySkillId = container.conversations.watchLatestStudySkillId()
        .catch { error -> if (error is CancellationException) throw error }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val _editor = MutableStateFlow<Editor?>(null)
    val editor = _editor.asStateFlow()
    private val _addedEntryId = MutableStateFlow<String?>(null)
    val addedEntryId = _addedEntryId.asStateFlow()
    private val _delete = MutableStateFlow<Entry?>(null)
    val deletion = _delete.asStateFlow()
    private val _deleting = MutableStateFlow(false)
    val deleting = _deleting.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    val notice = _notice.asStateFlow()
    private var exportJob: Job? = null
    private val _conversationShare = MutableStateFlow<Uri?>(null)
    val conversationShare = _conversationShare.asStateFlow()
    private val _loadError = MutableStateFlow<String?>(null)
    val loadError = _loadError.asStateFlow()
    private val _unlocks = MutableStateFlow<List<SkillUnlock>>(emptyList())
    val unlocks = _unlocks.asStateFlow()

    init { load() }

    fun setAppearance(mode: AppearanceMode) {
        if (_appearance.value == mode) return
        appearanceSettings.save(mode)
        _appearance.value = mode
    }

    fun load() {
        _loadError.value = null
        viewModelScope.launch {
            try {
                container.library.initialize()
                container.certificates.prepareArchive()
                container.library.library.collect { current ->
                    val previous = _library.value
                    _library.value = current
                    if (previous != null) {
                        _unlocks.value = _unlocks.value.filter { it.skillId in current.byId } +
                            current.unlocksSince(previous)
                    }
                    discardMissingRoutes(current)
                }
            } catch (error: Exception) {
                _loadError.value = readable(error, "无法读取课程。")
            }
        }
    }

    fun open(route: Route) {
        val stack = routes.value
        if (stack.last() != route.encode()) state["routes"] = ArrayList(stack + route.encode())
    }

    fun selectTab(tab: Page) {
        if (Route.decode(routes.value.last()).page !in setOf(Page.HOME, Page.ME)) return
        val home = Route(Page.HOME).encode()
        when (tab) {
            Page.HOME -> state["routes"] = arrayListOf(home)
            Page.ME -> state["routes"] = arrayListOf(home, Route(Page.ME).encode())
            else -> Unit
        }
    }

    fun back() {
        val stack = routes.value
        if (stack.size <= 1) return
        val current = Route.decode(stack.last())
        val previous = stack.dropLast(1)
        val tree = if (current.page == Page.TUTOR) {
            library.value?.byId?.get(current.id)?.parentId?.let { Route(Page.TREE, it).encode() }
        } else null
        val destination = if (tree == null) previous else {
            val treeIndex = previous.lastIndexOf(tree)
            // 从首页续学直接进入对话时，历史栈里还没有对应的技能树。
            if (treeIndex >= 0) previous.take(treeIndex + 1)
            else previous.dropLastWhile { Route.decode(it).page == Page.SKILL } + tree
        }
        state["routes"] = ArrayList(destination)
    }

    fun finishUnlock(key: String) {
        _unlocks.value = _unlocks.value.filterNot { it.key == key }
    }

    fun continueStudy(skill: Entry) {
        val current = library.value ?: return
        if (skill.id !in current.byId) return
        val locked = current.skillState(skill.id) == SkillState.LOCKED
        open(if (locked) Route.entry(skill) else Route(Page.TUTOR, skill.id))
    }

    private fun discardMissingRoutes(library: Library) {
        val stack = routes.value
        val valid = stack.filter { encoded ->
            val route = Route.decode(encoded)
            val id = route.id
            id == null || id in library.byId && (route.page != Page.TUTOR || library.skillState(id) != SkillState.LOCKED)
        }
        if (valid != stack) state["routes"] = ArrayList(valid)
    }

    fun add(kind: EntryKind, parentId: String? = null) {
        _editor.value = Editor(EntryEdit(null, parentId, kind, ""))
    }

    fun edit(entry: Entry) {
        val requirements = library.value?.prerequisitesOf(entry.id).orEmpty()
        _editor.value = Editor(EntryEdit(
            entry.id, entry.parentId, entry.kind, entry.name, entry.goal, requirements, entry.icon, entry.shortName.orEmpty(),
            directionColor = entry.directionColor,
        ))
    }

    fun closeEditor() {
        if (_editor.value?.saving != true) _editor.value = null
    }

    fun saveEntry(edit: EntryEdit) {
        val editor = _editor.value?.takeUnless { it.saving || it.suggesting } ?: return
        _editor.value = editor.copy(saving = true, error = null)
        viewModelScope.launch {
            try {
                val saved = container.library.save(edit)
                if (edit.id == null) {
                    _addedEntryId.value = saved.id
                    if (saved.kind == EntryKind.TREE && Route.decode(routes.value.last()).page == Page.HOME) {
                        open(Route(Page.DIRECTION, saved.parentId))
                    }
                }
                _editor.value = null
            } catch (error: Exception) {
                _editor.value = editor.copy(error = readable(error, "保存失败，请重试。"))
            }
        }
    }

    fun finishShowingAddition(id: String) {
        if (_addedEntryId.value == id) _addedEntryId.value = null
    }

    fun restoreTeachingShowcase() {
        viewModelScope.launch {
            try {
                val course = container.library.restoreTeachingShowcase()
                _addedEntryId.value = course.id
                _notice.value = "已恢复交互教学体验"
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _notice.value = readable(error, "无法恢复演示课程，请重试。")
            }
        }
    }

    fun chooseIcon(icon: EntryIcon?) {
        val editor = _editor.value?.takeUnless { it.saving || it.suggesting } ?: return
        _editor.value = editor.copy(icon = icon, iconError = null)
    }

    fun suggestIcon(name: String, goal: String) {
        val editor = _editor.value?.takeUnless { it.saving || it.suggesting } ?: return
        _editor.value = editor.copy(suggesting = true, iconError = null)
        viewModelScope.launch {
            try {
                val data = JSONObject()
                    .put("type", editor.initial.kind.label)
                    .put("name", LibraryRules.name(name))
                    .put("description", goal.trim().take(LibraryRules.GOAL_LIMIT))
                val config = withContext(Dispatchers.IO) { container.settings.active() }
                val messages = listOf(ModelMessage("system", AiProtocol.iconPrompt()), ModelMessage("user", data.toString()))
                val icon = AiProtocol.icon(container.usage.complete(config, messages, structured = true))
                _editor.value?.takeIf { it.initial === editor.initial }?.let {
                    _editor.value = it.copy(icon = icon, suggesting = false)
                }
            } catch (error: Exception) {
                val message = readable(error, "无法推荐图标，请重试或手动选择。")
                _editor.value?.takeIf { it.initial === editor.initial }?.let {
                    _editor.value = it.copy(suggesting = false, iconError = message)
                }
            }
        }
    }

    fun confirmDelete(entry: Entry) {
        _delete.value = entry
    }

    fun cancelDelete() {
        if (!_deleting.value) _delete.value = null
    }

    fun deleteEntry() {
        val entry = _delete.value?.takeUnless { _deleting.value } ?: return
        _deleting.value = true
        viewModelScope.launch {
            try {
                container.library.delete(entry.id)
                _delete.value = null
                _notice.value = "已删除${entry.kind.label}"
            } catch (error: Exception) {
                _notice.value = readable(error, "删除失败，请重试。")
            } finally {
                _deleting.value = false
            }
        }
    }

    fun consumeNotice(text: String) {
        if (_notice.value == text) _notice.value = null
    }

    fun prepareConversationShare(entryId: String, context: Context) {
        if (exportJob?.isActive == true || _conversationShare.value != null) return
        exportJob = viewModelScope.launch {
            try {
                val document = container.conversations.exportConversation(entryId)
                _conversationShare.value = cacheConversationShare(context, document)
            } catch (error: Exception) {
                _notice.value = readable(error, "无法准备分享文件，请重试。")
            }
        }
    }

    fun openConversationShare(uri: Uri, showChooser: () -> Unit) {
        if (!_conversationShare.compareAndSet(uri, null)) return
        try {
            showChooser()
        } catch (error: Exception) {
            _notice.value = readable(error, "无法打开系统分享，请重试。")
        }
    }
}

internal data class ChatStatus(
    val working: Boolean = false,
    val restarting: Boolean = false,
    val error: String? = null,
    val draftError: String? = null,
    val requestId: String? = null,
    val clearing: Boolean = false,
)

internal data class ChatHistory(
    val turns: List<Turn> = emptyList(),
    val celebrationId: String? = null,
    val loaded: Boolean = true,
)

internal data class ChatModelFeatures(val webSearch: Boolean, val deepThinking: Boolean)

internal class ChatViewModel(container: AppContainer, private val scope: ChatScope) : ViewModel() {
    private val repository = container.conversations
    private val attachmentStore = container.attachments
    private val _attachmentDrafts = MutableStateFlow<List<AttachmentDraft>>(emptyList())
    val attachmentDrafts = _attachmentDrafts.asStateFlow()
    private val _attachmentStatus = MutableStateFlow(AttachmentStatus())
    val attachmentStatus = _attachmentStatus.asStateFlow()
    private var importingAttachments: Job? = null
    private val settings = container.settings
    private val _status = MutableStateFlow(ChatStatus())
    private val _modelFeatures = MutableStateFlow<ChatModelFeatures?>(null)
    val modelFeatures = _modelFeatures.asStateFlow()
    private var runningAction: Job? = null
    private val interactionMutex = Mutex()
    val status = _status.asStateFlow()
    val history = repository.watch(scope)
        .runningFold<List<Turn>, ChatHistory?>(null) { previous, turns ->
            val last = turns.lastOrNull()
            // 通过消息与点亮在同一事务提交，首份历史和撤回后重新露出的旧消息不触发庆祝。
            val celebration = if (previous != null && last?.kind == TurnKind.PASSED &&
                (previous.celebrationId == last.id || previous.turns.none { it.id == last.id })
            ) last.id else null
            ChatHistory(turns, celebration)
        }
        .filterNotNull()
        .catch { error ->
            if (error is CancellationException) throw error
            _status.value = ChatStatus(error = "无法读取本机对话记录。")
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatHistory(loaded = false))

    suspend fun refreshModelFeatures() {
        _modelFeatures.value = null
        _modelFeatures.value = withContext(Dispatchers.IO) {
            runCatching { settings.active() }.getOrNull().let { config ->
                ChatModelFeatures(config?.supportsWebSearch == true, config?.supportsDeepThinking == true)
            }
        }
    }

    fun addAttachments(uris: List<Uri>, camera: Boolean = false, onFinished: () -> Unit = {}) {
        if (uris.isEmpty() || _attachmentStatus.value.loading) {
            onFinished()
            return
        }
        val slots = CHAT_ATTACHMENT_LIMIT - _attachmentDrafts.value.size
        _attachmentStatus.value = AttachmentStatus(loading = true)
        importingAttachments = viewModelScope.launch {
            try {
                var notice = "每条消息最多添加 ${CHAT_ATTACHMENT_LIMIT} 个附件。".takeIf { uris.size > slots }
                for (uri in uris.take(slots)) {
                    try {
                        _attachmentDrafts.value += attachmentStore.import(uri, camera) {
                            runCatching { settings.active().supportsImages }.getOrDefault(false)
                        }
                    } catch (error: Exception) {
                        notice = readable(error, "无法读取附件。")
                    }
                }
                _attachmentStatus.value = AttachmentStatus(message = notice)
            } finally {
                onFinished()
            }
        }
    }

    fun removeAttachment(id: String) {
        _attachmentDrafts.value = _attachmentDrafts.value.filterNot { it.attachment.id == id }
        _attachmentStatus.value = _attachmentStatus.value.copy(message = null)
    }

    fun showAttachmentMessage(message: String) {
        _attachmentStatus.value = _attachmentStatus.value.copy(message = message)
    }

    fun clearAttachments() {
        importingAttachments?.cancel()
        _attachmentDrafts.value = emptyList()
        _attachmentStatus.value = AttachmentStatus()
    }

    suspend fun loadAttachment(attachment: ChatAttachment): AttachmentDraft =
        _attachmentDrafts.value.firstOrNull { it.attachment.id == attachment.id } ?: attachmentStore.load(scope.id, attachment)

    fun send(text: String, check: Boolean = false, webSearch: Boolean = false,
        includeAttachments: Boolean = false, deepThinking: Boolean = false, onSent: () -> Unit = {},
    ) = runQueued { onQueued ->
        // 先等已提交的互动落库，紧接着发出的追问才能带上刚才的选择和观察结果。
        interactionMutex.withLock { }
        val files = if (includeAttachments) _attachmentDrafts.value else emptyList()
        repository.send(scope, text, check, webSearch, files, deepThinking) { id ->
            onQueued(id)
            if (includeAttachments) clearAttachments()
            onSent()
        }
    }

    fun interact(turnId: String, blockId: String, action: TeachingAction) {
        viewModelScope.launch {
            try {
                interactionMutex.withLock { repository.interact(scope, turnId, blockId, action) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _status.value = _status.value.copy(error = readable(error, "无法保存互动结果。"))
            }
        }
    }

    fun generateTree(offerId: String, options: GenerationOptions, deepThinking: Boolean) = runQueued { onQueued ->
        repository.generateTree(scope, offerId, options, deepThinking, onQueued)
    }

    fun restartLesson(requirements: String, webSearch: Boolean, deepThinking: Boolean) = runQueued(restarting = true) { onQueued ->
        repository.restartLesson(scope, requirements, webSearch, deepThinking, onQueued)
    }

    fun retry(turn: Turn) = run(requestId = turn.id, restarting = turn.kind == TurnKind.RESTART) { repository.retry(scope, turn.id) }
    fun discard(turn: Turn) = run(requestId = turn.id) { repository.discardPending(scope, turn.id) }
    fun editPending(turn: Turn, onRestored: () -> Unit) = run(requestId = turn.id) {
        val restored = turn.attachments.map { attachmentStore.load(scope.id, it) }
        repository.discardPending(scope, turn.id)
        _attachmentDrafts.value = restored
        _attachmentStatus.value = AttachmentStatus()
        onRestored()
    }
    fun clearConversation() = run(clearing = true) { repository.clearGeneration(scope) }
    fun confirmDraft(id: String, destination: GenerationDestination) = run(addingDraft = true) {
        repository.confirmDraft(scope, id, destination)
    }

    fun clearDraftError() {
        _status.value = _status.value.copy(draftError = null)
    }

    private fun run(
        addingDraft: Boolean = false, requestId: String? = null, clearing: Boolean = false, restarting: Boolean = false, action: suspend () -> Unit,
    ) {
        execute(addingDraft, requestId, clearing, restarting) { action() }
    }

    private fun runQueued(restarting: Boolean = false, action: suspend (onRequestQueued: (String) -> Unit) -> Unit) {
        execute(addingDraft = false, initialRequestId = null, clearing = false, restarting = restarting, action = action)
    }

    private fun execute(
        addingDraft: Boolean, initialRequestId: String?, clearing: Boolean, restarting: Boolean = false,
        action: suspend (onRequestQueued: (String) -> Unit) -> Unit,
    ) {
        if (_status.value.clearing || (_status.value.working && !clearing)) return
        if (clearing) runningAction?.cancel()
        var requestId = initialRequestId
        _status.value = ChatStatus(working = true, restarting = restarting, requestId = requestId, clearing = clearing)
        runningAction = viewModelScope.launch {
            try {
                action { queuedId ->
                    requestId = queuedId
                    _status.value = _status.value.copy(requestId = queuedId)
                }
                ensureActive()
                _status.value = ChatStatus(requestId = requestId)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                ensureActive()
                _status.value = if (addingDraft) ChatStatus(draftError = readable(error, "添加失败，请重试。"))
                else ChatStatus(
                    error = readable(error, if (clearing) "清空会话失败，请重试。" else "本次请求失败，请重试。"),
                    requestId = requestId,
                )
            }
        }
    }
}

internal data class AttachmentStatus(val loading: Boolean = false, val message: String? = null)

internal data class SettingsStatus(
    val saving: Boolean = false,
    val activeProvider: Provider? = null,
    val activeModel: String? = null,
    val loaded: ModelSettings? = null,
    val config: ModelSettings? = null,
    val working: Boolean = false,
    val message: String? = null,
    val error: Boolean = false,
    val balance: DeepSeekBalance? = null,
    val balanceWorking: Boolean = false,
    val balanceMessage: String? = null,
) {
    val edited get() = config != loaded
    val unsaved get() = edited || config?.provider != activeProvider
}

internal class SettingsViewModel(private val container: AppContainer) : ViewModel() {
    private val _status = MutableStateFlow(SettingsStatus())
    val status = _status.asStateFlow()
    private var balanceRequest: Job? = null
    private var operation: Job? = null

    fun leave() {
        operation?.cancel()
        resetBalance()
        _status.value = SettingsStatus()
    }

    fun load(provider: Provider? = null) {
        if (_status.value.working) return
        resetBalance()
        run {
            withContext(Dispatchers.IO) {
                val active = container.settings.active()
                val config = if (provider == null || provider == active.provider) active else container.settings.load(provider)
                SettingsStatus(activeProvider = active.provider, activeModel = active.model, loaded = config, config = config)
            }
        }
    }

    fun edit(config: ModelSettings) {
        resetBalance()
        _status.value = _status.value.copy(
            config = config,
            message = null,
            error = false,
        )
    }

    fun save() {
        val config = _status.value.config ?: return
        run(saving = true) {
            withContext(Dispatchers.IO) { container.settings.save(config) }
            val saved = config.validated(requireKey = false)
            _status.value.copy(
                activeProvider = saved.provider, activeModel = saved.model, loaded = saved, config = saved,
                working = false, saving = false, message = "已保存为当前模型",
            )
        }
    }

    fun test() {
        val config = _status.value.config ?: return
        run {
            val input = listOf(ModelMessage("user", "请简短回复「连接成功」。"))
            container.usage.complete(config.validated(), input, structured = false)
            _status.value.copy(working = false, message = if (_status.value.unsaved) "连接成功，保存后生效" else "连接成功")
        }
    }

    fun refreshBalance() {
        val state = _status.value
        val config = state.config ?: return
        if (config.provider != Provider.DEEPSEEK || config.apiKey.isBlank() || state.working || state.balanceWorking) return
        _status.value = state.copy(balanceWorking = true, balanceMessage = null)
        balanceRequest = viewModelScope.launch {
            try {
                val balance = container.gateway.balance(config.validated())
                ensureActive()
                _status.value = _status.value.copy(balance = balance, balanceWorking = false)
            } catch (error: Exception) {
                ensureActive()
                _status.value = _status.value.copy(
                    balance = null,
                    balanceWorking = false,
                    balanceMessage = readable(error, "余额查询失败，请重试。"),
                )
            }
        }
    }

    private fun resetBalance() {
        // 切换服务商或编辑密钥后，迟到的查询结果不能显示为当前账户的余额。
        balanceRequest?.cancel()
        balanceRequest = null
        _status.value = _status.value.copy(balance = null, balanceWorking = false, balanceMessage = null)
    }

    private fun run(saving: Boolean = false, action: suspend () -> SettingsStatus) {
        if (_status.value.working) return
        _status.value = _status.value.copy(working = true, saving = saving, message = null, error = false)
        operation = viewModelScope.launch {
            try {
                _status.value = action()
            } catch (error: Exception) {
                _status.value = _status.value.copy(working = false, saving = false, message = readable(error, "模型设置操作失败。"), error = true)
            }
        }
    }
}

internal fun readable(error: Exception, fallback: String): String = when (error) {
    is CancellationException -> throw error
    is RuleViolation -> error.message ?: fallback
    else -> fallback
}
