package com.lifeskill.app.ai

import com.lifeskill.app.model.*
import org.json.JSONArray
import org.json.JSONObject

internal object TeachingBlockProtocol {
    private val identifier = Regex("[A-Za-z0-9_-]{1,40}")

    // 单个组件坏数据只降级该组件，reply 仍可阅读；数量、文本、引用与有限数值均在进入 UI 前校验。
    fun decode(array: JSONArray?): List<TeachingBlock> {
        // 整组组件的上限随小游戏代码预算一起放宽：一个 16000 字符的脚本加少量其他组件仍在界内。
        if (array == null || array.length() !in 1..20 || array.toString().length > 72_000) return emptyList()
        val seen = mutableSetOf<String>()
        return (0 until array.length()).mapNotNull { index ->
            runCatching {
                val json = array.getJSONObject(index)
                val id = json.key("id")
                require(seen.add(id))
                val title = json.text("title", 80)
                when (json.text("type", 24)) {
                    "panel" -> {
                        val rows = json.array("rows", 1..5)
                        val groups = List(rows.length()) { row ->
                            rows.getString(row).split("|").map { it.trim() }.also { require(it.size in 1..3) }
                        }
                        val refs = groups.flatten()
                        require(refs.distinct().size in 2..5)
                        require(refs.all { it != id && identifier.matches(it) })
                        // 模型可能跨行重复引用实验，只保留第一次，避免显示两份相同控件。
                        val placed = mutableSetOf<String>()
                        TeachingPanel(id, title, groups.map { it.filter(placed::add) }.filter { it.isNotEmpty() })
                    }
                    "text" -> TeachingText(id, title, json.text("text", 2_000))
                    "timeline" -> TeachingTimeline(id, title, json.array("events", 2..8).objects().map { event ->
                        TimelineEvent(event.key("id"), event.text("date", 40), event.text("title", 80), event.text("detail", 600))
                    }.also { require(it.map(TimelineEvent::id).distinct().size == it.size) })
                    "flow" -> {
                        val diagram = json.text("diagram", 2_000)
                        val flow = checkNotNull(LessonFlow.parse(diagram, mermaidFence = true))
                        require(flow.labels.size <= 8)
                        val details = json.getJSONObject("details")
                        require(details.keys().asSequence().toSet() == flow.labels.keys)
                        TeachingFlow(id, title, diagram, flow.labels.keys.associateWith { details.text(it, 600) })
                    }
                    "compare" -> {                        val columns = json.array("columns", 2..3).strings(60)
                        require(columns.distinct().size == columns.size)
                        val dimensions = json.array("dimensions", 1..5).objects().map { dimension ->
                            ComparisonDimension(dimension.key("id"), dimension.text("title", 60),
                                dimension.array("values", columns.size..columns.size).strings(400))
                        }
                        require(dimensions.map(ComparisonDimension::id).distinct().size == dimensions.size)
                        TeachingComparison(id, title, columns, dimensions,
                            ComparisonPalette.entries.firstOrNull { it.name.equals(json.optString("palette"), true) } ?: ComparisonPalette.BLUE_AMBER)
                    }
                    "chart" -> {
                        val mode = when (json.optString("model", "data")) {
                            "data" -> TeachingChartMode.DATA
                            "linear_demand" -> TeachingChartMode.LINEAR_DEMAND
                            else -> error("不支持的计算模板")
                        }
                        val style = if (mode == TeachingChartMode.LINEAR_DEMAND) TeachingChartStyle.LINE else
                            TeachingChartStyle.entries.firstOrNull { it.name.equals(json.optString("style"), true) }
                                ?: TeachingChartStyle.LINE
                        val points = if (mode == TeachingChartMode.DATA) json.array("points", 2..12).objects().map { point ->
                            val value = (point.get("value") as Number).toDouble()
                            require(value.isFinite() && value in -1_000_000.0..1_000_000.0)
                            val horizontal = if (point.has("x")) {
                                (point.get("x") as Number).toDouble().also {
                                    require(it.isFinite() && it in -1_000_000.0..1_000_000.0)
                                }
                            } else null
                            // 散点必须有自变量 x；其他样式忽略 x，横轴仍按顺序排列。
                            require(style != TeachingChartStyle.SCATTER || horizontal != null)
                            TeachingPoint(point.text("label", 40), value, horizontal, point.optBoolean("total", false))
                        }.also { list ->
                            if (style == TeachingChartStyle.WATERFALL) {
                                // 瀑布图首尾必须是合计，中间至少一个增减量，否则累计基线无从计算。
                                require(list.size in 3..10)
                                require(list.first().total && list.last().total)
                                require(list.any { !it.total })
                            }
                        } else emptyList()
                        val unit = if (json.has("quantityUnit")) json.text("quantityUnit", 12) else "单位"
                        // 固定模板的轴含义由应用保证；缺少数量单位时使用中性标签，不能把券、件等误标成杯。
                        TeachingChart(id, title,
                            if (mode == TeachingChartMode.LINEAR_DEMAND) "需求量（$unit）" else json.text("xLabel", 40),
                            if (mode == TeachingChartMode.LINEAR_DEMAND) "价格（元）" else json.text("yLabel", 40), points, mode,
                            json.optJSONObject("prediction")?.question(), unit, style)
                    }
                    "matrix" -> {
                        val rowLabels = json.array("rows", 2..6).strings(12)
                        val columnLabels = json.array("columns", 2..5).strings(10)
                        val grid = json.getJSONArray("values")
                        require(grid.length() == rowLabels.size)
                        val values = List(grid.length()) { rowIndex ->
                            val line = grid.getJSONArray(rowIndex)
                            require(line.length() == columnLabels.size)
                            List(line.length()) { columnIndex ->
                                val score = (line.get(columnIndex) as Number).toDouble()
                                require(score.isFinite() && score in 0.0..5.0)
                                score
                            }
                        }
                        TeachingMatrix(id, title, rowLabels, columnLabels, values, json.caption())
                    }
                    "range" -> {
                        val minimum = json.number("min", -1_000_000.0..1_000_000.0)
                        val maximum = json.number("max", -1_000_000.0..1_000_000.0)
                        require(maximum > minimum)
                        val low = json.number("low", minimum..maximum)
                        val high = json.number("high", low..maximum)
                        val current = if (json.has("value")) json.number("value", minimum..maximum) else null
                        TeachingRange(
                            id, title, json.text("label", 24), minimum, maximum, low, high, current,
                            json.optString("unit").trim().take(6), json.caption(),
                        )
                    }
                    "funnel" -> {
                        val mode = when (json.text("mode", 16)) {
                            "funnel" -> FunnelMode.FUNNEL
                            "pyramid" -> FunnelMode.PYRAMID
                            else -> error("不支持的层级图模式")
                        }
                        val stages = json.array("stages", 2..5).objects().map { stage ->
                            FunnelStage(
                                stage.text("label", 10),
                                stage.optString("value").trim().takeIf(String::isNotEmpty)?.also { require(it.length <= 8) },
                                stage.number("ratio", 5.0..100.0).toInt(),
                            )
                        }
                        val steps = stages.map(FunnelStage::ratio).zipWithNext()
                        // 漏斗逐级收窄、金字塔逐级放宽，方向反了就不是同一张图。
                        if (mode == FunnelMode.FUNNEL) require(steps.all { (up, down) -> up >= down })
                        else require(steps.all { (up, down) -> up <= down })
                        TeachingFunnel(id, title, mode, stages, json.caption())
                    }
                    "formula" -> TeachingFormula(id, title, json.array("lines", 1..6).strings(200), json.caption())
                    "quadrant" -> {
                        val quadrants = json.array("quadrants", 4..4).strings(8)
                        val points = json.array("points", 1..8).objects().map { point ->
                            QuadrantPoint(
                                point.text("id", 24), point.text("label", 12),
                                point.number("x", 0.0..100.0), point.number("y", 0.0..100.0),
                                point.optString("detail").trim().takeIf(String::isNotEmpty)?.also { require(it.length <= 40) },
                            )
                        }
                        require(points.map(QuadrantPoint::id).toSet().size == points.size)
                        TeachingQuadrant(id, title, json.text("xLabel", 16), json.text("yLabel", 16), quadrants, points, json.caption())
                    }
                    "figure" -> {
                        val rows = json.array("rows", 1..6).objects().map { row ->
                            val relation = row.optString("arrow").trim()
                            if (relation.isNotEmpty()) {
                                require(relation.length <= 60 && '\u0000' !in relation)
                                FigureRow.Relation(relation)
                            } else {
                                val cols = row.optInt("cols", 0)
                                require(cols in 1..3)
                                FigureRow.Nodes(row.array("items", cols..cols).objects().map { item ->
                                    FigureItem(
                                        title = item.text("title", 20),
                                        value = item.optString("value").trim().takeIf(String::isNotEmpty)?.also { require(it.length <= 8) },
                                        note = item.optString("note").trim().takeIf(String::isNotEmpty)?.also { require(it.length <= 40) },
                                        items = item.optJSONArray("items")?.let { list ->
                                            require(list.length() in 1..2)
                                            List(list.length()) { index ->
                                                (list.get(index) as String).trim().also { require(it.length in 1..30) }
                                            }
                                        } ?: emptyList(),
                                        tone = item.optString("tone").trim().takeIf(String::isNotEmpty)?.let { name ->
                                            FigureTone.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
                                                ?: error("不支持的语气色")
                                        },
                                    )
                                })
                            }
                        }
                        TeachingFigure(id, title, rows,
                            json.optString("caption").trim().takeIf(String::isNotEmpty)?.also { require(it.length <= 120) })
                    }
                    "scene" -> {
                        val html = json.text("html", 24_000)
                        val css = json.text("css", 24_000)
                        val script = json.text("js", 24_000)
                        // 发布前过滤常见误生成的外部依赖和片段闭合符。运行时仍需独立沙箱隔离。
                        require(html.length + css.length + script.length <= 24_000)
                        require(!Regex("""(?i)<\s*/?\s*(script|style|iframe|object|meta|base|link|embed|form|body|html|head)\b|\s(on\w+|src)\s*=""").containsMatchIn(html))
                        require(!css.contains("</style", true) && !css.contains("@import", true))
                        require(!script.contains("</script", true))
                        TeachingTool(id, title, json.text("goal", 240), script, SceneMarkup(html, css))
                    }
                    "tool" -> TeachingTool(id, title, json.text("goal", 240),
                        json.text("code", MAX_GAME_CODE_LENGTH).also { require(validGameCode(it)) })
                    "game", "simulation" -> {
                        val code = json.get("code") as? String ?: error("小游戏代码必须是文本")
                        require(validGameCode(code))
                        TeachingGame(id, title, json.text("goal", 240), json.text("instructions", 160), code,
                            if (json.getString("type") == "simulation") json.simulationParameters() else null)
                    }
                    "experiment" -> experiment(json, id, title)
                    "quiz" -> TeachingQuiz(id, title, json.getJSONObject("question").question())
                    "flip" -> TeachingFlipCard(id, title, json.text("prompt", 600), json.text("answer", 1_200),
                        json.optString("hint").trim().take(400), json.hintList())
                    "sort" -> {
                        val items = json.array("items", 3..6).objects().map { item ->
                            TeachingSortItem(item.key("id"), item.text("text", 300))
                        }
                        val itemIds = items.map(TeachingSortItem::id)
                        require(itemIds.distinct().size == itemIds.size)
                        val correctOrder = json.array("correctOrder", items.size..items.size).strings(40)
                        require(correctOrder.distinct().size == correctOrder.size && correctOrder.toSet() == itemIds.toSet())
                        TeachingSorting(id, title, json.text("prompt", 600), items, correctOrder,
                            json.text("hint", 400), json.text("explanation", 1_200))
                    }
                    "classify" -> {
                        val categories = json.array("categories", 2..3).objects().map { category ->
                            ClassificationCategory(category.key("id"), category.text("title", 60))
                        }
                        require(categories.map(ClassificationCategory::id).distinct().size == categories.size)
                        val categoryIds = categories.map(ClassificationCategory::id).toSet()
                        val items = json.array("items", 3..6).objects().map { item ->
                            ClassificationItem(item.key("id"), item.text("text", 300), item.key("category"),
                                item.text("explanation", 400))
                        }
                        require(items.map(ClassificationItem::id).distinct().size == items.size)
                        require(items.all { it.categoryId in categoryIds })
                        TeachingClassification(id, title, json.text("prompt", 600), categories, items,
                            json.text("hint", 400), json.text("explanation", 1_200))
                    }
                    "hotspot" -> {
                        val image = when (json.text("image", 32)) {
                            "plant_cell" -> TeachingHotspotImage.PLANT_CELL
                            else -> error("不支持的热点图片")
                        }
                        val hotspots = json.array("hotspots", 2..6).objects().map { hotspot ->
                            ImageHotspot(hotspot.key("id"), hotspot.text("label", 60),
                                hotspot.number("x", 0.0..100.0), hotspot.number("y", 0.0..100.0),
                                hotspot.text("detail", 600))
                        }
                        require(hotspots.map(ImageHotspot::id).distinct().size == hotspots.size)
                        TeachingHotspot(id, title, json.text("prompt", 600), image, hotspots,
                            json.text("hint", 400))
                    }
                    "steps" -> {
                        val steps = json.array("steps", 2..5).objects().map { step ->
                            TeachingTraceStep(step.key("id"), step.text("title", 80),
                                step.getJSONObject("checkpoint").question(), step.text("result", 800))
                        }
                        require(steps.map(TeachingTraceStep::id).distinct().size == steps.size)
                        TeachingStepTrace(id, title, json.text("introduction", 600), steps,
                            json.text("summary", 1_000))
                    }
                    else -> null
                }
            }.getOrNull()
        }
    }

    fun encode(blocks: List<TeachingBlock>): JSONArray = JSONArray().apply {
        blocks.forEach { block -> put(JSONObject().put("id", block.id).put("title", block.title).apply {
            when (block) {
                is TeachingPanel -> put("type", "panel").put("rows", JSONArray(block.rows.map { it.joinToString("|") }))
                is TeachingText -> put("type", "text").put("text", block.text)
                is TeachingTimeline -> put("type", "timeline").put("events", JSONArray().apply {
                    block.events.forEach { put(JSONObject().put("id", it.id).put("date", it.date).put("title", it.title).put("detail", it.detail)) }
                })
                is TeachingFlow -> put("type", "flow").put("diagram", block.diagram).put("details", JSONObject(block.details))
                is TeachingComparison -> put("type", "compare").put("columns", JSONArray(block.columns)).put("palette", block.palette.name.lowercase())
                    .put("dimensions", JSONArray().apply { block.dimensions.forEach {
                        put(JSONObject().put("id", it.id).put("title", it.title).put("values", JSONArray(it.values)))
                    } })
                is TeachingChart -> {
                    put("type", "chart").put("model", if (block.mode == TeachingChartMode.DATA) "data" else "linear_demand")
                        .put("xLabel", block.xLabel).put("yLabel", block.yLabel)
                        .put("quantityUnit", block.quantityUnit).put("style", block.style.name.lowercase())
                        .put("points", JSONArray().apply { block.points.forEach { point ->
                            put(JSONObject().put("label", point.label).put("value", point.value).apply {
                                point.x?.let { put("x", it) }
                                if (point.total) put("total", true)
                            })
                        } })
                    block.prediction?.let { put("prediction", it.json()) }
                }
                is TeachingQuiz -> put("type", "quiz").put("question", block.question.json())
                is TeachingFlipCard -> put("type", "flip").put("prompt", block.prompt).put("answer", block.answer)
                    .put("hint", block.hintLevels.firstOrNull().orEmpty())
                    .apply { if (block.hintLevels.size > 1) put("hints", JSONArray(block.hintLevels)) }
                is TeachingSorting -> {
                    put("type", "sort").put("prompt", block.prompt).put("items", JSONArray().apply {
                        block.items.forEach { put(JSONObject().put("id", it.id).put("text", it.text)) }
                    }).put("correctOrder", JSONArray(block.correctOrder)).put("hint", block.hint)
                        .put("explanation", block.explanation)
                }
                is TeachingQuadrant -> {
                    put("type", "quadrant").put("xLabel", block.xLabel).put("yLabel", block.yLabel)
                        .put("quadrants", JSONArray(block.quadrants))
                        .put("points", JSONArray().apply {
                            block.points.forEach { point ->
                                put(JSONObject().put("id", point.id).put("label", point.label)
                                    .put("x", point.x).put("y", point.y).apply {
                                        point.detail?.let { put("detail", it) }
                                    })
                            }
                        })
                    block.caption?.let { put("caption", it) }
                }
                is TeachingMatrix -> {
                    put("type", "matrix").put("rows", JSONArray(block.rows)).put("columns", JSONArray(block.columns))
                        .put("values", JSONArray().apply {
                            block.values.forEach { line -> put(JSONArray(line)) }
                        })
                    block.caption?.let { put("caption", it) }
                }
                is TeachingRange -> {
                    put("type", "range").put("label", block.label).put("min", block.minimum).put("max", block.maximum)
                        .put("low", block.low).put("high", block.high)
                    block.value?.let { put("value", it) }
                    if (block.unit.isNotEmpty()) put("unit", block.unit)
                    block.caption?.let { put("caption", it) }
                }
                is TeachingFunnel -> {
                    put("type", "funnel").put("mode", block.mode.name.lowercase())
                        .put("stages", JSONArray().apply {
                            block.stages.forEach { stage ->
                                put(JSONObject().put("label", stage.label).put("ratio", stage.ratio).apply {
                                    stage.value?.let { put("value", it) }
                                })
                            }
                        })
                    block.caption?.let { put("caption", it) }
                }
                is TeachingFormula -> {
                    put("type", "formula").put("lines", JSONArray(block.lines))
                    block.caption?.let { put("caption", it) }
                }
                is TeachingFigure -> {
                    put("type", "figure").put("rows", JSONArray().apply {
                        block.rows.forEach { row ->
                            when (row) {
                                is FigureRow.Nodes -> put(JSONObject().put("cols", row.items.size).put("items", JSONArray().apply {
                                    row.items.forEach { item ->
                                        put(JSONObject().put("title", item.title).apply {
                                            item.value?.let { put("value", it) }
                                            item.note?.let { put("note", it) }
                                            if (item.items.isNotEmpty()) put("items", JSONArray(item.items))
                                            item.tone?.let { put("tone", it.name.lowercase()) }
                                        })
                                    }
                                }))
                                is FigureRow.Relation -> put(JSONObject().put("arrow", row.text))
                            }
                        }
                    })
                    block.caption?.let { put("caption", it) }
                }
                is TeachingTool -> {
                    put("goal", block.goal)
                    val scene = block.scene
                    if (scene == null) put("type", "tool").put("code", block.code)
                    else put("type", "scene").put("html", scene.html).put("css", scene.css).put("js", block.code)
                }
                is TeachingGame -> {
                    block.simulation?.let { put("params", encodeParameters(it)) }
                    put("type", if (block.isSimulation) "simulation" else "game").put("goal", block.goal).put("instructions", block.instructions).put("code", block.code)
                }
                is TeachingExperiment -> {
                    block.layout?.let { put("layout", it.json()) }
                    put("type", "experiment").put("prompt", block.prompt)
                        .put("params", encodeParameters(block.parameters))
                        .put("outputs", JSONArray(block.outputs.map { output ->
                            JSONObject().put("id", output.id).put("label", output.label)
                                .put("unit", output.unit).put("expression", output.expression)
                                .put("decimals", output.decimals)
                        }))
                        .put("initial", JSONObject(block.initial.values))
                }
                is TeachingClassification -> {
                    put("type", "classify").put("prompt", block.prompt).put("categories", JSONArray().apply {
                        block.categories.forEach { put(JSONObject().put("id", it.id).put("title", it.title)) }
                    }).put("items", JSONArray().apply {
                        block.items.forEach {
                            put(JSONObject().put("id", it.id).put("text", it.text).put("category", it.categoryId)
                                .put("explanation", it.explanation))
                        }
                    }).put("hint", block.hint).put("explanation", block.explanation)
                }
                is TeachingHotspot -> {
                    put("type", "hotspot").put("prompt", block.prompt).put("image", block.image.name.lowercase())
                        .put("hotspots", JSONArray().apply {
                            block.hotspots.forEach {
                                put(JSONObject().put("id", it.id).put("label", it.label)
                                    .put("x", it.horizontalPercent).put("y", it.verticalPercent).put("detail", it.detail))
                            }
                        }).put("hint", block.hint)
                }
                is TeachingStepTrace -> {
                    put("type", "steps").put("introduction", block.introduction).put("steps", JSONArray().apply {
                        block.steps.forEach {
                            put(JSONObject().put("id", it.id).put("title", it.title)
                                .put("checkpoint", it.checkpoint.json()).put("result", it.result))
                        }
                    }).put("summary", block.summary)
                }
            }
        }) }
    }

    fun encodeStates(states: Map<String, TeachingState>): String = JSONObject().apply {
        states.forEach { (id, state) -> put(id, JSONObject().put("selection", state.selection).put("value", state.value)
            .put("submitted", state.submitted).put("attempts", state.attempts).put("prediction", state.prediction)
            .put("revealed", state.revealed).put("order", JSONArray(state.order))
            .put("placements", JSONObject(state.placements)).put("step", state.step)
            .put("experiment", state.experiment?.json()).put("gameOpened", state.gameOpened)
            .put("hintLevel", state.hintLevel)
            .put("positions", JSONObject(state.positions))) }
    }.toString()

    fun decodeStates(raw: String?): Map<String, TeachingState> = runCatching {
        if (raw == null || raw.length > 48_000) return emptyMap()
        val json = JSONObject(raw)
        require(json.length() <= 20)
        json.keys().asSequence().associateWith { id ->
            val state = json.getJSONObject(id)
            val value = state.opt("value") as? Number
            require(value == null || value.toDouble().isFinite())
            val order = if (state.isNull("order")) emptyList() else state.getJSONArray("order").let { array ->
                require(array.length() <= 8)
                List(array.length()) { index -> array.getString(index) }.also { values ->
                    require(values.all { it.length in 1..40 })
                }
            }
            val placements = if (state.isNull("placements")) emptyMap() else state.getJSONObject("placements").let { objectValue ->
                require(objectValue.length() <= 8)
                objectValue.keys().asSequence().associateWith { key ->
                    require(key.length in 1..40)
                    objectValue.getString(key).also { require(it.length in 1..40) }
                }
            }
            val positions = if (state.isNull("positions")) emptyMap() else state.getJSONObject("positions").let { objectValue ->
                require(objectValue.length() <= 8)
                objectValue.keys().asSequence().associateWith { key ->
                    require(key.length in 1..40)
                    val array = objectValue.getJSONArray(key)
                    require(array.length() == 2)
                    List(2) { index ->
                        (array.get(index) as Number).toDouble().also { require(it in 0.0..100.0) }
                    }
                }
            }
            TeachingState(
                selection = if (state.isNull("selection")) null else state.optString("selection"),
                experiment = state.optJSONObject("experiment")?.let(::storedExperimentValues)
                    // 0.15.33 及更早只保存 lever 字段，读取时按同名参数收进通用参数表。
                    ?: state.optJSONObject("lever")?.let { legacy ->
                        ExperimentValues(legacy.keys().asSequence().associateWith { (legacy.get(it) as Number).toDouble() })
                    },
                gameOpened = state.optBoolean("gameOpened"),
                value = value?.toDouble(), submitted = state.optBoolean("submitted"),
                attempts = state.optInt("attempts").coerceIn(0, 1_000),
                prediction = (state.opt("prediction") as? Number)?.toInt(),
                revealed = state.optBoolean("revealed"), order = order, placements = placements,
                step = state.optInt("step").coerceAtLeast(0),
                hintLevel = state.optInt("hintLevel").coerceIn(0, 2), positions = positions,
            )
        }
    }.getOrDefault(emptyMap())

    private fun JSONObject.question(): TeachingQuestion {
        val options = array("options", 2..4).strings(160)
        val answer = (get("answer") as Number).toDouble()
        require(answer.isFinite() && answer == answer.toInt().toDouble() && answer.toInt() in options.indices)
        require(options.distinct().size == options.size)
        val hints = hintList()
        val hint = optString("hint").trim().take(400)
        // 反馈必须能给出一条可用的线索；旧快照只有 hint，新数据用 hints 表达逐级提示。
        require(hints.isNotEmpty() || hint.isNotEmpty())
        return TeachingQuestion(text("text", 600), options, answer.toInt(), text("explanation", 800), hint, hints)
    }
    private fun JSONObject.caption(): String? =
        optString("caption").trim().takeIf(String::isNotEmpty)?.also { require(it.length <= 120) }

    private fun JSONObject.hintList(): List<String> {
        val array = optJSONArray("hints") ?: return emptyList()
        require(array.length() in 1..3)
        return List(array.length()) { index ->
            (array.get(index) as String).trim().also { require(it.length in 1..400 && '\u0000' !in it) }
        }
    }
    private fun TeachingQuestion.json() = JSONObject().put("text", question).put("options", JSONArray(options))
        .put("answer", answer).put("explanation", explanation)
        // 同时写回单条 hint 与完整阶梯，旧版本读取时仍能拿到第一条线索。
        .put("hint", hintLevels.firstOrNull().orEmpty())
        .apply { if (hintLevels.size > 1) put("hints", JSONArray(hintLevels)) }
    private fun JSONObject.key(name: String): String = text(name, 40).also { require(identifier.matches(it)) }
    private fun JSONObject.text(name: String, limit: Int): String = (get(name) as String).trim().also {
        require(it.length in 1..limit && '\u0000' !in it)
    }
    private fun JSONObject.number(name: String, range: ClosedFloatingPointRange<Double>): Double =
        (get(name) as Number).toDouble().also { require(it.isFinite() && it in range) }
    private fun JSONObject.rawNumber(name: String): Double =
        (get(name) as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: error("数值字段不合法：$name")
    private fun JSONObject.array(name: String, range: IntRange): JSONArray = getJSONArray(name).also { require(it.length() in range) }
    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
    private fun JSONArray.parameters() = objects().map { item ->
        ExperimentParameter(
            id = item.key("id"), label = item.text("label", 12), unit = item.optString("unit").take(6),
            minimum = item.rawNumber("min"), maximum = item.rawNumber("max"),
            step = item.rawNumber("step"), default = item.rawNumber("default"),
            decimals = ((item.opt("decimals") as? Number)?.toInt() ?: 0).also { require(it in 0..2) },
        ).also { parameter ->
            require(parameter.minimum < parameter.maximum && parameter.step > 0)
            require(parameter.isValid(parameter.default)) { "默认值不在范围内" }
        }
    }

    fun encodeParameters(parameters: List<ExperimentParameter>) = JSONArray(parameters.map { parameter ->
        JSONObject().put("id", parameter.id).put("label", parameter.label)
            .put("unit", parameter.unit).put("min", parameter.minimum)
            .put("max", parameter.maximum).put("step", parameter.step)
            .put("default", parameter.default).put("decimals", parameter.decimals)
    })

    private fun JSONObject.simulationParameters(): List<ExperimentParameter> {
        if (!has("params")) return emptyList()
        val parameters = array("params", 0..3).parameters()
        require(parameters.map { it.id }.distinct().size == parameters.size)
        parameters.forEach {
            require(it.id.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,31}")))
            require(it.isValid(it.maximum) && (it.maximum - it.minimum) / it.step in 1.0..10000.0)
        }
        return parameters
    }

    // 参数值必须与声明的参数表一一对应；缺项、越界或不在步长上都丢弃整个组件。
    private fun JSONObject.experimentValues(parameters: List<ExperimentParameter>): ExperimentValues {
        val values = parameters.associate { parameter ->
            val value = (get(parameter.id) as? Number)?.toDouble()
            require(value != null && parameter.isValid(value)) { "实验参数不合法" }
            parameter.id to value
        }
        return ExperimentValues(values)
    }

    private fun storedExperimentValues(json: JSONObject): ExperimentValues {
        val values = json.optJSONObject("values") ?: json
        return ExperimentValues(values.keys().asSequence().associateWith { (values.get(it) as Number).toDouble() })
    }

    /**
     * 解析 AI 自造的实验：参数表 1–4 项、结果表 1–3 项，结果表达式在初始值上必须能算出来。
     * model 字段只用于读取 0.15.34 及更早的内置模型，新数据不再写这个字段。
     */
    private fun experiment(json: JSONObject, id: String, title: String): TeachingExperiment {
        val prompt = json.text("prompt", 600)
        val declared = json.optJSONArray("params")
        if (declared == null) return legacyExperiment(json, id, title)
        val parameters = declared.parameters()
        val outputs = json.array("outputs", 1..3).objects().map { item ->
            ExperimentOutput(
                id = item.key("id"), label = item.text("label", 12), unit = item.optString("unit").take(6),
                expression = item.text("expression", 300),
                decimals = ((item.opt("decimals") as? Number)?.toInt() ?: 0).also { require(it in 0..2) },
            )
        }
        require(parameters.size in 1..4) { "实验参数应为 1–4 个" }
        require(parameters.map { it.id }.distinct().size == parameters.size)
        require(outputs.map { it.id }.distinct().size == outputs.size)
        require(outputs.map { it.id }.toSet().intersect(parameters.map { it.id }.toSet()).isEmpty())
        val initial = json.optJSONObject("initial")?.experimentValues(parameters)
            ?: ExperimentValues(parameters.associate { it.id to it.default })
        val block = TeachingExperiment(id, title, prompt, parameters, outputs, initial)
        // 初始值必须能算出全部结果，否则整个组件丢弃，避免面板出现空值。
        ExperimentMath.evaluate(block, initial)
        // 布局扩展损坏时仍能使用基础滑块和指标，旧消息无需迁移。
        val layout = json.optJSONObject("layout") ?: return block
        return block.copy(layout = runCatching { layout.experimentLayout(block) }.getOrNull())
    }

    private fun JSONObject.experimentLayout(block: TeachingExperiment): ExperimentLayout {
        require(rawNumber("version") == 1.0)
        val parameters = block.parameters.associateBy { it.id }
        val outputs = block.outputs.associateBy { it.id }
        val used = mutableSetOf<String>()
        var hasCurve = false
        val rows = array("rows", 1..8)
        // 模型常只排列主结果，或同一参数同时要求滑块和步进按钮。保留首次位置，步进优先。
        val stepped = mutableSetOf<String>()
        val cells = List(rows.length()) { rowIndex ->
            val row = rows.getJSONArray(rowIndex)
            require(row.length() in 1..2)
            (0 until row.length()).mapNotNull { column ->
                val token = row.get(column) as String
                if (token.startsWith("curve:")) {
                    require(!hasCurve && row.length() == 1)
                    hasCurve = true
                    val parts = token.split(':')
                    require(parts.size == 3)
                    val axis = parameters.getValue(parts[1])
                    require(axis.isValid(axis.maximum) && (axis.maximum - axis.minimum) / axis.step in 1.0..1000000.0)
                    ExperimentCell.Curve(axis, outputs.getValue(parts[2]))
                } else {
                    val id = token.removePrefix("step:")
                    if (token != id) stepped.add(id)
                    if (!used.add(id)) return@mapNotNull null
                    if (token in outputs) ExperimentCell.Metric(outputs.getValue(token))
                    else ExperimentCell.Control(parameters.getValue(id), token != id)
                }
            }
        }.filter { it.isNotEmpty() }.map { row ->
            row.map { cell ->
                if (cell is ExperimentCell.Control && cell.parameter.id in stepped) cell.copy(stepped = true)
                else cell
            }
        }
        require(stepped.all { it in parameters })
        val missing = parameters.filterKeys { it !in used }.values.map { ExperimentCell.Control(it) } +
            outputs.filterKeys { it !in used }.values.map { ExperimentCell.Metric(it) }
        val feedback = optJSONObject("feedback")?.run {
            ExperimentFeedback(outputs.getValue(key("output")), rawNumber("threshold"),
                text("below", 60), text("otherwise", 60))
        }
        return ExperimentLayout(cells + missing.chunked(2), feedback)
    }

    private fun ExperimentLayout.json() = JSONObject().apply {
        put("version", 1)
        put("rows", JSONArray(rows.map { row ->
            JSONArray(row.map { cell ->
                when (cell) {
                    is ExperimentCell.Control -> (if (cell.stepped) "step:" else "") + cell.parameter.id
                    is ExperimentCell.Metric -> cell.output.id
                    is ExperimentCell.Curve -> "curve:${cell.axis.id}:${cell.output.id}"
                }
            })
        }))
        feedback?.let {
            put("feedback", JSONObject().put("output", it.output.id).put("threshold", it.threshold)
                .put("below", it.below).put("otherwise", it.otherwise))
        }
    }

    // 旧数据里的 model 只有 lever 与 compound，转成等价的参数表与结果表达式。
    private fun legacyExperiment(json: JSONObject, id: String, title: String): TeachingExperiment {
        val prompt = json.text("prompt", 600)
        val initialJson = json.getJSONObject("initial")
        val (parameters, outputs) = when (json.optString("model")) {
            "lever" -> listOf(
                ExperimentParameter("leftForce", "左侧力", "N", 1.0, 10.0, 1.0, 4.0),
                ExperimentParameter("rightForce", "右侧力", "N", 1.0, 10.0, 1.0, 2.0),
                ExperimentParameter("leftArm", "左侧力臂", "m", 1.0, 4.0, .5, 2.0),
                ExperimentParameter("rightArm", "右侧力臂", "m", 1.0, 4.0, .5, 3.0),
            ) to listOf(
                ExperimentOutput("gap", "力矩差", "N·m", "leftForce*leftArm-rightForce*rightArm"),
                ExperimentOutput("left", "左侧力矩", "N·m", "leftForce*leftArm"),
                ExperimentOutput("right", "右侧力矩", "N·m", "rightForce*rightArm"),
            )
            "compound" -> listOf(
                ExperimentParameter("principal", "本金", "元", 10_000.0, 200_000.0, 5_000.0, 50_000.0),
                ExperimentParameter("monthly", "每月投入", "元", 0.0, 5_000.0, 500.0, 2_000.0),
                ExperimentParameter("rate", "年化收益", "%", 1.0, 15.0, .5, 8.0, decimals = 1),
                ExperimentParameter("years", "年限", "年", 1.0, 30.0, 1.0, 10.0),
            ) to listOf(
                ExperimentOutput("total", "期末总额", "元",
                    "principal*pow(1+rate/100,years)+monthly*(pow(1+rate/1200,years*12)-1)/(rate/1200)"),
                ExperimentOutput("invested", "累计投入", "元", "principal+monthly*12*years"),
                ExperimentOutput("gain", "收益", "元", "total-invested"),
            )
            else -> error("未知的实验模型")
        }
        val initial = initialJson.experimentValues(parameters)
        val block = TeachingExperiment(id, title, prompt, parameters, outputs, initial)
        ExperimentMath.evaluate(block, initial)
        return block
    }

    private fun ExperimentValues.json(): JSONObject = JSONObject().put("values", JSONObject(values))

    private fun JSONArray.strings(limit: Int): List<String> = List(length()) { (get(it) as String).trim().also { value -> require(value.length in 1..limit) } }

    val instructions = """
        在 teach 或 offer_check 的顶层 JSON 增加 blocks 数组，把讲解与原生互动组件组合。reply 必须保留可独立阅读的文字解释，组件不可用时仍能读懂。每轮先判断有没有匹配的组件：内容涉及时间先后、组成结构、数量趋势、多方案打分、公式、层级转化、需要回忆或排序的练习、空间定位、参数实验时，用对应组件承载结构与数量，文字只负责因果、判断和提醒，reply 保持 2–4 句、不重复组件里的数字与标签；确实没有匹配类型、或只是追问细节时才只回文字。用户点名要图表、时间轴、翻卡、排序、热点、实验台、小游戏或随堂互动时优先使用对应组件。组件 id 为本条回复内唯一的英文标识，每个组件带 title。普通组件只描述数据，禁止生成HTML、可执行表达式或外部资源链接；只有tool.code、game.code与simulation.code允许遵循下方专用API生成短JavaScript。
        先用课程主题、本节目标和用户当前问题判断“这一小段最难理解或最需要练习什么”，再选择组件。没有匹配的教学意图时只用文字。不要把同一顺序既画成流程图又用sort。
        简单表单任务可设计本课专属互动工具 tool。普通开课、重学、讲概念时，若能让学习者改变条件、模拟行为、编辑内容、构造方案或逐步运行并观察后果，就直接现场编写 tool，无需用户点名。设计一个可操作的具体任务，让结果随用户操作改变。禁止把多种现成教学卡拼在一起，不生成panel，不用页签拼问答。每次只给一个工具，不能用固定问答代替操作。只需静态解释或下述单一现成组件足够时才按后文选择。
        tool格式 {"id":"lab","type":"tool","title":"任务标题","goal":"一句操作目的","code":"..."}。code 是 JS 函数体，直接 return 节点数组，不包函数或围栏。参数 s 为可修改的持久对象（首次为空），id 为本次操作控件名（首次为空字符串），value 是新值。控件事件已自动写入 s[id]（toggle 已切换，禁止再次取反；choice 的 id 是控件名，value 才是选项），按钮只传 id，按 if(id==='...') 处理。每次从 s 重新计算整个界面。初始化用 ?? 或判断 undefined，不能覆盖用户的 0 或 false。只有 s 里可 JSON 化的值跨操作保留。禁止 DOM、网络、存储、定时器、异步和外部依赖。不得收集敏感信息、模拟系统权限或声称真实执行外部操作。
        每个节点是一个数组，严格用以下位置参数。['text',文字]、['title',小标题]、['metric',标签,显示值]、['bar',标签,0到1的比例]、['button',英文id,按钮名]、['toggle',英文id,标签,布尔值]、['slider',英文id,标签,当前值,最小值,最大值,步长]、['input',英文id,标签,当前字符串]、['choice',英文id,标签,当前字符串,字符串选项数组]、['row',节点数组]每行两项，更多自动换行、['box',节点数组]分组。绘制自定义示意图用 ['draw',说明,图元数组]，坐标0到100，图元为 ['line',x1,y1,x2,y2]、['circle',x,y,半径]、['rect',x,y,宽,高]，每种末尾可加 '#RRGGBB'。draw 第四项可填英文控件id以接收点按，value 为 {x,y}，原点在左上，范围0到100。最多64节点、3层、每图100图元，控件id唯一。点击按钮时 id 是英文控件名，不是显示文字；循环生成按钮必须按同一id规则处理事件。JS字符串用单引号。reply 的换行必须写成转义序列，不用多行表格重复工具。只返回界面，不返回s。
        示例 {"kind":"teach","reply":"试着用不同面额凑出目标数。","blocks":[{"type":"tool","id":"coins","title":"凑出十元","goal":"点击硬币，观察还差多少。","code":"s.n=s.n??0; if(id==='two')s.n+=2; if(id==='five')s.n+=5; if(id==='clear')s.n=0; return [['metric','合计',s.n+' 元'],['row',[['button','two','加 2 元'],['button','five','加 5 元']]],['text',s.n===10?'正好！':s.n<10?'还差 '+(10-s.n):'多了 '+(s.n-10)],['button','clear','清空']];"}]}
        选择顺序：先看用户本轮明确要求，纯文字、只解释、不要图时不生成 blocks。简短追问优先解释上次结果。其次看学习动作：只看已有数据用 chart，改变参数比较数值用 experiment 加 layout，观察随时间变化的运动或拖动几何用 simulation，需要反复操作达成目标才用 game。只解释一个概念不需要演示时直接用文字。不要输出选择理由。
        主题与组件选择参考：
        - 历史、事件、阶段、制度演变：timeline；只放已发生或有明确日期的事件，不把未开始的实施步骤塞进时间轴（那是流程图），也不要用它代替单一数值预估。
        - 操作步骤、交易链路、判断分支、反馈循环：在 reply 里用 mermaid 代码围栏画流程图（首行 flowchart TD）；需要让学生亲自恢复顺序时用sort。不生成 flow 组件。
        - 仅静态比较两个概念、方案、优缺点或易混项：不生成组件，直接在 reply 里用 Markdown 表格逐项比较（2–3 列、1–5 行），表格上方一句结论、下方一句限定；只有出现“打分、评分、权重、1–5 分”这类需要量化权衡的表述时，才改用 matrix。
        - 由若干部分组成、有层级或主次、需要同时看到数量与并列关系：figure。一行一个层级，先整体再并列，比用流程小方块更接近板书。
        - 多个方案在多个维度上打分：matrix，行是方案、列是维度、分值 0–5。
        - 两个变量的关系、离群点：chart 用 style:scatter，每个点写 x 和 value。
        - 单一数值的预估：不生成组件，直接在 reply 里写清结论区间（如“预计 3–5 天”）和前提条件；不要用进度条、评分条或区间条表达预估。
        - 逐级转化或层级依赖：funnel，mode 为 funnel 或 pyramid。
        - 需要精确书写数学式子：formula，只排版不求值。
        - 数量从期初到期末、要看清每项增减贡献：chart 用 style:waterfall，首尾点标 total : true。
        - 定量趋势、分类比较、累计走势、价格与数量关系：chart，并按line/bar/area或固定linear_demand模板选择。结论有明确对错预期时（涨还是跌、峰值在第几个月、两条线是否交叉、某点是否超过阈值），在chart上加prediction，先让学生预测，点“验证预测”后才显示图表；预测只做客观方向或取值判断，不出主观题，也不要每题都加。
        - 定义、条件、公式前提需要先回忆：flip。
        - 只需快速检验一个关键误区：quiz。
        - hotspot用于“先定位、再观察局部、联系结构与功能”，只有空间位置本身能帮助回答当前问题、且内置图确实包含目标结构时才选。当前只支持plant_cell植物细胞示意图；仅介绍细胞功能、背诵术语、讨论细胞分裂过程时不必使用热点，分别考虑文字、翻卡或 mermaid 流程图。其他空间主题不得套用该图。
        - plant_cell坐标须对准实际图示：细胞壁在外缘（如8,24），细胞核中心(50,46)，液泡(76,35)，叶绿体(28,73)，线粒体(79,74)。只选本轮需要观察的2–4个结构（协议上限6个），不要堆满标记或把多个热点挤在一起。label只写结构名，detail说明可观察的形态/位置与功能联系，不把长说明塞进图中；数字和触控尺寸由客户端决定。不要把示意图当成显微照片或按真实比例推断结构大小。
        外行人文学科可优先timeline、flip；科学和数据分析可优先chart；操作技能可优先 mermaid 流程图、sort；语言学习可优先flip、quiz。参考只用于判断，不能覆盖本节实际目标。
        - 需要学习者亲手调参数、观察结果随之变化：experiment（参数实验台）。先判断这个主题是否存在“调一个量 → 结果怎么变”的因果关系；只有这条因果关系本身就是本节目标时才生成，单纯记住结论、背公式或算一道题不用它。
        experiment 不带任何预设模型，参数与结果由你当场定义：params 给 1–4 个（id、label、unit、min、max、step、default，可选 decimals）；outputs 给 1–3 个（id、label、unit、expression，可选 decimals）。第一个 output 是大字主结果，其余是副指标；后面的表达式可以引用前一个 output 的 id。
        expression 只允许数字、参数名、前序结果 id、+ - * / % ^、括号，以及 pow(a,b)、sqrt、abs、round、floor、ceil、min、max；常量 pi、e。严禁比较、三元运算符、条件表达式（如 a>b?1:0），条件反馈只用 layout.feedback。优先仅给一个可靠结果。不允许属性访问、赋值、函数定义或其他函数，长度不超过 300 字；默认值必须在范围内，且在默认值上必须能算出有限结果，单位不超过 6 字。
        需要联动时在 experiment 内加 layout，例如 "layout":{"version":1,"rows":[["profit"],["curve:price:profit"],["price","cost"],["step:volume"]],"feedback":{"output":"profit","threshold":0,"below":"亏损","otherwise":"已保本"}}。rows 每行 1–2 项，每个参数和结果 id 必须各出现一次，参数默认滑块，step:参数id 为步进按钮。趋势用独占一行的 curve:参数id:结果id，最多一条，横轴范围必须能被步长整除；按实际关系绑定，不能照抄示例 id。整个参数范围内禁止分母为零，等于阈值时 otherwise 也须准确。feedback 可省略，低于阈值显示 below，否则显示 otherwise。
        设计要点：参数挑 1–4 个真正影响结果的量，范围覆盖“明显偏小—明显偏大”，默认值给一个有意义的中间态；结果指标最多 3 个，第一个放最想让人看到的变化量。示例思路：杠杆用 leftForce*leftArm-rightForce*rightArm 看力矩差；复利用本金、月投、年化、年限算期末总额；月供用贷款额、利率、年限算月供与总利息。
        不要用它做有客观对错的判断（用 quiz/chart），也不要替代流程图；复利、理财类只讲机制，不给具体产品建议或收益承诺。用户已调整的参数见历史互动摘要，讲解需依据实际参数，不凭空声称学生已经调到某个结果。
        结构图 figure：用于讲“由哪些部分组成、谁对谁负责、几项并列但有主次”。一行只放一个层级；需要说明关系走向时单独插一条 arrow 行，写“立法、制衡、监督”这类概括关系，不要画成流程箭头。节点 title 用 4–12 字名词短语；value 只在讲解已给出确切数字时填写；note 只补一条关键限定；items 最多 2 条短语。每行 1–3 列，整图最多 6 行、8 个节点，一行最多 3 个；tone 只用于区分类别（两院、两派、两类因素），每图最多两种，不要给每个节点都上色。reply 负责因果与判断，figure 只承载结构与数量，不要把 reply 整段抄进节点，也不要用图代替推导过程。层级流程用 mermaid 流程图，两个对象的逐项对比直接写成 Markdown 表格，只有趋势与分布用 chart。
        矩阵 matrix：行 2–6、列 2–5、分值 0–5，每行每列都要有值。只在维度本身可打分、且能说明评分依据时使用，与 Markdown 表格比较的分界是“有没有分值”；依据写在 reply 或 caption，不许只给分不解释。颜色只表示高低。散点 chart(style:scatter)：每个点写 x（自变量）与 value（因变量），2–12 个点，两轴都要有单位；不要混入不同量纲，也不要用散点宣称因果。单一数值的预估（如工期、费用）用文字写结论区间，不做成图形。漏斗与金字塔 funnel：mode=funnel 时 ratio 逐级递减（转化、筛选），mode=pyramid 时逐级递增（层级依赖），2–5 层，label 不超过 10 字；漏斗不是排名，金字塔不是流程。公式 formula：lines 1–6 行，每行一个式子，支持 frac{a}{b}、sqrt{x}、x^{2}、a_{i}，运算符直接写 × ÷ ± ≤ ≥ ≠ √ π 等符号（不要用反斜杠命令，JSON 转义容易出错），不求值、不写代码；多步推导一行一步，并在 reply 说明依据。
        瀑布图 chart(style:waterfall)：首尾两个点必须 total:true 且写绝对量，中间是增减量（可为负），共 2–10 个点；普通分类比较不要用它。对象要做优先级或类型判断时用 matrix 的分值表达，不要生成四象限（已停用）。
        动态实验 simulation：当学习者需要观察连续运动、拖动几何图形或逐帧推演时选它；静态参数联动仍用 experiment，有挑战和胜负才用 game。与 game 共用下方绘图和事件 API，每轮两者合计最多一个。字段 id、type、title、goal、instructions、code 及可选 params。画布等比例正方形 0–100，宿主提供暂停、播放、单步、调速、旋转、缩放和重开。game.onFrame(t=>{}) 的 t 是从零开始的模拟秒数（直接按秒用，不除以1000），暂停期间不增长，按 t 计算运动。初始化必须先画首帧。允许 ['path',[x1,y1,x2,y2,...],颜色,线宽] 开放折线，最多128点。
        simulation 的 params 沿用 experiment 参数格式，最多3项，字母开头的英文短id，min 到 max 可被 step 整除。应用已初始化参数，game 和 game.values 只读，严禁给 game.values 或其属性赋值。直接用 game.values.参数id 读取当前值（如 game.values.freq）。标注必须与实际绘制使用相同的公式，检查单位和极值，game.onInput((id,value)=>{...}) 在滑块变化后重绘，暂停时也要生效。小数步长须声明 decimals。状态放在局部变量，禁止 game.t=t 等写法。动画骨架：let seconds=0; function draw(){game.draw([["circle",50+20*Math.sin(seconds),50,4,"#126"]]);} game.onFrame(t=>{seconds=t;draw();}); game.onInput(draw); draw(); 不要自行画滑块、播放按钮，不用 finish 判胜负。code 内换行必须按 JSON 转义。不要生成原始 HTML。优先用单指拖动改变场景，保留所有图形在画布内。
        小游戏 game 仅用于操作、观察后果、调整策略，例如配对或调参挑战。禁止换皮选择题。game 与 simulation 的 code 均只用 JS 基础语法和 game API，初始化即绘图；禁止网络、DOM、外部库、存储、HTML 和自建计时器。代码不超过16000字符，按初始化、更新和绘制分开写，检查边界、重试与目标可达性。game 也要给 goal、instructions。旧 game 的 x、y 分别按宽高映射至 0–100，onFrame 的 t 为毫秒。game.background('#f4efe6') 设置底色，game.hud(false) 隐藏提示条。
        API：game.draw(commands) 替换整幅画面，最多512条；commands 支持 ['text',文字,x,y,字号2–10,颜色,对齐,粗细]（对齐可省略 center/right，粗细写 bold）、['rect',x,y,w,h,颜色,圆角,描边宽度]（圆角0–20、描边>0 时改为描边）、['circle',x,y,r,颜色]、['line',x1,y1,x2,y2,颜色,线宽0.2–4]、['poly',[x1,y1,x2,y2,...],颜色,描边宽度]、['arc',x,y,r,起始角度,结束角度,颜色,线宽]。颜色支持 #RGB、#RRGGBB 和带透明度的 #RRGGBBAA。
        game.say(反馈文字) 更新提示条；game.buttons([{id,label}]) 最多6个按钮，只用于“重开、下一步、确认”等辅助操作，不能用来选择答案；game.onPointer(({phase,x,y})=>{}) 接收 down/move/up 拖动，game.onTap((x,y)=>{}) 接收点击，两者都注册时抬起动作会先进入 onPointer 的 up 再触发 onTap，不要在两边重复结算同一次操作；game.onAction(id=>{}) 接收按钮，game.onFrame(t=>{}) 由应用按约30帧/秒驱动、必须在初始化时注册，适合进度条、计时、位移动画；game.finish(总结文字) 标记完成并解释知识。每帧只重绘必要内容，不累积对象；所有回调必须快速返回，不使用 requestAnimationFrame/setInterval/setTimeout。不要调用浏览器、宿主或 Worker 的其他接口。应用提供重开和关闭，游戏不需要自己画功能图标。
        分类(classify)与分步推演(steps)交互组件已停用，不得生成；相关内容使用清晰文字或其他适用组件讲解。
        支持以下格式（示例只说明协议，具体内容按本节目标生成）。
        时间轴单项示例：{"kind":"teach","reply":"先看时间顺序：制度不是一次改完的。","blocks":[{"id":"t","type":"timeline","title":"制度变化","events":[{"id":"e1","date":"1980","title":"试点","detail":"先在局部试行"},{"id":"e2","date":"1985","title":"推广","detail":"扩展到全国"}]}]}
        流程图只写在 reply 的 mermaid 代码围栏里（首行 flowchart TD，每行一条 A[简短步骤] --> B{判断}），不生成独立的流程组件；围栏之外用一两句话概括流程，不重复抄写节点文字。
        {"id":"fig","type":"figure","title":"结构与数量","rows":[{"cols":1,"items":[{"title":"整体","note":"一句限定","tone":"amber"}]},{"arrow":"由两部分组成"},{"cols":2,"items":[{"title":"部分一","value":"435","note":"席位全部改选","tone":"blue"},{"title":"部分二","value":"100","items":["要点一","要点二"]}]}],"caption":"一句话说明两部分的关系。"}
        {"id":"mx","type":"matrix","title":"方案评分","rows":["方案A","方案B"],"columns":["成本","风险","可维护"],"values":[[5,3,4],[3,5,3]],"caption":"1–5 分，分数依据见讲解。"}
        {"id":"sc","type":"chart","title":"时长与得分","style":"scatter","xLabel":"每周学习时长（小时）","yLabel":"得分","points":[{"label":"1班","x":1,"value":52},{"label":"2班","x":3,"value":61},{"label":"3班","x":5,"value":70}]}
        {"id":"fn","type":"funnel","title":"从投递到录用","mode":"funnel","stages":[{"label":"投递","value":"240","ratio":100},{"label":"初筛","value":"96","ratio":78},{"label":"面试","value":"31","ratio":54},{"label":"录用","value":"8","ratio":32}],"caption":"每层相对上一层。"}
        {"id":"fm","type":"formula","title":"求根公式","lines":["x = frac{-b ± sqrt{b^{2}-4ac}}{2a}"],"caption":"判别式决定实根个数。"}
        {"id":"wf","type":"chart","title":"月活变化","style":"waterfall","xLabel":"项目","yLabel":"万人","points":[{"label":"期初","value":120,"total":true},{"label":"新客","value":40},{"label":"流失","value":-25},{"label":"复购","value":15},{"label":"期末","value":150,"total":true}],"caption":"净增 30，但背后有增有减。"}
        {"id":"p","type":"chart","title":"趋势","model":"data","xLabel":"年份","yLabel":"数量（件）","points":[{"label":"2024","value":20},{"label":"2025","value":30}]}
        {"id":"q","type":"quiz","title":"随堂练习","question":{"text":"完整问题","options":["选项一","选项二"],"answer":0,"hints":["先回想要比较的两个量","注意基数不同"],"explanation":"原理与解释"}}
        {"id":"r","type":"flip","title":"先回忆再看","prompt":"不看答案，说明这个概念的核心条件。","answer":"完整答案","hints":["先关注适用条件"]}
        {"id":"s","type":"sort","title":"排出顺序","prompt":"调整为合理步骤。","items":[{"id":"a","text":"第一步文本"},{"id":"b","text":"第二步文本"},{"id":"c","text":"第三步文本"}],"correctOrder":["a","b","c"],"hint":"先确定起点。","explanation":"完整顺序和原因"}
        {"id":"lab","type":"experiment","title":"杠杆实验台","prompt":"拖动滑块，让两侧力矩接近。","params":[{"id":"leftForce","label":"左侧力","unit":"N","min":1,"max":10,"step":1,"default":4},{"id":"rightForce","label":"右侧力","unit":"N","min":1,"max":10,"step":1,"default":2},{"id":"leftArm","label":"左侧力臂","unit":"m","min":1,"max":4,"step":0.5,"default":2},{"id":"rightArm","label":"右侧力臂","unit":"m","min":1,"max":4,"step":0.5,"default":3}],"outputs":[{"id":"gap","label":"力矩差","unit":"N·m","expression":"leftForce*leftArm-rightForce*rightArm"},{"id":"left","label":"左侧力矩","unit":"N·m","expression":"leftForce*leftArm"},{"id":"right","label":"右侧力矩","unit":"N·m","expression":"rightForce*rightArm"}],"initial":{"leftForce":4,"rightForce":2,"leftArm":2,"rightArm":3}}
        {"id":"h","type":"hotspot","title":"植物细胞结构","prompt":"点击热点查看局部作用。","image":"plant_cell","hotspots":[{"id":"nucleus","label":"细胞核","x":50,"y":45,"detail":"局部讲解"},{"id":"wall","label":"细胞壁","x":12,"y":20,"detail":"局部讲解"}],"hint":"先找中央的控制中心。"}
        chart/data 可选 style 为 line（趋势）、bar（分类比较）、area（总量趋势），默认line；样式不改变数值和单位，line和area按给定顺序连接，不能用面积暗示未经提供的累计数据。
        也支持 type:text，字段为 text（Markdown），用于组件之间插入短讲解。时间轴2–8个事件；数据图2–12个有限数值，注明单位，虚构数据必须在reply中说明是教学示例。排序3–6项，correctOrder必须原样包含每个item id且不重复；热点图片当前只支持 plant_cell，坐标x、y为0–100的百分比，2–6个热点，不得提交外部图片URL。
        quiz 与 flip 可用 hints 给 1–3 级提示，由浅入深：第一级只指方向，中间级点出关键条件，最后一级接近方法但不得直接报出答案；只有一条线索时写单个 hint 即可。提示按需展开，不要一上来就给最后一级。
        反馈统一采用“先提示、允许重试、由学生主动查看完整答案”：错误反馈先给不解题的hint，不要直接在reply重复正确答案；explanation和correctOrder等答案字段只供原生组件在学生查看答案后使用。
        价格与需求量专题可使用 chart 的 model:linear_demand，不填points。它是应用固定的 Q=120−10P 模板，P范围2–10元，仅可用于其他条件不变的线性需求教学，不得用于其他公式或专业工程模拟。填写 quantityUnit（如杯、件、张）明确Q的数量单位，横轴固定为需求量Q，纵轴固定为价格P。可加 prediction（与quiz的question对象同结构），先预测再开放滑块，规则与普通图表相同。其他图表不可声称能计算任意公式。
        quiz 是随堂反馈，点击和答对均不能点亮课时。正式课后练习继续按原有kind、question、choices、exerciseId协议，不得用blocks绕过题序。正式评估或待答题期间不要附加blocks。历史中的互动记录仅是学习证据，不能单独作为通过课后练习的依据。
    """.trimIndent()
}
