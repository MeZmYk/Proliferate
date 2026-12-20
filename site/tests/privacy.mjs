import {chromium} from '@playwright/test'
import {serve} from './serve.mjs'
import fs from 'node:fs'
import assert from 'node:assert/strict'
const {server,url}=await serve()
const browser=await chromium.launch({executablePath:process.env.BROWSER||undefined,args:['--mute-audio']})
try{
for(const signal of ['doNotTrack','globalPrivacyControl','optout','enabled']){
 const page=await browser.newPage()
 const sent=[],feedback=[]
 page.setDefaultTimeout(5000)
 await page.addInitScript(kind=>{
 if(kind==='optout')localStorage.setItem('proliferate-analytics-optout','1')
 if(kind==='doNotTrack'||kind==='globalPrivacyControl')Object.defineProperty(navigator,kind,{value:kind==='doNotTrack'?'1':true})
 },signal)
 await page.route('**/*',r=>{
 const req=r.request()
 const link=new URL(req.url())
 if(req.isNavigationRequest()&&link.origin===url){
 const body=fs.readFileSync('dist'+link.pathname+'index.html','utf8').replace(/<meta name="ph-key"[^>]*>/,'<meta name="ph-key" content="local-test">').replace(/<meta name="feedback-url"[^>]*>/,'<meta name="feedback-url" content="https://formspree.io/f/mock">')
 return r.fulfill({body,contentType:'text/html; charset=utf-8'})
 }
 if(req.url().startsWith(url+'/'))return r.continue()
 if(link.hostname==='us.i.posthog.com')sent.push(req.postDataJSON())
 else if(link.hostname==='formspree.io')feedback.push(req.postData())
 else return r.abort()
 return r.fulfill({status:200,body:'{}',headers:{'Access-Control-Allow-Origin':url,'Content-Type':'application/json'}})
 })
 await page.goto(url+'/feedback/?utm_source=test&private=hidden')
 await page.click('.rating-options span');await page.click('.topic-options span')
 await page.fill('textarea','sensitive-test');await page.click('button[type=submit]')
 await page.waitForFunction(()=>document.querySelector('[data-feedback-status]').textContent.includes('sent.'))
 assert(feedback[0]?.includes('sensitive-test'))
 if(signal==='enabled'){
 assert(sent.some(e=>e.event==='$pageview'&&e.properties.$referring_domain==='$direct'))
 await page.goto(url+'/',{referer:'https://www.google.com/search?q=secret-words'});await page.waitForTimeout(150)
 assert(sent.some(e=>e.event==='$pageview'&&e.properties.$referring_domain==='www.google.com'&&e.properties.$referrer==='https://www.google.com'))
 assert(!JSON.stringify(sent).includes('secret-words'))
 await page.goto(url+'/privacy/')
 await page.click('[data-analytics-toggle]')
 await page.waitForTimeout(150)
 const count=sent.length
 assert(sent.some(e=>e.event==='feedback_submit'&&e.properties.utm_source==='test'))
 assert(!JSON.stringify(sent).match(/sensitive-test|private=hidden/))
 await page.reload();await page.waitForTimeout(150)
 assert.equal(sent.length,count)
 }else assert.equal(sent.length,0)
 assert.equal((await page.context().cookies()).length,0)
 console.log('PASS mocked requests',signal)
 await page.close()
}
}finally{await browser.close();server.close()}
