// Turns a record.mjs capture into the home page hero clip. Usage (from site/):
//   node captures/gameplay/make-clip.mjs <frames-dir>
// 1. raw.mp4: every screencast frame at its real time (60 fps, near-lossless), kept as the source capture
// 2. master.mp4: the edit: three stretches of the real capture, played a little faster (no frame is altered,
//    added or reordered inside a stretch), then a 0.6 s dissolve back into the opening frame so the loop is seamless
// 3. web/: gameplay.webm (VP9) + gameplay.mp4 (H.264, faststart) at 1600x900, gameplay-960.* at 960x540,
//    gameplay-poster.webp (the clip's first frame). copy-assets.mjs copies web/ into public/media.
import fs from 'node:fs'
import path from 'node:path'
import {execFileSync} from 'node:child_process'
import {createRequire} from 'node:module'
const require=createRequire(path.resolve('package.json'))
const sharp=require('sharp')
const ffmpeg=process.env.FFMPEG||require('ffmpeg-static')
const here=path.resolve('captures/gameplay'),web=path.join(here,'web')
const dir=path.resolve(process.argv[2])
fs.mkdirSync(web,{recursive:true})
const run=(...a)=>execFileSync(ffmpeg,['-v','error','-y',...a],{stdio:'inherit'})
const {frames,marks}=JSON.parse(fs.readFileSync(path.join(dir,'frames.json'),'utf8'))
const t0=frames[0].t
console.log(marks.map(m=>m.label+' '+(m.t-t0).toFixed(2)).join(' | '))
// 1. real-time source
const list=path.join(dir,'list.txt')
fs.writeFileSync(list,frames.map((f,i)=>`file '${path.join(dir,f.name).replace(/\\/g,'/')}'\nduration ${((frames[i+1]?.t??f.t+.5)-f.t).toFixed(4)}\n`).join('')+`file '${path.join(dir,frames.at(-1).name).replace(/\\/g,'/')}'\n`)
const raw=path.join(here,'raw.mp4')
run('-f','concat','-safe','0','-i',list,'-vf','fps=60,format=yuv420p','-c:v','libx264','-crf','14','-preset','medium','-an',raw)
// 2. the edit: [from, to, speed] in seconds of the real capture
const at=l=>marks.find(m=>m.label===l).t-t0
const cuts=[[at('start'),at('hand-browsed'),1.4],[at('hand-browsed'),at('end-turn')+.1,1.7],[at('end-turn')+.1,at('no-blocks')+.2,2.0],[at('no-blocks')+.2,at('ai-cast')+1.55,1.4]]
console.log('cuts',cuts.map(c=>c.map(x=>+x.toFixed(2))))
const first=path.join(dir,'first.png')
run('-ss',cuts[0][0].toFixed(3),'-i',raw,'-frames:v','1',first)
const parts=`[0:v]split=${cuts.length}${cuts.map((_,i)=>`[s${i}]`).join('')};`+cuts.map(([a,b,s],i)=>`[s${i}]trim=${a.toFixed(3)}:${b.toFixed(3)},setpts=(PTS-STARTPTS)/${s},fps=30[p${i}]`).join(';')
const len=cuts.reduce((n,[a,b,s])=>n+(b-a)/s,0)
const fade=.6
const graph=`${parts};${cuts.map((_,i)=>`[p${i}]`).join('')}concat=n=${cuts.length}:v=1,settb=AVTB,setsar=1[main];[1:v]fps=30,format=yuv420p,trim=duration=${fade},settb=AVTB,setsar=1[still];[main][still]xfade=transition=fade:duration=${fade}:offset=${(len-fade).toFixed(3)},format=yuv420p[out]`
const master=path.join(here,'master.mp4')
run('-i',raw,'-loop','1','-t',String(fade+.2),'-i',first,'-filter_complex',graph,'-map','[out]','-c:v','libx264','-crf','12','-preset','medium','-an',master)
console.log('master length',len.toFixed(2),'s')
// 3. web encodes
for(const [w,h,suffix,kbps] of [[1600,900,'',1350],[960,540,'-960',600]]){
 const vf=`scale=${w}:${h}:flags=lanczos:out_range=tv:out_color_matrix=bt709,format=yuv420p`,tag=['-color_range','tv','-colorspace','bt709','-color_primaries','bt709','-color_trc','bt709']   // the screencast JPEGs are full range: web players expect TV range
 run('-i',master,'-vf',vf,'-c:v','libx264','-profile:v','high','-preset','veryslow','-b:v',kbps+'k','-maxrate',Math.round(kbps*1.6)+'k','-bufsize',kbps*3+'k',...tag,'-g','60','-movflags','+faststart','-an',path.join(web,'gameplay'+suffix+'.mp4'))
 for(const pass of [1,2])run('-i',master,'-vf',vf,'-c:v','libvpx-vp9','-b:v',Math.round(kbps*.85)+'k','-pass',String(pass),'-passlogfile',path.join(dir,'vp9'+suffix),...tag,'-row-mt','1','-cpu-used',pass===1?'4':'1','-g','120','-an',...(pass===1?['-f','null','NUL']:[path.join(web,'gameplay'+suffix+'.webm')]))
}
await sharp(first).resize(1600).webp({quality:80}).toFile(path.join(web,'gameplay-poster.webp'))
for(const f of fs.readdirSync(web))console.log(f,fs.statSync(path.join(web,f)).size)
