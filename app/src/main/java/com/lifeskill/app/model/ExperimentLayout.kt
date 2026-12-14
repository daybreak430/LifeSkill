package com.lifeskill.app.model

import kotlin.math.roundToInt

// 行内的绑定在解码时解析为已登记的对象，渲染时不再查找 AI 提供的名称。
sealed interface ExperimentCell {
    data class Control(val parameter: ExperimentParameter, val stepped: Boolean = false) : ExperimentCell
    data class Metric(val output: ExperimentOutput) : ExperimentCell
    data class Curve(val axis: ExperimentParameter, val output: ExperimentOutput) : ExperimentCell
}

data class ExperimentFeedback(
    val output: ExperimentOutput, val threshold: Double, val below: String, val otherwise: String,
)

data class ExperimentLayout(
    val rows: List<List<ExperimentCell>>,
    val feedback: ExperimentFeedback? = null,
)

internal data class ExperimentSample(val input: Double, val result: Double)

// 只遍历有限个合法刻度，并插入当前值。其余参数保持不变，指标和图中选点共用同一公式。
internal fun ExperimentCell.Curve.samples(
    block: TeachingExperiment, values: ExperimentValues,
): List<ExperimentSample> {
    val steps = ((axis.maximum - axis.minimum) / axis.step).roundToInt()
    val count = minOf(steps, 16)
    val indices = (0..count).map { (it.toDouble() * steps / count).roundToInt() }.toMutableSet()
    indices.add(((values.value(axis.id) - axis.minimum) / axis.step).roundToInt())
    val outputIndex = block.outputs.indexOf(output)
    return indices.sorted().map { index ->
        val input = axis.snap(axis.minimum + axis.step * index)
        val sample = ExperimentMath.update(values, block.parameters, axis.id, input)
        ExperimentSample(input, requireNotNull(ExperimentMath.results(block, sample)[outputIndex]))
    }
}
