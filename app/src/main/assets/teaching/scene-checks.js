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

  function inspect(){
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
  return {inspect,snapshot};
}
