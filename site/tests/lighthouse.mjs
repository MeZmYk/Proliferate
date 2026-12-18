import {serve} from './serve.mjs'
import {chromium} from '@playwright/test'
import lighthouse from 'lighthouse'
import fs from 'node:fs'
fs.mkdirSync('.scratch',{recursive:true})
const {server,url}=await serve()
const chrome=await chromium.launch({executablePath:process.env.BROWSER||undefined,args:['--remote-debugging-port=9337','--remote-debugging-address=127.0.0.1']})
try{
for(const route of ['/','/features/','/guide/','/download/','/feedback/','/changelog/','/privacy/','/press/','/404.html']){
 for(const desktop of [false,true]){
 const config=desktop?(await import('lighthouse/core/config/desktop-config.js')).default:undefined
 const {lhr,report}=await lighthouse(url+route,{port:9337,output:'html',logLevel:'error',onlyCategories:['accessibility','performance']},config)
 const name=(route.replaceAll('/','')||'home')+(desktop?'-desktop':'-mobile')
 fs.writeFileSync('.scratch/'+name+'.html',report)
 const lcp=lhr.audits['largest-contentful-paint'].numericValue,cls=lhr.audits['cumulative-layout-shift'].numericValue
 console.log(name,{lcp,cls,accessibility:lhr.categories.accessibility.score,performance:lhr.categories.performance.score})
 if(!(lcp<2000&&cls<.02))process.exitCode=1
 }
}
}finally{await chrome.close();server.close()}
