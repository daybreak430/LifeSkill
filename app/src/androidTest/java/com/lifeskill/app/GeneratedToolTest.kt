package com.lifeskill.app

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.lifeskill.app.ai.AiProtocol
import com.lifeskill.app.ai.TeachingBlockProtocol
import com.lifeskill.app.model.*
import com.lifeskill.app.ui.TeachingContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lifeskill.app.ui.LifeSkillTheme
import com.lifeskill.app.ui.validatedNodes
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class GeneratedToolTest {
    @get:Rule val ui = createComposeRule()

    private fun sample(name: String): TeachingTool {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val raw = assets.open("generated-tools.json").bufferedReader().use { it.readText() }
        return TeachingBlockProtocol.decode(JSONObject(raw).getJSONObject(name).getJSONArray("blocks")).single() as TeachingTool
    }

    private fun start(tool: TeachingTool, regenerate: ((String) -> Unit)? = null) {
        val turn = Turn("toolPreview", Speaker.ASSISTANT, TurnKind.MESSAGE, "", teachingBlocks = listOf(tool))
        ui.setContent {
            LifeSkillTheme(dark = false) {
                LazyColumn(Modifier.padding(horizontal = 16.dp)) { item { TeachingContent(turn, true, onRegenerate = regenerate) { _, _ -> } } }
            }
        }
        ui.onNodeWithTag("tool-start-${tool.id}").assertDoesNotExist()
    }

    private fun await(text: String) {
        ui.waitUntil(9000) { ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(id: String) {
        ui.onNodeWithTag("tool-$id").performScrollTo().performTouchInput { click() }
    }

    @Test fun generatedBitsRecomputeAfterSuccessiveTouches() {
        start(sample("binary"))
        await("0000")
        tap("b0")
        await("1000")
        tap("b3")
        await("1001")
        ui.onNodeWithText("9").assertExists()
        tap("reset")
        await("0000")
    }

    @Test fun generatedAgentChangesItsTrace() {
        start(sample("agent"))
        await("只生成文字")
        ui.onNodeWithText("agent").performTouchInput { click() }
        await("判断明天北京是否带伞")
        tap("next")
        await("调用天气工具查询实时数据")
    }

    @Test fun generatedGardenShowsOverflowAfterDragging() {
        start(sample("garden"))
        await("7.5 ㎡")
        ui.onNodeWithTag("tool-tomato").performScrollTo().performTouchInput {
            swipe(center.copy(x = width * .4f), center.copy(x = width * .99f), 400L)
        }
        await("超出面积")
    }

    @Test fun generatedPromptComposesAndClearsText() {
        start(sample("prompt"))
        await("已添加 0")
        tap("role")
        await("已添加 1")
        tap("task")
        await("你是一位耐心的中学老师；请解释光合作用")
        tap("reset")
        await("已添加 0")
    }

    @Test fun generatedDrawingRespondsToPosition() {
        start(sample("route"))
        await("144.2 单位")
        capture("route-tool")
        ui.onNodeWithTag("tool-y").performScrollTo().performTouchInput {
            swipe(center.copy(x = width * .2f), center.copy(x = width * .99f), 400L)
        }
        // 手势终点会受滑块两侧留白影响，按实际落点独立计算两段距离。
        val position = ui.onNodeWithTag("tool-y").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertTrue(position > 70)
        val expected = 2 * kotlin.math.hypot(40.0, position - 80.0)
        await(java.lang.String.format(java.util.Locale.ROOT, "%.1f 单位", expected))
        ui.onNodeWithText("A 在左下", substring = true).performScrollTo().assertIsDisplayed()
        capture("route-moved")
    }

    private fun capture(name: String) {
        val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.resolve("$name.png").outputStream().use {
            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun inputOnlyUpdatesAfterExplicitApply() {
        start(sample("binary").copy(code = """return [['input','word','名词',s.word||''],['text','示例：'+(s.word||'空')]];"""))
        await("示例：空")
        ui.onNodeWithTag("tool-word").performTextInput("Compose")
        ui.onNodeWithText("示例：空").assertExists()
        ui.onNodeWithText("应用修改").performScrollTo().performClick()
        await("示例：Compose")
    }

    @Test fun tappingDrawingUpdatesGeneratedState() {
        start(sample("binary").copy(code = """
            const p=s.mark||{x:10,y:10};
            return [['draw','选择位置',[['circle',p.x,p.y,4]],'mark'],['text',p.x>50?'右侧':'左侧']];
        """.trimIndent()))
        await("左侧")
        ui.onNodeWithTag("tool-mark").performScrollTo().performTouchInput { click(center.copy(x = width * .75f)) }
        await("右侧")
    }

    @Test fun widePlanetRowsWrapAndFinishWithAllEightButtons() {
        start(sample("planets"))
        await("0 / 8")
        repeat(8) { index ->
            tap("p$index")
            await("${index + 1} / 8")
        }
        await("全部点亮")
        ui.onNodeWithText("全部点亮", substring = true).performScrollTo()
        capture("planets-complete")
    }

    @Test fun failedProgramOffersExplicitRegenerationWithoutSource() {
        val requests = mutableListOf<String>()
        val tool = sample("binary").copy(code = "throw Error('private marker')")
        start(tool) { requests.add(it) }
        await("这张互动卡暂时无法运行")
        assertTrue(requests.isEmpty())
        ui.onNodeWithText("发送重做请求给 AI").performClick()
        assertTrue(requests.single().contains(tool.goal))
        assertFalse(requests.single().contains("private marker"))
    }

    @Test fun runawayCodeStopsWithoutLosingTheConversation() {
        start(sample("binary").copy(code = "while(true){}"))
        await("运行超时")
        ui.onNodeWithText("结束操作").performClick()
        ui.onNodeWithText("开始操作").assertIsDisplayed()
    }

    @Test fun storedSourceStaysOutOfHistoryAndBadTreesAreRejected() {
        val block = sample("binary")
        val encoded = TeachingBlockProtocol.encode(listOf(block))
        assertEquals(block, TeachingBlockProtocol.decode(encoded).single())
        val reply = JSONObject().put("kind", "teteach").put("reply", "演示").put("blocks", encoded)
        assertTrue(AiProtocol.tutor(reply.toString()).blocks.isEmpty())
        assertTrue(runCatching { AiProtocol.tutor(reply.put("kind", "papassed").toString()) }.isFailure)
        val history = AiProtocol.tutorHistory(Turn("demo", Speaker.ASSISTANT, TurnKind.MESSAGE, "演示", teachingBlocks = listOf(block)))
        assertFalse(history.contains("s.b"))
        assertEquals(block.goal, JSONObject(history).getJSONArray("blocks").getJSONObject(0).getString("text"))
        listOf("""[["slider","x","调节",5,0,10,0]]""", """[["button","a","甲"],["button","a","乙"]]""",
            """[["web","未知"]]""").forEach { assertTrue(runCatching { validatedNodes(it) }.isFailure) }
    }
}
