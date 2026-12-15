package com.lifeskill.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lifeskill.app.ai.*
import com.lifeskill.app.data.*
import com.lifeskill.app.model.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TeachingGameStorageTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun simulationsRoundTripOnlyInHistory() {
        val demos = listOf(TeachingSimulations.wave, TeachingSimulations.circle)
        val encoded = TeachingBlockProtocol.encode(demos)
        assertEquals(demos, TeachingBlockProtocol.decode(JSONArray(encoded.toString())))
        val reply = AiProtocol.tutor(JSONObject().put("kind", "teach").put("reply", "观察波形")
            .put("blocks", encoded).toString())
        assertTrue(reply.blocks.isEmpty())
        val history = AiProtocol.tutorHistory(Turn("lab", Speaker.ASSISTANT, TurnKind.MESSAGE, "实验", teachingBlocks = demos))
        assertFalse(history.contains("game.draw"))
        assertTrue(history.contains("动态实验"))
        encoded.getJSONObject(0).getJSONArray("params").getJSONObject(0).put("step", 0)
        assertEquals(listOf(demos.last()), TeachingBlockProtocol.decode(encoded))
    }

    @Test fun sendingQuestionUsesOnlyTheSelectedSnapshotInTheFirstRequest() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        try {
            val ai = ScriptedGateway()
            val app = fixture(database, ai)
            app.library.initialize()
            val lesson = requireNotNull(BuiltInTeaching.lessonByKey("visual"))
            val scope = ChatScope(ChatMode.TUTOR, lesson.id)
            val block = LinkedExperiments.profit
            val values = ExperimentMath.update(block.initial, block.parameters, "volume", 40.0)
            val text = ExperimentQuestion.draft("怎样保本？", ExperimentQuestion.snapshot(block, values))
            ai.enqueue { messages ->
                assertTrue(messages.first().text.contains("本轮是实验追问"))
                assertFalse(messages.first().text.contains("game.draw"))
                assertEquals(text, messages.last().text)
                assertTrue(messages.none { it.text.contains("game.onFrame") })
                """{"kind":"teach","reply":"需要卖出 50 件。"}"""
            }
            app.conversations.send(scope, text)
            assertEquals("需要卖出 50 件。", app.conversations.watch(scope).first().last().text)
        } finally {
            database.close()
        }
    }

    @Test fun experimentQuestionsKeepVisibleContextAndSkipTheFullCatalog() {
        val owner = Entry("lab", null, EntryKind.SKILL, "商品利润", "解释利润和保本点")
        val block = LinkedExperiments.profit
        val values = ExperimentMath.update(block.initial, block.parameters, "volume", 40.0)
        val text = ExperimentQuestion.draft("怎样保本？", ExperimentQuestion.snapshot(block, values))
        assertTrue(text.contains("销量=40 件"))
        assertTrue(text.contains("利润=-100 元"))
        assertTrue(text.contains("-500"))
        assertTrue(text.endsWith("怎样保本？"))
        fun prompt(message: String, kind: TurnKind = TurnKind.MESSAGE) =
            AiProtocol.tutorPrompt(owner, null, emptyList(), false, Turn("t", Speaker.USER, kind, message))
        val standard = prompt("解释利润")
        val follow = prompt(text)
        assertFalse(standard.contains("simulation"))
        assertTrue(follow.contains("不能混用"))
        assertTrue(follow.length < standard.length / 2)
        assertFalse(prompt("只用文字讲解").contains("game.draw"))
        assertFalse(prompt(text, TurnKind.CHECK).contains("本轮是实验追问"))
        context.cacheDir.resolve("experiment-prompt.txt").writeText(follow)
        context.cacheDir.resolve("experiment-question.txt").writeText(text)
    }

    @Test fun gameCodeRoundTripBudgetEncryptedStorageAndHistoryRemainBounded() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        try {
            val app = fixture(db, ScriptedGateway())
            app.library.initialize()
            val lesson = BuiltInTeaching.lessonByKey("practice")!!
            val game = BuiltInTeaching.retiredItems.single { it.installMarker == 1022 }.block as TeachingGame
            assertEquals(listOf(game), TeachingBlockProtocol.decode(TeachingBlockProtocol.encode(listOf(game))))
            val tooLong = TeachingBlockProtocol.encode(listOf(game.copy(code = "x".repeat(MAX_GAME_CODE_LENGTH + 1))))
            assertTrue(TeachingBlockProtocol.decode(tooLong).isEmpty())
            val duplicateGames = TeachingBlockProtocol.encode(listOf(game, game.copy(id = "second")))
            val reply = AiProtocol.tutor(JSONObject().put("kind", "teach").put("reply", "游戏说明").put("blocks", duplicateGames).toString())
            assertTrue(reply.blocks.isEmpty())
            val scope = ChatScope(ChatMode.TUTOR, lesson.id)
            val turnId = installHistoricalExample(db, lesson, 1022)
            app.conversations.interact(scope, turnId, game.id, TeachingAction.OpenGame)
            val turn = app.conversations.watch(scope).first().single { it.id == turnId }
            assertTrue(turn.teachingStates.getValue(game.id).gameOpened)
            assertFalse(db.skills().turn(scope.id, turnId)!!.teachingBlocks!!.contains(game.code))
            val history = AiProtocol.tutorHistory(turn)
            assertFalse(history.contains(game.code))
            assertTrue(history.contains(game.goal))
            assertFalse(TeachingBlockProtocol.decodeStates("{\"old\":{}}").getValue("old").gameOpened)
            assertEquals(Mastery.UNLIT, app.library.entry(lesson.id)!!.mastery)
        } finally { db.close() }
    }

    @Test fun upgradeHidesOnlyOriginalExamplesWithoutRewritingSnapshots() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        val secret = SecretBox("lifeskill-tests")
        try {
            val app = fixture(db, ScriptedGateway())
            app.library.initialize()
            val markers = mapOf("data" to listOf(1004), "practice" to listOf(1022), "visual" to listOf(1014) + (1035..1041))
            for ((key, ids) in markers) {
                val lesson = BuiltInTeaching.lessonByKey(key)!!
                val scope = ChatScope(ChatMode.TUTOR, lesson.id)
                val row = db.skills().turn(scope.id, lesson.turnId)!!
                val retired = BuiltInTeaching.retiredItems.filter { it.installMarker in ids }.map { it.block }
                val snapshot = TeachingBlockProtocol.encode(lesson.blocks + retired)
                val sealed = secret.seal(snapshot.toString(), "${row.id}:blocks")
                db.skills().updateTurn(row.copy(teachingBlocks = sealed))
                repeat(2) { app.library.initialize() }
                val visible = app.conversations.watch(scope).first().single().teachingBlocks
                assertEquals(lesson.blocks.map { it.id }, visible.map { it.id })
                assertEquals(sealed, db.skills().turn(scope.id, lesson.turnId)!!.teachingBlocks)
                val reply = JSONObject().put("kind", "teach").put("reply", "说明")
                    .put("blocks", TeachingBlockProtocol.encode(retired.filterNot { it.id.startsWith("ride") || it.id == "speed" }))
                assertTrue(AiProtocol.tutor(reply.toString()).blocks.isEmpty())
                val edited = retired.map { if (it is TeachingGame) it.copy(title = "改写") else it }
                assertEquals(edited.filterIsInstance<TeachingGame>(), BuiltInTeaching.visibleExamples(scope.id, lesson.turnId, edited))
            }
        } finally { db.close() }
    }

    @Test fun upgradeRemovesOnlyUnmodifiedExtraComparisonDemos() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        val secret = SecretBox("lifeskill-tests")
        try {
            val app = fixture(db, ScriptedGateway()); app.library.initialize()
            val lesson = BuiltInTeaching.lessonByKey("structure")!!
            val scope = ChatScope(ChatMode.TUTOR, lesson.id)
            val row = db.skills().turn(scope.id, lesson.turnId)!!
            val original = lesson.blocks + BuiltInTeaching.retiredComparisonDemos
            db.skills().updateTurn(row.copy(teachingBlocks = secret.seal(TeachingBlockProtocol.encode(original).toString(), "${row.id}:blocks")))
            app.library.initialize()
            // 主对比示例已下线，清理后不应残留任何未经修改的对比卡。
            assertEquals(0, app.conversations.watch(scope).first().single().teachingBlocks.filterIsInstance<TeachingComparison>().size)
            val edited = BuiltInTeaching.retiredComparisonDemos.first().copy(title = "用户改写的对比")
            val current = db.skills().turn(scope.id, lesson.turnId)!!
            db.skills().updateTurn(current.copy(teachingBlocks = secret.seal(TeachingBlockProtocol.encode(lesson.blocks + edited).toString(), "${row.id}:blocks")))
            app.library.initialize()
            assertTrue(app.conversations.watch(scope).first().single().teachingBlocks.contains(edited))
        } finally { db.close() }
    }

    @Test fun actualModelOldCourseSamplesDecodeIntoNativeComponents() {
        val raw = InstrumentationRegistry.getInstrumentation().context.assets
            .open("teaching-legacy-model-samples.json").bufferedReader().use { it.readText() }
        val samples = JSONObject(raw)
        // 旧快照仍可解码为对比卡，但历史消息渲染与 AI 输出都按停用状态过滤。
        val legacyCompare = TeachingBlockProtocol.decode(samples.getJSONObject("legacy_compare").getJSONArray("blocks"))
        assertTrue(legacyCompare.single() is TeachingComparison)
        assertTrue(AiProtocol.tutor(samples.getJSONObject("legacy_compare").toString()).blocks.isEmpty())
        val legacyFlow = TeachingBlockProtocol.decode(samples.getJSONObject("legacy_flow").getJSONArray("blocks"))
        assertTrue(legacyFlow.single() is TeachingFlow)
        // 流程图组件停用后，历史与 AI 输出都改由 mermaid 围栏渲染，不再保留 flow 组件。
        assertTrue(AiProtocol.tutor(samples.getJSONObject("legacy_flow").toString()).blocks.isEmpty())
    }

    @Test fun legacyPlainCourseRestartUsesCurrentProtocolAndAcceptsNativeComponents() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        try {
            val ai = ScriptedGateway(); val app = fixture(db, ai); app.library.initialize()
            val direction = app.library.snapshot().childrenOf(null).first()
            val course = app.library.save(EntryEdit(null, direction.id, EntryKind.TREE, "旧课程"))
            val lesson = app.library.save(EntryEdit(null, course.id, EntryKind.SKILL, "动力煤与炼焦煤", "理解和掌握不同煤种的用途与定价"))
            val scope = ChatScope(ChatMode.TUTOR, lesson.id)
            ai.reply("""{"kind":"teach","reply":"旧版纯文字讲解"}""")
            app.conversations.send(scope, "开始学习")
            ai.enqueue { messages ->
                assertTrue(messages.first().text.contains("新旧课程一律使用当前教学组件协议"))
                assertTrue(messages.first().text.contains("SceneKit"))
                assertTrue(messages.none { it.text.contains("旧版纯文字讲解") })
                assertTrue(messages.last().text.contains("旧课程的创建时间"))
                context.cacheDir.resolve("legacy-tutor-prompt.txt").writeText(messages.first().text)
                """{"kind":"teach","reply":"比较两类煤种的用途。","blocks":[{"type":"compare","id":"coal","title":"煤种对比","columns":["动力煤","炼焦煤"],"dimensions":[{"id":"use","title":"用途","values":["燃烧供能","炼制焦炭"]}]}]}"""
            }
            app.conversations.restartLesson(scope, "")
            // 对比卡停用后，模型即便生成 compare 也会被过滤，只保留可读的 reply 正文。
            assertTrue(app.conversations.watch(scope).first().last().teachingBlocks.isEmpty())
            assertEquals(lesson.goal, app.library.entry(lesson.id)!!.goal)
        } finally { db.close() }
    }
}
