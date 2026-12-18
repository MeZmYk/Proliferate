import {chromium} from '@playwright/test'
import {spawnSync} from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import ffmpeg from 'ffmpeg-static'
const dir=path.resolve('captures'),tmp=path.resolve('.scratch')
const base='http://127.0.0.1:18758/app/'
const browser=await chromium.launch({executablePath:process.env.BROWSER,headless:true})
let next=0
const sleep=ms=>new Promise(r=>setTimeout(r,ms))
const page=await browser.newPage({viewport:{width:1920,height:1080},reducedMotion:'no-preference'})
page.on('pageerror',e=>console.log('page:',e.message.slice(0,130)))
await page.route('**/*',async route=>{
 const u=new URL(route.request().url())
 if(u.hostname==='127.0.0.1'||u.protocol==='data:')return route.continue()
 if(u.hostname==='cards.scryfall.io')return route.continue()
 if(u.hostname==='api.scryfall.com'){
   let when=Math.max(next,Date.now());next=when+1050
   await sleep(when-Date.now());return route.continue().catch(()=>{})
 }
 return route.abort()
})
async function shot(name){await page.screenshot({path:path.join(dir,name+'.png')})}
async function describe(){console.log((await page.locator('body').innerText()).replace(/\s+/g,' ').slice(0,320))}
async function fixture(name){await page.goto(base+'table/standalone.html?fixture='+name);await sleep(1150);await describe()}
async function record(name,perform){
 const frames=path.join(tmp,name);fs.mkdirSync(frames,{recursive:true})
 const start=Date.now();let i=0
 const inputs=perform()
 while(Date.now()-start<8200){
  const at=Date.now()-start
  await page.screenshot({path:path.join(frames,String(i++).padStart(4,'0')+'.jpg'),quality:91})
  await sleep(Math.max(0,80-(Date.now()-start+at)))
 }
 await inputs
 console.log(name,i,'frames')
 for(let ext of ['mp4','webm']){
  let ret=spawnSync(ffmpeg,['-loglevel','error','-y','-framerate',String(i/8),'-i',frames+'/%04d.jpg','-an','-vf','scale=1280:-2,fps=24,format=yuv420p','-threads','4',...(ext==='mp4'?['-vcodec','libx264','-crf','21','-movflags','+faststart']:['-vcodec','libvpx-vp9','-cpu-used','5','-row-mt','1','-b:v','0','-crf','32']),dir+'/'+name+'.'+ext])
  if(ret.status)throw Error(String(ret.stderr))
 }
}
try{
 await page.goto(base);await sleep(1800);await describe();await shot('home')
 console.log('buttons',await page.locator('button:visible').allTextContents().then(x=>x.slice(-12)))
 await fixture('attack')
 await page.waitForTimeout(3500)
 console.log('images',await page.evaluate(()=>[...document.images].filter(i=>i.naturalWidth).length))
 await shot('board')
 for(const id of [1235,1236,1237])console.log(id,await page.locator('[data-cid="'+id+'"]').first().boundingBox())
 const tap=async id=>page.locator('[data-cid="'+id+'"]').first().click({timeout:2000})
 await page.waitForFunction(()=>[...document.images].filter(i=>i.naturalWidth).length>14,null,{timeout:60000}).catch(()=>{})
 await sleep(2200)
 await record('combat',async()=>{for(const id of [1235,1236,1237]){await sleep(950);await tap(id)}await sleep(600);await page.mouse.move(12,10);await shot('combat');await sleep(1150);await tap(1237);await sleep(850);await tap(1236);await sleep(750);await tap(1235);await page.mouse.move(10,12)})
 for(const [name,f] of [['stack','qa3-stack-target'],['target','r16p-bolt'],['pay','r10-autopay']]){
 await fixture(f);await sleep(6000);await shot(name);console.log('controls',await page.locator('button:visible').allTextContents().then(x=>x.slice(-14)))
 }
} finally {await browser.close()}
