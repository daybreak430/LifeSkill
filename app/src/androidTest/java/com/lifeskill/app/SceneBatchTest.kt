package com.lifeskill.app

import androidx.test.platform.app.InstrumentationRegistry
import com.lifeskill.app.ai.AiProtocol
import com.lifeskill.app.model.Entry
import com.lifeskill.app.model.EntryKind
import com.lifeskill.app.model.Speaker
import com.lifeskill.app.model.Turn
import com.lifeskill.app.model.TurnKind
import com.lifeskill.app.model.TeachingTool
import org.json.JSONObject
import com.lifeskill.app.ui.ScenePreflight
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assume.assumeTrue
import org.junit.Test

// 显式传入测试批次时才运行。原始回复留在调试应用缓存，报告只包含序号和分类。
class SceneBatchTest {
    // 仅导出人工编写的课题和实际组装的提示，避免读取用户课程或在测试时自动调用付费服务。
    @Test fun exportPrompts() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("scenePrompts") == "true")
        val topics = listOf(
            "月相变化" to "改变月球位置，判断可见亮面及名称",
            "外啮合齿轮" to "改变齿数，观察转向与转速比",
            "光的三原色" to "调节三束光的强度，观察混色结果",
            "预算分配" to "把一百个单位分给三项，观察取舍并保持总量不变",
            "二分查找" to "逐步缩小搜索区间，观察每一步排除的元素",
            "双语语序" to "移动时间和地点成分，对比中英文语序",
            "水循环" to "改变气温，观察蒸发和凝结过程",
            "正弦波" to "调节振幅与频率，观察波形变化",
        )
        val input = Turn("question", Speaker.USER, TurnKind.MESSAGE, "请带我开始学习本节课。")
        val batch = JSONArray()
        for ((name, goal) in topics) {
            val skill = Entry("test", null, EntryKind.SKILL, name, goal)
            val prompt = AiProtocol.tutorPrompt(skill, null, emptyList(), false, input)
            batch.put(JSONObject().put("name", name).put("prompt", prompt).put("text", input.text))
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.cacheDir.resolve("scene-prompts.json").writeText(batch.toString())
    }

    @Test fun evaluateBatch() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("sceneBatch") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val input = context.cacheDir.resolve("scene-batch.json")
        require(input.length() in 1..4_000_000L)
        val batch = JSONArray(input.readText())
        require(batch.length() in 1..100)
        val probe = ScenePreflight(context)
        val results = List(batch.length()) { index ->
            val reply = runCatching { AiProtocol.tutor(batch.get(index).toString()) }.getOrNull()
            val tool = reply?.blocks?.singleOrNull() as? TeachingTool
            when {
                reply == null || reply.invalidScene -> "INVALID"
                tool?.scene == null -> "NO_SCENE"
                else -> probe.inspect(tool)?.name ?: "PASS"
            }
        }
        context.cacheDir.resolve("scene-report.json").writeText(JSONArray(results).toString())
    }
}
