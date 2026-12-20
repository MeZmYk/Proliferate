import {chromium} from '@playwright/test'
import AxeBuilder from '@axe-core/playwright'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import {serve} from './serve.mjs'
fs.mkdirSync('.scratch',{recursive:true})
const {server,url}=await serve()
const browser=await chromium.launch({executablePath:process.env.BROWSER||undefined,args:['--mute-audio']})
const errors=[]
try{
const ctx=await browser.newContext({reducedMotion:'reduce',permissions:['clipboard-read','clipboard-write']})
await ctx.route('**/*',r=>r.request().url().startsWith(url)?r.continue():new URL(r.request().url()).hostname==='us.i.posthog.com'?r.fulfill({status:200,body:'{}',headers:{'Access-Control-Allow-Origin':url,'Content-Type':'application/json'}}):r.abort())   // 2026-12-18: analytics answered locally, never sent
const page=await ctx.newPage()
page.setDefaultTimeout(4500)
page.on('pageerror',e=>errors.push(e.message))
page.on('console',m=>{if(m.type()==='error')errors.push(m.text().slice(0,140))})
page.on('response',r=>{if(r.status()>=400)errors.push(r.url())})
const shot=name=>page.screenshot({path:'.scratch/'+name+'.png'})
async function go(route,width,height=900){
 await page.setViewportSize({width,height})
 await page.goto(url+route)
 await page.evaluate(()=>Promise.all([...document.images].filter(i=>!i.closest('[hidden]')).map(i=>{i.loading='eager';return i.decode().catch(()=>{})})))
 assert.equal(await page.locator('h1').count(),1)
 const overflow=await page.evaluate(()=>document.documentElement.scrollWidth-innerWidth)
 if(overflow>0)errors.push(route+' overflow '+width+': '+overflow)
}
for(const width of [1366,320,360,412,768,1024,1920]){
 await go('/',width,width===360?800:width===1920?1080:900)
 await shot('hero'+width)
 if([1366,360].includes(width)){
 for(const [key,sel] of Object.entries({demo:'.taste',lab:'.chapter:nth-child(3)',audio:'.player-panel',faq:'.faq',feedback:'.feedback-form',comparison:'table'})){
 await page.locator(sel).first().screenshot({path:'.scratch/'+key+width+'.png'})
 }
 await page.click('#demo-next')
 await page.locator('.sticky-cta').waitFor({state:'hidden'})
 await page.click('[data-target]')
 await page.locator('.taste').screenshot({path:'.scratch/target'+width+'.png'})
 await page.locator('#demo-next').press('Enter')
 await page.waitForFunction(()=>document.querySelector('#life').textContent==='47',null,{timeout:6000})
 await page.locator('.taste').screenshot({path:'.scratch/resolved'+width+'.png'})
 await page.click('#demo-reset')
 assert.equal(await page.textContent('#life'),'40')
 }
}
await page.click('.showcase [data-next]')
await page.click('.sequence button')
await page.waitForFunction(()=>document.querySelector('.sequence video').currentTime>0)
await page.click('.sequence button')
await page.click('.showcase [data-next]')
await page.click('.showcase .shot:visible')
assert(await page.locator('dialog').isVisible())
await page.keyboard.press('Escape')
await page.click('#sound');await page.click('.pop [data-theme]')
await page.waitForTimeout(600)
assert(await page.locator('body.playing').count())
await page.click('#sound')
await page.click('[data-video]')
await page.waitForFunction(()=>document.querySelector('dialog video')?.currentTime>0)
await page.keyboard.press('Escape')
await page.click('details[data-faq] summary')
for(const route of ['/','/features/','/guide/','/press/','/download/','/feedback/','/changelog/','/privacy/','/404.html']){
 for(const width of [360,1366]){
 await go(route,width)
 if(route!=='/')await shot(route.split('/')[1]+width)
 if(width===1366){
 const results=await new AxeBuilder({page}).withTags(['wcag2a','wcag2aa','wcag21aa']).analyze()
 if(results.violations.length)errors.push([route,results.violations.map(v=>[v.id,v.nodes.length,v.nodes[0].target])])
 }
 }
 if(route==='/features/'){await page.fill('input','mulligan');assert.equal(await page.locator('.feature:visible').count(),1)}
 if(route==='/feedback/'&&!await page.locator('meta[name=feedback-url]').getAttribute('content')){
 await page.click('.rating-options span');await page.click('.topic-options span');await page.fill('textarea','Test only')
 await page.click('button[type=submit]');await page.waitForFunction(()=>document.querySelector('[data-feedback-status]').textContent.includes('Copied'))
 }
 if(route==='/404.html')await page.click('.draw')
 console.log('Checked',route)
}
await go('/',360)
await page.click('.hamburger');await page.click('#nav a');assert(page.url().endsWith('/features/'))
await go('/',412,915)
await page.evaluate(()=>window.scrollTo(0,document.querySelector('#demo').offsetTop-65))
await page.click('.spell');await page.click('[data-target]')
await shot('guided412')
await page.click('#demo-next')
await go('/',1440,950)
await page.evaluate(()=>window.scrollTo(0,document.querySelector('#demo').offsetTop-78))
await page.click('.spell');await page.click('[data-target]')
await shot('guided1440')
// 2026-12-20 Watch it in action: no player with the page; a click loads the youtube-nocookie embed (answered locally here)
await ctx.route('https://www.youtube-nocookie.com/**',r=>r.fulfill({status:200,contentType:'text/html',body:'<title>player</title>'}))
await go('/',1440,950)
assert.equal(await page.locator('iframe').count(),0)
await page.click('[data-yt]')
assert((await page.locator('iframe.yt-player').getAttribute('src')).startsWith('https://www.youtube-nocookie.com/embed/mx7Fyy-DBVQ'))
assert.equal(await page.locator('a.howto[target=_blank][rel=noopener]').count(),1)
console.log('Browser findings',JSON.stringify([...new Set(errors)]))
if(errors.length)process.exitCode=1
}finally{await browser.close();server.close()}
