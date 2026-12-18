import http from 'node:http'
import fs from 'node:fs'
import path from 'node:path'
const mime={html:'text/html; charset=utf-8',css:'text/css',js:'application/javascript',jpg:'image/jpeg',png:'image/png',svg:'image/svg+xml',webp:'image/webp',avif:'image/avif',mp4:'video/mp4',webm:'video/webm',ogg:'audio/ogg',mp3:'audio/mpeg',json:'application/json',txt:'text/plain'}
export async function serve(port=0){
const headers=fs.readFileSync('dist/_headers','utf8').split('/_astro')[0].trim().split('\n').slice(1)
const server=http.createServer((req,res)=>{
 let p=new URL(req.url,'http://localhost').pathname
 if(!/^\/[\w./-]*$/.test(p)||p.includes('..'))return res.writeHead(400).end()
 let file='dist'+p+(p.endsWith('/')?'index.html':'')
 if(!fs.existsSync(file)){file='dist/404.html';res.statusCode=404}
 if(fs.statSync(file).isDirectory())return res.writeHead(302,{Location:p+'/'}).end()
 for(const h of headers){const i=h.indexOf(':');res.setHeader(h.slice(0,i).trim(),h.slice(i+1).trim())}
 res.setHeader('Content-Type',mime[path.extname(file).slice(1)]||'application/octet-stream')
 const size=fs.statSync(file).size
 res.setHeader('Content-Length',size)
 fs.createReadStream(file).pipe(res)
})
await new Promise(resolve=>server.listen(port,'127.0.0.1',resolve))
return {server,url:'http://127.0.0.1:'+server.address().port}
}
if(process.argv.includes('--preview'))console.log((await serve(4376)).url)
