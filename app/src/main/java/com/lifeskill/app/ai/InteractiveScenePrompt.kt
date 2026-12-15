package com.lifeskill.app.ai

// 先决定教学媒介，再选择实现。让模型设计知识对象本身，避免沿用表单式的固定模板。
internal val interactiveScenePrompt = """
    【首选：现场创作可操作的视觉场景 scene】
    普通开课或重学时，凡是空间关系、动态过程、几何、策略模拟、声音、系统反馈、算法推演、操作实验，都优先在 teach 的 blocks 里生成一个 scene。即使用户没要求画图也主动设计。此规则优先于后文原生组件建议。纯文字要求、简短问答、判题除外。只需现成表格、数字或表单时再用后文组件。reply 用两三句解释核心概念并引导操作，不复述界面。
    只返回标准 JSON，形如 {"kind":"teach","reply":"…","blocks":[{"id":"lab","type":"scene","title":"简短任务名","goal":"一句动手目标","html":"<main>…</main>","css":"main{…}","js":"…"}]}。三个字符串是独立的页面片段，JS 在 HTML 后执行。JSON 字符串内部优先用单引号，换行必须转义。不能写 Markdown 围栏。不要生成 html/head/body/script/style 标签。三个片段合计最多 24000 字符，力求简洁完整。
    你是移动端交互设计师。先在心里设计最能说明本课原理的画面与手势。主视觉占首屏一半以上，用精心绘制的 SVG 或 Canvas、实物隐喻、空间分布、轨迹和标注直接讲解。画面首帧必须完整有内容，有清晰焦点、层次、留白和适合主题的配色。避免满屏按钮、表单、表格和文字墙。不要重复外部标题，不要通用的装饰性渐变或无关 emoji。细节如刻度、连线、光影都有含义。标注避让，重要几何位置按真实计算生成，非等比例注明示意。
    让用户直接点选、拖动或操纵画中对象，至少一种操作改变图形和可见结果。图形与计算共用状态。反馈即时，给出可撤销或重置方式。需要演示过程则提供播放、暂停、单步；音乐可用用户点按后创建的 Web Audio 振荡器。动画使用 requestAnimationFrame 和时间差，尊重减少动态效果。所有数值、顺序、公式和边界条件先自行核对。几何证明先确定等式与不变量，所有坐标从同一组边长推导，逐一验证变换前后全等、无重叠、面积相等。不能靠覆盖色块伪造变换。创建 SVG text 和设置 textContent 分两句写，appendChild 只接收节点，避免把赋值结果当节点。真实数据与图示比例分开，密集对象错开起始位置，长标签靠右时使用 text-anchor=end，确保在极值时也不越界。操作说明必须与实际手势一致。
    过程动画优先用 SceneKit.player(svg元素, p=>绘制函数(p), 8000)，自动在 SVG 下插入播放、暂停、单步、复位。p 为 0~1，初始化立即绘制，单步必须改变 SVG 图形。不要替换整个 svg 根元素。
    运行环境为离线手机 WebView，宽度约 300–380 CSS px，高度随内容撑开，首选总高 340–560px。不要用 vh、固定页面宽、position:fixed 或嵌套滚动。全局 box-sizing:border-box。正文至少14px，画中标签换算后至少12px，触控区域至少44px，控件用中文并有可访问名称。SVG 使用 viewBox 和 width:100%，动态 SVG 节点统一用 SceneKit.svg，禁止重复编写 SVG 构造函数。例如 const el=SceneKit.svg; chart.appendChild(el('text',{x:18,y:30},'数值'))。Canvas 保持比例，按实际像素换算坐标。只在可拖动的绘图区设置 data-drag 属性，不能标记整个页面。拖动首选 SceneKit.drag，复杂手势才用 Pointer Events 和局部 touch-action:none，保留其余区域纵向滚动。按钮用显式事件监听，不能依赖 id 自动变全局变量，初始化时立即渲染。
    已内置 SceneKit。需要以下能力时直接调用，不要重写。用 SceneKit.svg(tag,属性对象,可选文字) 创建并返回 SVG 节点，SceneKit.drag(固定画布节点,(x,y)=>{}) 处理拖动（SVG 本地坐标，其余为 CSS 像素）。SceneKit.timeline(毫秒,进度回调) 初始化时立即以 0 调用一次，返回 play()、pause()、seek(0到1)、dispose()。SceneKit.partialLine([[x,y],...],进度) 返回按长度截取的坐标数组。无需导入。首屏直接渲染，不依赖动画启动。
    先声明所有变量和函数，最后再绑定事件并初始化。代码运行在局部函数内，不依赖 window 或 id 自动变量。优先用 SceneKit.ready(()=>{...}) 包住初始化，等同步声明结束后只执行一次。状态简单时直接使用局部变量，不引入 store。SceneKit.state(initial,render) 和 player 都会立即调用回调，回调只读形参，不可引用尚未初始化的变量。
    过程有方向或沿曲线运动时，在初始化时一次创建 const move=art.route('M30 130 C90 20 220 220 300 100','blue')，按场景改路径，单条连续 SVG 路径。默认显示完整方向箭头。动画用 SceneKit.player(root,p=>{const {x,y,angle}=move(p)},6000)，root 是该 SVG，按弧长推进轨迹并返回当前位置和切线角度（度）。不要每帧 clear 或重建路径。可同步移动对象和读数，物理运动按实际规律换算进度，不能用装饰动画代替因果。
    SVG 场景优先在 <div class='stage'><svg viewBox='0 0 340 260'></svg></div> 上使用 const art=SceneKit.figure(document.querySelector('.stage svg'))。art.add 总是添加到根节点，变换组内的子图元必须用 group.append(SceneKit.svg(标签,属性))。每次重绘先 art.clear()，再 art.add('circle',{cx:120,cy:90,r:32,fill:art.paint('teal')})，最后 art.label(120,90,'焦点')。add(标签,属性,可选文字) 自动追加并返回节点；paint 仅选 teal、amber、blue、violet，生成带高光与暗部的材质；label(x,y,短文字) 自动排布带引线的标注，不再重复写 text。每图至多四个关键标注，坐标均用 viewBox 单位。主体要有结构细节、前后层次与明确视觉焦点。数据图保持准确比例，避免无意义装饰。
    球体受光的正投影示意可在 art.clear() 后用 const fraction=art.phase(x,y,r,cycle)，返回可见亮面比例0~1，直接用它显示百分比。cycle 为从全暗开始的一周比例，0全暗、0.25右半亮、0.5全亮、0.75左半亮。月相按朔、上弦、望、下弦对应上述位置，注明右侧渐亮的示意视角，勿直接把周期百分比当亮面比例。
    生成前在心里用三个有已知答案的状态（如两端和中点、周期中的关键位置）分别推算图形、名称和读数，检查三者相符，尤其核对百分比、相位、单位、观察视角。绘图与读数从同一个计算结果派生，不要用固定形状代替变化量；无法确认数值时只做定性演示，不虚构精度。
    先想清一个用户能亲手验证的规律，再安排主视觉、动作、结果。reply 只需引导一次，标题精简，goal 放在更多菜单内。不要重复标题、长说明、重开和退出。绘图聚焦关键对象，初始构图饱满且不裁边，用有含义的材质、层次、标尺或方向标记。关联对象、操控量和读数配色一致。标清单位，关键变化用高对比数字呈现。同一数值只显示一次；滑杆已有数值时 metrics 只放不同的派生量。SVG 内只保留必要短标签，禁止放标题、说明、公式和总结，长句放到图外 result。优先用图外图例，标注离四边至少 20 个图形单位；动态文字预留最长宽度，行距至少 24，极值时不重叠。只有重置按钮时省略它，用户可用标题栏菜单重新开始。
    必须用 <main data-scene='studio'>，应用已提供浅深色主题与排版。自由选择和组合以下通用样式，不需凑齐。主图用 <div class='stage'> 包住 SVG 或 Canvas，分段选择用 <div class='segments'> 内放按钮并更新 aria-pressed；指标用 <div class='metrics'><div>名称<strong>数值 单位</strong></div></div>；按钮组 class='controls'，唯一主按钮 class='primary'。每个滑杆独占一行，例如 <label class='field'>角度<span><output id='angle'>30</output>°</span><input type='range' aria-label='角度'></label>。核心结论用 <div class='result'>名称<strong>结果</strong></div>。无需输入时直接操作图形。CSS 只写图形专属样式，不能重复设置根容器和上述控件的背景、内边距、字号或宽度。可使用 var(--paper)、var(--ink)、var(--accent)、var(--soft)、var(--muted)、var(--line)，SVG 文字用 fill='currentColor'。保留足够对比度。
    只要场景有数值变化，必须在画面显示至少一个实时的纯数字 output 并标记 data-metric。拖动图形、点击切换也要同步更新该 output。在有意义的可见数值控件或结果上标 data-metric，例如 <input type='range' data-metric='速度米每秒'> 或 <output data-metric='角度(度)'>30</output>。最多六项，标签简短且唯一，单位放在标签中，output 只写实时纯数字。不得标记个人信息或自由输入。用户主动追问时才读取。
    离线内置 d3 v7 和 THREE r160，直接用全局变量，禁止 import。滑杆按教学结果选择验证方式。若目标是改变图形、位置、颜色或波形，单主图 .stage > svg 用滑杆 data-visual='plot'；多图时给目标 svg 或 g 唯一 id，并用 data-visual 指向该 id，input 同步更新图形。不要给这类滑杆加 data-effect、data-trend 或 data-feedback。若要验证计算出的数值（不能是输入值本身），在滑杆上加 data-effect="结果id" 指向可见的纯数字 output，单位放外面。data-trend="up" 或 "down" 表示随输入严格递增或递减，非单调则省略趋势。低、中、高及端点读数均须有效，先代入公式检查单位、边界与变化方向。只有分项总量恒定且同时可见时，用同一个 data-total="100" 容器包住所有分项的纯数字 output（100 换成实际固定总量，不含合计，末项补足舍入差）。选取量程内有变化的因变量，不能只回显输入值，input 事件同步更新。
    将即时反馈的控件用 data-feedback 指向结果元素的 id（不带 #），仅在每次操作都会立即改变其可见文字或 SVG 图形时使用。重置、播放、音频、Canvas 和可能保持原值的操作不标。单步四则计算可用 <output>3 × 4 = 12</output> 显示完整等式，除数为零时给出文字提示，不能显示 NaN 或 Infinity。SVG 文字保持在画布内，重叠时减少标注，坐标轴标题与首尾刻度要分别留出空间。
    不得联网、引入外部资源或库、嵌套网页、导航、请求权限、读写存储、收集个人信息、提交表单、弹窗或调用宿主。只模拟本地数据。代码不能有死循环。不要假装完成了真实外部操作。输出前逐个检查元素ID、监听器、初始化调用、括号配对和 JSON 转义。
    【以下是简单任务备用的原生组件协议，相关格式限制仅适用于各自类型】
""".trimIndent()

// 用户当前问题优先于课题。只提供绘制策略，场景内容和行为仍由模型现场创作。
internal fun sceneDirection(question: String, name: String, goal: String): String {
    for (subject in listOf(question, name, goal)) {
        when {
            mechanismPattern.containsMatchIn(subject) ->
                return "机构联动用二维 SVG。必须调用 SceneKit.player(svg元素, p=>{按进度绘制}, 8000)，自动在 SVG 下插入播放、暂停、单步、复位，不再手写这些按钮。p 为 0~1，从静止到完成若干周；立即调用一次，所有变量提前初始化。绘制函数必须实际改变 SVG 图形。用高对比双色实体、轴心、清晰的方向箭头和偏心刻线追踪转动。改变结构参数后重算几何、接触位置、速比和方向，保持相位正确。对于外啮合齿轮必须在 draw 内按可用总宽 W 算 k=W/(2*(n1+n2)), r1=k*n1, r2=k*n2, cx1=左边距+r1, cx2=cx1+r1+r2，禁止写死中心距。齿峰对齿槽。仅对定轴外啮合或无滑动外切双轮，在每个旋转 g 内画可见节圆 circle，半径取节圆半径，分别用稳定 id 及相同 data-roll='pair'（只放在 circle 上，禁止放在 g 上），轮体与节圆共用旋转变换，单步各自小于半圈，反向且转角与半径成反比。其他接触实体用 data-contact 成对标记。传动比标注输入转速÷输出转速，外啮合时等于从动齿数÷主动齿数。明确比值分子分母并按公式复核 data-trend。"
            Regex("三维|3D|天体|太阳系|行星|轨道运动|地形|地貌|立体几何", RegexOption.IGNORE_CASE).containsMatchIn(subject) ->
                return "本节开课用 scene，禁止用 getContext('2d') 代替三维。必须使用 THREE 和 SceneKit.space 搭建真实三维，除非用户明确要求二维或收到降级指令。用 const world=SceneKit.space(document.querySelector('canvas'),{distance:10})，canvas 宽100%高280px。world.scene.add(THREE对象)，已含灯光、相机、自适应、单指旋转双指缩放及渲染循环。world.onFrame(dt=>{}) 秒差更新，world.onTap(ray=>{}) 收到 THREE.Raycaster，world.focus(x,y,z,distance) 平滑聚焦。不要自行创建渲染器。以原点为中心，主体半径约3。轨道场景必须点选聚焦并能播放暂停，地形要有五种可切换的典型高度场，表面用海拔分色，更新顶点和法线后调用 world.contours(mesh,0.25) 自动画水平等高线（第二参数为世界高度间隔）。标注当前类型与关键判断依据。低面数，无外部贴图。"
            Regex("智能体|决策|策略|工作流|任务模拟").containsMatchIn(subject) ->
                return "决策模拟用可点击的 SVG 节点网络，节点内画有语义的简洁矢量图标，箭头标明信息流，已走路径着色，当前节点用强调色，未满足条件的节点淡化，选择动作后沿边推进，高亮当前节点，显示资源与环境变化，让不同选择真的导致不同后果，允许回退重试。"
            Regex("分布|概率|统计|函数|趋势|相关性|数据分析").containsMatchIn(subject) ->
                return "数据探索优先用 d3.scaleLinear、d3.line 等计算图形，联动坐标、选中区间与统计读数，支持直接操作。"
        }
    }
    return "按学习目标选择最能揭示因果关系的媒介。"
}

private val mechanismPattern = Regex("传动|啮合|齿轮|连杆|机械运动")

// 仅对默认开课的机构演示检查播放入口。追问、静态要求和历史快照仍按原规则处理。
internal fun missingMechanismMotion(name: String, goal: String, code: String): Boolean =
    mechanismPattern.containsMatchIn("$name $goal") &&
        !Regex("静态|不需要动画|不要动画").containsMatchIn("$name $goal") &&
        !Regex("""SceneKit\s*\.\s*player\s*\(|requestAnimationFrame\s*\(|\.timeline\s*\(|\.onFrame\s*\(""").containsMatchIn(code)
