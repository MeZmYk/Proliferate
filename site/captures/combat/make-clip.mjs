// Turns a captures/combat/record.mjs capture into the home page combat clip. Usage (from site/):
//   node captures/combat/make-clip.mjs <frames-dir>
// 1. captures/combat/raw.mp4: every screencast frame at its real time (60 fps, near-lossless), the source capture
// 2. captures/combat/master.mp4: the edit: three stretches of the real capture (the lead-in and the attacker clicks
//    played a little faster, the combat itself at real speed), then a 0.6 s dissolve back into the opening frame so
//    the loop is seamless. No frame is altered, added or reordered inside a stretch.
// 3. captures/combat.webm (VP9) + captures/combat.mp4 (H.264, faststart) at 1600x900, and captures/combat.png
//    (a still with the three attack arrows). copy-assets.mjs copies the clips to public/media and makes combat-*.webp/avif.
import fs from 'node:fs'
import path from 'node:path'
import {execFileSync} from 'node:child_process'
import {createRequire} from 'node:module'
const require=createRequire(path.resolve('package.json'))
const ffmpeg=process.env.FFMPEG||require('ffmpeg-static')
const here=path.resolve('captures/combat'),out=path.resolve('captures')
const dir=path.resolve(process.argv[2])
const run=(...a)=>execFileSync(ffmpeg,['-v','error','-y',...a],{stdio:'inherit'})
const data=JSON.parse(fs.readFileSync(path.join(dir,'frames.json'),'utf8')),marks=data.marks
const frames=[...data.frames].sort((a,b)=>a.t-b.t)   // screencast frames can arrive slightly out of order
const t0=frames[0].t
console.log(marks.map(m=>m.label+' '+(m.t-t0).toFixed(2)).join(' | '))
// 1. real-time source
const list=path.join(dir,'list.txt')
const slash=p=>p.split(path.sep).join('/')
fs.writeFileSync(list,frames.map((f,i)=>`file '${slash(path.join(dir,f.name))}'\nduration ${((frames[i+1]?.t??f.t+.5)-f.t).toFixed(4)}\n`).join('')+`file '${slash(path.join(dir,frames.at(-1).name))}'\n`)
const raw=path.join(here,'raw.mp4')
run('-f','concat','-safe','0','-i',list,'-vf','fps=60,format=yuv420p','-c:v','libx264','-crf','14','-preset','medium','-an',raw)
// 2. the edit: [from, to, speed] in seconds of the real capture
const at=l=>marks.find(m=>m.label===l).t-t0
const cuts=[[at('start'),at('to-combat'),1.4],[at('to-combat'),at('attack'),1.25],[at('attack'),at('main2')+.3,1.0]]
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
// 3. web encodes (the screencast JPEGs are full range: web players expect TV range)
const kbps=1150,vf='scale=1600:900:flags=lanczos:out_range=tv:out_color_matrix=bt709,format=yuv420p',tag=['-color_range','tv','-colorspace','bt709','-color_primaries','bt709','-color_trc','bt709']
run('-i',master,'-vf',vf,'-c:v','libx264','-profile:v','high','-preset','veryslow','-b:v',kbps+'k','-maxrate',Math.round(kbps*1.6)+'k','-bufsize',kbps*3+'k',...tag,'-g','60','-movflags','+faststart','-an',path.join(out,'combat.mp4'))
for(const pass of [1,2])run('-i',master,'-vf',vf,'-c:v','libvpx-vp9','-b:v',Math.round(kbps*.85)+'k','-pass',String(pass),'-passlogfile',path.join(dir,'vp9'),...tag,'-row-mt','1','-cpu-used',pass===1?'4':'1','-g','120','-an',...(pass===1?['-f','null','NUL']:[path.join(out,'combat.webm')]))
// the still: all three attackers declared, arrows to Rowan (just before Attack is clicked), full 1920x1080
run('-ss',(at('attack')-.6).toFixed(3),'-i',raw,'-frames:v','1',path.join(out,'combat.png'))
for(const f of ['combat.mp4','combat.webm','combat.png'])console.log(f,fs.statSync(path.join(out,f)).size)
