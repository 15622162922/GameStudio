const el = id => document.getElementById(id);
const revisions = new Map();
let framegen = {}, upscale = {}, recorder = {}, rgb = {};
let active = true, generation = 0, unsub = [];
function focusables(){return [...document.querySelectorAll('button:not(:disabled),input:not(:disabled)')].filter(e=>e.getClientRects().length>0);}
function focusAt(n){const all=focusables();all[Math.max(0,Math.min(all.length-1,n))]?.focus();}
const footer=document.querySelector('footer');
const regularHints=footer.innerHTML;
let adjusting=null, pauseRepeat=false;
function finish(){
  if(adjusting)adjusting.classList.remove('adjusting');
  adjusting=null;
  pauseRepeat=true;
  footer.innerHTML=regularHints;
}
function move(current,dir){
  const a=current.getBoundingClientRect();
  const horizontal=dir==='left'||dir==='right';
  const sign=dir==='left'||dir==='up'?-1:1;
  const centre=(r,x)=>x?r.left+r.width/2:r.top+r.height/2;
  const tile=current.closest('.tile,.generation,.rows');
  let best=null,score=Infinity;
  for(const el of focusables()){
    const b=el.getBoundingClientRect();
    const along=sign*(centre(b,horizontal)-centre(a,horizontal));
    if(along<6)continue;
    const offset=Math.abs(centre(b,!horizontal)-centre(a,!horizontal));
    if(horizontal&&Math.min(a.bottom,b.bottom)<Math.max(a.top,b.top))continue;
    const same=tile&&tile.contains(el);
    const col=current.closest('.tile'),other=el.closest('.tile');
    if(!horizontal&&col&&other&&col!==other&&
       Math.min(col.getBoundingClientRect().right,other.getBoundingClientRect().right)<=
       Math.max(col.getBoundingClientRect().left,other.getBoundingClientRect().left))continue;
    const distance=(same?0:10000)+along+offset*.5;
    if(distance<score){best=el;score=distance;}
  }
  best?.focus();
}
document.addEventListener('pointerdown',finish,true);
window.addEventListener('blur',finish);
document.addEventListener('focusin',e=>{
  if(adjusting&&adjusting!==e.target)finish();
  if(!adjusting)footer.querySelector('span:nth-child(2)').innerHTML=
     e.target.tagName==='INPUT'?'<kbd>A</kbd> 调节':'<kbd>A</kbd> 确认';
});
OdinInput.subscribe(e=>{
  if(e.action!=='down')return;
  const current=document.activeElement;
  const direction=['up','down','left','right'].includes(e.key);
  if(e.repeat&&(!direction||pauseRepeat))return;
  if(direction)pauseRepeat=false;
  if(adjusting&&adjusting!==current)finish();
  if(e.key==='B'){
    if(adjusting){finish();return;}
    if(current!==el('close')){el('close').focus();return;}
    OdinInput.close();return;
  }
  if(e.key==='A'){
    if(adjusting){finish();return;}
    if(current?.tagName==='INPUT'){
      adjusting=current;pauseRepeat=true;
      current.classList.add('adjusting');
      footer.innerHTML='<span>◀ ▶ 调值</span><span>A / B 完成</span><span>L1 / R1 切换</span>';
    }else current?.click();
    return;
  }
  if(adjusting&&direction){
    const step=e.key==='right'?5:e.key==='left'?-5:0;
    const next=Math.max(+current.min,Math.min(+current.max,+current.value+step));
    if(next!==+current.value){current.value=next;current.dispatchEvent(new Event('input'));}
    return;
  }
  if(['L1','R1'].includes(e.key)){
    finish();
    const all=focusables(),i=Math.max(0,all.indexOf(current));
    focusAt((i+(e.key==='R1'?1:-1)+all.length)%all.length);
  }else if(direction)move(current,e.key);
});
el('close').onclick=()=>OdinInput.close();
function error(e){el('status').textContent=e.message||String(e);}
window.addEventListener('error',e=>error(e));

function render(key,s){
  // A subscription push can arrive before an older getSnapshot/subscribe reply.
  if(s.revision!=null && s.revision<(revisions.get(key)??-1))return;
  revisions.set(key,s.revision??0);
  const v=s.value;
  if(key==='framegen'||key==='upscale'){
    const section=el(key==='framegen'?'fgState':'upState').closest('.generation');
    const hidden=s.availability==='notInstalled'||s.availability==='disabled';
    section.style.display=hidden?'none':'';
    if(hidden && adjusting && section.contains(adjusting))finish();
  }
  if(['brightness','volume','battery'].includes(key)){
    el(key+'Value').textContent=v==null?'—':v+'%';
    if(el(key)){el(key).value=v;el(key).disabled=s.availability!=='ready';}
  }
  if(key==='rgb'){rgb=v||{};el('rgbToggle').textContent='灯环 · '+(v?.effect||'未连接');el('rgbToggle').disabled=s.availability!=='ready';el('rgbToggle').style.color=v?.leftEnabled?v.left:'';}
  if(key==='recorder'){recorder=v||{};el('recordToggle').textContent=v?.recording?'停止录制 '+Math.floor(v.elapsedSec/60).toString().padStart(2,'0')+':'+(v.elapsedSec%60).toString().padStart(2,'0'):v?.state==='awaiting_consent'?'取消录制':'屏幕录制';el('recordToggle').title=v?.statusText||'';}
  if(key==='temperature')el('temperatureValue').textContent=s.availability==='ready'?Number(v).toFixed(1)+'°C':'—';
  if(key==='fan'){
    el('fanValue').textContent=s.availability==='ready'?v.mode:'未连接';
    for(const id of ['fanFactory','fanManual'])el(id).disabled=s.availability!=='ready';
  }
  if(key==='hud')el('hudValue').textContent=s.availability==='permissionRequired'?'需无障碍权限':
    v?.error?'不可用':v?.running?'运行中':v?.preset&&v.preset!=='关闭'?'启动中':'已关闭';
  if(key==='upscale'){upscale=v||{};el('upState').textContent=v?.status||'未启用';el('upToggle').textContent=v?.enabled?'停止':'开启 '+(v?.algorithm||'SGSR');el('upAlgorithm').textContent=v?.algorithm||'SGSR';el('upQuality').textContent=v?.quality||'均衡';el('upSharpen').value=v?.sharpen??35;}
  if(key==='framegen'){
    framegen=v||{};
    const usable=s.availability==='ready';
    for(const id of ['fgToggle','fgBackend','fgMultiplier'])el(id).disabled=!usable;
    if(!usable){
      el('fgState').textContent=s.availability==='notInstalled'?'请导入画面强化包':'插件未启用';
      el('fgToggle').textContent='开启';
      return;
    }
    const fps = value => Number.isFinite(value) && value >= 0 ? Math.round(value) : '—';
    const rates = v?.running && !v.paused ? ` · ${fps(v.sourceFps)} → ${fps(v.outputFps)} FPS` : '';
    el('fgState').textContent=(v?.status||'未启用')+rates;
    el('fgToggle').textContent=v?.enabled?'停止':'开启';el('fgBackend').textContent=v?.backend||'WFG';el('fgMultiplier').textContent='×'+(v?.multiplier||2);
  }
  if(key==='channel')el('channelState').textContent=v?.message||'辅助未连接';
}
async function connect(){
  const epoch=++generation;
  unsub.forEach(f=>f());unsub=[];
  for(const key of ['brightness','volume','battery','temperature','fan','hud','channel','framegen','upscale','recorder','rgb']){
    const cancel=await OdinBus.subscribe('official.core/'+key,s=>{if(active&&epoch===generation)render(key,s);});
    if(!active||epoch!==generation){cancel();return;}
    unsub.push(cancel);
  }
  const items=await OdinBus.listContributions(),buttons=[];
  for(const item of items.filter(i=>i.pluginId!=='official.core' && i.defaultVisible!==false)){
    const d=await OdinBus.getDescriptor(item.pluginId),c=d.controls.find(c=>c.controlId===item.controlId);
    const b=document.createElement('button');b.textContent=c?.label||item.itemId;
    b.onclick=()=>OdinBus.executeContribution(item.pluginId,item.itemId).then(()=>el('status').textContent='已应用').catch(error);
    buttons.push(b);
  }
  if(!active||epoch!==generation)return;
  el('contributions').replaceChildren(el('recordToggle'),...buttons);
  if(document.activeElement===document.body)focusAt(1);
  await OdinPlugin.ready();
}
for(const key of ['brightness','volume'])el(key).oninput=e=>OdinBus.invoke('official.core/'+key,'set',{value:+e.target.value}).catch(error);
async function apply(cap,args){
  try{
    el('status').textContent='应用中';
    await OdinBus.invoke('official.core/'+cap,'set',args);
    render(cap,await OdinBus.getSnapshot('official.core/'+cap));
    el('status').textContent='已回读';
  }catch(e){error(e);}
}
el('fanFactory').onclick=()=>apply('fan',{mode:'原厂'});
el('fanManual').onclick=()=>apply('fan',{mode:'手动',manualPercent:35});
el('hudOn').onclick=()=>apply('hud',{preset:'标准',metrics:[0,1,6,10]});
el('hudOff').onclick=()=>apply('hud',{preset:'关闭'});
OdinInput.onVisibility(v=>{
  finish();active=v;
  if(v)connect().catch(error);
  else{generation++;unsub.forEach(f=>f());unsub=[];}
});
window.odinStartup=connect().catch(error);

async function fgAction(op,args={}){try{await OdinBus.invoke('official.core/framegen',op,args);render('framegen',await OdinBus.getSnapshot('official.core/framegen'));}catch(e){error(e);}}
el('fgToggle').onclick=()=>fgAction(framegen.enabled?'stop':'start');
el('fgBackend').onclick=()=>fgAction('configure',{backend:framegen.backend==='LSFG'?'WFG':'LSFG'});
el('fgMultiplier').onclick=()=>fgAction('configure',{multiplier:framegen.multiplier===4?2:4});

async function upAction(op,args={}){try{await OdinBus.invoke('official.core/upscale',op,args);render('upscale',await OdinBus.getSnapshot('official.core/upscale'));}catch(e){error(e);}}
el('upToggle').onclick=()=>upAction(upscale.enabled?'stop':'start');
el('upAlgorithm').onclick=()=>upAction('configure',{algorithm:upscale.algorithm==='FSR'?'SGSR':'FSR'});
el('upQuality').onclick=()=>upAction('configure',{quality:['性能','均衡','画质'][(['性能','均衡','画质'].indexOf(upscale.quality)+1)%3]});
el('upSharpen').oninput=e=>upAction('configure',{sharpen:+e.target.value});

el('recordToggle').onclick=()=>OdinBus.invoke('official.core/recorder','toggle',{}).catch(error);

el('rgbToggle').onclick=()=>apply('rgb',{effect:rgb.effect==='关闭'?'常亮':'关闭'});
