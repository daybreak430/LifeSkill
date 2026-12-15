// 仅注入场景子页面。实现来源和 MIT 许可见 THIRD_PARTY_NOTICES.md 及 assets/licenses。
function installSceneKit() {
  // 改自 CopilotKit createTripAnimator，使用归一化进度，允许帧回调内暂停。
  function timeline(duration, onFrame) {
    if (!Number.isFinite(duration) || duration < 100 || duration > 120000) throw new RangeError('duration');
    let elapsed = 0, lastTime = null, frameId = null, playing = false;
    const emit = () => onFrame(elapsed / duration);
    const pause = () => {
      playing = false;
      lastTime = null;
      if (frameId !== null) cancelAnimationFrame(frameId);
      frameId = null;
    };
    const tick = time => {
      if (!playing) return;
      if (lastTime !== null) elapsed = Math.min(duration, elapsed + Math.max(0, time - lastTime));
      lastTime = time;
      emit();
      if (elapsed >= duration) pause();
      else if (playing) frameId = requestAnimationFrame(tick);
    };
    const seek = progress => {
      if (!Number.isFinite(progress)) throw new RangeError('progress');
      pause();
      elapsed = duration * Math.max(0, Math.min(1, progress));
      emit();
    };
    const play = () => {
      if (playing) return;
      if (matchMedia('(prefers-reduced-motion: reduce)').matches) return seek(1);
      if (elapsed >= duration) elapsed = 0;
      playing = true;
      frameId = requestAnimationFrame(tick);
    };
    const hide = () => { if (document.hidden) pause(); };
    const dispose = () => {
      pause();
      document.removeEventListener('visibilitychange', hide);
      window.removeEventListener('pagehide', dispose);
    };
    document.addEventListener('visibilitychange', hide);
    window.addEventListener('pagehide', dispose);
    emit();
    return {play, pause, seek, dispose};
  }

  // 改自 Thesys partialLine，按实际线段长度推进，允许重合点。
  function partialLine(points, progress) {
    if (!points.length) return [];
    const lengths = points.slice(1).map((p, i) => Math.hypot(p[0] - points[i][0], p[1] - points[i][1]));
    let remaining = lengths.reduce((a, b) => a + b, 0) * Math.min(1, Math.max(0, progress));
    const out = [points[0]];
    for (let i = 0; i < lengths.length; i++) {
      if (remaining >= lengths[i]) { out.push(points[i + 1]); remaining -= lengths[i]; continue; }
      const t = remaining / lengths[i];
      out.push([points[i][0] + (points[i + 1][0] - points[i][0]) * t,
                points[i][1] + (points[i + 1][1] - points[i][1]) * t]);
      break;
    }
    return out;
  }

  // 兼容模型常用的样式属性拼法。只转换已知展示属性，保留 viewBox 等区分大小写的原名。
  const presentation=new Set(['strokeWidth','strokeDasharray','strokeDashoffset','strokeLinecap','strokeLinejoin',
    'strokeOpacity','fillOpacity','fillRule','fontSize','fontWeight','fontFamily','textAnchor','dominantBaseline',
    'letterSpacing','pointerEvents','stopColor','stopOpacity','clipPath','vectorEffect']);
  function svg(tag, attrs = {}, text) {
    const node = document.createElementNS('http://www.w3.org/2000/svg', tag);
    for (const [key, value] of Object.entries(attrs)) {
      const name=presentation.has(key)?key.replace(/[A-Z]/g,c=>'-'+c.toLowerCase()):key;
      node.setAttribute(name,value);
    }
    if (text != null) node.textContent = String(text);
    return node;
  }

  // 使用实际坐标矩阵，自动考虑留白、缩放与 viewBox 原点。
  function drag(node, move) {
    node.style.touchAction = 'none';
    let active = null;
    const update = event => {
      if (active !== event.pointerId) return;
      const matrix = node.getScreenCTM?.();
      if (matrix) {
        const point = new DOMPoint(event.clientX, event.clientY).matrixTransform(matrix.inverse());
        move(point.x, point.y);
      } else {
        const rect = node.getBoundingClientRect();
        move(event.clientX - rect.left, event.clientY - rect.top);
      }
    };
    node.addEventListener('pointerdown', event => {
      if (active !== null) return;
      active = event.pointerId;
      node.setPointerCapture(active);
      update(event);
    });
    node.addEventListener('pointermove', update);
    node.addEventListener('lostpointercapture', event => {
      if (active === event.pointerId) active = null;
    });
  }
  // 初值与渲染快照分开，避免渲染函数修改数组后无法重置。
  function state(initial, render) {
    const copy = value => JSON.parse(JSON.stringify(value));
    const defaults = copy(initial);
    let current = defaults;
    const commit = next => {
      current = next;
      render(copy(current));
    };
    commit(defaults);
    return Object.freeze({
      get: () => copy(current),
      update: patch => commit({...current, ...copy(patch)}),
      reset: () => commit(defaults)
    });
  }
  // 由运行时统一负责播放和复位，避免生成脚本各自维护时钟、按钮和暂停状态。
  function player(svg,render,duration=8000){
    const studio=svg.closest('[data-scene=studio]')!==null;
    const bar=document.createElement('div');
    bar.className='scene-playback';
    svg.after(bar);
    // 固定版本 Lucide 资源，仅插入随应用打包的图标，模型内容不进入图标标记。
    const icons={
      play: '<svg aria-hidden="true" xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" > <path d="M5 5a2 2 0 0 1 3.008-1.728l11.997 6.998a2 2 0 0 1 .003 3.458l-12 7A2 2 0 0 1 5 19z" /> </svg>',
      pause: '<svg aria-hidden="true" xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" > <rect x="14" y="3" width="5" height="18" rx="1" /> <rect x="5" y="3" width="5" height="18" rx="1" /> </svg>',
      step_forward: '<svg aria-hidden="true" xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" > <path d="M10.029 4.285A2 2 0 0 0 7 6v12a2 2 0 0 0 3.029 1.715l9.997-5.998a2 2 0 0 0 .003-3.432z" /> <path d="M3 4v16" /> </svg>',
      rotate_ccw: '<svg aria-hidden="true" xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" > <path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" /> <path d="M3 3v5h5" /> </svg>',
    };
    const button=(label,icon)=>{
      const node=document.createElement('button');
      node.type='button';
      node.setAttribute('aria-label',label);
      if(studio) node.innerHTML=icon;
      if(!studio || label!=='复位') node.append(label);
      bar.append(node);
      return node;
    };
    const toggle=button('播放',icons.play), step=button('单步',icons.step_forward), reset=button('复位',icons.rotate_ccw);
    toggle.className='primary';
    step.dataset.sceneStep='';
    let progress=0, running=false;
    function status(value){
      running=value;
      const label=value?'暂停':'播放';
      toggle.setAttribute('aria-label',label);
      toggle.innerHTML=studio?(value?icons.pause:icons.play):'';
      toggle.append(label);
    }
    const clock=timeline(duration,p=>{
      progress=p;
      if(p>=1) status(false);
      render(p);
    });
    const pause=()=>{clock.pause();status(false);};
    const play=()=>{status(true);clock.play();};
    const seek=p=>{pause();clock.seek(p);};
    const hide=()=>{if(document.hidden) pause();};
    document.addEventListener('visibilitychange',hide);
    toggle.onclick=()=>running?pause():play();
    step.onclick=()=>seek(progress>=1?0:Math.min(1,progress+.025));
    reset.onclick=()=>seek(0);
    return {seek,pause,play,dispose(){
      document.removeEventListener('visibilitychange',hide);
      clock.dispose();
      bar.remove();
    }};
  }

  /*__FIGURE__*/
  // 延迟到当前脚本的同步声明全部完成，避免绘制时引用尚未赋值的局部变量。
  const ready=callback=>Promise.resolve().then(callback);
  window.SceneKit = Object.freeze({figure, ready, player, timeline, partialLine, svg, drag, state, space:window.createSceneSpace});
}
