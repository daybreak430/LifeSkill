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
        const text = SceneKit.svg('text',{x:10,y:30},'初始');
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

    @Test fun exercisesNewControlsAndReset() = runBlocking {
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        val sequence = sample.copy(
            scene = SceneMarkup("<button>下一步</button><output></output>", "button{height:48px}"),
            code = """
                const output=document.querySelector('output');
                const store=SceneKit.state({items:[1]},s=>{
                  output.textContent=s.items[0];
                  s.items[0]=42;
                });
                document.querySelector('button').onclick=()=>{
                  store.get().items[0]=99;
                  if(store.get().items[0]!==1) throw Error();
                  store.update({items:[2]});
                  if(output.textContent!=='2') throw Error();
                  store.reset();
                  if(output.textContent!=='1') throw Error();
                  const select=document.createElement('select');
                  select.add(new Option('甲'));select.add(new Option('乙'));
                  select.onchange=()=>{if(select.selectedIndex===1) throw Error()};
                  document.body.appendChild(select);
                };
            """.trimIndent(),
        )
        val valid = sequence.copy(code = sequence.code.replace("select.selectedIndex===1", "select.selectedIndex<0"))
        assertNull(probe.inspect(valid))
        assertEquals(SceneFailure.INTERACTION, probe.inspect(sequence))
    }

    @Test fun seededLayoutAndActionMatrix() = runBlocking {
        // 固定种子生成场景结构与故障位置。每一类都有明确预期，不能只统计运行次数。
        val seed = 220146
        val random = kotlin.random.Random(seed)
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        val cases = listOf(null, SceneFailure.INTERACTION, SceneFailure.CLIPPED, SceneFailure.OVERFLOW)
        repeat(12) { index ->
            val expected = cases[index % cases.size]
            val count = random.nextInt(1, 4)
            val trigger = if (index < 4) 3 else random.nextInt(1, 4)
            val buttons = (1..count).joinToString("") { "<button>步骤$it</button>" }
            val effect = when (expected) {
                SceneFailure.INTERACTION -> "throw Error()"
                SceneFailure.CLIPPED -> "document.querySelector('button').style.transform='translateX(500px)'"
                else -> "document.querySelector('output').textContent=String(n)"
            }
            val wide = if (expected == SceneFailure.OVERFLOW) "@media(min-width:350px){main{width:600px}}" else ""
            val scene = sample.copy(
                scene = SceneMarkup("<main><div>$buttons</div><output></output></main>",
                    "div{overflow:hidden}button{width:${random.nextInt(60, 94)}px;height:46px}$wide"),
                code = "let n=0;document.querySelectorAll('button').forEach(b=>b.onclick=()=>{if(++n===$trigger){$effect}})",
            )
            assertEquals("seed=$seed index=$index", expected, probe.inspect(scene))
        }
    }

    @Test fun checksFeedbackLabelsAndArithmetic() = runBlocking {
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        suspend fun checkScene(expected: SceneFailure?, html: String, code: String = "void 0") {
            val tool = sample.copy(scene = SceneMarkup(html, "svg{width:100%;overflow:hidden}"), code = code)
            assertEquals(html, expected, probe.inspect(tool))
        }
        val feedback = "<button data-feedback='answer'>增加</button><output id='answer'>0</output>"
        checkScene(SceneFailure.FEEDBACK, feedback)
        checkScene(null, feedback, "let n=0;document.querySelector('button').onclick=()=>document.getElementById('answer').textContent=++n")
        checkScene(null, "<button>重置</button><output>1 ÷ 3 = 0.33</output>")
        checkScene(SceneFailure.CALCULATION, "<output>7 × 6 = 41</output>")
        checkScene(SceneFailure.CALCULATION, "<output>1 / 0 = 0</output>")
        checkScene(SceneFailure.CALCULATION, feedback, "document.querySelector('button').onclick=()=>document.getElementById('answer').textContent='NaN'")
        checkScene(null, "<p>找错题：2 + 2 = 5</p><output>0.1 + 0.2 = 0.3</output>")
        fun diagram(x: Int) = "<svg viewBox='0 0 300 100'><text x='25' y='40'>上方</text><text x='$x' y='40'>下方</text></svg>"
        checkScene(SceneFailure.LABEL, diagram(26))
        checkScene(SceneFailure.LABEL, diagram(320))
        checkScene(null, diagram(160))
    }

    @Test fun alternatePath() = runBlocking {
        val scene = sample.copy(
            scene = SceneMarkup("<main data-scene><button>开始</button><button>下一步</button></main>", "main{padding:8px}"),
            code = """
                let started=false;
                document.querySelector('button').onclick=()=>{started=true};
                document.querySelector('button:last-child').onclick=()=>{if(!started) throw Error()};
            """.trimIndent(),
        )
        assertEquals(SceneFailure.INTERACTION, com.lifeskill.app.ui.ScenePreflight(context).inspect(scene))
    }

    @Test fun replaysGeneratedScenes() = runBlocking {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val inputs = JSONObject(assets.open("interactive-scenes.json").bufferedReader().use { it.readText() })
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        val errors = inputs.keys().asSequence().toList().associateWith { name ->
            probe.inspect(AiProtocol.tutor(inputs.getJSONObject(name).toString()).blocks.single() as TeachingTool)
        }
        // 原始模型样本中纵轴标题与最高刻度的坐标和锚点完全相同，应拦截该重叠。
        assertEquals(mapOf("market" to SceneFailure.LABEL), errors.filterValues { it != null })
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

    @Test fun checksBundledChartAndDeclaredEffect() = runBlocking {
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        val chart = sample.copy(
            scene = SceneMarkup("<input type=range data-effect=result data-trend=up><output id=result>1</output>", ""),
            code = """
                const scale=d3.scaleLinear().domain([0,100]).range([0,4]);
                document.querySelector('input').oninput=e=>{
                  document.querySelector('output').value=scale(+e.target.value);
                };
            """.trimIndent(),
        )
        assertNull(probe.inspect(chart))
        assertNull(probe.inspect(chart.copy(scene = SceneMarkup("<input type=range data-effect=missing><output>1</output>", ""))))
        assertEquals(SceneFailure.EFFECT, probe.inspect(chart.copy(code = chart.code.replace("[0,4]", "[0,100]"))))
        assertEquals(SceneFailure.EFFECT, probe.inspect(chart.copy(code = "void 0")))
        assertEquals(SceneFailure.EFFECT, probe.inspect(chart.copy(code = chart.code.replace("[0,4]", "[4,0]"))))
    }

    @Test fun visualEffectsRequireVisibleGeometryOrPaint() = runBlocking {
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        val chart = sample.copy(
            scene = SceneMarkup("""
                <input type=range data-visual=plot>
                <svg id="plot" viewBox="0 0 200 100"><circle cx="40" cy="50" r="20"/>
                <text x="100" y="50">50</text></svg>
            """.trimIndent(), ""),
            code = """
                document.querySelector('input').oninput=event=>{
                  const value=event.target.value;
                  document.querySelector('text').textContent=value;
                  document.querySelector('circle').setAttribute('fill','rgb('+value+',0,0)');
                };
            """.trimIndent(),
        )
        assertNull(probe.inspect(chart))
        assertNull(probe.inspect(chart.copy(code = chart.code.replace("'fill','rgb('+value+',0,0)'", "'cx',20+Number(value)"))))
        val single = requireNotNull(chart.scene).html.replace(" id=\"plot\"", "")
            .replace("<svg ", "<div class='stage'><svg ").replace("</svg>", "</svg></div>")
        assertNull(probe.inspect(chart.copy(scene = SceneMarkup(single, ""))))
        assertEquals(SceneFailure.VISUAL, probe.inspect(chart.copy(
            scene = SceneMarkup(single + "<div class='stage'><svg width='50' height='20'></svg></div>", ""),
        )))
        val echo = chart.copy(code = chart.code.replace("'fill'", "'data-value'"))
        assertEquals(SceneFailure.VISUAL, probe.inspect(echo))
        assertEquals(SceneFailure.VISUAL, probe.inspect(chart.copy(
            scene = SceneMarkup(requireNotNull(chart.scene).html.replace("data-visual=plot", "data-visual=missing"), ""),
        )))
        assertEquals(SceneFailure.ROLLING, probe.inspect(chart.copy(
            scene = SceneMarkup(requireNotNull(chart.scene).html.replace("<circle", "<g data-roll='pair'></g><circle"), ""),
        )))
    }

    @Test fun samplesTurningPointsAndConservedOutputs() = runBlocking {
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        val markup = """
            <input type=range data-effect=result>
            <div data-total="100"><output id=result>0</output><output>100</output></div>
        """.trimIndent()
        val curve = sample.copy(
            scene = SceneMarkup(markup, ""),
            code = """
                const [part,rest]=document.querySelectorAll('output');
                document.querySelector('input').oninput=e=>{
                  const x=+e.target.value;
                  part.value=(x-50)**2/25;
                  rest.value=100-Number(part.value);
                };
            """.trimIndent(),
        )
        // 四分之一与四分之三处相等，不能据此判定无变化。
        assertNull(probe.inspect(curve))
        val reversal = curve.copy(
            scene = SceneMarkup(markup.replace("type=range", "type=range data-trend=up"), ""),
            code = curve.code.replace("(x-50)**2/25", "x===50?10:x/2"),
        )
        assertEquals(SceneFailure.EFFECT, probe.inspect(reversal))
        assertEquals(SceneFailure.TOTAL, probe.inspect(curve.copy(
            code = curve.code.replace("100-Number", "(x===50?90:100)-Number"),
        )))
    }

    @Test fun routeFollowsCurveAndSupportsSeekingWithoutAddingNodes() = runBlocking {
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        val route = sample.copy(
            scene = SceneMarkup("<main data-scene='studio'><svg viewBox='0 0 320 180'></svg></main>", ""),
            code = """
                const root=document.querySelector('svg'), art=SceneKit.figure(root);
                const move=art.route('M30 120 Q160 0 290 120','amber');
                const count=root.querySelectorAll('*').length;
                const end=move(1), start=move(0), mid=move(.5);
                if(Math.abs(mid.x-160)>1 || Math.abs(mid.y-60)>1 || Math.abs(mid.angle)>1 ||
                   start.angle>=0 || end.angle<=0 || start.x!==30 || end.x!==290 ||
                   root.querySelectorAll('*').length!==count) throw Error();
                const group=art.add('g',{transform:'translate(160 97) rotate(30)'});
                group.append(SceneKit.svg('rect',{x:-12,y:-12,width:24,height:24}));
                art.label(160,60,'转折');
                SceneKit.player(root,move,4000);
            """.trimIndent(),
        )
        val decoded = AiProtocol.tutor(reply(route, "沿曲线运动")).blocks.single() as TeachingTool
        assertEquals("", decoded.scene?.css)
        assertNull(probe.inspect(decoded))
    }

    @Test fun verifiesPitchCirclesAcrossMultipleSteps() = runBlocking {
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        val pair = sample.copy(
            scene = SceneMarkup("<main data-scene='studio'><svg viewBox='0 0 300 160'></svg></main>", ""),
            code = """
                const root=document.querySelector('svg'), art=SceneKit.figure(root);
                SceneKit.player(root,p=>{
                  art.clear();
                  function wheel(id,x,r,angle){
                    const group=art.add('g',{transform:'translate('+x+' 80) rotate('+angle+')'});
                    group.append(SceneKit.svg('circle',{id,r,'data-roll':'pair',fill:art.paint('blue')}));
                    group.append(SceneKit.svg('line',{x2:r,stroke:'white'}));
                  }
                  wheel('driver',100,60,175+p*360);
                  wheel('driven',190,30,-p*720);
                });
            """.trimIndent(),
        )
        assertNull(probe.inspect(pair))
        // 覆盖脱离、过度穿透、同向、速比错误及首步之后才失步。
        for (code in listOf(
            pair.code.replace("190,30", "205,30"),
            pair.code.replace("190,30", "165,30"),
            pair.code.replace("-p*720", "p*720"),
            pair.code.replace("-p*720", "-p*360"),
            pair.code.replace("-p*720", "-Math.min(p,.025)*720"),
        )) assertEquals(SceneFailure.ROLLING, probe.inspect(pair.copy(code = code)))
    }

    @Test fun projectedLightMatchesVisibleArea() = runBlocking {
        val scene = sample.copy(
            scene = SceneMarkup("<main data-scene='studio'><svg viewBox='0 0 300 160'></svg></main>", ""),
            code = """
                const root=document.querySelector('svg'), art=SceneKit.figure(root);
                // 以浏览器实际填充区域独立抽样，避免仅验证公式本身。
                for(const [turn,expected] of [[0,0],[1/6,.25],[.25,.5],[1/3,.75],[.5,1],[.75,.5],[1,0]]){
                  art.clear();
                  const fraction=art.phase(150,80,60,turn);
                  const light=root.querySelector('path');
                  // 离屏 WebView 的屏幕矩阵受宿主布局时序影响，按 SVG 局部变换独立栅格化。
                  const ctx=document.createElement('canvas').getContext('2d');
                  if(light){
                    const matrix=light.parentNode.transform.baseVal.consolidate().matrix;
                    ctx.setTransform(matrix.a,matrix.b,matrix.c,matrix.d,60,60);
                    ctx.fill(new Path2D(light.getAttribute('d')));
                  }
                  const pixels=ctx.getImageData(0,0,120,120).data;
                  let inside=0,lit=0,left=0;
                  for(let x=-59;x<60;x+=2) for(let y=-59;y<60;y+=2){
                    if(x*x+y*y>3600) continue;
                    inside++;
                    if(pixels[((y+60)*120+x+60)*4+3]>127){
                      lit++;
                      if(x<0) left++;
                    }
                  }
                  if(Math.abs(fraction-expected)>.001 || Math.abs(lit/inside-expected)>.02) throw Error();
                  if(expected===.5 && (left<lit/2)!==(turn===.25)) throw Error();
                }
                art.clear();
                art.phase(150,80,60,.35);
            """.trimIndent(),
        )
        assertNull(com.lifeskill.app.ui.ScenePreflight(context).inspect(scene))
    }

    @Test fun checksAnimationGeometryAndContours() = runBlocking {
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        val motion = sample.copy(
            scene = SceneMarkup("<main data-scene><svg width='200' height='100'><circle cy='40' r='10'/></svg></main>", ""),
            code = """
                SceneKit.player(document.querySelector('svg'), p=>{
                  document.querySelector('circle').setAttribute('cx',20+p*100);
                });
            """.trimIndent(),
        )
        assertTrue(missingMechanismMotion("机械传动", "", "draw()"))
        assertFalse(missingMechanismMotion("机械传动", "", motion.code))
        assertFalse(missingMechanismMotion("静态齿轮图", "", "draw()"))
        val emptyGroup = motion.copy(code = """
            const root=document.querySelector('svg');
            const group=SceneKit.figure(root).add('g');
            SceneKit.player(root,p=>group.setAttribute('transform','rotate('+p+')'));
        """.trimIndent())
        assertEquals(SceneFailure.MOTION, probe.inspect(emptyGroup))
        assertNull(probe.inspect(motion))
        val pair = motion.copy(
            scene = SceneMarkup("""
                <svg width="240" height="120">
                  <circle data-contact="pair" cx="50" cy="50" r="30"/>
                  <circle data-contact="pair" cx="110" cy="50" r="30"/>
                </svg>
            """.trimIndent(), ""),
            code = "void 0",
        )
        assertNull(probe.inspect(pair))
        assertEquals(SceneFailure.CONTACT, probe.inspect(pair.copy(
            code = "document.querySelector('circle').setAttribute('r',10)",
        )))
        assertEquals(SceneFailure.MOTION, probe.inspect(motion.copy(code = motion.code.replace("p*100", "0"))))
        assertNull(probe.inspect(sample.copy(
            scene = SceneMarkup("<canvas></canvas>", "canvas{width:100%;height:200px}"),
            code = """
                const world=SceneKit.space(document.querySelector('canvas'));
                const mesh=new THREE.Mesh(new THREE.PlaneGeometry(2,2),new THREE.MeshNormalMaterial());
                world.scene.add(mesh);
                const lines=world.contours(mesh,.5);
                if(!lines.geometry.attributes.position.count) throw Error();
                mesh.scale.y=.1;
                world.contours(mesh,.5);
                if(mesh.children.length!==1 || lines.geometry.attributes.position.count!==4) throw Error();
            """.trimIndent(),
        )))
    }

    @Test fun studioGraphicsUseLocalScopeAndDeferredInitialization() = runBlocking {
        val probe = com.lifeskill.app.ui.ScenePreflight(context)
        val chart = sample.copy(
            scene = SceneMarkup("<main data-scene='studio'><svg viewBox='0 0 320 180'></svg></main>", ""),
            code = """
                const top=32;
                SceneKit.ready(()=>{
                  const art=SceneKit.figure(root);
                  art.add('circle',{cx:60,cy:top,r:15,fill:art.paint('teal')});
                  art.clear();
                  const note=SceneKit.svg('text',{textAnchor:'end',fontSize:14,viewBox:'0 0 100 50'});
                  if(note.getAttribute('text-anchor')!=='end' || note.getAttribute('font-size')!=='14' ||
                     !note.hasAttribute('viewBox')) throw Error();
                  const color=art.paint('amber');
                  if(!root.querySelector('linearGradient') || root.querySelector('circle')) throw Error();
                  art.add('circle',{cx:100,cy:top,r:10,fill:color});
                  art.label(4,4,'第一项');
                  art.label(6,6,'第二项');
                  art.label(318,178,'边界');
                });
                const root=document.querySelector('svg');
            """.trimIndent(),
        )
        assertNull(probe.inspect(chart))
        val layout = chart.copy(
            scene = SceneMarkup("""
                <main data-scene="studio"><div class="stage"><svg viewBox="0 0 300 150">
                <text x="150" y="140">100</text><text x="150" y="140">数量</text>
                <text x="302" y="50">右侧</text></svg></div></main>
            """.trimIndent(), "svg{overflow:hidden}"),
            code = "void 0",
        )
        assertNull(probe.inspect(layout))
        assertEquals(SceneFailure.LABEL, probe.inspect(layout.copy(
            scene = layout.scene!!.copy(html = layout.scene!!.html.replace("302", "700")),
        )))
        assertEquals(SceneFailure.REFERENCE, probe.inspect(chart.copy(code = "const value=later;const later=2;")))
        assertEquals(SceneFailure.REFERENCE, probe.inspect(chart.copy(code = "SceneKit.ready(()=>missingValue())")))
    }
}
