package com.lifeskill.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lifeskill.app.model.*

/**
 * 参数实验台：参数与结果全部来自 AI 的定义，组件只负责生成滑块、计算与排版。
 * 没有内置模型分支；杠杆、复利等主题都是数据。
 */
@Composable
internal fun TeachingExperimentContent(
    block: TeachingExperiment, state: TeachingState, enabled: Boolean,
    onAction: (TeachingAction) -> Unit, expanded: Boolean, onAsk: ((String) -> Unit)? = null,
) {
    val stored = state.experiment ?: block.initial
    var values by remember(block.id) { mutableStateOf(stored) }
    var editing by remember { mutableStateOf(false) }
    // 仓库回执会更新另一视图；拖动期间保留本地预览，松手只提交被调整的字段。
    LaunchedEffect(state.experiment, block.initial) {
        if (!editing) values = stored
    }
    fun change(id: String, raw: Double) {
        editing = true
        values = runCatching { ExperimentMath.update(values, block.parameters, id, raw) }.getOrDefault(values)
    }
    fun finish(id: String) {
        editing = false
        onAction(TeachingAction.SetExperimentValue(id, values.value(id)))
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(block.prompt, color = Ink, style = MaterialTheme.typography.bodyMedium)
        if (enabled && state.experiment == null && !editing) {
            Text("调整参数，观察结果如何变化。", style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        if (block.layout != null) {
            ExperimentRows(block, block.layout, values, enabled, ::change, ::finish)
        } else {
            val observation = remember(block, values) {
                runCatching { ExperimentMath.observe(block, values) }.getOrNull()
            }
            observation?.let { ExperimentReadout(block, it, values, compact = !expanded) }
            ExperimentSliders(values, block.parameters, enabled, ::change, ::finish)
        }
        if (onAsk != null) TextButton(
            onClick = { onAsk(ExperimentQuestion.snapshot(block, values)) },
            enabled = enabled && !editing, modifier = Modifier.align(Alignment.End).testTag("ask-${block.id}"),
        ) { Text("问 AI") }
    }
}

@Composable
private fun ExperimentReadout(block: TeachingExperiment, observation: ExperimentObservation, values: ExperimentValues, compact: Boolean) {
    Surface(color = aiColors.chip, shape = ControlShape, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(block.outputs.first().label, color = Muted, style = MaterialTheme.typography.labelSmall)
            Text(
                observation.headline, color = Ink,
                style = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium,
                modifier = Modifier.testTag("experiment-headline"),
            )
            ResultDirection(block, values, 0)
            if (observation.metrics.isNotEmpty()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    observation.metrics.forEach { metric ->
                        Column(Modifier.weight(1f)) {
                            Text(metric.label, color = Muted, style = MaterialTheme.typography.labelSmall)
                            Text(metric.value, color = Ink, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExperimentSliders(
    values: ExperimentValues, parameters: List<ExperimentParameter>, enabled: Boolean,
    onChange: (String, Double) -> Unit, onFinish: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        parameters.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { parameter ->
                    val value = values.value(parameter.id)
                    Column(Modifier.weight(1f)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(parameter.label, color = Muted, style = MaterialTheme.typography.bodySmall)
                            Text(parameter.text(value), color = Ink, style = MaterialTheme.typography.labelLarge)
                        }
                        Slider(
                            value = value.toFloat(),
                            onValueChange = { onChange(parameter.id, it.toDouble()) },
                            onValueChangeFinished = { onFinish(parameter.id) },
                            valueRange = parameter.minimum.toFloat()..parameter.maximum.toFloat(),
                            // 连续轨道 + 取值吸附：参数多时不会把轨道画成一片刻度点。
                            steps = 0,
                            enabled = enabled,
                            modifier = Modifier.testTag("experiment-${parameter.id}")
                                .semantics { contentDescription = "调整${parameter.label}，单位${parameter.unit}" },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExperimentRows(
    block: TeachingExperiment, layout: ExperimentLayout, values: ExperimentValues, enabled: Boolean,
    onChange: (String, Double) -> Unit, onFinish: (String) -> Unit,
) {
    val results = remember(block, values) { block.outputs.zip(ExperimentMath.results(block, values)).toMap() }
    fun commit(parameter: ExperimentParameter, value: Double) {
        onChange(parameter.id, value)
        onFinish(parameter.id)
    }
    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // 小屏或大字模式改成单列，避免两个步进按钮抢占数值空间。
        val columns = if (maxWidth < 300.dp * fontScale) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            layout.rows.flatMap { it.chunked(columns) }.forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { cell ->
                        Column(Modifier.weight(1f)) {
                            when (cell) {
                                is ExperimentCell.Metric -> Column {
                                    ExperimentTile(cell.output, results[cell.output], row.size == 1)
                                    ResultDirection(block, values, block.outputs.indexOf(cell.output))
                                }
                                is ExperimentCell.Curve -> ExperimentCurve(block, cell, values, enabled) { commit(cell.axis, it) }
                                is ExperimentCell.Control -> if (cell.stepped) {
                                    ExperimentStepper(cell.parameter, values.value(cell.parameter.id), enabled) {
                                        commit(cell.parameter, it)
                                    }
                                } else ExperimentSliders(values, listOf(cell.parameter), enabled, onChange, onFinish)
                            }
                        }
                    }
                }
            }
            layout.feedback?.let { rule ->
                results[rule.output]?.let { result ->
                    Text(if (result < rule.threshold) rule.below else rule.otherwise,
                        color = aiColors.accent, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun ExperimentTile(output: ExperimentOutput, value: Double?, wide: Boolean) {
    Surface(color = aiColors.chip, shape = ControlShape, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(output.label, color = Muted, style = MaterialTheme.typography.labelSmall)
            Text(value?.let(output::text) ?: "无定义", Modifier.testTag("metric-${output.id}"), color = Ink,
                style = if (wide) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun ExperimentStepper(parameter: ExperimentParameter, value: Double, enabled: Boolean, commit: (Double) -> Unit) {
    Text("${parameter.label}  ${parameter.text(value)}", color = Ink, style = MaterialTheme.typography.labelLarge)
    Row(Modifier.fillMaxWidth()) {
        listOf(-1, 1).forEach { direction ->
            val label = if (direction < 0) "减少" else "增加"
            val target = parameter.snap(value + direction * parameter.step)
            TextButton(
                onClick = { commit(target) }, enabled = enabled && target != value && parameter.isValid(target),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .semantics { contentDescription = label + parameter.label },
                contentPadding = PaddingValues(0.dp),
            ) { Text(label) }
        }
    }
}

@Composable
private fun ExperimentCurve(
    block: TeachingExperiment, curve: ExperimentCell.Curve, values: ExperimentValues,
    enabled: Boolean, commit: (Double) -> Unit,
) {
    val reference = remember(block, curve) {
        runCatching {
            val baseline = curve.samples(block, block.initial)
            baseline.minOf { it.result }..baseline.maxOf { it.result }
        }.getOrDefault(0.0..0.0)
    }
    val points = remember(block, curve, values) {
        // 定义域存在空洞时不跨越无效点连线，以免画出不存在的趋势。
        runCatching {
            curve.samples(block, values).map { PlotPoint(it.input, it.result, curve.axis.format(it.input)) }
        }.getOrNull()
    }
    if (points == null) {
        Text("部分取值无定义，无法绘制完整曲线", color = Muted)
        return
    }
    fun axisTitle(label: String, unit: String) = if (unit.isBlank()) label else "$label（$unit）"
    TeachingPlot(points, false, points.indexOfFirst { it.horizontal == values.value(curve.axis.id) },
        axisTitle(curve.axis.label, curve.axis.unit), axisTitle(curve.output.label, curve.output.unit),
        enabled, TeachingChartStyle.LINE, reference = reference) { commit(points[it].horizontal) }
}

@Composable
private fun ResultDirection(block: TeachingExperiment, values: ExperimentValues, index: Int) {
    if (values == block.initial || index < 0) return
    val original = remember(block) { ExperimentMath.results(block, block.initial) }.getOrNull(index) ?: return
    val current = remember(block, values) { ExperimentMath.results(block, values) }.getOrNull(index) ?: return
    if (block.outputs[index].text(original) == block.outputs[index].text(current)) return
    val rising = current > original
    Row(verticalAlignment = Alignment.CenterVertically) {
        Mark(if (rising) Glyph.UP else Glyph.DOWN, aiColors.accent, Modifier.size(16.dp))
        Text(if (rising) "高于初始值" else "低于初始值", color = aiColors.accent, style = MaterialTheme.typography.labelSmall)
    }
}
