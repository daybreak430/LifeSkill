// 只有动态实验安装这组宿主控件。所有标签按文本写入，模型只收到数值、坐标与模拟时间。
function createSimulation(parameters) {
    document.body.classList.add('simulation');
    canvas.setAttribute('aria-label', '动态实验画布');
    const panel = document.createElement('section');
    panel.id = 'controls';
    document.body.appendChild(panel);
    const toolbar = document.createElement('div');
    toolbar.className = 'toolbar';
    panel.appendChild(toolbar);
    function button(id, text, action) {
        const node = document.createElement('button');
        node.id = id;
        node.textContent = text;
        node.onclick = action;
        toolbar.appendChild(node);
        return node;
    }
    let playing = true, elapsed = 0, speed = 1, previous = null, steps = 0;
    let angle = 0, zoom = 1;
    function setPlaying(value) {
        playing = value;
        if (playing) steps = 0;
        previous = null;
        play.textContent = playing ? '暂停' : '播放';
    }
    const play = button('play', '暂停', () => setPlaying(!playing));
    const step = button('step', '单步', () => {
        setPlaying(false);
        steps = Math.min(steps + 1, 10);
    });
    step.setAttribute('aria-label', '单步前进 0.1 秒');
    const rate = button('rate', '1×', () => {
        speed = speed === 1 ? 2 : speed === 2 ? 0.5 : 1;
        rate.textContent = speed + '×';
        rate.setAttribute('aria-label', '切换播放速度，当前' + speed + '倍');
    });
    rate.setAttribute('aria-label', '切换播放速度');
    const view = button('view', '视角', () => {
        camera.hidden = !camera.hidden;
        view.setAttribute('aria-expanded', String(!camera.hidden));
    });
    view.setAttribute('aria-expanded', 'false');
    function range(parent, spec, change) {
        const label = document.createElement('label');
        const caption = document.createElement('span');
        const input = document.createElement('input');
        input.type = 'range';
        input.min = spec.min;
        input.max = spec.max;
        input.step = spec.step;
        input.value = spec.default;
        input.setAttribute('aria-label', spec.label);
        function display() {
            const text = Number(input.value).toFixed(spec.decimals) + spec.unit;
            caption.textContent = spec.label + '  ' + text;
            input.setAttribute('aria-valuetext', text);
        }
        input.oninput = () => {
            display();
            change(Number(input.value));
        };
        display();
        label.append(caption, input);
        parent.appendChild(label);
    }
    const camera = document.createElement('div');
    camera.hidden = true;
    panel.appendChild(camera);
    range(camera, {label:'旋转', min:-180, max:180, step:5, default:0, decimals:0, unit:'°'}, value => {
        angle = value * Math.PI / 180;
        redraw();
    });
    range(camera, {label:'缩放', min:50, max:200, step:5, default:100, decimals:0, unit:'%'}, value => {
        zoom = value / 100;
        redraw();
    });
    // 每帧合并同一参数的变化，保留松手后的最后一个值。
    const pending = new Map();
    const inputs = parameters.map(spec => spec.default);
    parameters.forEach((spec, index) => range(panel, spec, value => {
        inputs[index] = value;
        pending.set(spec.id, value);
    }));
    panel.appendChild(actions);
    return {
        snapshot() {
            return [elapsed / 1000, ...inputs];
        },
        ready(animated) {
            play.hidden = step.hidden = rate.hidden = !animated;
        },
        flush() {
            if (!worker || busy || finished || !pending.size) return;
            const [id, value] = pending.entries().next().value;
            pending.delete(id);
            dispatch({type:'input', id, value});
        },
        time(now) {
            if (!playing && !steps) return null;
            if (steps) { elapsed += 100; steps--; }
            else if (previous !== null) elapsed += Math.min(100, now - previous) * speed;
            previous = now;

            // 浏览器帧时间是毫秒，实验公式使用秒；旧小游戏仍接收原始时间戳。
            return elapsed / 1000;
        },
        transform(width, height) {
            ctx.translate(width / 2, height / 2);
            ctx.rotate(angle);
            ctx.scale(zoom, zoom);
            ctx.translate(-width / 2, -height / 2);
        },
        // 逆变换保证放大或旋转后，指尖仍对应原场景坐标。
        point(x, y) {
            const dx = (x - 50) / zoom, dy = (y - 50) / zoom;
            return {x:50 + dx * Math.cos(angle) + dy * Math.sin(angle),
                    y:50 - dx * Math.sin(angle) + dy * Math.cos(angle)};
        },
        stop() {
            panel.querySelectorAll('button,input').forEach(node => node.disabled = true);
        }
    };
}
