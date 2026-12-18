// Records the home page combat clip from the REAL app: the app's own table (bridge/web/app, served by the app
// server) connected to a real Forge game started from combat.state (LiveGame, seat 1 over WebSocket, seats 2-4 AI).
// Same approach as captures/gameplay/record.mjs (headless Edge, muted, isolated profile, DevTools screencast with
// its own timestamps, a small drawn pointer because headless captures never show the system cursor).
// Usage (from site/):
//   node captures/combat/record.mjs <app-port> <game-port> <profile-dir> <frames-dir> [warm]
// "warm" only loads the table and its card pictures (fills the profile's picture cache), then concedes.
// Beats: To combat, click Serra Angel, Baneslayer Angel and Gigantosaurus (red arrows to Rowan), Attack (3);
// the AI blocks, first-strike and regular damage are dealt, the blocker dies and the life totals change.
import {createRequire} from 'node:module'
import fs from 'node:fs'
import path from 'node:path'
const require=createRequire(path.resolve('package.json'))
const {chromium}=require('@playwright/test')
const [appPort,gamePort,profile,framesDir,mode]=process.argv.slice(2)
const warm=mode==='warm'
const sleep=ms=>new Promise(r=>setTimeout(r,ms))
const T0=Date.now()
const log=(...a)=>console.log(((Date.now()-T0)/1000).toFixed(1).padStart(6),...a)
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
const marks=[]
const mark=label=>{marks.push({label,t:Date.now()/1000});log('#',label)}
// ------------------------------------------------------------------ helpers
let mx=1500,my=760
async function glide(x,y,ms=600){   // eased pointer travel, ~60 moves per second
 const n=Math.max(2,Math.round(ms/16)),x0=mx,y0=my
 for(let i=1;i<=n;i++){const k=i/n,e=k<.5?2*k*k:1-(-2*k+2)**2/2;await page.mouse.move(x0+(x-x0)*e,y0+(y-y0)*e);await sleep(ms/n)}
 mx=x;my=y
}
const box=async loc=>{const b=await loc.boundingBox();if(!b)throw Error('no box');return b}
async function glideTo(loc,ms,dy=0.35){const b=await box(loc);await glide(b.x+b.width/2,b.y+b.height*dy,ms);return b}
const onTable=name=>page.locator(':is(.tw-opps,.tw-myfield) [data-cid]').filter({hasText:name}).filter({hasNot:page.locator('[data-cid]')}).first()
const button=re=>page.locator('button:visible').filter({hasText:re}).first()
const primary=()=>page.locator('.tw-primary-btn:visible').first()
const prompt=()=>page.evaluate(()=>(document.querySelector('.tw-actions')?.innerText||'').replace(/\s+/g,' ').slice(0,200)).catch(()=>'')
const banner=()=>page.evaluate(()=>[...document.querySelectorAll('body *')].filter(e=>e.offsetParent&&e.children.length===0&&/ blocks | dies$/.test(e.textContent)).map(e=>e.textContent.trim()).join(' / ')).catch(()=>'')
const life=()=>page.evaluate(()=>document.body.innerText.match(/Rowan\s+(\d+)/)?.[1]).catch(()=>null)
async function waitFor(fn,ms=20000,what='condition'){const t=Date.now();while(Date.now()-t<ms){try{if(await fn())return true}catch{}await sleep(100)}log('timeout:',what);return false}
async function shot(name){await page.screenshot({path:path.join(framesDir,'..',name+'.jpg'),quality:80})}
const click=async()=>{await page.mouse.down();await sleep(70);await page.mouse.up()}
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
 await waitFor(()=>button(/^Keep$/).isVisible(),120000,'mulligan')
 await sleep(800)
 await button(/^Keep$/).click()
 await waitFor(async()=>(await onTable('Gigantosaurus').count())>0,30000,'scenario board')
 const all=page.locator('button:visible',{hasText:/^All$/}).first();if(await all.count())await all.click()
 // every card picture on screen (Scryfall via the app's own loader; cached in this profile after the warm run)
 await waitFor(()=>page.evaluate(()=>{const im=[...document.images].filter(i=>i.offsetParent);return im.length>20&&im.every(i=>i.complete&&i.naturalWidth)}),warm?120000:30000,'pictures')
 log('images',await page.evaluate(()=>[...document.images].filter(i=>i.offsetParent&&i.naturalWidth).length+'/'+[...document.images].filter(i=>i.offsetParent).length))
 if(warm){await sleep(4000);await shot('warm-table')}
 else{
  await page.addStyleTag({content:'#rec-cursor{position:fixed;left:0;top:0;width:26px;height:26px;z-index:2147483647;pointer-events:none;transform:translate(-3px,-2px);filter:drop-shadow(0 2px 3px #000a)}'})
  await page.evaluate(()=>{const d=document.createElement('div');d.id='rec-cursor';d.innerHTML='<svg viewBox="0 0 24 24" width="26" height="26"><path d="M3 2l15 9-6.4 1.3L15 20l-2.6 1.2-3.4-7.6L4 18z" fill="#fff" stroke="#111" stroke-width="1.3" stroke-linejoin="round"/></svg>';document.body.append(d);addEventListener('mousemove',e=>{d.style.translate=e.clientX+'px '+e.clientY+'px'},{capture:true,passive:true})})
  await page.mouse.move(mx,my);await sleep(7000)   // the commander intro animation finishes first
  await cdp.send('Page.startScreencast',{format:'jpeg',quality:92,maxWidth:1920,maxHeight:1080,everyNthFrame:1})
  recording=true;await sleep(900);mark('start')
  // 1. go to combat
  log('primary',await primary().innerText())
  await glideTo(primary(),800,0.5);await sleep(350);await click();mark('to-combat')
  await waitFor(async()=>/Declare attackers/i.test(await prompt()),8000,'attack prompt');await sleep(700)
  // 2. declare attackers: each click draws a red arrow to Rowan (the default defending player)
  for(const c of ['Serra Angel','Baneslayer Angel','Gigantosaurus']){await glideTo(onTable(c),c==='Serra Angel'?900:600,0.42);await sleep(300);await click();mark('pick-'+c.split(' ')[0]);await sleep(750)}
  log('prompt',await prompt());await shot('c-picked')
  // 3. Attack (3)
  await glideTo(primary(),900,0.5);log('confirm',await primary().innerText());await sleep(350);await click();mark('attack')
  glide(1180,470,1100)   // drift towards the defending player while the AI decides
  // 4. the AI blocks; damage; the blocker dies
  const start=await life();let blocked=false,hit=false
  await waitFor(async()=>{
   const b=await banner(),l=await life()
   if(!blocked&&/ blocks /.test(b)){blocked=true;mark('block');log('banner',b)}
   if(!hit&&l!==start){hit=true;mark('damage');log('life',start,'->',l)}
   return /Main 2|Main phase 2/i.test(await prompt())
  },20000,'main 2')
  mark('main2');log('prompt',await prompt(),'| Rowan',await life())
  await sleep(2600);await shot('c-after')
  mark('end')
  recording=false;await cdp.send('Page.stopScreencast')
  fs.writeFileSync(path.join(framesDir,'frames.json'),JSON.stringify({frames,marks},null,1))
  log('frames',frames.length)
 }
}finally{
 // leave the game properly so the game server ends by itself: concede (the AIs finish to the turn cap)
 try{await page.click('.tw-b-concede',{timeout:3000});await sleep(600);await page.click('.tw-ask-yes',{timeout:3000});await sleep(2500);log('conceded')}catch(e){log('concede failed',e.message.slice(0,80))}
 await ctx.close()
}
