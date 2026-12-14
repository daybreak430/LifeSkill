package com.lifeskill.app.model

import java.util.Locale

/** 只把用户能预览的实验数据写入普通输入框。追问不依赖可能被裁剪的历史，也不自动发送。 */
internal object ExperimentQuestion {
    const val PREFIX = "【实验追问】"

    fun draft(previous: String, snapshot: String): String {
        val question = previous.ifBlank { "为什么会出现这个结果？" }
        return "$PREFIX$snapshot\n$question"
    }

    // 页面属于不可信输入。只接受有限数字和短标签，重复项、脚本形式和多行标签一律舍弃。
    fun sceneSnapshot(title: String, raw: String): String? = runCatching {
        require(raw.length <= 2048)
        val rows = org.json.JSONArray(raw)
        require(rows.length() <= 6)
        val values = linkedMapOf<String, String>()
        for (index in 0 until rows.length()) {
            val pair = rows.optJSONArray(index) ?: continue
            val label = pair.opt(0) as? String ?: continue
            if (!label.matches(Regex("""[一-龥A-Za-z0-9%°℃（）()·/²³]{1,20}"""))) continue
            val number = (pair.opt(1) as? Number)?.toDouble() ?: continue
            if (!number.isFinite() || kotlin.math.abs(number) > 1e12 || label in values) continue
            values[label] = java.math.BigDecimal.valueOf(number).stripTrailingZeros().toPlainString().takeIf { it.length <= 24 } ?: continue
        }
        if (values.isEmpty()) null else title.lineSequence().first().take(80) + "\n" +
            values.entries.joinToString("，") { "${it.key}=${it.value}" }
    }.getOrNull()

    fun snapshot(block: TeachingExperiment, values: ExperimentValues): String {
        val results = ExperimentMath.results(block, values)
        val parameters = block.parameters.joinToString("，") {
            "${it.label}=${it.text(values.value(it.id)).trim()}（步长${it.format(it.step)}）"
        }
        val outputs = block.outputs.mapIndexed { index, output ->
            val value = results[index]?.let { output.text(it).trim() } ?: "无定义"
            "${output.label}=$value"
        }
        // 用中文标签替换变量，保留常量项，例如利润公式中没有对应滑块的固定成本。
        val labels = block.parameters.associate { it.id to it.label } + block.outputs.associate { it.id to it.label }
        val expression = block.outputs.first().expression
        val equation = Regex("""[A-Za-z_]\w*""").replace(expression) { labels[it.value] ?: it.value }
        val formula = if (equation.length <= 160) "\n${block.outputs.first().label}=$equation" else ""
        return "${block.title}\n$parameters\n${outputs.joinToString("，")}$formula"
    }

    // 动态实验的脚本、画布文字和宿主页面内容都不回传。只读取固定顺序的数值，并再次对照协议校验。
    fun snapshot(block: TeachingGame, seconds: Double, inputs: List<Double>): String {
        val parameters = requireNotNull(block.simulation)
        require(seconds in 0.0..3600.0 && inputs.size == parameters.size)
        val fields = parameters.mapIndexed { index, parameter ->
            val value = inputs[index]
            require(parameter.isValid(value))
            "${parameter.label}=${parameter.text(value).trim().replace("  ", " ")}"
        }
        val elapsed = String.format(Locale.ROOT, "%.2f", seconds)
        return listOf(block.title, block.goal, (fields + "模拟时间=${elapsed}秒").joinToString("，")).joinToString("\n")
    }
}
