package com.lifeskill.app

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lifeskill.app.ai.AiProtocol
import com.lifeskill.app.ai.TeachingBlockProtocol
import com.lifeskill.app.data.*
import com.lifeskill.app.model.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TeachingStorageTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun productionHidesAllLegacyLessonsAndPreservesEditedRows() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        try {
            val production = LibraryRepository(database, SecretBox("lifeskill-tests"))
            production.initialize()
            val id = BuiltInTeaching.COURSE_ID
            assertNull(database.skills().entry(id))
            val legacy = fixture(database, ScriptedGateway()).library
            legacy.initialize()
            val lesson = legacy.snapshot().childrenOf(id).first()
            legacy.save(EntryEdit(lesson.id, id, EntryKind.SKILL, "个人修改", lesson.goal))
            val added = legacy.save(EntryEdit(null, id, EntryKind.SKILL, "个人课时", "学习"))
            val sibling = legacy.save(EntryEdit(null, BuiltInTeaching.PREFERRED_PARENT_ID, EntryKind.TREE, "保留课程"))
            val before = database.skills().library()
            production.initialize()
            val snapshot = production.snapshot()
            assertEquals(before, database.skills().library())
            assertEquals(snapshot, production.library.first())
            assertNotNull(snapshot.byId[sibling.id])
            assertNull(snapshot.byId[id])
            assertNull(snapshot.byId[added.id])
            assertTrue(snapshot.childrenOf(id).isEmpty())
            assertEquals("个人修改", legacy.entry(lesson.id)?.name)
            production.delete(BuiltInTeaching.PREFERRED_PARENT_ID)
            assertNull(production.snapshot().byId[id])
            assertNotNull(database.skills().entry(added.id))
            assertEquals("个人修改", legacy.entry(lesson.id)?.name)
        } finally { database.close() }
    }

    @Test fun catalogAppendsWithoutOverwritingEditsOrResurrectingDeletions() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        try {
            val app = fixture(database, ScriptedGateway())
            app.library.initialize()
            app.library.initialize()
            val lessons = app.library.snapshot().childrenOf(BuiltInTeaching.COURSE_ID)
            assertEquals(4, lessons.size)
            assertEquals(BuiltInTeaching.lessons.size, lessons.size)
            assertTrue(lessons.all { app.library.snapshot().prerequisitesOf(it.id).isEmpty() })
            val first = lessons.first()
            app.library.save(EntryEdit(first.id, first.parentId, first.kind, "我的时间轴", first.goal))
            val newest = BuiltInTeaching.lessons.last()
            // 模拟旧版本尚未包含最后一种交互：新版本只追加这一节。
            database.skills().deleteEntry(newest.id)
            database.openHelper.writableDatabase.execSQL("DELETE FROM bootstrap WHERE id = ${newest.installMarker}")
            app.library.initialize()
            assertEquals("我的时间轴", app.library.entry(first.id)?.name)
            assertNotNull(app.library.entry(newest.id))
            app.library.delete(first.id)
            app.library.initialize()
            assertNull(app.library.entry(first.id))
            app.library.delete(BuiltInTeaching.COURSE_ID)
            app.library.initialize()
            assertNull(app.library.entry(BuiltInTeaching.COURSE_ID))
        } finally { database.close() }
    }

    @Test fun explicitRestoreRecreatesTheShowcaseWithoutTouchingOtherLearning() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        try {
            val app = fixture(database, ScriptedGateway())
            app.library.initialize()
            val direction = app.library.snapshot().childrenOf(null).first { it.name == "本职工作" }
            val personalCourse = app.library.save(EntryEdit(null, direction.id, EntryKind.TREE, "保留的用户课程"))
            app.library.save(EntryEdit(null, personalCourse.id, EntryKind.SKILL, "保留的用户课时", "验证学习记录不受影响"))

            app.library.delete(BuiltInTeaching.COURSE_ID)
            app.library.initialize()
            assertNull(app.library.entry(BuiltInTeaching.COURSE_ID))

            val restored = app.library.restoreTeachingShowcase()

            assertEquals(BuiltInTeaching.COURSE_ID, restored.id)
            assertEquals(4, app.library.snapshot().childrenOf(BuiltInTeaching.COURSE_ID).size)
            assertNotNull(app.library.entry(personalCourse.id))
            assertEquals("保留的用户课时", app.library.snapshot().childrenOf(personalCourse.id).single().name)
            assertEquals(restored.id, app.library.restoreTeachingShowcase().id)
            assertEquals(4, app.library.snapshot().childrenOf(BuiltInTeaching.COURSE_ID).size)
        } finally { database.close() }
    }

    @Test fun laterComponentsAppendToTheExistingCategorySession() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        val secret = SecretBox("lifeskill-tests")
        try {
            val app = fixture(database, ScriptedGateway())
            app.library.initialize()
            val visual = checkNotNull(BuiltInTeaching.lessonByKey("visual"))
            val scope = ChatScope(ChatMode.TUTOR, visual.id)
            val original = checkNotNull(database.skills().turn(scope.id, visual.turnId))
            val blocks = TeachingBlockProtocol.decode(JSONArray(secret.open(original.teachingBlocks.orEmpty(), "${visual.turnId}:blocks")))
            val newest = visual.items.last()
            val shortened = blocks.filterNot { it.id == newest.block.id }
            database.skills().updateTurn(original.copy(
                teachingBlocks = secret.seal(
                    TeachingBlockProtocol.encode(shortened).toString(), "${visual.turnId}:blocks",
                ),
            ))
            database.openHelper.writableDatabase.execSQL("DELETE FROM bootstrap WHERE id = ${newest.installMarker}")

            app.library.initialize()

            val lessons = app.library.snapshot().childrenOf(BuiltInTeaching.COURSE_ID)
            assertEquals(4, lessons.size)
            val restored = checkNotNull(database.skills().turn(scope.id, visual.turnId))
            val restoredBlocks = TeachingBlockProtocol.decode(
                JSONArray(secret.open(restored.teachingBlocks.orEmpty(), "${visual.turnId}:blocks")),
            )
            assertTrue(restoredBlocks.any { it.id == newest.block.id })
            assertEquals(1, database.skills().turnsForChat(scope.id).size)
        } finally { database.close() }
    }

    @Test fun uneditedLegacyShowcaseNodesMergeIntoFourCategorySessions() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        val secret = SecretBox("lifeskill-tests")
        try {
            val app = fixture(database, ScriptedGateway())
            app.library.initialize()
            val course = checkNotNull(database.skills().entry(BuiltInTeaching.COURSE_ID))
            database.skills().siblings(course.id).forEach { database.skills().deleteEntry(it.id) }
            BuiltInTeaching.lessons.forEach {
                database.openHelper.writableDatabase.execSQL("DELETE FROM bootstrap WHERE id = ${it.installMarker}")
            }

            // 流程图组件已停用，旧独立课时不再参与合并；这里只验证仍可用组件能并入分类会话。
            val legacy = listOf("timeline").map { key ->
                checkNotNull(BuiltInTeaching.legacyDemos.find { it.key == key })
            }
            val blocks = legacy.map { demo ->
                BuiltInTeaching.lessons.flatMap { it.blocks }.filterIsInstance<TeachingTimeline>().first().also { block ->
                    database.skills().insertEntry(EntryRow(
                        demo.id, course.id, EntryKind.SKILL.name,
                        secret.seal(demo.name, "${demo.id}:name"), secret.seal(demo.goal, "${demo.id}:goal"),
                        Mastery.UNLIT.name, 0, 0, database.skills().nextPosition(),
                        EntryIcon.BOOK.name, "旧示例", null,
                    ))
                    val scope = ChatScope(ChatMode.TUTOR, demo.id)
                    database.skills().insertChat(ChatRow(scope.id, demo.id))
                    database.skills().insertTurn(TurnRow(
                        id = demo.turnId, chatId = scope.id, speaker = Speaker.ASSISTANT.name,
                        kind = TurnKind.MESSAGE.name, text = secret.seal("旧版内置示例", "${demo.turnId}:turn"),
                        contentVersion = 0, exerciseId = null, resultId = null, choices = null,
                        teachingBlocks = secret.seal(
                            TeachingBlockProtocol.encode(listOf(block)).toString(), "${demo.turnId}:blocks",
                        ),
                    ))
                }
            }

            app.library.initialize()

            val categories = app.library.snapshot().childrenOf(BuiltInTeaching.COURSE_ID)
            assertEquals(4, categories.size)
            legacy.forEach { assertNull(app.library.entry(it.id)) }
            val structure = checkNotNull(BuiltInTeaching.lessonByKey("structure"))
            val turn = checkNotNull(database.skills().turn(ChatScope(ChatMode.TUTOR, structure.id).id, structure.turnId))
            val merged = TeachingBlockProtocol.decode(
                JSONArray(secret.open(turn.teachingBlocks.orEmpty(), "${structure.turnId}:blocks")),
            )
            assertTrue(merged.any { it.id == "timeline" })
            assertTrue(merged.none { it.id == "flow" })
            assertEquals(1, database.skills().turnsForChat(ChatScope(ChatMode.TUTOR, structure.id).id).size)
            assertEquals(1, blocks.size)
        } finally { database.close() }
    }

    @Test fun linkedLayoutsNormalizeModelSamplesAndFallbackWithoutLosingTheExperiment() {
        val raw = instrumentation.context.assets.open("linked-experiment-samples.json").bufferedReader().use { it.readText() }
        val blocks = TeachingBlockProtocol.decode(JSONArray(raw)).filterIsInstance<TeachingExperiment>()
        assertEquals(3, blocks.size)
        for (block in blocks) {
            val cells = requireNotNull(block.layout).rows.flatten()
            assertEquals(block.parameters.size, cells.filterIsInstance<ExperimentCell.Control>().size)
            assertEquals(block.outputs.size, cells.filterIsInstance<ExperimentCell.Metric>().size)
            val curve = cells.filterIsInstance<ExperimentCell.Curve>().single()
            assertTrue(curve.samples(block, block.initial).size in 2..18)
        }
        assertEquals(blocks, TeachingBlockProtocol.decode(TeachingBlockProtocol.encode(blocks)))
        val encoded = TeachingBlockProtocol.encode(listOf(blocks.first()))
        val layout = encoded.getJSONObject(0).getJSONObject("layout")
        layout.put("version", 2)
        assertEquals(blocks.first().copy(layout = null), TeachingBlockProtocol.decode(encoded).single())
        layout.put("version", 1).put("rows", JSONArray().put(JSONArray().put("curve:missing:unknown")))
        assertEquals(blocks.first().copy(layout = null), TeachingBlockProtocol.decode(encoded).single())
    }

    @Test fun genericExperimentRoundTripsAndLegacyStatesStillLoad() = runBlocking {
        val block = BuiltInTeaching.lessons.flatMap { it.blocks }
            .filterIsInstance<TeachingExperiment>().first { it.id == "compound" }
        val decoded = TeachingBlockProtocol.decode(JSONArray(TeachingBlockProtocol.encode(listOf(block)).toString())).single()
        assertEquals(block, decoded)

        val updated = TeachingInteractions.apply(block, TeachingState(), TeachingAction.SetExperimentValue("rate", 10.0))
        val restored = TeachingBlockProtocol.decodeStates(
            TeachingBlockProtocol.encodeStates(mapOf(block.id to updated)),
        ).getValue(block.id)
        assertEquals(updated.experiment, restored.experiment)

        // 0.15.33 之前只存 lever 字段，读取时按同名参数收进通用参数表。
        val legacyLever = TeachingBlockProtocol.decodeStates(
            """{"lab":{"lever":{"leftForce":6,"rightForce":2,"leftArm":2,"rightArm":3}}}""",
        ).getValue("lab")
        assertEquals(6.0, legacyLever.experiment!!.value("leftForce"), 0.0)

        // 0.15.34 存的是 model + values，读取时忽略 model，只取参数。
        val legacyModel = TeachingBlockProtocol.decodeStates(
            """{"lab":{"experiment":{"model":"lever","values":{"leftForce":5,"rightForce":2,"leftArm":2,"rightArm":3}}}}""",
        ).getValue("lab")
        assertEquals(5.0, legacyModel.experiment!!.value("leftForce"), 0.0)
    }

    @Test fun statesAreEncryptedSurviveReopenAndNeverLightTheLesson() = runBlocking {
        val name = "teaching-state-${UUID.randomUUID()}"
        val sample = BuiltInTeaching.lessons.first { it.key == "practice" }
        val scope = ChatScope(ChatMode.TUTOR, sample.id)
        try {
            Room.databaseBuilder(context, LifeSkillDatabase::class.java, name).build().let { database ->
                try {
                    val app = fixture(database, ScriptedGateway())
                    app.library.initialize()
                    val block = app.conversations.watch(scope).first().single().teachingBlocks
                        .filterIsInstance<TeachingQuiz>().first { it.id == "quiz" }
                    app.conversations.interact(scope, sample.turnId, block.id, TeachingAction.Select(block.question.answer.toString()))
                    app.conversations.interact(scope, sample.turnId, block.id, TeachingAction.Submit)
                    val row = checkNotNull(database.skills().turn(scope.id, sample.turnId))
                    assertFalse(row.teachingBlocks.orEmpty().contains(block.question.question))
                    assertFalse(row.teachingStates.orEmpty().contains("submitted"))
                    assertEquals(Mastery.UNLIT, app.library.entry(sample.id)?.mastery)
                    assertFalse(app.conversations.exportConversation(sample.id).markdown.contains("不支持"))
                } finally { database.close() }
            }
            Room.databaseBuilder(context, LifeSkillDatabase::class.java, name).build().let { database ->
                try {
                    val app = fixture(database, ScriptedGateway())
                    app.library.initialize()
                    val turn = app.conversations.watch(scope).first().single()
                    assertEquals(1, turn.teachingStates.getValue("quiz").attempts)
                    assertTrue(turn.teachingStates.getValue("quiz").submitted)
                    assertTrue(app.conversations.exportConversation(sample.id).markdown.contains("答对"))
                    app.library.delete(sample.id)
                    try {
                        app.conversations.interact(scope, sample.turnId, "quiz", TeachingAction.Reset)
                        fail("删除课时后不能复活组件状态")
                    } catch (_: RuleViolation) { }
                    assertTrue(app.conversations.watch(scope).first().isEmpty())
                } finally { database.close() }
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun modelBlocksRoundTripDegradeSafelyAndFeedBackInteractions() {
        BuiltInTeaching.lessons.forEach { lesson ->
            assertEquals(lesson.blocks, TeachingBlockProtocol.decode(TeachingBlockProtocol.encode(lesson.blocks)))
        }
        val richState = TeachingState(
            selection = "2", submitted = true, attempts = 2, revealed = true,
            order = listOf("observe", "goal", "validate", "decide"),
            placements = mapOf("april" to "observation", "festival" to "explanation"), step = 1,
        )
        assertEquals(richState, TeachingBlockProtocol.decodeStates(
            TeachingBlockProtocol.encodeStates(mapOf("rich" to richState)),
        ).getValue("rich"))
        val valid = JSONArray().put(
            TeachingBlockProtocol.encode(listOf(BuiltInTeaching.lessons.first().blocks.first())).getJSONObject(0),
        )
        valid.put(JSONObject().put("id", "future").put("type", "future").put("title", "未来组件"))
        val turn = AiProtocol.tutor(JSONObject().put("kind", "teach").put("reply", "仍能独立阅读的讲解").put("blocks", valid).toString())
        assertEquals(1, turn.blocks.size)
        val malformed = JSONArray("""[{"id":"f","title":"无效流程","type":"flow","diagram":"flowchart TD\nA[A] --> B[B]","details":{"A":"缺少B"}}]""")
        assertTrue(TeachingBlockProtocol.decode(malformed).isEmpty())
        val invalidOrder = JSONArray("""[{"id":"s","title":"排序","type":"sort","prompt":"排序","items":[
            {"id":"a","text":"甲"},{"id":"b","text":"乙"},{"id":"c","text":"丙"}],
            "correctOrder":["a","a","c"],"hint":"提示","explanation":"解释"}]""")
        assertTrue(TeachingBlockProtocol.decode(invalidOrder).isEmpty())
        val formal = AiProtocol.tutor(JSONObject().put("kind", "exercise").put("question", "正式题目").put("blocks", valid).toString())
        assertTrue(formal.blocks.isEmpty())
        val history = AiProtocol.tutorHistory(Turn("reply", Speaker.ASSISTANT, TurnKind.MESSAGE, "讲解",
            teachingBlocks = turn.blocks, teachingStates = mapOf("timeline" to TeachingState(selection = "uprising"))))
        assertTrue(history.contains("陈胜吴广起义"))
        assertTrue(history.contains("interactions"))
    }

    @Test fun retiredBlocksStayStoredButCannotBeGeneratedReplayedOrInteractedWith() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        val secret = SecretBox("lifeskill-tests")
        try {
            val app = fixture(database, ScriptedGateway())
            app.library.initialize()
            val lesson = BuiltInTeaching.lessonByKey("practice")!!
            assertTrue(lesson.blocks.all { it.isAvailable })
            assertEquals(3, lesson.blocks.size)
            val scope = ChatScope(ChatMode.TUTOR, lesson.id)
            val row = database.skills().turn(scope.id, lesson.turnId)!!
            val retired = retiredTeachingBlocks()
            val encoded = TeachingBlockProtocol.encode(retired + lesson.blocks)
            val legacy = BuiltInTeaching.legacyDemos.first { it.key == "classification" }
            database.skills().insertEntry(EntryRow(
                legacy.id, BuiltInTeaching.COURSE_ID, EntryKind.SKILL.name,
                secret.seal(legacy.name, "${legacy.id}:name"), secret.seal(legacy.goal, "${legacy.id}:goal"),
                Mastery.UNLIT.name, 0, 0, database.skills().nextPosition(),
                EntryIcon.BOOK.name, secret.seal("旧示例", "${legacy.id}:shortName"), null,
            ))
            val legacyScope = ChatScope(ChatMode.TUTOR, legacy.id)
            database.skills().insertChat(ChatRow(legacyScope.id, legacy.id))
            val legacyRow = row.copy(sequence = 0, id = legacy.turnId, chatId = legacyScope.id,
                text = secret.seal("旧分类正文", "${legacy.turnId}:turn"),
                teachingBlocks = secret.seal(TeachingBlockProtocol.encode(retired.take(1)).toString(), "${legacy.turnId}:blocks"))
            database.skills().insertTurn(legacyRow)
            val saved = row.copy(teachingBlocks = secret.seal(encoded.toString(), "${row.id}:blocks"))
            database.skills().updateTurn(saved)
            app.library.initialize()
            val turn = app.conversations.watch(scope).first().single()
            assertEquals(retired + lesson.blocks, turn.teachingBlocks)
            assertEquals(saved.teachingBlocks, database.skills().turn(scope.id, row.id)!!.teachingBlocks)
            assertNotNull(app.library.entry(legacy.id))
            assertEquals(legacyRow.teachingBlocks, database.skills().turn(legacyScope.id, legacy.turnId)!!.teachingBlocks)
            retired.forEach { block ->
                try {
                    app.conversations.interact(scope, row.id, block.id, TeachingAction.Reset)
                    fail("停用组件不能继续交互")
                } catch (_: RuleViolation) { }
            }
            val reply = AiProtocol.tutor(JSONObject().put("kind", "teach").put("reply", "文字讲解保留")
                .put("blocks", encoded).toString())
            assertEquals(lesson.blocks, reply.blocks)
            assertEquals("文字讲解保留", reply.reply)
            val history = AiProtocol.tutorHistory(turn)
            assertFalse(history.contains("旧分类"))
            assertFalse(history.contains("旧推演"))
            assertTrue(history.contains("flip"))
        } finally { database.close() }
    }

    @Test fun leverProtocolPersistenceAndAiHistoryUseValidatedActualParameters() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        val secret = SecretBox("lifeskill-tests")
        try {
            val app = fixture(database, ScriptedGateway())
            app.library.initialize()
            val lesson = BuiltInTeaching.lessonByKey("visual")!!
            val block = lesson.blocks.filterIsInstance<TeachingExperiment>().single { it.id == "lever" }
            val scope = ChatScope(ChatMode.TUTOR, lesson.id)
            val encoded = TeachingBlockProtocol.encode(listOf(block))
            assertEquals(listOf(block), TeachingBlockProtocol.decode(encoded))
            val reply = AiProtocol.tutor(JSONObject().put("kind", "teach").put("reply", "尝试调平杠杆")
                .put("blocks", encoded).toString())
            assertEquals(listOf(block), reply.blocks)
            val malformed = JSONObject(encoded.getJSONObject(0).toString())
            malformed.getJSONArray("outputs").getJSONObject(0).put("expression", "system('x')")
            assertTrue(TeachingBlockProtocol.decode(JSONArray().put(malformed)).isEmpty())
            val fractionalForce = JSONObject(encoded.getJSONObject(0).toString())
            fractionalForce.getJSONObject("initial").put("leftForce", 2.5)
            assertTrue(TeachingBlockProtocol.decode(JSONArray().put(fractionalForce)).isEmpty())
            val invalidArm = JSONObject(encoded.getJSONObject(0).toString())
            invalidArm.getJSONObject("initial").put("rightArm", 10)
            assertTrue(TeachingBlockProtocol.decode(JSONArray().put(invalidArm)).isEmpty())
            val before = database.skills().turn(scope.id, lesson.turnId)!!
            app.conversations.interact(scope, lesson.turnId, block.id, TeachingAction.SetExperimentValue("rightArm", 4.0))
            val saved = database.skills().turn(scope.id, lesson.turnId)!!
            assertEquals(before.teachingBlocks, saved.teachingBlocks)
            assertFalse(saved.teachingStates.orEmpty().contains("rightArm"))
            val restored = fixture(database, ScriptedGateway()).conversations.watch(scope).first().single()
            val state = restored.teachingStates.getValue(block.id)
            assertEquals(4.0, state.experiment!!.value("rightArm"), 0.0)
            assertEquals(state, TeachingBlockProtocol.decodeStates(TeachingBlockProtocol.encodeStates(mapOf(block.id to state))).getValue(block.id))
            assertNull(TeachingBlockProtocol.decodeStates("{\"old\":{}}").getValue("old").experiment)
            val history = AiProtocol.tutorHistory(restored)
            assertTrue(history.contains("experiment"))
            assertTrue(history.contains("力矩差"))
            assertEquals(Mastery.UNLIT, app.library.entry(lesson.id)!!.mastery)
        } finally { database.close() }
    }

    @Test fun upgradesVersionTwelveWithoutChangingExistingMessages() = runBlocking {
        val name = "teaching-upgrade-${UUID.randomUUID()}"
        val secret = SecretBox("lifeskill-tests")
        try {
            createVersionTwelve(name).use { old ->
                old.execSQL("INSERT INTO chats (id, ownerId) VALUES ('generate:home', NULL)")
                old.execSQL("""INSERT INTO turns (id, chatId, speaker, kind, text, contentVersion, deepThinking)
                    VALUES ('old', 'generate:home', 'ASSISTANT', 'MESSAGE', ?, 0, 1)""", arrayOf(secret.seal("原有教学内容", "old:turn")))
            }
            val database = Room.databaseBuilder(context, LifeSkillDatabase::class.java, name).build()
            try {
                val row = checkNotNull(database.skills().turn("generate:home", "old"))
                assertNull(row.teachingBlocks)
                assertNull(row.teachingStates)
                assertTrue(row.deepThinking)
                assertEquals("原有教学内容", secret.open(row.text, "old:turn"))
            } finally { database.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun largeComponentHistoryKeepsTheRecentConversationWithinBudget() {
        val blocks = List(4) { index -> TeachingText("text$index", "第${index + 1}段", "教学说明".repeat(450)) }
        val history = AiProtocol.tutorHistory(Turn("large", Speaker.ASSISTANT, TurnKind.MESSAGE, "讲解".repeat(3_000), teachingBlocks = blocks))
        assertTrue(history.length < 11_000)
        assertTrue(history.contains("blockSummaries"))
        assertFalse(history.contains("\"blocks\""))
    }

    @Test fun demandUnitsFollowTheExampleAndAxesCannotBeReversed() {
        val raw = JSONObject().put("id", "tickets").put("title", "咖啡券").put("type", "chart")
            .put("model", "linear_demand").put("xLabel", "价格").put("yLabel", "数量")
            .put("quantityUnit", "张")
        val chart = TeachingBlockProtocol.decode(JSONArray().put(raw)).single() as TeachingChart
        assertEquals("张", chart.quantityUnit)
        assertEquals("需求量（张）", chart.xLabel)
        assertEquals("价格（元）", chart.yLabel)
        assertTrue(chart.interactionSummary(TeachingState(value = 4.0, revealed = true)).contains("80 张"))
        raw.remove("quantityUnit")
        val legacy = TeachingBlockProtocol.decode(JSONArray().put(raw)).single() as TeachingChart
        assertEquals("单位", legacy.quantityUnit)
    }

    private fun createVersionTwelve(name: String): SQLiteDatabase {
        val path = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
        val schema = instrumentation.context.assets.open("${LifeSkillDatabase::class.java.name}/12.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONObject("database")
        }
        return SQLiteDatabase.openOrCreateDatabase(path, null).apply {
            val entities = schema.getJSONArray("entities")
            repeat(entities.length()) { index ->
                val entity = entities.getJSONObject(index)
                val table = entity.getString("tableName")
                execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices")
                if (indices != null) repeat(indices.length()) { position ->
                    execSQL(indices.getJSONObject(position).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            repeat(setup.length()) { execSQL(setup.getString(it)) }
            version = 12
        }
    }
}
