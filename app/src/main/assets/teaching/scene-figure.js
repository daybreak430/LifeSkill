// 在隔离子页面内运行。每个图独立管理材质与标注，不修改应用或其他场景的节点。
let figureSequence=0;
function figure(root){
  if(!(root instanceof SVGSVGElement)) throw new TypeError('figure requires SVG');
  const prefix='scene-paint-'+(++figureSequence)+'-';
  const tones={
    teal:['#79dac4','#1e9c88','#08645e'],
    amber:['#ffdb89','#ee9b37','#b46120'],
    blue:['#8ecbff','#498bd8','#244d9d'],
    violet:['#d2bcff','#9572dc','#5b43a5']
  };
  const occupied=[];
  root.setAttribute('data-figure','');
  function clear(){
    root.replaceChildren();
    occupied.length=0;
  }
  function add(tag,attrs,text){
    const node=svg(tag,attrs,text);
    root.append(node);
    return node;
  }
  function paint(tone){
    if(!Object.prototype.hasOwnProperty.call(tones,tone)) tone='teal';
    const id=prefix+tone;
    if(!root.querySelector('#'+id)){
      const defs=root.querySelector('defs')||add('defs');
      const gradient=svg('linearGradient',{id,x1:'20%',y1:'0%',x2:'75%',y2:'100%'});
      tones[tone].forEach((color,index)=>{
        gradient.append(svg('stop',{offset:[0,.55,1][index],'stop-color':color}));
      });
      defs.append(gradient);
    }
    return 'url(#'+id+')';
  }
  function label(x,y,value){
    const box=root.viewBox.baseVal;
    const width=box.width||340,height=box.height||260;
    const group=add('g',{'pointer-events':'none'});
    const caption=svg('text',{'font-size':15,'font-weight':600,'text-anchor':'middle',
      fill:'var(--ink)',y:5},value);
    group.append(caption);
    // 测量真实字宽。候选位置优先靠近锚点，避免遮住其他标注和自身指向的位置。
    const w=Math.ceil(caption.getComputedTextLength())+16,h=26;
    const obstacles=Array.from(root.children).filter(node=>['circle','ellipse','rect'].includes(node.localName))
      .slice(0,32).map(node=>node.getBBox()).filter(rect=>rect.width*rect.height<width*height*.2);
    const clamp=(n,min,max)=>Math.max(min,Math.min(n,max));
    let best;
    for(const radius of [24,54,84]){
      for(const [dx,dy] of [[0,-1],[1,0],[-1,0],[0,1],[1,-1],[-1,-1],[1,1],[-1,1]]){
        const cx=clamp(x+dx*(radius+w/2),box.x+w/2+4,box.x+width-w/2-4);
        const cy=clamp(y+dy*(radius+h/2),box.y+h/2+4,box.y+height-h/2-4);
        const overlaps=occupied.filter(other=>Math.abs(cx-other.cx)<(w+other.w)/2+4 && Math.abs(cy-other.cy)<h+4);
        const covers=Math.abs(x-cx)<w/2+5 && Math.abs(y-cy)<h/2+5;
        const hides=obstacles.some(rect=>rect.x<cx+w/2 && rect.x+rect.width>cx-w/2 &&
          rect.y<cy+h/2 && rect.y+rect.height>cy-h/2);
        const cost=overlaps.length*10000+(covers?1000:0)+(hides?150:0)+Math.hypot(x-cx,y-cy);
        if(!best||cost<best.cost) best={cx,cy,w,cost};
      }
    }
    occupied.push(best);
    const {cx,cy}=best;
    group.setAttribute('transform','translate('+cx+' '+cy+')');
    group.prepend(svg('line',{x1:x-cx,y1:y-cy,x2:0,y2:0,stroke:'var(--muted)','stroke-width':1.2}),
      svg('rect',{x:-w/2,y:-h/2,width:w,height:h,rx:8,fill:'var(--paper)',stroke:'var(--line)'}));
    return group;
  }
  return Object.freeze({add,clear,paint,label});
}

// 仅整理新版主图中直接绘制的单行文字。保留刻度坐标和数据比例，不改嵌套图层、旋转文字及作者指定的偏移。
function installFigureLayout(){
  const original=new WeakMap();
  function fit(root){
    const view=root.viewBox.baseVal;
    if(!view.width || !view.height || !root.clientWidth) return;
    if(!original.has(root)) original.set(root,{x:view.x,y:view.y,w:view.width,h:view.height});
    const {x,y,w,h}=original.get(root);
    const labels=Array.from(root.children).filter(node=>node.localName==='text' &&
      !node.children.length && !node.hasAttribute('transform') && node.textContent.trim()).slice(0,48);
    const marks=[],titles=[];
    for(const node of labels){
      const rect=node.getBBox();
      if(!rect.width || !rect.height) continue;
      if(/^[+−-]?[\d,.]+%?$/.test(node.textContent.trim())) marks.push(rect);
      else if(!node.hasAttribute('dy')) titles.push({node,rect});
    }
    // 仅在边缘且与数字实质重叠时，将标题向图外移一行，轴上的数值不动。
    for(const {node,rect} of titles){
      const middle=rect.y+rect.height/2;
      if(middle>y+h*.2 && middle<y+h*.8) continue;
      if(marks.some(r=>r.x<rect.x+rect.width && rect.x<r.x+r.width &&
          Math.min(r.y+r.height,rect.y+rect.height)-Math.max(r.y,rect.y)>r.height*.45)){
        node.setAttribute('dy',String((middle>y+h/2?1:-1)*(rect.height+5)));
      }
    }
    // 只向外扩展，不随动画逐帧缩放。限制最大扩展，异常坐标仍交给预检处理。
    const content=root.getBBox();
    if(!content.width || !content.height) return;
    const left=Math.min(view.x,content.x-5),top=Math.min(view.y,content.y-5);
    const right=Math.max(view.x+view.width,content.x+content.width+5);
    const bottom=Math.max(view.y+view.height,content.y+content.height+5);
    if(right-left>w*1.3 || bottom-top>h*1.3) return;
    if(right-left>view.width+.5 || bottom-top>view.height+.5)
      root.setAttribute('viewBox',[left,top,right-left,bottom-top].join(' '));
  }
  const layout=()=>document.querySelectorAll('[data-scene="studio"] .stage > svg[viewBox]').forEach(fit);
  let pending=false;
  function schedule(){
    if(pending) return;
    pending=true;
    setTimeout(()=>{pending=false;layout();},0);
  }
  addEventListener('DOMContentLoaded',layout);
  for(const event of ['input','change','click','pointerup']) document.addEventListener(event,schedule,true);
}
installFigureLayout();
