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
import androidx.compose.foundation.layout.systemBarsPadding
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
            LifeSkillTheme(dark = InstrumentationRegistry.getArguments().getString("sceneDark") == "true") {
                LazyColumn(Modifier.systemBarsPadding().padding(horizontal = 16.dp)) { item { TeachingContent(turn, true, onRegenerate = regenerate) { _, _ -> } } }
            }
        }
        ui.onNodeWithTag("tool-start-${tool.id}").assertDoesNotExist()
    }

    // 从调试缓存复现生成批次的原始回复，不把课时或模型内容打入应用。
    @Test fun previewGeneratedScene() {
        val index = InstrumentationRegistry.getArguments().getString("sceneIndex")?.toIntOrNull()
        org.junit.Assume.assumeTrue(index != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val batch = org.json.JSONArray(context.cacheDir.resolve("scene-batch.json").readText())
        val tool = AiProtocol.tutor(batch.getString(requireNotNull(index))).blocks.single() as TeachingTool
        start(tool)
        repeat(35) { ui.mainClock.advanceTimeBy(100); Thread.sleep(80) }
        captureTeachingScreenshot("live-$index.png")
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
        ui.onNodeWithText("在本机重试").assertDoesNotExist()
    }

    @Test fun solar() = render("solar")
    @Test fun agent() = render("agent")
    @Test fun market() = render("market")
    @Test fun chord() = render("chord")
    @Test fun proof() = render("proof")
    @Test fun sort() = render("sort")

    @Test fun dragAndFullscreen() {
        val tool = sample("sort").copy(
            scene = SceneMarkup("<svg><circle cx='80' cy='70' r='30'/></svg><p>滚动区</p>",
                "body{height:1300px}svg{width:100%;height:260px;background:#deedef}"),
            // 只有从按下位置拖过足够距离并正常抬手才改变页面高度，取消事件不能冒充成功。
            code = """
                const svg=document.querySelector('svg');
                let start=0, count=0;
                svg.addEventListener('pointerdown',e=>{start=e.clientY;svg.setPointerCapture(e.pointerId)});
                svg.addEventListener('pointerup',e=>{
                  if(start-e.clientY>70) document.body.style.height=(1300+100*++count)+'px';
                });
            """.trimIndent(),
        )
        start(tool)
        val tag = "scene-${tool.id}"
        ui.waitUntil(8500) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        val node = ui.onNodeWithTag(tag)
        fun drag(target: SemanticsNodeInteraction, expected: Int) {
            Thread.sleep(650)
            target.performTouchInput {
                swipe(androidx.compose.ui.geometry.Offset(centerX, 210.dp.toPx()),
                    androidx.compose.ui.geometry.Offset(centerX, 65.dp.toPx()), 450)
            }
            ui.waitUntil(5000) { target.fetchSemanticsNode().size.height >= with(ui.density) { expected.dp.roundToPx() } }
        }
        val top = node.fetchSemanticsNode().positionInRoot.y
        drag(node, 1390)
        assertEquals(top, node.fetchSemanticsNode().positionInRoot.y, 2f)
        val expand = ui.onNodeWithTag("scene-expand-${tool.id}")
        expand.performClick()
        val full = ui.onNodeWithTag("scene-full-${tool.id}")
        full.assertIsDisplayed()
        drag(full, 1490)
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        ui.waitUntil(5000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        drag(node, 1590)
        expand.performClick()
        ui.onNodeWithContentDescription("退出全屏").performClick()
        node.assertIsDisplayed()
        node.performTouchInput {
            swipe(androidx.compose.ui.geometry.Offset(centerX, 480.dp.toPx()),
                androidx.compose.ui.geometry.Offset(centerX, 305.dp.toPx()), 400)
        }
        ui.waitForIdle()
        assertTrue(node.fetchSemanticsNode().positionInRoot.y < top - 50)
    }

    @Test fun sceneActionsStayAvailableInMenu() {
        val tool = sample("sort")
        start(tool)
        val scene = "scene-${tool.id}"
        val menu = ui.onNodeWithTag("scene-menu-${tool.id}")
        fun waitForScene() = ui.waitUntil(8500) {
            ui.onAllNodesWithTag(scene).fetchSemanticsNodes().isNotEmpty()
        }
        waitForScene()
        ui.onNodeWithText(tool.title).assertIsDisplayed()
        ui.onNodeWithText("结束操作").assertDoesNotExist()
        menu.performClick()
        ui.onNodeWithText("操作说明").performClick()
        ui.onNodeWithText(tool.goal).assertIsDisplayed()
        menu.performClick()
        ui.onNodeWithText("重新开始").performClick()
        waitForScene()
        menu.performClick()
        ui.onNodeWithText("结束操作").performClick()
        ui.onNodeWithTag(scene).assertDoesNotExist()
        ui.onNodeWithText("开始操作").performClick()
        waitForScene()
    }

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

    @Test fun roundedCorners() {
        val tool = sample("sort").copy(
            scene = SceneMarkup("<main data-scene><button>重置</button></main>", "main{height:220px;align-content:center}"),
            code = "void 0",
        )
        val turn = Turn("corners", Speaker.ASSISTANT, TurnKind.MESSAGE, "", teachingBlocks = listOf(tool))
        ui.setContent {
            LifeSkillTheme(dark = true) { TeachingContent(turn, true) { _, _ -> } }
        }
        val inline = "scene-${tool.id}"
        ui.waitUntil(8000) { ui.onAllNodesWithTag(inline).fetchSemanticsNodes().isNotEmpty() }
        fun checkCorners(tag: String) {
            ui.waitForIdle()
            Thread.sleep(500)
            captureTeachingScreenshot("$tag.png")
            // 取系统合成后的实际像素，覆盖 WebView、圆角外底色及窗口切换。
            val bounds = ui.onNodeWithTag(tag).fetchSemanticsNode().boundsInWindow
            val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            try {
                val inset = with(ui.density) { 2.dp.roundToPx() }
                for (x in listOf(bounds.left.toInt()+inset, bounds.right.toInt()-inset)) {
                    for (y in listOf(bounds.top.toInt()+inset, bounds.bottom.toInt()-inset)) {
                        val color = image.getPixel(x, y)
                        assertTrue("$tag ($x,$y) ${color.toUInt().toString(16)}", android.graphics.Color.red(color) < 80)
                    }
                }
            } finally {
                image.recycle()
            }
        }
        checkCorners(inline)
        ui.onNodeWithTag("scene-expand-${tool.id}").performClick()
        checkCorners("scene-full-${tool.id}")
        ui.onNodeWithContentDescription("退出全屏").performClick()
        checkCorners(inline)
    }

    @Test fun sceneQuestion() {
        val tool = sample("sort").copy(
            title = "数值实验",
            scene = SceneMarkup("""
                <main data-scene><button class="primary">调整</button>
                <output data-metric="速度">10</output>
                <input type="text" data-metric="私密" value="123">
                <output data-metric="说明">不应分享</output>
                <output hidden data-metric="隐藏">666</output></main>
            """.trimIndent(), "main{gap:10px}"),
            code = """
                document.querySelector('button').onclick=()=>{
                  document.querySelector('output').value=document.documentElement.hasAttribute('data-dark')?'23':'15';
                };
            """.trimIndent(),
        )
        var draft = ""
        val turn = Turn("test", Speaker.ASSISTANT, TurnKind.MESSAGE, "", teachingBlocks = listOf(tool))
        ui.setContent {
            LifeSkillTheme(dark = true) {
                TeachingContent(turn, true, onAsk = { draft = ExperimentQuestion.draft("为什么", it) }) { _, _ -> }
            }
        }
        val ask = "scene-ask-${tool.id}"
        ui.waitUntil(8000) { ui.onAllNodesWithTag(ask).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(400)
        ui.onNodeWithTag("scene-${tool.id}").performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX, 32.dp.toPx())) }
        Thread.sleep(300)
        assertEquals("", draft)
        ui.onNodeWithTag("scene-expand-${tool.id}").performClick()
        ui.onNodeWithTag(ask).performClick()
        ui.waitUntil(4000) { draft.isNotEmpty() }
        assertEquals("【实验追问】数值实验\n速度=23\n为什么", draft)
        ui.onNodeWithTag("scene-fullscreen").assertDoesNotExist()
    }

    @Test fun rotateAndZoomSpace() {
        val tool = sample("agent").copy(
            scene = SceneMarkup("<canvas></canvas><output data-metric='观察'>0</output>", "canvas{width:100%;height:250px}"),
            code = """
                const world=SceneKit.space(document.querySelector('canvas'));
                world.scene.add(new THREE.Mesh(new THREE.BoxGeometry(),new THREE.MeshNormalMaterial()));
                world.onFrame(()=>{
                  const p=world.camera.position;
                  document.querySelector('output').value=(Math.abs(p.x)>1?1:0)+(p.length()<9?2:0);
                });
            """.trimIndent(),
        )
        var draft = ""
        val turn = Turn("test", Speaker.ASSISTANT, TurnKind.MESSAGE, "", teachingBlocks = listOf(tool))
        ui.setContent {
            LifeSkillTheme(dark = false) { TeachingContent(turn, true, onAsk = { draft = ExperimentQuestion.draft("检查", it) }) { _, _ -> } }
        }
        val ask = "scene-ask-${tool.id}"
        ui.waitUntil(10000) { ui.onAllNodesWithTag(ask).fetchSemanticsNodes().isNotEmpty() }
        val scene = ui.onNodeWithTag("scene-${tool.id}")
        scene.performTouchInput {
            fun point(x: Float) = androidx.compose.ui.geometry.Offset(width*x, 100.dp.toPx())
            swipe(point(.3f),point(.65f),350)
            down(0,point(.4f))
            down(1,point(.6f))
            repeat(10) {
                updatePointerTo(0,point(.4f-.02f*it))
                updatePointerTo(1,point(.6f+.02f*it))
                move()
            }
            up(1)
            up(0)
        }
        Thread.sleep(650)
        ui.onNodeWithTag(ask).performClick()
        ui.waitUntil(4000) { draft.isNotEmpty() }
        assertTrue(draft, draft.contains("观察=3"))
    }

    @Test fun invalidScene() {
        val scene = sample("agent").copy(code = "</script>")
        val raw = JSONObject().put("kind", "teach").put("reply", "保留正文")
            .put("blocks", TeachingBlockProtocol.encode(listOf(scene))).toString()
        assertTrue(AiProtocol.tutor(raw).invalidScene)
        assertEquals("保留正文", AiProtocol.tutor(raw).reply)
        assertTrue(AiProtocol.tutor(raw).blocks.isEmpty())
    }

    @Test fun scriptFailure() {
        var request = ""
        start(sample("sort").copy(code = "const broken = ;")) { request = it }
        ui.waitUntil(8500) { ui.onAllNodesWithText("在本机重试").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("发送重做请求给 AI").performClick()
        assertTrue(request.contains("scene"))
        assertFalse(request.contains("broken"))
    }
}
