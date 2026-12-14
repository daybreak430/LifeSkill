package com.lifeskill.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lifeskill.app.ai.*
import com.lifeskill.app.data.*
import com.lifeskill.app.model.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScenePreflightTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val sample = TeachingTool("demo", "示例", "点按", """
        const line = SceneKit.partialLine([[0,0],[3,0],[3,1]],.5);
        if(line[1][0] !== 2) throw Error();
        const text = SceneKit.svg('text',{},'初始');
        document.querySelector('svg').appendChild(text);
        const clock = SceneKit.timeline(500,p=>text.textContent=String(p));
        document.querySelector('button').onclick=()=>{
          clock.seek(.5);
          if(text.textContent!=='0.5') throw Error();
        };
    """.trimIndent(), SceneMarkup("<svg></svg><button>试试</button>", "svg{width:100%}"))

    private fun reply(tool: TeachingTool, text: String) = JSONObject().put("reply", text).put("kind", "teach")
        .put("blocks", TeachingBlockProtocol.encode(listOf(tool))).toString()

    @Test fun checksIsolatedSceneAndFirstAction() = runBlocking {
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        assertNull(probe.inspect(sample))
        assertEquals(SceneFailure.SYNTAX, probe.inspect(sample.copy(code = "const x=;")))
        assertEquals(SceneFailure.INTERACTION, probe.inspect(sample.copy(code = "document.querySelector('button').onclick=()=>{throw Error()}")))
        assertEquals(SceneFailure.EMPTY, probe.inspect(sample.copy(code = "void 0", scene = SceneMarkup("<svg></svg>", "svg{height:90px}"))))
        assertEquals(SceneFailure.OVERFLOW, probe.inspect(sample.copy(code = "void 0", scene = SceneMarkup("<button>大</button>", "button{width:800px}"))))
    }

    @Test fun replaysGeneratedScenes() = runBlocking {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val inputs = JSONObject(assets.open("interactive-scenes.json").bufferedReader().use { it.readText() })
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        val errors = inputs.keys().asSequence().toList().associateWith { name ->
            probe.inspect(AiProtocol.tutor(inputs.getJSONObject(name).toString()).blocks.single() as TeachingTool)
        }
        assertTrue(errors.toString(), errors.values.all { it == null })
    }

    @Test fun repairsOnceThenFallsBack() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, LifeSkillDatabase::class.java).build()
        try {
            val ai = ScriptedGateway()
            val app = fixture(database, ai)
            app.library.initialize()
            val scope = ChatScope(ChatMode.TUTOR, requireNotNull(BuiltInTeaching.lessonByKey("visual")).id)
            val broken = reply(sample.copy(code = "const broken=;"), "保留这段正文")
            ai.reply(broken)
            ai.enqueue { messages ->
                assertTrue(messages.first().text.contains("JavaScript 语法错误"))
                assertFalse(messages.first().text.contains("const broken"))
                reply(sample, "已修复")
            }
            app.conversations.send(scope, "演示交互")
            assertEquals(sample, app.conversations.watch(scope).first().last().teachingBlocks.single())
            ai.reply(broken)
            ai.reply(broken)
            app.conversations.send(scope, "再演示")
            val final = app.conversations.watch(scope).first().last()
            assertTrue(final.teachingBlocks.isEmpty())
            assertEquals("保留这段正文", final.text)
            ai.reply(reply(sample.copy(code = "</script>"), "格式有误时仍可阅读"))
            ai.enqueue { throw RuleViolation("模拟网络中断") }
            app.conversations.send(scope, "网络中断测试")
            val offline = app.conversations.watch(scope).first().last()
            assertEquals("格式有误时仍可阅读", offline.text)
            assertTrue(offline.teachingBlocks.isEmpty())
        } finally {
            database.close()
        }
    }
}
