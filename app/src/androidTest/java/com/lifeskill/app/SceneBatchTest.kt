package com.lifeskill.app

import androidx.test.platform.app.InstrumentationRegistry
import com.lifeskill.app.ai.AiProtocol
import com.lifeskill.app.model.TeachingTool
import com.lifeskill.app.ui.ScenePreflight
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assume.assumeTrue
import org.junit.Test

// 显式传入测试批次时才运行。原始回复留在调试应用缓存，报告只包含序号和分类。
class SceneBatchTest {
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
