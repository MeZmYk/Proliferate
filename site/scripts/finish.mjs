import fs from 'node:fs'
import path from 'node:path'
import {gzipSync} from 'node:zlib'
import {createHash} from 'node:crypto'
const root=process.env.SITE_URL?.replace(/\/$/,'')
const routes=[], hashes=new Set()
for(const file of fs.readdirSync('dist',{recursive:true})){
 const f=path.join('dist',file)
 if(fs.statSync(f).size>25*1024*1024)throw Error('Pages limit exceeded '+file)
 if(!file.endsWith('.html'))continue
 const html=fs.readFileSync(f,'utf8')
 const route='/'+file.replaceAll('\\','/').replace(/index\.html$/,'')
 if(!route.includes('404'))routes.push(route)
 for(const [,body] of html.matchAll(/<script\b[^>]*>([\s\S]*?)<\/script>/g))if(body&&!body.startsWith('<'))hashes.add("'sha256-"+createHash('sha256').update(body).digest('base64')+"'")
 console.log(route, gzipSync(html).length, 'bytes HTML gz')
}
if(root){
 fs.writeFileSync('dist/sitemap.xml','<?xml version="1.0" encoding="UTF-8"?><urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">'+routes.map(r=>'<url><loc>'+root+r+'</loc></url>').join('')+'</urlset>')
}
fs.writeFileSync('dist/robots.txt',root?'User-agent: *\nAllow: /\nSitemap: '+root+'/sitemap.xml\n':'User-agent: *\nDisallow: /\n')
fs.writeFileSync('dist/_headers',[
'/*',
"  Content-Security-Policy: default-src 'self'; script-src 'self' "+[...hashes].join(' ')+"; style-src 'self'; img-src 'self' data:; frame-src https://www.youtube-nocookie.com; connect-src 'self' https://us.i.posthog.com https://formspree.io; object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self';",
'  Referrer-Policy: strict-origin-when-cross-origin',
'  Permissions-Policy: camera=(), microphone=(), geolocation=(), payment=()',
'  Strict-Transport-Security: max-age=31536000',
'  X-Content-Type-Options: nosniff',
'/_astro/*','  Cache-Control: public, max-age=31536000, immutable',''].join('\n'))
