package com.lifeskill.app.data

import androidx.room.withTransaction
import com.lifeskill.app.ai.GenerationDraft
import com.lifeskill.app.ai.SkillDraft
import com.lifeskill.app.ai.TreeDraft
import com.lifeskill.app.ai.TeachingBlockProtocol
import com.lifeskill.app.model.BuiltInTeaching
import com.lifeskill.app.model.isAvailable
import com.lifeskill.app.model.BuiltInTeachingItem
import com.lifeskill.app.model.BuiltInTeachingLesson
import com.lifeskill.app.model.ChatMode
import com.lifeskill.app.model.ChatScope
import com.lifeskill.app.model.Speaker
import com.lifeskill.app.model.TurnKind
import com.lifeskill.app.model.DirectionColor
import com.lifeskill.app.model.Edge
import com.lifeskill.app.model.Entry
import com.lifeskill.app.model.EntryIcon
import com.lifeskill.app.model.EntryKind
import com.lifeskill.app.model.GeneratedEntryIcons
import com.lifeskill.app.model.Library
import com.lifeskill.app.model.LegacyTeachingDemo
import com.lifeskill.app.model.LibraryRules
import com.lifeskill.app.model.Mastery
import com.lifeskill.app.model.RuleViolation
import com.lifeskill.app.model.SkillGraph
import com.lifeskill.app.model.SkillState
import com.lifeskill.app.model.TeachingState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import java.util.UUID

internal data class EntryEdit(
    val id: String?,
    val parentId: String?,
    val kind: EntryKind,
    val name: String,
    val goal: String = "",
    val prerequisites: Set<String> = emptySet(),
    val icon: EntryIcon? = null,
    val shortName: String = "",
    val directionColor: DirectionColor? = null,
)

internal data class Creation(val entry: Entry, val directions: Int, val trees: Int, val skills: Int) {
    val summary get() = listOfNotNull(
        directions.takeIf { it > 0 }?.let { "${it} 个方向" },
        trees.takeIf { it > 0 }?.let { "${it} 门课程" },
        skills.takeIf { it > 0 }?.let { "${it} 节课" },
    ).joinToString("、", prefix = "已添加 ")
}

internal enum class AssessmentLight { LIT, LOCKED, UNCHANGED }

internal class LibraryRepository(
    private val database: LifeSkillDatabase, private val secret: SecretBox,
    private val legacyShowcaseFixture: Boolean = false,
) {
    // 旧版课程包括改名和自建课时，一律按稳定 ID 隐藏，保留原始密文和关联记录。
    private fun LibraryRows.visible(): LibraryRows {
        if (legacyShowcaseFixture) return this
        val hidden = entries.filter { it.id == BuiltInTeaching.COURSE_ID || it.parentId == BuiltInTeaching.COURSE_ID }
            .mapTo(hashSetOf()) { it.id }
        if (hidden.isEmpty()) return this
        return LibraryRows(entries.filterNot { it.id in hidden },
            edges.filterNot { it.skillId in hidden || it.prerequisiteId in hidden })
    }

    private val dao = database.skills()
    private data class DecodedEntry(val row: EntryRow, val entry: Entry)
    private data class SafeLegacyDemo(val demo: LegacyTeachingDemo, val states: Map<String, TeachingState>)

    // 只复用与本次 Room 读出的行匹配的解密结果，避免每次变更都重新解密整个库。
    @Volatile private var observedEntries = emptyMap<String, DecodedEntry>()

    val library = database.invalidationTracker.createFlow("entries", "edges")
        .map {
            val rows = dao.library().visible()
            val previous = observedEntries
            val decoded = rows.entries.associate { row ->
                row.id to (previous[row.id]?.takeIf { it.row == row } ?: DecodedEntry(row, row.toEntry()))
            }
            observedEntries = decoded
            Library(decoded.values.map(DecodedEntry::entry), rows.edges.map { Edge(it.skillId, it.prerequisiteId) })
        }
        .flowOn(Dispatchers.IO)

    suspend fun initialize() = database.withTransaction {
        if (!dao.initialized()) {
            listOf("本职工作", "副业拓展", "爱好精进", "实用技能", "新领域").forEachIndexed { index, name ->
                dao.insertEntry(Entry("preset-$index", null, EntryKind.DIRECTION, name).row(index.toLong()))
            }
            dao.insertBootstrap(BootstrapRow())
        }
        if (legacyShowcaseFixture) installTeachingShowcase()
    }

    private suspend fun installTeachingShowcase() {
        var course = dao.entry(BuiltInTeaching.COURSE_ID)
        // 安装标记独立于课程行：升级可追加新类型，但不会重建用户主动删除的课程或课时。
        if (dao.initialized(BuiltInTeaching.INSTALL_MARKER) && course == null) return
        if (course == null) {
            val parent = dao.entry(BuiltInTeaching.PREFERRED_PARENT_ID) ?: dao.siblings(null).firstOrNull() ?: Entry(
                BuiltInTeaching.FALLBACK_PARENT_ID, null, EntryKind.DIRECTION, "新领域",
            ).row(dao.nextPosition()).also { dao.insertEntry(it) }
            course = Entry(BuiltInTeaching.COURSE_ID, parent.id, EntryKind.TREE, BuiltInTeaching.COURSE_NAME,
                icon = EntryIcon.EXPLORE).row(dao.nextPosition())
            dao.insertEntry(course)
        }
        val removableLegacy = collectSafeLegacyDemos()
        for (lesson in BuiltInTeaching.lessons) {
            val installed = dao.initialized(lesson.installMarker)
            val existing = dao.entry(lesson.id)
            // 课程节点被用户删除后不再重建；组件标记仍可用于确认曾经安装过。
            if (installed && existing == null) continue
            if (existing == null) {
                dao.insertEntry(Entry(lesson.id, course.id, EntryKind.SKILL, lesson.name, lesson.goal,
                    icon = lesson.icon, shortName = lesson.shortName).row(dao.nextPosition()))
            }
            val scope = ChatScope(ChatMode.TUTOR, lesson.id)
            if (dao.chat(scope.id) == null) dao.insertChat(ChatRow(scope.id, lesson.id))
            installTeachingItems(lesson, installed, removableLegacy)
            if (!installed) dao.insertBootstrap(BootstrapRow(lesson.installMarker))
        }
        // 只清理确认未被改名、改写目标或追加对话的旧示例；其余内容作为用户项目保留。
        removableLegacy.forEach { dao.deleteEntry(it.demo.id) }
        if (!dao.initialized(BuiltInTeaching.INSTALL_MARKER)) dao.insertBootstrap(BootstrapRow(BuiltInTeaching.INSTALL_MARKER))
    }

    suspend fun restoreTeachingShowcase(): Entry = database.withTransaction {
        check(legacyShowcaseFixture)
        dao.entry(BuiltInTeaching.COURSE_ID)?.let { return@withTransaction it.toEntry() }
        // 只有用户主动选择恢复时才清除内置课程自己的标记；其他学习方向、课程和对话不参与。
        dao.deleteBootstrap(BuiltInTeaching.installMarkerIds)
        installTeachingShowcase()
        checkNotNull(dao.entry(BuiltInTeaching.COURSE_ID)) {
            "内置演示课程恢复失败。"
        }.toEntry()
    }

    private suspend fun collectSafeLegacyDemos(): List<SafeLegacyDemo> = buildList {
        for (demo in BuiltInTeaching.legacyDemos) {
            val row = dao.entry(demo.id) ?: continue
            if (row.parentId != BuiltInTeaching.COURSE_ID || row.kind != EntryKind.SKILL.name ||
                secret.open(row.name, "${row.id}:name") != demo.name ||
                secret.open(row.goal, "${row.id}:goal") != demo.goal
            ) continue
            val scope = ChatScope(ChatMode.TUTOR, demo.id)
            val turns = dao.turnsForChat(scope.id)
            if (turns.any { it.id != demo.turnId }) continue
            val example = turns.find { it.id == demo.turnId } ?: continue
            // 已停用组件不参与旧独立课时合并，否则合并后缺少对应新组件会丢失原快照。
            val legacyBlocks = example.teachingBlocks?.let {
                TeachingBlockProtocol.decode(JSONArray(secret.open(it, "${example.id}:blocks")))
            }.orEmpty()
            if (legacyBlocks.any { block -> !block.isAvailable || BuiltInTeaching.retiredItems.any { it.block.id == block.id } }) continue
            add(SafeLegacyDemo(demo, example.teachingStates?.let {
                TeachingBlockProtocol.decodeStates(secret.open(it, "${demo.turnId}:interactions"))
            }.orEmpty()))
        }
    }

    private suspend fun installTeachingItems(
        lesson: BuiltInTeachingLesson, installed: Boolean, legacy: List<SafeLegacyDemo>,
    ) {
        val missing = if (installed) {
            lesson.items.filterNot { dao.initialized(it.installMarker) }
        } else lesson.items
        val scope = ChatScope(ChatMode.TUTOR, lesson.id)
        val existing = dao.turn(scope.id, lesson.turnId)
        val originalBlocks = existing?.teachingBlocks?.let {
            TeachingBlockProtocol.decode(JSONArray(secret.open(it, "${lesson.turnId}:blocks")))
        }.orEmpty()
        // 仅清理内置分类消息中与旧教案完全相同的配色示例，保留用户内容及其他对比组件。
        val existingBlocks = if (lesson.key == "structure") originalBlocks.filterNot {
            it in BuiltInTeaching.retiredComparisonDemos
        } else originalBlocks
        if (missing.isEmpty() && existingBlocks == originalBlocks) return
        val additions = missing.map(BuiltInTeachingItem::block).filterNot { candidate ->
            existingBlocks.any { it.id == candidate.id }
        }
        val validIds = (existingBlocks + lesson.blocks).map { it.id }.toSet()
        val existingStates = existing?.teachingStates?.let {
            TeachingBlockProtocol.decodeStates(secret.open(it, "${lesson.turnId}:interactions"))
        }.orEmpty()
        // 首次分类安装时继承旧节点的互动记录；按组件 ID 合并后仍可重开继续。
        val inheritedStates = if (installed) emptyMap() else legacy
            .filter { it.demo.categoryKey == lesson.key }
            .flatMap { it.states.entries }
            .associate { it.key to it.value }
        val states = (existingStates + inheritedStates).filterKeys(validIds::contains)
        val blocks = (existingBlocks + additions).distinctBy { it.id }
        val row = existing?.copy(
            teachingBlocks = blocks.takeIf { it.isNotEmpty() }?.let {
                secret.seal(TeachingBlockProtocol.encode(it).toString(), "${lesson.turnId}:blocks")
            },
            teachingStates = states.takeIf { it.isNotEmpty() }?.let {
                secret.seal(TeachingBlockProtocol.encodeStates(it), "${lesson.turnId}:interactions")
            },
        ) ?: TurnRow(
            id = lesson.turnId, chatId = scope.id, speaker = Speaker.ASSISTANT.name,
            kind = TurnKind.MESSAGE.name, text = secret.seal(lesson.introduction, "${lesson.turnId}:turn"),
            contentVersion = 0, exerciseId = null, resultId = null, choices = null,
            teachingBlocks = secret.seal(TeachingBlockProtocol.encode(blocks).toString(), "${lesson.turnId}:blocks"),
            teachingStates = states.takeIf { it.isNotEmpty() }?.let {
                secret.seal(TeachingBlockProtocol.encodeStates(it), "${lesson.turnId}:interactions")
            },
        )
        if (existing == null) dao.insertTurn(row) else dao.updateTurn(row)
        missing.forEach {
            if (!dao.initialized(it.installMarker)) dao.insertBootstrap(BootstrapRow(it.installMarker))
        }
    }

    suspend fun snapshot(): Library = dao.library().visible().let { rows ->
        val previous = observedEntries
        Library(
            rows.entries.map { row -> previous[row.id]?.takeIf { it.row == row }?.entry ?: row.toEntry() },
            rows.edges.map { Edge(it.skillId, it.prerequisiteId) },
        )
    }

    suspend fun entry(id: String): Entry? = dao.entry(id)?.toEntry()

    suspend fun save(edit: EntryEdit): Entry = database.withTransaction {
        val parent = edit.parentId?.let { dao.entry(it) ?: throw RuleViolation("上级项目已删除。") }
        val expectedKind = if (parent == null) EntryKind.DIRECTION else EntryKind.valueOf(parent.kind).childKind
        if (expectedKind != edit.kind) {
            throw RuleViolation("无法在此层级创建${edit.kind.label}。")
        }
        val previousRow = edit.id?.let { dao.entry(it) ?: throw RuleViolation("该项目已删除。") }
        val cached = observedEntries
        val previous = previousRow?.let { row -> cached[row.id]?.takeIf { it.row == row }?.entry ?: row.toEntry() }
        if (previous != null && (previous.parentId != edit.parentId || previous.kind != edit.kind)) {
            throw RuleViolation("该项目的位置已变化，请重新打开。")
        }
        val name = LibraryRules.name(edit.name)
        val siblings = dao.siblings(edit.parentId).filterNot { !legacyShowcaseFixture && it.id == BuiltInTeaching.COURSE_ID }
        LibraryRules.checkUnique(name, siblings.filterNot { it.id == edit.id }.map { sibling ->
            cached[sibling.id]?.takeIf { it.row.name == sibling.name }?.entry?.name
                ?: secret.open(sibling.name, "${sibling.id}:name")
        })
        val goal = if (edit.kind == EntryKind.SKILL) LibraryRules.goal(edit.goal) else ""
        val shortName = if (edit.kind == EntryKind.SKILL) LibraryRules.shortName(edit.shortName) else null
        val directionColor = edit.directionColor.takeIf { edit.kind == EntryKind.DIRECTION }
        val saved = if (previous == null) {
            Entry(newId(), edit.parentId, edit.kind, name, goal, icon = edit.icon, shortName = shortName,
                directionColor = directionColor)
        } else {
            previous.copy(
                name = name,
                goal = goal,
                icon = edit.icon,
                shortName = shortName,
                directionColor = directionColor,
                contentVersion = previous.contentVersion + if (previous.name != name || previous.goal != goal) 1 else 0,
            )
        }
        val newEdges = edit.prerequisites.map { Edge(saved.id, it) }
        if (saved.kind == EntryKind.SKILL) {
            val ids = siblings.map(EntryRow::id).toSet() + saved.id
            val previousEdges = dao.edgesInTree(checkNotNull(saved.parentId)).map { Edge(it.skillId, it.prerequisiteId) }
            SkillGraph.validate(ids, previousEdges.filterNot { it.skillId == saved.id } + newEdges, previousEdges)
        } else if (newEdges.isNotEmpty()) {
            throw RuleViolation("只有课时可以设置先修课。")
        }
        if (previousRow == null) {
            dao.insertEntry(saved.row(dao.nextPosition()))
        } else {
            dao.updateEntry(saved.row(previousRow.position))
        }
        if (saved.kind == EntryKind.SKILL) {
            dao.removePrerequisites(saved.id)
            dao.insertEdges(newEdges.map { EdgeRow(it.skillId, it.prerequisiteId) })
        }
        saved
    }

    suspend fun delete(id: String) = database.withTransaction {
        // 用户删除旧演示课所在的方向时，不让外键级联删除界面上看不见的私人记录。
        if (!legacyShowcaseFixture) {
            val hidden = dao.entry(BuiltInTeaching.COURSE_ID)
            if (hidden?.parentId == id) dao.updateEntry(hidden.copy(parentId = null))
        }
        dao.deleteEntry(id)
    }

    // 只应用仍匹配当前技能内容和进度版本的评估结果。
    suspend fun lightFromAssessment(expected: Entry): AssessmentLight {
        val row = dao.entry(expected.id) ?: return AssessmentLight.UNCHANGED
        if (row.masteryVersion != expected.masteryVersion || row.contentVersion != expected.contentVersion) {
            return AssessmentLight.UNCHANGED
        }
        // 对话仓库在写入回复的事务内调用，按提交时的前置进度判定。
        if (snapshot().skillState(expected.id) == SkillState.LOCKED) return AssessmentLight.LOCKED
        if (row.mastery != Mastery.UNLIT.name) return AssessmentLight.UNCHANGED
        dao.updateEntry(row.copy(mastery = Mastery.AI.name, masteryVersion = row.masteryVersion + 1))
        return AssessmentLight.LIT
    }

    // 对话仓库在同一事务内调用，生成内容和该轮回复同时提交。
    suspend fun applyDraft(owner: Entry?, draft: GenerationDraft): Creation {
        val current = snapshot()
        var directions = 0
        var skills = 0
        val target = when (owner?.kind) {
            null -> {
                if (draft.skills.isNotEmpty() || (draft.directionId == null) == (draft.directionName == null)) {
                    invalidScope()
                }
                if (draft.directionId != null) {
                    if (draft.trees.isEmpty()) invalidScope()
                    current.byId[draft.directionId]?.takeIf { it.kind == EntryKind.DIRECTION }
                        ?: throw RuleViolation("生成目标方向已不存在，请重试。")
                } else {
                    val name = LibraryRules.name(draft.directionName ?: invalidScope())
                    LibraryRules.checkUnique(name, current.childrenOf(null).map(Entry::name))
                    directions++
                    create(null, EntryKind.DIRECTION, name)
                }
            }
            EntryKind.DIRECTION -> {
                if (draft.directionId != null || draft.directionName != null ||
                    draft.skills.isNotEmpty() || draft.trees.isEmpty()
                ) invalidScope()
                owner
            }
            EntryKind.TREE -> {
                if (draft.directionId != null || draft.directionName != null ||
                    draft.trees.isNotEmpty() || draft.skills.isEmpty()
                ) invalidScope()
                skills = addSkills(owner, draft.skills, current)
                owner
            }
            EntryKind.SKILL -> invalidScope()
        }
        val existingTrees = current.childrenOf(target.id)
        val existingTreeNames = existingTrees.map(Entry::name).toMutableList()
        val usedTreeIcons = (existingTrees.mapNotNull(Entry::icon) + draft.trees.mapNotNull(TreeDraft::icon))
            .groupingBy { it }.eachCount().toMutableMap()
        val newTrees = draft.trees.map { tree ->
            requireSingleRoot(tree)
            val name = LibraryRules.name(tree.name)
            LibraryRules.checkUnique(name, existingTreeNames)
            existingTreeNames.add(name)
            val icon = tree.icon ?: usedTreeIcons.recordFallback(
                GeneratedEntryIcons.forTree(name, tree.skills.asSequence().flatMap { sequenceOf(it.name, it.goal) }, usedTreeIcons),
            )
            create(target.id, EntryKind.TREE, name, icon).also { skills += addSkills(it, tree.skills, current) }
        }
        return Creation(newTrees.singleOrNull() ?: target, directions, newTrees.size, skills)
    }

    fun validateNewTrees(trees: List<TreeDraft>) {
        val names = mutableListOf<String>()
        val emptyLibrary = Library()
        trees.forEach { tree ->
            requireSingleRoot(tree)
            val name = LibraryRules.name(tree.name)
            LibraryRules.checkUnique(name, names)
            names.add(name)
            planSkills(null, tree.skills, emptyLibrary)
        }
    }

    private fun requireSingleRoot(tree: TreeDraft) {
        // 这里读取整理后的前置关系。配合无环校验，唯一的无前置节点保证所有节点都能追溯到它。
        if (tree.skills.count { it.requires.isEmpty() } != 1) {
            throw RuleViolation("生成的课程必须有一节起始课，其余课时都需要先修课。请重新生成。")
        }
    }

    private suspend fun addSkills(tree: Entry, drafts: List<SkillDraft>, library: Library): Int {
        val (additions, addedEdges) = planSkills(tree.id, drafts, library)
        var position = dao.nextPosition()
        for (entry in additions) dao.insertEntry(entry.row(position++))
        dao.insertEdges(addedEdges.map { EdgeRow(it.skillId, it.prerequisiteId) })
        return additions.size
    }

    private fun planSkills(treeId: String?, drafts: List<SkillDraft>, library: Library): Pair<List<Entry>, List<Edge>> {
        // 草稿预检时树还没有 ID，仅对同批节点建立并校验关系。
        val existing = if (treeId == null) emptyList() else library.childrenOf(treeId)
        val existingIds = existing.map(Entry::id).toSet()
        val names = existing.map(Entry::name).toMutableList()
        val refIds = mutableMapOf<String, String>()
        val usedIcons = (existing.mapNotNull(Entry::icon) + drafts.mapNotNull(SkillDraft::icon))
            .groupingBy { it }.eachCount().toMutableMap()
        val additions = drafts.map { draft ->
            if (!REF.matches(draft.ref) || draft.ref in refIds) {
                throw RuleViolation("AI 返回了重复或无效的课时标识，请重试。")
            }
            val name = LibraryRules.name(draft.name)
            LibraryRules.checkUnique(name, names)
            names.add(name)
            val goal = LibraryRules.goal(draft.goal)
            val icon = draft.icon ?: usedIcons.recordFallback(GeneratedEntryIcons.forSkill(name, goal, usedIcons))
            Entry(newId(), treeId, EntryKind.SKILL, name, goal, icon = icon, shortName = draft.shortName,
                sourceNotes = draft.sourceNotes).also {
                refIds[draft.ref] = it.id
            }
        }
        val addedEdges = drafts.flatMap { draft ->
            draft.requires.distinct().map { ref ->
                val prerequisite = if (ref.startsWith(EXISTING)) {
                    ref.removePrefix(EXISTING).takeIf { it in existingIds }
                } else {
                    refIds[ref]
                } ?: throw RuleViolation("AI 返回的先修课不存在或属于另一门课程，请重试。")
                Edge(refIds.getValue(draft.ref), prerequisite)
            }
        }
        val previousEdges = library.edges.filter { it.skillId in existingIds }
        SkillGraph.validate(existingIds + refIds.values, previousEdges + addedEdges, previousEdges)
        return additions to addedEdges
    }

    private fun MutableMap<EntryIcon, Int>.recordFallback(icon: EntryIcon): EntryIcon = icon.also {
        this[icon] = getOrDefault(icon, 0) + 1
    }

    private suspend fun create(parentId: String?, kind: EntryKind, name: String, icon: EntryIcon? = null): Entry =
        Entry(newId(), parentId, kind, name, icon = icon).also { dao.insertEntry(it.row(dao.nextPosition())) }

    private fun Entry.row(position: Long) = EntryRow(
        id, parentId, kind.name, secret.seal(name, "$id:name"), secret.seal(goal, "$id:goal"),
        mastery.name, contentVersion, masteryVersion, position,
        icon?.name, shortName?.let { secret.seal(it, "$id:shortName") },
        directionColor?.name,
        sourceNotes?.let { secret.seal(it, "$id:sourceNotes") },
    )

    private fun EntryRow.toEntry() = Entry(
        id, parentId, EntryKind.valueOf(kind), secret.open(name, "$id:name"), BuiltInTeaching.exampleGoal(id, secret.open(goal, "$id:goal")),
        Mastery.valueOf(mastery), contentVersion, masteryVersion,
        EntryIcon.fromId(icon), shortName?.let { secret.open(it, "$id:shortName") },
        DirectionColor.entries.firstOrNull { it.name == directionColor },
        sourceNotes?.let { secret.open(it, "$id:sourceNotes") },
    )

    private fun invalidScope(): Nothing = throw RuleViolation("AI 返回的新增内容与当前层级不匹配，请重试。")

    private companion object {
        val REF = Regex("[a-zA-Z0-9_-]{1,40}")
        const val EXISTING = "existing:"
    }
}

internal fun newId(): String = UUID.randomUUID().toString()
