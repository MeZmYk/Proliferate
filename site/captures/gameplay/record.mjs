// Records the home page hero clip from the REAL app: the app's own table (bridge/web/app, served by the app
// server) connected to a real Forge game started from hero.state (LiveGame, seat 1 over WebSocket, seats 2-4 AI).
// Headless Edge, muted, isolated profile. Frames come from the DevTools screencast (Page.startScreencast) with
// their own timestamps; make-clip.mjs turns them into the site's encodes. Usage (from site/):
//   node captures/gameplay/record.mjs <app-port> <game-port> <profile-dir> <frames-dir> [warm]
// "warm" only loads the table and its card pictures (fills the profile's picture cache), then concedes.
// A visible pointer (a small arrow that follows the real mouse events) is drawn into the page, because headless
// screenshots never include the system cursor. Everything else on screen is the app itself.
import {createRequire} from 'node:module'
import fs from 'node:fs'
import path from 'node:path'
const require=createRequire(path.resolve('package.json'))
const {chromium}=require('@playwright/test')
const [appPort,gamePort,profile,framesDir,mode]=process.argv.slice(2)
const warm=mode==='warm'
const sleep=ms=>new Promise(r=>setTimeout(r,ms))
const log=(...a)=>console.log(((Date.now()-T0)/1000).toFixed(1).padStart(6),...a)
const T0=Date.now()
fs.mkdirSync(framesDir,{recursive:true})
const ctx=await chromium.launchPersistentContext(profile,{executablePath:process.env.BROWSER||'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',headless:true,
 args:['--mute-audio','--no-first-run','--disable-component-update','--disable-sync'],viewport:{width:1920,height:1080},deviceScaleFactor:1})
const page=ctx.pages()[0]||await ctx.newPage()
page.on('pageerror',e=>log('pageerror',e.message.slice(0,200)))
const cdp=await ctx.newCDPSession(page)
const frames=[];let recording=false
cdp.on('Page.screencastFrame',async f=>{
 cdp.send('Page.screencastFrameAck',{sessionId:f.sessionId}).catch(()=>{})
 if(!recording)return
 const name=String(frames.length).padStart(5,'0')+'.jpg'
 fs.writeFileSync(path.join(framesDir,name),Buffer.from(f.data,'base64'))
 frames.push({name,t:f.metadata.timestamp})
})
const mark=label=>{marks.push({label,t:Date.now()/1000});log('#',label)}
const marks=[]
// ------------------------------------------------------------------ helpers
let mx=960,my=1000
async function glide(x,y,ms=600){   // eased pointer travel, ~60 moves per second
 const n=Math.max(2,Math.round(ms/16)),x0=mx,y0=my
 for(let i=1;i<=n;i++){const k=i/n,e=k<.5?2*k*k:1-(-2*k+2)**2/2;await page.mouse.move(x0+(x-x0)*e,y0+(y-y0)*e);await sleep(ms/n)}
 mx=x;my=y
}
const box=async loc=>{const b=await loc.boundingBox();if(!b)throw Error('no box');return b}
async function glideTo(loc,ms,dy=0.35){const b=await box(loc);await glide(b.x+b.width/2,b.y+b.height*dy,ms);return b}
const hand=name=>page.locator('.tw-hand [data-cid]').filter({hasText:name}).first()
const onTable=name=>page.locator(':is(.tw-opps,.tw-myfield) [data-cid]').filter({hasText:name}).filter({hasNot:page.locator('[data-cid]')}).first()
const button=re=>page.locator('button:visible').filter({hasText:re}).first()
const prompt=()=>page.evaluate(()=>(document.querySelector('.tw-actions')?.innerText||'').replace(/\s+/g,' ').slice(0,200)).catch(()=>'')
const buttons=()=>page.evaluate(()=>[...document.querySelectorAll('button')].filter(b=>b.offsetParent&&b.innerText.trim()).map(b=>b.innerText.trim().replace(/\s+/g,' ')).slice(-14).join(' | '))
async function waitFor(fn,ms=20000,what='condition'){const t=Date.now();while(Date.now()-t<ms){try{if(await fn())return true}catch{}await sleep(150)}log('timeout:',what);return false}
async function shot(name){await page.screenshot({path:path.join(framesDir,'..',name+'.jpg'),quality:80})}
// ------------------------------------------------------------------ setup (not recorded)
try{
 await page.goto(`http://127.0.0.1:${appPort}/app/#/home`)
 await page.evaluate(()=>{
  localStorage.setItem('app.audio',JSON.stringify({muted:true}))
  localStorage.setItem('app.tourSeen','1')
  localStorage.setItem('tw.beginnerTips',JSON.stringify({off:true,done:true,seen:{}}))
  localStorage.setItem('tw.oppView','all')
 })
 await page.reload();await sleep(2500)
 await page.evaluate(port=>import('/app/common/game.js').then(m=>m.mountGame(`ws://127.0.0.1:${port}/`)),gamePort)
 await waitFor(()=>button(/^Keep$/).isVisible(),90000,'mulligan')
 await sleep(800)
 await button(/^Keep$/).click()
 await waitFor(async()=>(await page.locator('.tw-hand [data-cid]').filter({hasText:'Sheoldred'}).count())>0,30000,'scenario hand')
 // the opponents' view: all three seats (the Focus/Split/All switch in the top bar)
 const all=page.locator('button:visible',{hasText:/^All$/}).first();if(await all.count())await all.click()
 // wait for every card picture on screen (Scryfall via the app's own loader; cached in this profile after the warm run)
 await waitFor(()=>page.evaluate(()=>{const im=[...document.images].filter(i=>i.offsetParent);return im.length>20&&im.every(i=>i.complete&&i.naturalWidth)}),warm?120000:30000,'pictures')
 log('images',await page.evaluate(()=>[...document.images].filter(i=>i.offsetParent&&i.naturalWidth).length+'/'+[...document.images].filter(i=>i.offsetParent).length))
 log('buttons',await buttons())
 if(warm){
  // warm-up: also fetch the pictures of the cards that appear later (the AI's Baneslayer Angel)
  await page.evaluate(()=>import('/app/table/images.js').then(async m=>{for(const n of ['Baneslayer Angel'])await m.imageUrl({name:n,set:'M21'})}))
  await sleep(4000);await shot('warm-table')
 }else{
  // the drawn pointer: a small arrow that follows real mouse events (headless capture has no system cursor)
  await page.addStyleTag({content:'#rec-cursor{position:fixed;left:0;top:0;width:26px;height:26px;z-index:2147483647;pointer-events:none;transform:translate(-3px,-2px);filter:drop-shadow(0 2px 3px #000a)}'})
  await page.evaluate(()=>{const d=document.createElement('div');d.id='rec-cursor';d.innerHTML='<svg viewBox="0 0 24 24" width="26" height="26"><path d="M3 2l15 9-6.4 1.3L15 20l-2.6 1.2-3.4-7.6L4 18z" fill="#fff" stroke="#111" stroke-width="1.3" stroke-linejoin="round"/></svg>';document.body.append(d);addEventListener('mousemove',e=>{d.style.translate=e.clientX+'px '+e.clientY+'px'},{capture:true,passive:true})})
  await page.mouse.move(mx,my);await sleep(7000)   // the commander intro animation finishes first
  await cdp.send('Page.startScreencast',{format:'jpeg',quality:92,maxWidth:1920,maxHeight:1080,everyNthFrame:1})
  recording=true;await sleep(900);mark('start')
  // 1. look through the hand: each card lifts as the pointer passes
  for(const n of ['Forest','Sheoldred','Putrefy','Counterspell','Cultivate']){await glideTo(hand(n),n==='Forest'?600:340,0.3);await sleep(n==='Sheoldred'||n==='Putrefy'?480:240)}
  mark('hand-browsed')
  // 2. play a land
  await glideTo(hand('Forest'),550,0.3);await sleep(200);await page.mouse.click(mx,my);mark('land')
  await sleep(950)
  // 3. cast a creature: Sheoldred, the Apocalypse; let it resolve
  await glideTo(hand('Sheoldred'),520,0.3);await sleep(350);await page.mouse.click(mx,my);mark('cast-creature')
  await sleep(900);log('after cast',await prompt(),'|',await buttons())
  await shot('s-cast')
  for(let i=0;i<4;i++){   // a payment step or "Let it resolve"
   const pay=button(/^(Auto|Pay|Auto-pay|Confirm)/);const res=button(/Let it resolve|Resolve/)
   if(await res.isVisible().catch(()=>false)){await glideTo(res,650,0.5);await sleep(300);await page.mouse.click(mx,my);mark('resolve-creature');break}
   if(await pay.isVisible().catch(()=>false)){await glideTo(pay,500,0.5);await sleep(250);await page.mouse.click(mx,my);mark('pay');await sleep(700);continue}
   await sleep(600)
  }
  await waitFor(async()=>(await onTable('Sheoldred').count())>0,15000,'Sheoldred on the battlefield')
  mark('creature-resolved');await sleep(700);await shot('s-sheoldred')
  // 4. a targeted spell: Putrefy on Mira's Inferno Titan
  await glideTo(hand('Putrefy'),520,0.3);await sleep(350);await page.mouse.click(mx,my);mark('cast-spell')
  await sleep(800);log('target?',await prompt(),'|',await buttons());await shot('s-target')
  await glideTo(onTable('Inferno Titan'),900,0.45);await sleep(600);await page.mouse.click(mx,my);mark('target')
  await sleep(900);log('after target',await prompt(),'|',await buttons());await shot('s-targeted')
  for(let i=0;i<5;i++){
   const pay=button(/^(Auto|Pay|Auto-pay|Confirm|Done|OK)$/);const res=button(/Let it resolve|Resolve/)
   if(await res.isVisible().catch(()=>false)){await sleep(500);await glideTo(res,700,0.5);await sleep(300);await page.mouse.click(mx,my);mark('resolve-spell');break}
   if(await pay.isVisible().catch(()=>false)){await glideTo(pay,500,0.5);await sleep(250);await page.mouse.click(mx,my);mark('confirm');await sleep(700);continue}
   await sleep(600)
  }
  await waitFor(async()=>(await onTable('Inferno Titan').count())===0,15000,'Titan gone');mark('spell-resolved')
  await sleep(900);await shot('s-resolved')
  // 5. combat: The Wise Mothman (flying) attacks Mira, then pass the turn
  const primary=()=>page.locator('.tw-primary-btn:visible').first()
  const end=page.locator('.tw-endturn:visible').first()
  await glideTo(end,700,0.5);await sleep(250);await page.mouse.click(mx,my);mark('end-turn')
  const t=Date.now();let attacked=false,clicks=0
  while(Date.now()-t<40000){
   const who=await page.evaluate(()=>document.querySelector('.tw-turn')?.innerText||'').catch(()=>'')
   if(!/Your turn/i.test(who)){if(!marks.some(m=>m.label==='ai-turn')){mark('ai-turn');await glide(1500,700,900)}}
   if(marks.some(m=>m.label==='ai-turn')&&await onTable('Baneslayer').count()&&!marks.some(m=>m.label==='ai-cast'))mark('ai-cast')
   if(marks.some(m=>m.label==='ai-cast')&&Date.now()-marks.find(m=>m.label==='ai-cast').t*1000>3500)break
   const p=await prompt()
   if(/Declare attackers/i.test(p)&&!attacked&&!process.env.ATTACK){await sleep(500);await glideTo(primary(),450,0.5);await sleep(250);log('attackers:',await primary().innerText());await page.mouse.click(mx,my);mark('no-attacks');attacked=true;await sleep(600);continue}
   if(/Declare attackers/i.test(p)&&!attacked){
    log('attack prompt',p)
    const aim=button(/Mira/);if(await aim.isVisible().catch(()=>false)){await glideTo(aim,650,0.5);await sleep(250);await page.mouse.click(mx,my);await sleep(500)}
    await glideTo(onTable('The Wise Mothman'),800,0.4);await sleep(300);await page.mouse.click(mx,my);mark('attacker');await sleep(900)
    log('after pick',await prompt(),'|',await buttons())
    await glideTo(primary(),700,0.5);await sleep(300);log('confirm attack:',await primary().innerText());await page.mouse.click(mx,my);mark('attack');attacked=true;await sleep(1200);continue
   }
   if(!/Your turn/i.test(who)&&/Declare blockers/i.test(p)){const pb=primary();log('blockers:',await pb.innerText().catch(()=>''));await sleep(700);await glideTo(pb,600,0.5);await sleep(250);await page.mouse.click(mx,my);mark('no-blocks');await sleep(900);continue}
   if(/Your turn/i.test(who)&&clicks<12){
    const pb=primary();const txt=await pb.innerText().catch(()=>'')
    if(txt&&await pb.isEnabled().catch(()=>false)&&!/To combat/i.test(txt)){log('primary',txt,'|',p.slice(0,90));await glideTo(pb,500,0.5);await sleep(250);await page.mouse.click(mx,my);clicks++;await sleep(900);continue}
    if(attacked&&await end.isVisible().catch(()=>false)&&/To combat|Next|End/i.test(txt)){log('end turn again');await glideTo(end,600,0.5);await sleep(250);await page.mouse.click(mx,my);mark('end-turn-2');clicks++;await sleep(1200);continue}
   }
   await sleep(250)
  }
  await sleep(1500);mark('end')
  recording=false;await cdp.send('Page.stopScreencast')
  fs.writeFileSync(path.join(framesDir,'frames.json'),JSON.stringify({frames,marks},null,1))
  log('frames',frames.length)
 }
}finally{
 // leave the game properly so the game server ends by itself: concede (the AIs finish to the turn cap)
 try{await page.click('.tw-b-concede',{timeout:3000});await sleep(600);await page.click('.tw-ask-yes',{timeout:3000});await sleep(2500);log('conceded')}catch(e){log('concede failed',e.message.slice(0,80))}
 await ctx.close()
}
