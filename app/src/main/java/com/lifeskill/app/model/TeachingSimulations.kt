package com.lifeskill.app.model

/** 离线示例也通过动态实验协议执行，避免运行器按学科或示例 ID 分支。 */
internal object TeachingSimulations {
    val circle = TeachingGame(
        "unitCircle", "单位圆与正弦", "观察圆周上的点如何投影到纵轴。暂停后拖动圆点，比较角度与正弦值。",
        "拖动圆点改变角度，纵向投影表示正弦值。",
        code = """
            const turn = Math.PI * 2;
            let angle = Math.PI / 6, last = 0, held = false;
            game.background('#F5F9F7');
            function render() {
                const sine = Math.sin(angle), x = 50 + 32 * Math.cos(angle), y = 47 - 32 * sine;
                const items = [
                    ['line',10,47,90,47,'#ACC3BF',0.4],
                    ['line',50,8,50,86,'#ACC3BF',0.4],
                    ['arc',50,47,32,0,360,'#91B6AC',0.6],
                    ['arc',50,47,8,-angle*360/turn,0,'#D38D32',1],
                    ['line',50,47,x,y,'#184D53',0.9],
                    ['line',50,y,x,y,'#C4852F',0.5],
                    ['line',50,47,50,y,'#14836C',1.8],
                    ['circle',50,y,1.7,'#14836C'],
                    ['circle',x,y,5,'#DC942C33'],
                    ['circle',x,y,2.6,'#C47813'],
                    ['text','1',45,12,4,'#456B68','center'],
                    ['text','−1',44,82,4,'#456B68','center'],
                    ['text','θ = '+(angle*360/turn).toFixed(1)+'°',25,93,4.6,'#184D53','center','bold'],
                    ['text','sin θ = '+sine.toFixed(3),72,93,4.6,'#14836C','center','bold']
                ];
                game.draw(items);
            }
            game.onPointer(p => {
                held = p.phase !== 'up';
                if (Math.hypot(p.x-50,p.y-47) > 3) angle = (Math.atan2(47-p.y,p.x-50)+turn)%turn;
                render();
            });
            game.onFrame(time => {
                if (!held) angle = (angle + (time-last)*turn/10)%turn;
                last = time;
                render();
            });
            render();
        """.trimIndent(),
        simulation = emptyList(),
    )

    val wave = TeachingGame(
        "travelWave", "行波与波长", "波速固定为 2 米/秒。改变频率，观察 4 米内能容纳几个完整波形。",
        "相邻两个波峰的距离是一个波长。",
        code = """
            let phase = 0, last = 0;
            game.background('#F4F8FC');
            function render() {
                const wavelength = 2 / game.values.freq;
                const points = [];
                const items = [
                    ['text','λ = '+wavelength.toFixed(2)+' 米',50,10,6,'#16476C','center','bold'],
                    ['line',6,50,94,50,'#7796AF',0.5]
                ];
                for(let metre=0;metre<=4;metre++) {
                    const x = 6 + 22*metre;
                    items.push(['line',x,22,x,78,'#C8D8E6',0.3],
                               ['text',metre+' m',x,85,3.6,'#456B84','center']);
                }
                for(let index=0;index<=120;index++) {
                    const metres = index / 30;
                    points.push(6+22*metres,50-22*Math.sin(2*Math.PI*(metres/wavelength-phase)));
                }
                items.push(['path',points,'#176DB1',1.1],
                           ['circle',50,50-22*Math.sin(2*Math.PI*(2/wavelength-phase)),2,'#DD822F']);
                game.draw(items);
            }
            game.onInput(render);
            game.onFrame(time => {
                phase = (phase+(time-last)*game.values.freq)%1;
                last = time;
                render();
            });
            render();
        """.trimIndent(),
        simulation = listOf(ExperimentParameter("freq", "频率", " Hz", .5, 3.0, .1, 1.0, 1)),
    )
}
