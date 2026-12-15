package com.lifeskill.app

import com.lifeskill.app.ai.AiProtocol
import com.lifeskill.app.ai.RecoverableReply
import com.lifeskill.app.ai.searchInstructions
import com.lifeskill.app.model.Entry
import com.lifeskill.app.model.EntryIcon
import com.lifeskill.app.model.EntryKind
import com.lifeskill.app.model.GenerationLevel
import com.lifeskill.app.model.GenerationOptions
import com.lifeskill.app.model.LibraryRules
import com.lifeskill.app.model.RuleViolation
import com.lifeskill.app.model.TurnKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AiProtocolTest {
    @Test fun acceptsFencedJsonUnicodeAndNullOptionalFields() {
        val fence = "```"
        val raw = """{"kind":"teach","reply":"先看「你好」\n再举例。","exerciseId":null}"""
        val result = AiProtocol.tutor("${fence}JSON\n$raw\n$fence")
        assertEquals(TurnKind.MESSAGE, result.kind)
        assertEquals("先看「你好」\n再举例。", result.reply)
        assertNull(result.exerciseId)

        val draft = AiProtocol.generation(
            """{"kind":"create","reply":"已规划","directionName":"阅读","directionId":null,"trees":null}"""
        ).draft!!
        assertEquals("阅读", draft.directionName)
        assertEquals(emptyList<Any>(), draft.trees)
    }

    @Test fun rejectsMalformedAmbiguousAndOverscopedDocuments() {
        val valid = """{"kind":"message","reply":"想学什么？"}"""
        val bad = listOf(
            "",
            "这是建议。",
            valid.dropLast(1),
            "$valid{}",
            "$valid\u0000{}",
            """{'kind':'message','reply':'使用单引号'}""",
            """{"kind":"message","kind":"create","reply":"重复指令","directionName":"测试"}""",
            """{"kind":"message","reply":false}""",
            """{"kind":"message","reply":"  "}""",
            """{"kind":"message","reply":"建议","trees":[]}""",
            """{"kind":"offer_tree","reply":"提议","trees":[]}""",
            """{"kind":"delete","reply":"不允许"}""",
            """{"kind":"create","reply":"已规划","trees":[null]}""",
            """{"kind":"create","reply":"已规划","skills":[{"ref":"x","name":"节点","goal":"目标","requires":[7]}]}""",
            """{"kind":"create","reply":"已规划","trees":${"[".repeat(200)}0${"]".repeat(200)}}""",
        )
        bad.forEach { input -> assertThrows(RuleViolation::class.java) { AiProtocol.generation(input) } }
    }

    @Test fun rejectsAsciiFlowAndAcceptsMermaidFlow() {
        val asciiFlow = """
            ```diagram
            ┌────────┐  →  ┌────────┐
            │ 选品上架 │     │ 买家下单 │
            └────────┘  ←  └────────┘
            ```
        """.trimIndent()
        val error = assertThrows(RecoverableReply::class.java) {
            AiProtocol.tutor(JSONObject().put("kind", "teach").put("reply", asciiFlow).toString())
        }
        assertTrue(error.retryInstruction.contains("mermaid"))

        val mermaidFlow = """
            ```mermaid
            flowchart TD
            A[选品上架] --> B[买家下单]
            B --> C[平台结算]
            ```
        """.trimIndent()
        assertEquals(TurnKind.MESSAGE,
            AiProtocol.tutor(JSONObject().put("kind", "teach").put("reply", mermaidFlow).toString()).kind)
    }

    @Test fun generationAcceptsCatalogIconsAndIgnoresInvalidOptionalIcons() {
        val skills = JSONArray()
        listOf(" speech ", "UNKNOWN", JSONObject(), "DIAMOND", JSONObject.NULL).forEachIndexed { index, icon ->
            skills.put(JSONObject().put("ref", "skill_$index").put("name", "技能$index")
                .put("goal", "能说明用途").put("requires", JSONArray()).put("icon", icon))
        }
        val reply = JSONObject().put("kind", "create").put("reply", "已规划").put("skills", skills)
        assertEquals(listOf(EntryIcon.SPEECH, null, null, null, null),
            AiProtocol.generation(reply.toString()).draft?.skills?.map { it.icon })

        val trees = JSONArray()
        listOf(" chart ", "TREE", "UNKNOWN", JSONObject.NULL).forEachIndexed { index, icon ->
            trees.put(JSONObject().put("name", "技能树$index").put("icon", icon))
        }
        reply.remove("skills")
        reply.put("trees", trees)
        assertEquals(listOf(EntryIcon.CHART, null, null, null),
            AiProtocol.generation(reply.toString(), savedDraft = true).draft?.trees?.map { it.icon })
    }

    @Test fun acceptsExactLimitsAndRejectsOneOver() {
        val name = "技".repeat(LibraryRules.NAME_LIMIT)
        val goal = "练".repeat(LibraryRules.GOAL_LIMIT)
        fun skills(count: Int) = JSONArray().apply {
            repeat(count) { index ->
                put(JSONObject().put("ref", "node_$index").put("name", name).put("goal", goal).put("requires", JSONArray()))
            }
        }
        fun creation() = JSONObject().put("kind", "create").put("reply", "已规划")
        fun trees(count: Int) = JSONArray().apply {
            repeat(count) { index -> put(JSONObject().put("name", "树$index").put("skills", JSONArray())) }
        }
        fun newTree(count: Int) = creation().put("trees", JSONArray().put(
            JSONObject().put("name", "新树").put("skills", skills(count)),
        )).toString()
        assertEquals(6, AiProtocol.generation(creation().put("trees", trees(6)).toString(), savedDraft = true).draft?.trees?.size)
        assertThrows(RuleViolation::class.java) {
            AiProtocol.generation(creation().put("trees", trees(7)).toString(), savedDraft = true)
        }
        assertThrows(RuleViolation::class.java) { AiProtocol.generation(creation().put("trees", trees(2)).toString()) }
        assertEquals(33, AiProtocol.generation(newTree(33)).draft?.trees?.single()?.skills?.size)
        assertThrows(RuleViolation::class.java) { AiProtocol.generation(newTree(34)) }
        assertEquals(30, AiProtocol.generation(creation().put("skills", skills(30)).toString()).draft?.skills?.size)
        assertThrows(RuleViolation::class.java) { AiProtocol.generation(creation().put("skills", skills(31)).toString()) }

        val skill = skills(1)
        skill.getJSONObject(0).put("name", name + "超")
        assertThrows(RuleViolation::class.java) { AiProtocol.generation(creation().put("skills", skill).toString()) }
        skill.getJSONObject(0).put("name", name).put("goal", goal + "超")
        assertThrows(RuleViolation::class.java) { AiProtocol.generation(creation().put("skills", skill).toString()) }
    }

    @Test fun treePromptUsesTheConfirmedLevelAndCourseCount() {
        val expectations = listOf(
            Triple(GenerationOptions(GenerationLevel.BEGINNER, 3..5), "用日常语言和熟悉的例子", "从 3–5 节中选择"),
            Triple(GenerationOptions(GenerationLevel.INTERMEDIATE, 8..12), "方法选择、常见失误、排查步骤和结果验证", "从 8–12 节中选择"),
            Triple(GenerationOptions(GenerationLevel.EXPERT, 1..1), "失效模式和方案权衡", "精确生成 1 节"),
        )
        for ((options, depth, quantity) in expectations) {
            val prompt = AiProtocol.generationPrompt(null, emptyList(), emptyMap(), emptyMap(), options)
            assertTrue(prompt.contains("本次掌握程度为「${options.level.label}」"))
            assertTrue(prompt.contains(depth))
            assertTrue(prompt.contains(quantity))
            assertTrue(prompt.contains("恰好包含 1 门课程"))
            assertTrue(prompt.contains("可观察、可检验的认知动作"))
        }
    }

    @Test fun tutorPromptChoosesComponentsFromTheSubjectAndLearningGoal() {
        val prompt = AiProtocol.tutorPrompt(
            Entry("prompt-test", null, EntryKind.SKILL, "观察数据变化", "能解释趋势并区分原因与观察"),
            pending = null, askedQuestions = emptyList(), reissue = false,
        )
        assertTrue(prompt.contains("先用课程主题、本节目标和用户当前问题判断"))
        assertTrue(prompt.contains("没有匹配的教学意图时只用文字"))
        assertTrue(prompt.contains("历史、事件、阶段、制度演变：timeline"))
        assertTrue(prompt.contains("用前述 scene 现场设计"))
        assertTrue(prompt.contains("不要把同一顺序既画成流程图又用sort"))
        // 流程图组件已停用：流程只能通过 mermaid 围栏渲染。
        assertTrue(prompt.contains("mermaid 代码围栏"))
        assertFalse(prompt.contains("：flow；"))
        listOf("plant_cell", "linear_demand", "game.draw", "本课专属互动工具 tool").forEach {
            assertFalse(it, prompt.contains(it))
        }
        assertTrue(prompt.contains("科学和数据分析可优先chart"))
        assertTrue(prompt.contains("Markdown 表格"))
        // 有序列表必须有明确的使用条件，否则模型一律退回无序列表。
        assertTrue(prompt.contains("有先后顺序、步骤、阶段或排名时用有序列表"))
        // 组件不能只在“用户点名”时才出现，否则默认讲解会退化成纯文字。
        assertTrue(prompt.contains("每轮先判断有没有匹配的组件"))
        // 实验台是通用组件：提示词不能让模型以为它只有某个固定模型。
        assertTrue(prompt.contains("experiment（参数实验台）"))
        assertTrue(prompt.contains("参数与结果由你当场定义"))
        assertFalse(prompt.contains("model:lever"))
        assertTrue(prompt.contains("\"blocks\":[{\"id\":\"t\",\"type\":\"timeline\""))
        assertFalse(prompt.contains("首选compare"))
    }

    @Test fun documentCourseMustStayGroundedInTheAttachment() {
        val options = GenerationOptions(GenerationLevel.BEGINNER, 3..5)
        val prompt = AiProtocol.generationPrompt(null, emptyList(), emptyMap(), emptyMap(), options)
        // 先通读再规划、课时可回溯到条款、原文没有的不冒称原文、搜索不能覆盖原文。
        assertTrue(prompt.contains("先通读收到的全部资料"))
        assertTrue(prompt.contains("每节课都必须能指回原文"))
        assertTrue(prompt.contains("原文没有的内容不能写成原文"))
        assertTrue(prompt.contains("不能把搜索结论写成文件里的规定"))
        assertTrue(prompt.contains("仅当、不得、至少"))
        assertTrue(prompt.contains("3–5 句"))

        // 追加课时同样可能带资料：课程已存在时也要保留这套规则。
        val tree = Entry("tree", null, EntryKind.TREE, "交接规程", "读懂交接与异常处置")
        val appendPrompt = AiProtocol.generationPrompt(tree, emptyList(), emptyMap(), emptyMap())
        assertTrue(appendPrompt.contains("先通读收到的全部资料"))
        assertTrue(appendPrompt.contains("使用附件生成课程或追加课时时"))
    }

    @Test fun tutorGroundsSourceNotesAndAllowsLabelledExpansion() {
        val prompt = AiProtocol.tutorPrompt(
            Entry("prompt-test", null, EntryKind.SKILL, "异常上报", "能在 30 分钟内上报",
                sourceNotes = "异常处置.txt 第三章：发现异常后须在 30 分钟内上报。"),
            pending = null, askedQuestions = emptyList(), reissue = false,
        )
        assertTrue(prompt.contains("讲解、示例和出题都以它为准"))
        assertTrue(prompt.contains("可以在原文基础上适度拓展背景、类比和反例"))
        assertTrue(prompt.contains("与原文冲突时以原文为准并指出差异"))

        // 联网搜索的说明也要把原文排在搜索结果之前。
        val search = JSONArray().put(JSONObject().put("title", "官方说明").put("url", "https://example.com")
            .put("summary", "示例摘要")).searchInstructions()
        assertTrue(search.contains("以原文为准"))
        assertTrue(search.contains("不要把搜索结果写成文件里的规定"))
    }
}
