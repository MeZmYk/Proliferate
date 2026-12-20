import {gzipSync} from 'node:zlib'
import fs from 'node:fs'
import assert from 'node:assert/strict'
import {HtmlValidate} from 'html-validate'
const validator=new HtmlValidate({rules:{'no-dup-id':'error','no-dup-attr':'error','close-order':'error','element-permitted-content':'error','void-content':'error','no-implicit-close':'error'}})
const gz=p=>gzipSync(fs.readFileSync(p)).length
const bytes=fs.readdirSync('dist/_astro').filter(f=>f.endsWith('.css')).reduce((n,f)=>n+gz('dist/_astro/'+f),0)
const js=['site','measure','demo'].reduce((n,f)=>n+gz('dist/'+f+'.js'),0)
const files=fs.readdirSync('dist',{recursive:true}).filter(f=>f.endsWith('.html'))
assert.equal(files.length,10)
assert(!fs.readdirSync('dist/media').some(f=>/^(phone|landscape)-/.test(f)))
let peak=0
for(const file of files){
 const html=fs.readFileSync('dist/'+file,'utf8')
 assert(!/\b(android|ios|iphone|apk|mobile|phone)\b/i.test(html),file+' includes an unapproved platform')
 assert(!/<iframe|(?:src|srcset|poster)="[^"]*(?:youtube|ytimg)/i.test(html),file+' loads a YouTube player or image with the page (it must wait for a click)')
 const report=await validator.validateString(html)
 if(!report.valid){console.error(file,report.results[0].messages.slice(0,4).map(m=>m.message));process.exitCode=1}
 peak=Math.max(peak,gz('dist/'+file)+bytes)
 for(const [,link] of html.matchAll(/(?:href|src)="(\/[^"]+|#[^"]+)"/g)){
 const [url,id]=link.split('#')
 const target=url?'dist'+url+(url.endsWith('/')?'index.html':''):'dist/'+file
 assert(fs.existsSync(target),file+' → '+target)
 if(id)assert(fs.readFileSync(target,'utf8').includes('id="'+id+'"'),file+' → '+link)
 }
}
console.log({pages:files.length,peakHtmlWithAllCssGzip:peak,jsGzip:js})
assert(peak<60000&&js<90000)
