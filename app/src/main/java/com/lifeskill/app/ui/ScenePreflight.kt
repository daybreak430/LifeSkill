package com.lifeskill.app.ui

import android.content.Context
import android.view.View
import com.lifeskill.app.model.TeachingTool
import com.lifeskill.app.model.SceneFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// 使用与正式卡片相同的本地页面和隔离设置。只返回固定错误类别，避免网页内容进入系统提示。
internal class ScenePreflight(private val context: Context) {
    suspend fun inspect(tool: TeachingTool): SceneFailure? = withContext(Dispatchers.Main.immediate) {
        var failed = false
        val runtime = runCatching {
            TeachingGameWebView(context, tool = tool, probe = true) { failed = true }
        }.getOrNull() ?: return@withContext SceneFailure.UNAVAILABLE
        try {
            val width = (320 * context.resources.displayMetrics.density).toInt()
            val spec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
            runtime.measure(spec, spec)
            runtime.layout(0, 0, width, width)
            val result = withTimeoutOrNull(4500) {
                var status = 0
                while (status == 0 && !failed) {
                    delay(80)
                    if (!failed) status = runtime.evaluate("window.probeResult || 0").toIntOrNull() ?: 0
                }
                status
            }
            when (result) {
                1 -> null
                -1 -> SceneFailure.INITIALIZATION
                -2 -> SceneFailure.SYNTAX
                -3 -> SceneFailure.EMPTY
                -4 -> SceneFailure.OVERFLOW
                -5 -> SceneFailure.HEIGHT
                -6 -> SceneFailure.INTERACTION
                -7 -> SceneFailure.CLIPPED
                -8 -> SceneFailure.LABEL
                -9 -> SceneFailure.FEEDBACK
                -10 -> SceneFailure.CALCULATION
                -11 -> SceneFailure.EFFECT
                -12 -> SceneFailure.GRAPHICS
                -13 -> SceneFailure.MOTION
                -14 -> SceneFailure.CONTACT
                -15 -> SceneFailure.REFERENCE
                -16 -> SceneFailure.TOTAL
                -17 -> SceneFailure.ROLLING
                -18 -> SceneFailure.VISUAL
                else -> SceneFailure.TIMEOUT
            }
        } finally {
            runtime.disposeGame()
        }
    }
}
