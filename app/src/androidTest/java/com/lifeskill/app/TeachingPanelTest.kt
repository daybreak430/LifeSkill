package com.lifeskill.app

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.lifeskill.app.ai.AiProtocol
import com.lifeskill.app.ai.TeachingBlockProtocol
import com.lifeskill.app.model.*
import com.lifeskill.app.ui.LifeSkillTheme
import com.lifeskill.app.ui.TeachingContent
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TeachingPanelTest {
    @get:Rule val ui = createComposeRule()

    @Test fun realOpeningRepliesKeepSwitchableRowsAfterStorage() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val samples = JSONObject(assets.open("panel-samples.json").bufferedReader().use { it.readText() })
        val failures = mutableListOf<String>()
        samples.keys().forEach { topic ->
            val sample = samples.getJSONObject(topic)
            val blocks = AiProtocol.tutor(sample.toString()).blocks
            if (blocks.size != (sample.optJSONArray("blocks")?.length() ?: 0)) failures.add("$topic 解析后剩余 ${blocks.map { it.id }}")
            val restored = TeachingBlockProtocol.decode(TeachingBlockProtocol.encode(blocks))
            assertEquals(topic, blocks.map { it.id }, restored.map { it.id })
            assertEquals(topic, blocks.filterIsInstance<TeachingPanel>(), restored.filterIsInstance<TeachingPanel>())
            if (topic == "sort") {
                assertTrue(blocks.isEmpty())
            } else {
                val ids = restored.filterNot { it is TeachingPanel }.map { it.id }
                val rows = restored.filterIsInstance<TeachingPanel>().singleOrNull()?.rows.orEmpty()
                if (rows.none { row -> row.count { it in ids } >= 2 }) failures.add("$topic $ids $rows")
            }
        }
        assertTrue(failures.toString(), failures.isEmpty())
    }

    private fun showPanel(blocks: List<TeachingBlock>) {
        val turn = mutableStateOf(Turn("rideDemo", Speaker.ASSISTANT, TurnKind.MESSAGE, "", teachingBlocks = blocks))
        ui.setContent {
            LifeSkillTheme(dark = false) {
                LazyColumn {
                    item { Text("课时正文") }
                    item {
                        TeachingContent(turn.value, true) { id, action ->
                            val previous = turn.value.teachingStates
                            val updated = TeachingInteractions.apply(blocks.single { it.id == id }, previous[id] ?: TeachingState(), action)
                            turn.value = turn.value.copy(teachingStates = previous + (id to updated))
                        }
                    }
                }
            }
        }
    }

    @Test fun swipingInsideLongPanelMovesTheWholeConversation() {
        showPanel(listOf(
            TeachingPanel("writing", "从草稿到可执行指令", listOf(listOf("steps", "check"), listOf("end"))),
            TeachingText("steps", "四句落地", (1..60).joinToString("\n\n") { "第${it}行练习" }),
            TeachingText("check", "写完自查", "检查指令"),
            TeachingText("end", "完整范例", "练习结束"),
        ))
        val panel = ui.onNodeWithTag("teaching-panel-writing")
        val before = panel.getUnclippedBoundsInRoot()
        assertTrue(before.bottom - before.top > 600.dp)
        ui.onNodeWithTag("teaching-block-steps").performTouchInput { swipe(center.copy(y = 360f), center.copy(y = 60f), 400L) }
        ui.waitForIdle()
        assertTrue(panel.getUnclippedBoundsInRoot().top < before.top)
        ui.onNodeWithText("练习结束").performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("panel-tab-check").performScrollTo().performTouchInput { click() }
        ui.onNodeWithText("检查指令").assertIsDisplayed()
    }

    @Test fun realLeverKeepsTheExperimentWhileSwitchingExamples() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val samples = JSONObject(assets.open("panel-samples.json").bufferedReader().use { it.readText() })
        showPanel(AiProtocol.tutor(samples.getJSONObject("lever").toString()).blocks)
        ui.onNodeWithTag("panel-tab-example").performScrollTo().performTouchInput { click() }
        ui.onNodeWithTag("teaching-block-example").performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("teaching-block-rule").assertDoesNotExist()
        ui.onNodeWithContentDescription("放大杠杆实验台").performScrollTo().performTouchInput { click() }
        ui.onNodeWithTag("teaching-expanded").assertIsDisplayed()
        ui.waitForIdle()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        ui.waitUntil(8_000) { ui.onAllNodesWithTag("teaching-expanded").fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithTag("teaching-expanded").assertDoesNotExist()
        ui.onNodeWithTag("teaching-block-example").performScrollTo().assertIsDisplayed()
    }

    @Test fun changingViewsKeepsFormulaAndFlipState() {
        val visual = checkNotNull(BuiltInTeaching.lessonByKey("visual"))
        showPanel(visual.items.filter { it.installMarker in 1037..1040 }.map { it.block })
        ui.onNodeWithTag("panel-tab-rideRecall").performTouchInput { click() }
        ui.onNodeWithTag("flip-card-turn").performScrollTo().performTouchInput { click() }
        ui.waitForIdle()
        ui.onNodeWithTag("panel-tab-rideExample").performScrollTo().performClick()
        ui.onNodeWithTag("flip-card").assertDoesNotExist()
        ui.onNodeWithTag("panel-tab-rideRecall").performClick()
        ui.onNodeWithText("翻回").performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("teaching-block-speed").performScrollTo().assertIsDisplayed()
    }
}
