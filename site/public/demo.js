// "Try the table": cast Swords to Plowshares on Griselbrand, the way the game's table does it.
// The aiming arrow, the stack line, the card ghosts and the life ticker are ports of the game's own
// bridge/web/app/table/arrows.js and anim.js (Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later), cut down to one source and one target.
(()=>{
'use strict'
const root=document.querySelector('#demo-board')
if(!root)return
const $=q=>root.querySelector(q)
const section=root.closest('.taste'),svg=$('.tw-arrows'),fx=$('.tw-fx'),persist=$('.pd-persist'),live=$('.tw-live')
const source=$('[data-source]'),target=$('[data-target]'),stack=$('[data-stack]'),sitem=$('[data-sitem]'),sitemCard=$('[data-sitem-card]')
const next=document.querySelector('#demo-next'),reset=document.querySelector('#demo-reset')
const prompt=$('[data-prompt]'),why=$('[data-why]'),what=$('[data-what]'),ptext=$('[data-ptext]')
const oppLife=$('[data-opp-life]'),oppStatus=$('[data-opp-status]'),oppExile=$('[data-opp-exile]'),opp=$('[data-opp]')
const myHand=$('[data-my-hand]'),myGrave=$('[data-my-grave]'),pile=$('[data-plains-pile]'),pileN=$('[data-plains-count]'),tapped=$('[data-plains-tapped]')
const log=section.querySelector('[data-log]')
const motion=matchMedia('(prefers-reduced-motion: reduce)'),calm=()=>motion.matches
const NS='http://www.w3.org/2000/svg'
let state='idle',aim=null,started=0,timers=[]
const later=(fn,ms)=>timers.push(setTimeout(fn,calm()?Math.min(ms,120):ms))

function emit(event,sound,step){window.dispatchEvent(new CustomEvent('demo-event',{detail:{event,step,seconds:started?Math.round((Date.now()-started)/1000):0,sound}}))}

// ---------------------------------------------------------------- arrows.js (curve, head, arrowSvg, drawAim)
const rootRect=()=>root.getBoundingClientRect()
function center(e,R){
 if(!e)return null
 const r=e.getBoundingClientRect()
 if(!r.width&&!r.height)return null
 return {x:r.left-R.left+r.width/2,y:r.top-R.top+r.height/2,r}
}
function curve(a,b,bend=.22,shortenEnd=0,maxK=160){
 const dx=b.x-a.x,dy=b.y-a.y,len=Math.hypot(dx,dy)||1
 let nx=-dy/len,ny=dx/len
 const R=rootRect(),mx=(a.x+b.x)/2,steep=Math.abs(dy)>Math.abs(dx)
 if(steep?nx*(R.width/2-mx)<0:ny>0){nx=-nx;ny=-ny}
 const k=Math.min(maxK,len*bend)
 const cx=(a.x+b.x)/2+nx*k,cy=(a.y+b.y)/2+ny*k
 const tx=b.x-cx,ty=b.y-cy,tl=Math.hypot(tx,ty)||1
 const ex=b.x-tx/tl*shortenEnd,ey=b.y-ty/tl*shortenEnd
 return {d:`M${a.x.toFixed(1)},${a.y.toFixed(1)} Q${cx.toFixed(1)},${cy.toFixed(1)} ${ex.toFixed(1)},${ey.toFixed(1)}`,ex,ey,ang:Math.atan2(ty,tx),cx,cy}
}
function head(x,y,ang,size=13){
 const p=(dx,dy)=>{const c=Math.cos(ang),s=Math.sin(ang);return `${(x+dx*c-dy*s).toFixed(1)},${(y+dx*s+dy*c).toFixed(1)}`}
 return `<path class="tw-ahead" d="M${p(size*.55,0)} L${p(-size*.7,size*.62)} L${p(-size*.32,0)} L${p(-size*.7,-size*.62)} Z"/>`
}
function arrowSvg(a,b,kind,opts={}){
 const short=opts.short??10,calmLine=kind==='stack'
 const c=curve(a,b,opts.bend??(calmLine?.14:.22),short,calmLine?90:160)
 return `<g class="tw-arrow tw-arrow-${kind}"><path class="tw-ashadow" d="${c.d}"/><path class="tw-aline" d="${c.d}"/>`
  +(calmLine?`<path class="tw-aflow" d="${c.d}"/><circle class="tw-aorigin-s" cx="${a.x.toFixed(1)}" cy="${a.y.toFixed(1)}" r="3.5"/>`:'')
  +head(c.ex,c.ey,c.ang,opts.size??(calmLine?11:13))+'</g>'
}
// the marching dashes keep their phase while the pointer moves (the game's sync(): periods match the CSS)
function sync(g){
 const t=document.timeline?.currentTime??performance.now()
 for(const p of g.querySelectorAll('.tw-aflow'))p.style.animationDelay=`${-(t%2200).toFixed(0)}ms`
 for(const p of g.querySelectorAll('.tw-aline'))p.style.animationDelay=`${-(t%600).toFixed(0)}ms`
}
function drawAim(){
 if(!aim){live.innerHTML='';return}
 const R=rootRect(),a=center(source,R)
 if(!a)return
 // before any pointer move (a tap, a key): the free end starts part of the way toward the target, so the arrow reads at once
 if(aim.x==null){const t=center(target,R);if(t){aim.x=a.x+(t.x-a.x)*.5+28;aim.y=a.y+(t.y-a.y)*.5}else{aim.x=a.x;aim.y=a.y-60}}
 const snapC=aim.snap&&center(target,R)
 const b=snapC||{x:aim.x,y:aim.y}
 let html=''
 if(Math.hypot(b.x-a.x,b.y-a.y)>16)html+=arrowSvg(a,b,snapC?'aim tw-snapped':'aim',{short:snapC?14:0,size:18,bend:.28})
 html+=`<circle class="tw-aorigin" cx="${a.x.toFixed(1)}" cy="${a.y.toFixed(1)}" r="7"/>`
 live.innerHTML=html;sync(live)
}
function drawStackLine(){
 if(state!=='stack'){persist.innerHTML='';return}
 const R=rootRect(),a=center(sitemCard,R),b=center(target,R)
 if(!a||!b)return
 persist.innerHTML=arrowSvg(a,b,'stack');sync(persist)
}
function redraw(){drawAim();drawStackLine()}
function setSnap(on){
 if(!aim||aim.snap===on)return
 aim.snap=on;target.classList.toggle('tw-snap',on)
}

// ---------------------------------------------------------------- anim.js (ghost, floatText, ticker)
function rel(r){const R=rootRect();return {left:r.left-R.left,top:r.top-R.top,width:r.width,height:r.height,cx:r.left-R.left+r.width/2,cy:r.top-R.top+r.height/2}}
function ghost(e,to,d=380){
 const from=e.getBoundingClientRect(),g=e.cloneNode(true)
 g.className='tw-card tw-has-img tw-ghost';g.removeAttribute('role');g.removeAttribute('tabindex');g.removeAttribute('aria-label')
 g.querySelectorAll('img').forEach(i=>{i.loading='eager';i.alt=''})
 const f=rel(from)
 Object.assign(g.style,{left:f.left+'px',top:f.top+'px',width:f.width+'px',height:f.height+'px'})
 g.style.setProperty('--cw',getComputedStyle(e).getPropertyValue('--cw'))
 fx.append(g)
 let frames
 if(to&&!calm()){
  const t=rel(to.getBoundingClientRect()),dx=t.cx-f.cx,dy=t.cy-f.cy
  frames=[{translate:'0 0',scale:'1',opacity:1},{translate:`${dx*.5}px ${dy*.5-30}px`,scale:'.8',opacity:1,offset:.55},{translate:`${dx}px ${dy}px`,scale:'.25',opacity:0}]
 }else frames=[{opacity:1,scale:'1'},{opacity:0,scale:calm()?'1':'.85',translate:calm()?'0 0':'0 14px'}]
 g.animate(frames,{duration:calm()?300:d,easing:'cubic-bezier(.4,0,.6,1)',fill:'forwards'})
 setTimeout(()=>g.remove(),(calm()?300:d)+60)
}
function floatText(el,text){
 const r=rel(el.getBoundingClientRect()),f=document.createElement('div')
 f.className='tw-float tw-float-heal';f.textContent=text;f.style.left=r.cx+'px';f.style.top=r.cy+'px'
 fx.append(f)
 f.animate(calm()?[{opacity:0},{opacity:1,offset:.15},{opacity:1,offset:.75},{opacity:0}]
  :[{opacity:0,translate:'-50% -30%',scale:'.6'},{opacity:1,translate:'-50% -90%',scale:'1.15',offset:.15},{opacity:1,translate:'-50% -110%',scale:'1',offset:.75},{opacity:0,translate:'-50% -150%',scale:'1'}],
  {duration:1000,easing:'ease-out',fill:'forwards'})
 setTimeout(()=>f.remove(),1050)
}
function ticker(node,from,to){
 node.classList.remove('tw-up');void node.offsetWidth;node.classList.add('tw-up')
 if(calm()){node.textContent=to;return}
 const t0=performance.now(),d=Math.min(500,300+Math.abs(to-from)*15)
 const step=t=>{if(state!=='done')return;const k=Math.min(1,(t-t0)/d);node.textContent=Math.round(from+(to-from)*(1-Math.pow(1-k,3)));if(k<1)requestAnimationFrame(step)}
 requestAnimationFrame(step)
}
function count(chip,n){chip.querySelector('span').textContent=n;chip.classList.toggle('tw-zero',!n)}
function bump(chip){chip.classList.add('pd-bump');later(()=>chip.classList.remove('pd-bump'),700)}

// ---------------------------------------------------------------- the dock (decide.js wording)
function dock(kind,tag,whatHtml,text,primary,secondary){
 prompt.classList.toggle('tw-aim-prompt',kind==='aim');prompt.classList.toggle('pd-good',kind==='good')
 why.textContent=tag;what.innerHTML=whatHtml;ptext.textContent=text
 next.textContent=primary
 reset.innerHTML=secondary||'Reset';reset.disabled=!secondary&&state==='idle'
}
function addLog(text,cls){const li=document.createElement('li');li.className=cls;li.textContent=text;log.append(li)}

// ---------------------------------------------------------------- the play
function paint(){
 root.dataset.state=state
 source.classList.toggle('tw-playable',state==='idle')
 source.classList.toggle('tw-selected',state==='aim')
 target.classList.toggle('tw-choosable',state==='aim')
 if(state==='aim'){target.setAttribute('role','button');target.tabIndex=0;target.setAttribute('aria-label','Griselbrand, 7/7. Target it')}
 else{target.setAttribute('role','img');target.removeAttribute('tabindex');target.setAttribute('aria-label','Griselbrand, 7/7 legendary creature');target.classList.remove('tw-snap')}
 root.classList.toggle('tw-aiming',state==='aim')
 redraw()
}
function cast(){
 if(state!=='idle')return
 if(!started){started=Date.now();emit('demo_start',null,1)}
 state='aim';aim={x:null,y:null,snap:false}
 dock('aim','Choose target creature','<b>Swords to Plowshares</b>: exile target creature. Its controller gains life equal to its power.','Point at Griselbrand and click it. Esc or an empty spot cancels.','Aim at Griselbrand','Cancel <kbd>Esc</kbd>')
 paint();emit('demo_step','cast_instant',2)
}
function cancel(){
 if(state!=='aim')return
 aim=null;state='idle';idleDock();paint()
}
function pick(){
 if(state!=='aim')return
 aim=null;state='stack'
 // pay {W}: one Plains taps, the pile shows the two left
 pile.classList.remove('tw-pile');pileN.textContent='×2';tapped.hidden=false
 ghost(source,stack,420);source.hidden=true
 count(myHand,0)
 stack.classList.remove('tw-empty');sitem.hidden=false;$('[data-stack-n]').hidden=false
 if(!calm())sitem.animate([{opacity:0,translate:'0 -8px'},{opacity:1,translate:'0 0'}],{duration:320,easing:'cubic-bezier(.2,.8,.2,1)'})
 oppStatus.textContent='Passed: no response'
 dock('','You cast Swords to Plowshares','You cast <b>Swords to Plowshares</b> targeting <b>Griselbrand</b>.','The opponent passed. Nothing counters it.','Resolve Swords to Plowshares','Reset')
 addLog('You cast Swords to Plowshares targeting Griselbrand.','tw-feed-cast')
 paint();later(drawStackLine,calm()?0:340)
 emit('demo_step','target_lock',3)
}
function resolve(){
 if(state!=='stack')return
 state='done';paint()
 ghost(sitem.querySelector('.tw-card'),myGrave,380)
 sitem.hidden=true;stack.classList.add('tw-empty');$('[data-stack-n]').hidden=true
 count(myGrave,1);bump(myGrave)
 target.classList.add('tw-hit')
 later(()=>{
  ghost(target,oppExile,520);target.hidden=true;target.classList.remove('tw-hit')
  later(()=>{count(oppExile,1);bump(oppExile)},calm()?0:480)
  later(()=>{ticker(oppLife,40,47);floatText(oppLife,'+7');opp.classList.add('tw-hit');later(()=>opp.classList.remove('tw-hit'),700)},calm()?0:560)
 },calm()?0:260)
 oppStatus.textContent='Gained 7 life'
 dock('good','Resolved','<b>Griselbrand</b> is exiled. The opponent gains 7 life: 40 → 47.','The stack is empty and you have priority again.','Play again','Reset')
 addLog('Griselbrand is exiled.','tw-feed-bad');addLog('Opponent gains 7 life (40 → 47).','tw-feed-good')
 emit('demo_complete','resolve',4)
}
function idleDock(){dock('','Your turn · Main 1','<b>Swords to Plowshares</b> can be cast. Click it in your hand.','Exile target creature. Its controller gains life equal to its power.','Cast Swords to Plowshares',null)}
function restart(){
 timers.forEach(clearTimeout);timers=[];fx.replaceChildren()
 for(const a of root.getAnimations?.({subtree:true})||[])a.cancel()
 aim=null;state='idle';started=0
 source.hidden=false;target.hidden=false;target.classList.remove('tw-hit','tw-snap');sitem.hidden=true;stack.classList.add('tw-empty');$('[data-stack-n]').hidden=true
 pile.classList.add('tw-pile');pileN.textContent='×3';tapped.hidden=true
 oppLife.textContent='40';oppLife.classList.remove('tw-up');oppStatus.textContent='Waiting';opp.classList.remove('tw-hit')
 count(oppExile,0);count(myHand,1);count(myGrave,0)
 log.querySelectorAll('li:not(.pd-log-turn)').forEach(li=>li.remove())
 idleDock();paint()
}
function advance(){({idle:cast,aim:pick,stack:resolve,done:restart})[state]()}

next.addEventListener('click',advance)
reset.addEventListener('click',()=>{if(state==='aim')cancel();else{restart();emit('demo_step',null,1)}})
// pointer: the arrow follows the pointer, snaps onto Griselbrand; a click on him picks, on an empty spot cancels
root.addEventListener('pointermove',e=>{
 if(!aim)return
 const R=rootRect();aim.x=e.clientX-R.left;aim.y=e.clientY-R.top
 setSnap(!!e.target.closest?.('[data-target]'));drawAim()
})
root.addEventListener('pointerdown',e=>{if(aim&&e.pointerType!=='mouse'){const R=rootRect();aim.x=e.clientX-R.left;aim.y=e.clientY-R.top;drawAim()}})
root.addEventListener('click',e=>{
 if(e.target.closest('button'))return
 if(state==='idle'&&e.target.closest('[data-source]'))return cast()
 if(state!=='aim')return
 if(e.target.closest('[data-target]'))return pick()
 if(e.target.closest('[data-source]'))return
 if(!e.target.closest('.tw-actions'))cancel()
})
// keyboard: the cards act like buttons; Esc cancels the aim (as in the game)
root.addEventListener('keydown',e=>{
 if(e.key!=='Enter'&&e.key!==' ')return
 if(e.target===source&&state==='idle'){e.preventDefault();cast()}
 else if(e.target===target&&state==='aim'){e.preventDefault();pick()}
})
document.addEventListener('keydown',e=>{if(e.key==='Escape'&&state==='aim'){cancel();next.focus()}})
// the button previews its target: hovering or focusing "Aim at Griselbrand" snaps the arrow onto him
for(const t of ['pointerenter','focus'])next.addEventListener(t,()=>{if(aim){setSnap(true);drawAim()}})
for(const t of ['pointerleave','blur'])next.addEventListener(t,()=>{if(aim&&!target.matches(':hover')){setSnap(false);drawAim()}})
target.addEventListener('focus',()=>{if(aim){setSnap(true);drawAim()}})
if('ResizeObserver'in window)new ResizeObserver(redraw).observe(root);else addEventListener('resize',redraw)
paint()
})()
