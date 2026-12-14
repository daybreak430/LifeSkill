// 统一管理相机与手势，生成代码只负责知识对象及其变化。
window.createSceneSpace = function(canvas,{distance=10}={}){
  const scene=new THREE.Scene(), camera=new THREE.PerspectiveCamera(45,1,.05,2000);
  let renderer;
  try {
    renderer=new THREE.WebGLRenderer({canvas,alpha:true,antialias:true});
  } catch(error) {
    parent.postMessage(-12,'*');
    throw error;
  }
  renderer.setPixelRatio(Math.min(devicePixelRatio,1.5));
  const sun=new THREE.DirectionalLight(0xffffff,2);
  sun.position.set(4,8,5);
  scene.add(sun,new THREE.HemisphereLight(0xffffff,0x8899bb,1.6));
  const initialDistance=distance;
  let overview=distance;
  const target=new THREE.Vector3(), center=target.clone(), pointers=new Map();
  let radius=distance, yaw=0, pitch=.45, frame, tap, moved=false, last=0, timer;
  function pose(){
    camera.position.setFromSphericalCoords(radius,Math.PI/2-pitch,yaw).add(center);
    camera.lookAt(center);
    camera.updateMatrixWorld();
  }
  function resize(){
    const w=canvas.clientWidth||300, h=canvas.clientHeight||280;
    camera.aspect=w/h;
    camera.updateProjectionMatrix();
    renderer.setSize(w,h,false);
  }
  canvas.style.touchAction='none';
  canvas.setAttribute('data-drag','');
  const observer=new ResizeObserver(resize);
  observer.observe(canvas);
  resize();
  pose();
  const span=()=>{
    const [a,b]=pointers.values();
    return Math.max(1,Math.hypot(a.clientX-b.clientX,a.clientY-b.clientY));
  };
  canvas.addEventListener('pointerdown',event=>{
    moved=pointers.size>0;
    pointers.set(event.pointerId,event);
    canvas.setPointerCapture(event.pointerId);
  });
  canvas.addEventListener('pointermove',event=>{
    const prev=pointers.get(event.pointerId);
    if(!prev) return;
    const dx=event.clientX-prev.clientX, dy=event.clientY-prev.clientY;
    if(!moved && Math.hypot(dx,dy)<4) return;
    moved=true;
    const old=pointers.size===2 && span();
    pointers.set(event.pointerId,event);
    if(old) distance=Math.max(.3,Math.min(500,distance*old/span()));
    else if(pointers.size===1){
      yaw-=dx*.009;
      pitch=Math.max(-1.54,Math.min(1.54,pitch+dy*.009));
    }
  });
  canvas.addEventListener('pointerup',event=>{
    if(!pointers.delete(event.pointerId)||moved||!tap) return;
    const box=canvas.getBoundingClientRect(), ray=new THREE.Raycaster();
    ray.setFromCamera({x:2*(event.clientX-box.left)/box.width-1,y:1-2*(event.clientY-box.top)/box.height},camera);
    tap(ray);
  });
  for(const type of ['pointercancel','lostpointercapture'])
    canvas.addEventListener(type,event=>pointers.delete(event.pointerId));
  function draw(now){
    const dt=last?Math.max(0,Math.min(.08,(now-last)/1000)):0;
    last=now;
    const blend=1-Math.exp(-9*dt);
    center.lerp(target,blend);
    radius+=(distance-radius)*blend;
    pose();
    frame?.(dt);
    renderer.render(scene,camera);
    timer=requestAnimationFrame(draw);
  }
  // 离屏 WebView 可能暂停动画帧，先主动绘制一次。
  queueMicrotask(()=>{
    // 从相机坐标反推首屏取景距离。只采样实体，忽略背景星点、网格辅助线和用户后续缩放。
    if(target.lengthSq()===0 && distance===initialDistance){
      scene.updateMatrixWorld();
      const point=new THREE.Vector3(), tangent=Math.tan(camera.fov*Math.PI/360);
      scene.traverseVisible(object=>{
        const positions=object.geometry?.attributes?.position;
        if(!object.isMesh || !positions) return;
        const stride=Math.max(1,Math.ceil(positions.count/512));
        for(let i=0;i<positions.count;i+=stride){
          point.fromBufferAttribute(positions,i).applyMatrix4(object.matrixWorld).applyMatrix4(camera.matrixWorldInverse);
          const extent=Math.max(Math.abs(point.x)/camera.aspect,Math.abs(point.y));
          const needed=radius+point.z+extent*1.08/tangent;
          if(Number.isFinite(needed)) overview=Math.max(overview,needed);
        }
      });
      radius=distance=overview;
    }
    draw(performance.now());
  });
  addEventListener('pagehide',()=>{
    cancelAnimationFrame(timer);
    observer.disconnect();
    renderer.dispose();
    renderer.forceContextLoss();
  },{once:true});
  // 在世界坐标中求三角形与水平面的交线，兼容有索引和无索引的倾斜曲面。
  const overlays=new WeakMap();
  function contours(mesh,interval=.25){
    if(!(interval>0 && Number.isFinite(interval))) throw new RangeError('interval');
    const geometry=mesh.geometry, positions=geometry.attributes.position;
    const count=geometry.index?.count??positions.count;
    mesh.updateWorldMatrix(true,false);
    const vertices=[new THREE.Vector3(),new THREE.Vector3(),new THREE.Vector3()];
    const lines=[];
    // 限制高密网格和过细间距的开销，避免移动端长时间阻塞。
    for(let i=0;i+2<Math.min(count,150000) && lines.length<180000;i+=3){
      vertices.forEach((v,j)=>v.fromBufferAttribute(positions,geometry.index?geometry.index.getX(i+j):i+j)
        .applyMatrix4(mesh.matrixWorld));
      const [a,b,c]=vertices;
      const low=Math.min(a.y,b.y,c.y), high=Math.max(a.y,b.y,c.y);
      const base=Math.floor(low/interval);
      for(let level=1;level<=32;level++){
        const height=(base+level)*interval;
        if(height>high) break;
        for(let j=0;j<3;j++){
          const from=vertices[j], to=vertices[(j+1)%3];
          if((from.y<height)===(to.y<height)) continue;
          const t=(height-from.y)/(to.y-from.y);
          lines.push(from.x+(to.x-from.x)*t,height+.005,from.z+(to.z-from.z)*t);
        }
      }
    }
    let overlay=overlays.get(mesh);
    if(!overlay){
      overlay=new THREE.LineSegments(new THREE.BufferGeometry(),
        new THREE.LineBasicMaterial({color:0x133a38,opacity:.65,transparent:true}));
      overlays.set(mesh,overlay);
      mesh.add(overlay);
    }
    overlay.geometry.dispose();
    overlay.geometry=new THREE.BufferGeometry();
    overlay.geometry.setAttribute('position',new THREE.Float32BufferAttribute(lines,3));
    overlay.geometry.applyMatrix4(mesh.matrixWorld.clone().invert());
    return overlay;
  }
  return {scene,camera,renderer,contours,onTap(fn){tap=fn},onFrame(fn){frame=fn},
    focus(x,y,z,next=distance){target.set(x,y,z);
      distance=target.lengthSq()===0 && next===initialDistance?overview:next}};
};
