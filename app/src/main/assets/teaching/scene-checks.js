// 只在离屏副本内执行。所有对比都在子页面内完成，不向宿主发送内容。
function sceneChecks(visible) {
  // 只复核完整的单步算式，不解析讲解、题干或任意可执行表达式。
  function incorrect(value) {
    const text=value.trim().replace(/−/g,'-');
    if (/^[+-]?(NaN|Infinity)$/.test(text)) return true;
    const equation=text.match(/^(-?\d+(?:\.\d+)?)\s*([+÷×*/-])\s*(-?\d+(?:\.\d+)?)\s*=\s*(-?\d+(?:\.\d+)?)$/);
    if(!equation) return false;
    const [,left,op,right,result]=equation;
    const a=Number(left), b=Number(right), actual=Number(result);
    if(![a,b,actual].every(Number.isFinite)) return true;
    const expected=op==='+' ? a+b : op==='-' ? a-b : op==='×'||op==='*' ? a*b : a/b;
    if(!Number.isFinite(expected)) return true;
    // 容许末位舍入和浮点误差；整数结果的精确算式不允许差一个单位。
    const digits=result.split('.')[1]?.length || 0;
    const epsilon=Number.EPSILON*Math.max(1,Math.abs(expected),Math.abs(a),Math.abs(b))*4;
    return Math.abs(actual-expected)>0.5*Math.pow(10,-digits)+epsilon;
  }

  function labelProblem(svg) {
    const bounds=svg.getBoundingClientRect();
    const crop=['hidden','clip'].includes(getComputedStyle(svg).overflowX);
    const labels=[];
    // 限制两两对比的规模。旋转及多行文字的矩形不代表实际字形。
    for(const node of Array.from(svg.querySelectorAll('text')).slice(0,48)){
      if(!visible(node) || node.closest('defs,mask,clipPath') || node.querySelector('tspan,textPath')) continue;
      const matrix=node.getScreenCTM();
      if(!matrix || Math.abs(matrix.b)>.01 || Math.abs(matrix.c)>.01) continue;
      const box=node.getBoundingClientRect(), text=node.textContent.trim();
      if(!text || box.width<2 || box.height<2) continue;
      const area=box.width*box.height;
      const overlap=other=>Math.max(0,Math.min(box.right,other.right)-Math.max(box.left,other.left)) *
        Math.max(0,Math.min(box.bottom,other.bottom)-Math.max(box.top,other.top));
      if(crop && overlap(bounds)<area*.45) return true;
      for(const previous of labels){
        if(previous.text!==text && overlap(previous.box)>.75*Math.min(area,previous.area)) return true;
      }
      labels.push({box,text,area});
    }
    return false;
  }

  // 按 SVG 分组比较屏幕坐标，容忍抗锯齿误差。外接框分离能证明未相接，重叠不能证明精确啮合。
  function separated(){
    for(const svg of document.querySelectorAll('svg')){
      const pairs=new Map();
      for(const node of svg.querySelectorAll('[data-contact]')){
        if(node.ownerSVGElement!==svg) continue;
        const key=node.getAttribute('data-contact');
        if(!pairs.has(key)) pairs.set(key,[]);
        pairs.get(key).push(node);
      }
      for(const nodes of pairs.values()){
        if(nodes.length!==2 || !nodes.every(visible)) return true;
        const [a,b]=nodes.map(node=>node.getBoundingClientRect());
        if(Math.max(a.left-b.right,b.left-a.right,a.top-b.bottom,b.top-a.bottom)>2) return true;
      }
    }
    return false;
  }
  // 只核对显式声明的恒定总量。隔离嵌套分组，单位和标签不能参与数字转换。
  function balanced(){
    for(const group of document.querySelectorAll('[data-total]')){
      if(!visible(group)) continue;
      const total=Number(group.dataset.total);
      const items=Array.from(group.querySelectorAll('output')).filter(node=>
        node.closest('[data-total]')===group && visible(node));
      if(!group.dataset.total.trim() || !Number.isFinite(total) || items.length<2) return false;
      let sum=0;
      for(const item of items){
        if(!item.value.trim()) return false;
        sum+=Number(item.value);
      }
      if(!Number.isFinite(sum) || Math.abs(sum-total)>1e-9*Math.max(1,Math.abs(total))) return false;
    }
    return true;
  }
  // 仅对显式标记的定轴外切圆验证无滑动滚动。用屏幕变换读取真实姿态，允许整图等比缩放。
  function rolling(root){
    const pairs=new Map();
    for(const node of root.querySelectorAll('circle[data-roll]')){
      const key=node.dataset.roll, matrix=node.getScreenCTM();
      if(!node.id || !key || !visible(node) || !matrix) return null;
      const {a,b,c,d}=matrix, scale=Math.hypot(a,b);
      if(!scale || Math.abs(scale-Math.hypot(c,d))>scale*.001 || Math.abs(a*c+b*d)>scale*scale*.001) return null;
      const center=new DOMPoint(node.cx.baseVal.value,node.cy.baseVal.value).matrixTransform(matrix);
      if(!pairs.has(key)) pairs.set(key,[]);
      pairs.get(key).push({id:node.id,x:center.x,y:center.y,r:node.r.baseVal.value*scale,angle:Math.atan2(b,a)});
    }
    for(const pair of pairs.values()){
      if(pair.length!==2) return null;
      const [first,second]=pair;
      if(first.id===second.id || Math.abs(Math.hypot(first.x-second.x,first.y-second.y)-first.r-second.r)>2) return null;
    }
    return pairs;
  }
  function rolled(before,after){
    if(!before || !after || before.size!==after.size) return false;
    for(const [key,pair] of before){
      const current=after.get(key);
      if(!current) return false;
      const arcs=pair.map(start=>{
        const end=current.find(item=>item.id===start.id);
        if(!end || Math.hypot(start.x-end.x,start.y-end.y)>1 || Math.abs(end.r-start.r)>1) return NaN;
        // 单步小于半圈，跨越正负 π 时取最短有向角差。
        const delta=end.angle-start.angle;
        return start.r*Math.atan2(Math.sin(delta),Math.cos(delta));
      });
      if(!(arcs[0]*arcs[1]<0) || Math.abs(arcs[0]+arcs[1])>.03*Math.max(...arcs.map(Math.abs))) return false;
    }
    return true;
  }
  function tangent(){
    // 错挂在图层上的声明不能静默跳过节圆检查。
    const nodes=Array.from(document.querySelectorAll('[data-roll]'));
    if(nodes.some(node=>node.localName!=='circle')) return false;
    const roots=new Set(nodes.map(node=>node.ownerSVGElement));
    for(const root of roots){
      if(!root || !rolling(root)) return false;
    }
    return true;
  }
  function inspect(){
    if(!tangent()) return -17;
    if(!balanced()) return -16;
    if(separated()) return -14;
    for(const node of document.querySelectorAll('output,[data-equation]')){
      if(visible(node) && incorrect(node.innerText ?? node.textContent)) return -10;
    }
    for(const svg of document.querySelectorAll('svg')){
      if(visible(svg) && !svg.ownerSVGElement && labelProblem(svg)) return -8;
    }
    return 0;
  }

  // 仅校验明确承诺即时更新的目标。忽略控件焦点、内部状态等无关变化。
  function snapshot(id) {
    const target=document.getElementById(id);
    if(!target || !visible(target)) return null;
    const parts=[target.innerText ?? target.textContent];
    for(const node of target.querySelectorAll('path,rect,circle,ellipse,line,polyline,polygon,g,text')){
      if(parts.length>128) break;
      parts.push(node.getAttribute('transform'),node.getAttribute('fill'),node.getAttribute('stroke'),
        node.getAttribute('d'),node.getAttribute('points'),node.getAttribute('r'));
      const box=node.getBoundingClientRect();
      parts.push(box.x,box.y,box.width,box.height);
    }
    return JSON.stringify(parts);
  }
  // 同步取样只比较绘图原语，排除文字回显、节点 ID 和重建 DOM 带来的假变化。
  function drawing(root){
    if(typeof root==='string'){
      const id=root;
      root=document.getElementById(id);
      // plot 是单主图的约定别名。多图或其他拼错的引用必须报错，不能拿无关变化充数。
      if(!root && id==='plot'){
        const charts=document.querySelectorAll('.stage > svg');
        if(charts.length===1) root=charts[0];
      }
    }
    if(!root || !root.matches('svg,g') || !visible(root)) return null;
    const shapes=[];
    for(const node of root.querySelectorAll('path,rect,circle,ellipse,line,polygon,polyline,use')){
      if(node.closest('defs,clipPath,mask,marker,symbol,[data-caption]')) continue;
      const style=getComputedStyle(node);
      if(style.visibility!=='visible' || style.display==='none' ||
         (style.fill==='none' && style.stroke==='none')) continue;
      const box=node.getBoundingClientRect();
      if(!box.width && !box.height) continue;
      let opacity=1;
      for(let parent=node;parent && parent!==root;parent=parent.parentElement){
        opacity*=Number(getComputedStyle(parent).opacity);
      }
      if(!opacity) continue;
      // 只比较同步图形状态，不比较页面布局引起的屏幕位移。
      const local=node.getCTM();
      if(!local) continue;
      shapes.push([node.localName,local.a,local.b,local.c,local.d,local.e,local.f,
        style.fill,style.stroke,style.strokeWidth,style.strokeDashoffset,style.fillOpacity,style.strokeOpacity,opacity,
        ...['x','y','width','height','cx','cy','r','rx','ry','x1','y1','x2','y2','d','points'].map(key=>node.getAttribute(key))]);
      if(shapes.length>=256) break;
    }
    return shapes.length ? JSON.stringify(shapes) : null;
  }
  return {inspect,drawing,snapshot,separated,balanced,rolling,rolled,tangent};
}
