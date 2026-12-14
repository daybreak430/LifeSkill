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

class InteractiveSceneTest {
    @get:Rule val ui = createComposeRule()

    private fun sample(name: String): TeachingTool {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val raw = assets.open("interactive-scenes.json").bufferedReader().use { it.readText() }
        return AiProtocol.tutor(JSONObject(raw).getJSONObject(name).toString()).blocks.single() as TeachingTool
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

    private fun render(name: String) {
        val tool = sample(name)
        assertNotNull(tool.scene)
        assertEquals(listOf(tool), TeachingBlockProtocol.decode(TeachingBlockProtocol.encode(listOf(tool))))
        start(tool)
        if (name == "solar") {
            // 持续动画不会进入 Espresso 的空闲状态。
            repeat(35) { ui.mainClock.advanceTimeBy(100); Thread.sleep(80) }
            captureTeachingScreenshot("scene-$name.png")
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val screen = instrumentation.uiAutomation.takeScreenshot()
            // 找到测试样本深色画布的上下边缘，在不同分辨率下点击暂停。
            val center = screen.width / 2
            val rows = (0 until screen.height).filter { android.graphics.Color.red(screen.getPixel(center, it)) < 40 }
            val top = rows.first { row -> (0..20).all { row + it in rows } }
            val bottom = rows.last { row -> (0..20).all { row - it in rows } }
            assertTrue(bottom - top > screen.width * .8f)
            val now = android.os.SystemClock.uptimeMillis()
            listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP).forEach { action ->
                val event = android.view.MotionEvent.obtain(now, now + action * 60L, action,
                    screen.width * .29f, top + (bottom - top) * .83f, 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                instrumentation.sendPointerSync(event)
                event.recycle()
            }
            screen.recycle()
            Thread.sleep(600)
            captureTeachingScreenshot("scene-$name-after.png")
            return
        }
        ui.waitUntil(8500) { ui.onAllNodesWithTag("scene-${tool.id}").fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
        Thread.sleep(550)
        captureTeachingScreenshot("scene-$name.png")
        ui.onNodeWithTag("scene-${tool.id}").performTouchInput {
            fun position(x: Float, y: Float) = androidx.compose.ui.geometry.Offset(width*x, height*y)
            when (name) {
                "agent" -> click(position(.25f,.745f))
                "chord" -> click(position(.75f,.64f))
                "market" -> swipe(position(.35f,.42f),position(.68f,.42f),400)
                "sort" -> click(position(.17f,.81f))
                "proof" -> click(position(.75f,.636f))
            }
        }
        repeat(12) { Thread.sleep(60); ui.mainClock.advanceTimeBy(100) }
        ui.waitForIdle()
        Thread.sleep(500)
        captureTeachingScreenshot("scene-$name-after.png")
        ui.onNodeWithText("本地重试").assertDoesNotExist()
    }

    @Test fun solar() = render("solar")
    @Test fun agent() = render("agent")
    @Test fun market() = render("market")
    @Test fun chord() = render("chord")
    @Test fun proof() = render("proof")
    @Test fun sort() = render("sort")

    @Test fun resizedSceneScrollsWithLesson() {
        val tool = sample("sort").copy(
            scene = SceneMarkup("<button>展开</button>", "button{width:100%;height:100px}"),
            code = "document.querySelector('button').onclick=()=>{document.body.style.height='1300px'}",
        )
        start(tool)
        val tag = "scene-${tool.id}"
        ui.waitUntil(8500) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        val node = ui.onNodeWithTag(tag)
        node.performTouchInput { click() }
        ui.waitUntil(5000) { node.fetchSemanticsNode().size.height > with(ui.density) { 1150.dp.roundToPx() } }
        ui.onNodeWithText("结束操作").assertIsNotDisplayed()
        node.performTouchInput { swipeUp() }
        ui.waitForIdle()
        assertTrue(node.fetchSemanticsNode().positionInRoot.y < 0)
    }

    @Test fun invalidScene() {
        val scene = sample("agent").copy(code = "</script>")
        val raw = JSONObject().put("kind", "teach").put("reply", "保留正文")
            .put("blocks", TeachingBlockProtocol.encode(listOf(scene))).toString()
        assertTrue(runCatching { AiProtocol.tutor(raw, true) }.exceptionOrNull() is com.lifeskill.app.ai.RecoverableReply)
        assertEquals("保留正文", AiProtocol.tutor(raw).reply)
        assertTrue(AiProtocol.tutor(raw).blocks.isEmpty())
    }

    @Test fun scriptFailure() {
        var request = ""
        start(sample("sort").copy(code = "const broken = ;")) { request = it }
        ui.waitUntil(8500) { ui.onAllNodesWithText("本地重试").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("发送给 AI 重做").performClick()
        assertTrue(request.contains("scene"))
        assertFalse(request.contains("broken"))
    }
}
