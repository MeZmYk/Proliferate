import fs from 'node:fs'
import sharp from 'sharp'
import ffmpeg from 'ffmpeg-static'
import {execFileSync} from 'node:child_process'
import {join} from 'node:path'
const app='../bridge/web/app', assets=app+'/assets', out='public/media', docs='../docs',screens=docs+'/mobile-audit-r31/desktop'
fs.mkdirSync(out,{recursive:true})
await import('./sky.mjs')
// Keep retired generated device shots out of the public build.
for(const file of fs.readdirSync(out).filter(f=>/^(phone|landscape)-\d+\.(webp|avif)$/.test(f))){
 fs.mkdirSync('.scratch/retired',{recursive:true})
 fs.renameSync(join(out,file),join('.scratch/retired',file))
}
const read=p=>fs.readFileSync(p,'utf8'),copy=(source,name)=>fs.copyFileSync(source,join(out,name))
fs.mkdirSync('src/styles',{recursive:true})
copy('../LICENSE','LICENSE.txt')
const css=read(app+'/app.css')
fs.writeFileSync('src/styles/tokens.css',css.match(/:root\s*\{[^}]+}/)[0]+'\n:root{'+css.match(/--font-heading:[^;]+;/)[0]+'}\n')
for(const file of fs.readdirSync(assets+'/brand').filter(f=>f.startsWith('proliferate-bloom-')))copy(assets+'/brand/'+file,file.replace('proliferate-bloom-',''))
for(const file of ['card-back.svg','icons.svg'])copy(assets+'/'+file,file)
for(const file of ['proliferate-icon-1024.png','proliferate-symbol-transparent-1024.png'])copy(docs+'/brand/'+file,file)
const sounds=JSON.parse(read(assets+'/sfx/manifest.json')).sounds,theme=JSON.parse(read(assets+'/music/manifest.json')).tracks.menu
const gains={}
for(const key of ['ui_hover','ui_click','ui_confirm','ui_open','cast_instant','target_lock','attack','resolve','draw','shuffle','victory','menu']){
 const music=key==='menu', input=assets+(music?'/music/'+theme.file:'/sfx/'+key+'_1.ogg')
 gains[key]=music?0:sounds[key].gain
 copy(input,key+'.ogg')
 const mp3=out+'/'+key+'.mp3'
 if(!fs.existsSync(mp3)||fs.statSync(mp3).mtimeMs<fs.statSync(input).mtimeMs)execFileSync(ffmpeg,['-v','error','-y','-i',input,'-b:a','128k',mp3])
}
fs.writeFileSync(out+'/audio.json',JSON.stringify({gains,theme}))
// 2026-12-17 site music: the in-game battle theme, started by the visitor's first click (public/site.js)
fs.mkdirSync(out+'/music',{recursive:true})
for(const [ext,args] of [['ogg',['-c:a','libopus','-b:a','96k']],['mp3',['-c:a','libmp3lame','-b:a','112k']]]){const f=out+'/music/battle.'+ext;if(!fs.existsSync(f)||fs.statSync(f).mtimeMs<fs.statSync(assets+'/music/battle.ogg').mtimeMs)execFileSync(ffmpeg,['-v','error','-y','-i',assets+'/music/battle.ogg','-map_metadata','-1',...args,f])}
// 2026-12-17 Try the table: the two card images (fetched once from Scryfall, kept in captures/cards)
fs.mkdirSync(out+'/cards',{recursive:true})
for(const f of fs.readdirSync('captures/cards'))fs.copyFileSync('captures/cards/'+f,join(out,'cards',f))
const fmt=read(app+'/views/formats.js'),labels=part=>[...fmt.split('const '+part+' = [')[1].split('];')[0].matchAll(/id: '[^']+', label: '([^']+)'/g)].map(m=>m[1])
const precon='../engine/forge/forge-gui/res/quest/commanderprecons'
const precons=fs.existsSync(precon)?fs.readdirSync(precon).filter(x=>x.endsWith('.dck')).length:Number(read(docs+'/release-notes/'+read('../version.txt').trim()+'.md').match(/(\d+) bundled precons/)?.[1])
if(!precons)throw Error('No precon count in Forge resources or release notes')
const data={precons,formats:labels('FORMATS'),variants:labels('VARIANTS'),sounds:Object.keys(sounds).length,tip:read(app+'/common/store.js').match(/donateUrl: '(https:\/\/ko-fi\.com\/[\w-]+)'/)?.[1],theme:theme.title}
const set={table:docs+'/edhrec-pitch/5-game-table.png',lab:docs+'/edhrec-pitch/2-decklab-overview.png',curve:docs+'/edhrec-pitch/3-decklab-real-curve.png',optimize:docs+'/edhrec-pitch/4-decklab-optimize.png',hand:screens+'/lab-hand-1280.png',test:screens+'/lab-test-1280.png',setup:screens+'/screens/play-1920-after.png',online:screens+'/screens/online-1920-after.png',home:screens+'/screens/home-1920-after.png',split:screens+'/live-30-split-attack.png'}
for(const key of ['combat','stack','target','pay'])if(fs.existsSync('captures/'+key+'.png'))set[key]='captures/'+key+'.png'
// 2026-12-17: screens captured from the current build (fixed table layout, Dec 2026 brackets, house rules) replace the older shots
// 2026-12-19: 4K captures of real games from the master footage bank (captures/remaster.py) replace these, plus Test vs AI
for(const key of ['table','lab','setup','split','home','test'])if(fs.existsSync('captures/app-'+key+'.png'))set[key]='captures/app-'+key+'.png'
for(const [name,source] of Object.entries(set)){
 if(["table","lab","curve","setup","online","split"].includes(name))copy(source,name+".png")
 const dest=out+'/'+name
 for(const width of [640,960,1440,1920])for(const ext of ['webp','avif']){
  const file=dest+'-'+width+'.'+ext
  if(fs.existsSync(file)&&fs.statSync(file).mtimeMs>fs.statSync(source).mtimeMs)continue
  const im=sharp(source).resize({width,withoutEnlargement:true})
  await (ext==='webp'?im.webp({quality:87}):im.avif({quality:65,effort:2})).toFile(file)
 }
}
for(const f of fs.readdirSync('captures').filter(n=>/\.(mp4|webm)$/.test(n)))copy('captures/'+f,f)
// 2026-12-17 hero: the home page gameplay clip (recorded from the real app: captures/gameplay/record.mjs + make-clip.mjs)
for(const f of fs.readdirSync('captures/gameplay/web').filter(n=>/^gameplay[\w-]*\.(mp4|webm|webp|avif)$/.test(n)))copy('captures/gameplay/web/'+f,f)
// 2026-12-20 "Watch it in action": the YouTube video thumbnails (local copies; nothing loads from YouTube until a click)
for(const [name,widths] of [['promo',[640,960,1280]],['howto',[480,960]]]){
 const source='captures/youtube/'+name+'.jpg'
 for(const width of widths)for(const ext of ['webp','avif']){
  const file=out+'/yt-'+name+'-'+width+'.'+ext
  if(fs.existsSync(file)&&fs.statSync(file).mtimeMs>fs.statSync(source).mtimeMs)continue
  const im=sharp(source).resize({width,withoutEnlargement:true})
  await (ext==='webp'?im.webp({quality:84}):im.avif({quality:62,effort:2})).toFile(file)
 }
}
// The illustrated replay uses consecutive full frames from the desktop combat audit.
const timeline=['29','30-split-attack','31-split-attack','32-assign','33-use-ability','34'].map(n=>screens+'/live-'+n+'.png')
const film=out+'/turn.mp4'
if(!fs.existsSync(film)||timeline.some(f=>fs.statSync(f).mtimeMs>fs.statSync(film).mtimeMs)){
 const frames=await Promise.all(timeline.map(f=>sharp(f).resize(1440,900,{fit:'contain',background:'#06080f'}).png().toBuffer()))
 execFileSync(ffmpeg,['-v','error','-y','-framerate','1/3','-f','image2pipe','-c:v','png','-i','pipe:0','-an','-vf','fps=12','-c:v','libx264','-pix_fmt','yuv420p','-crf','16','-preset','veryfast','-movflags','+faststart',film],{input:Buffer.concat(frames)})
}
const shot=await sharp(set.table).resize(834,480,{fit:'inside'}).png().toBuffer()
const logo=await sharp(out+'/lockup-h-gold.svg',{density:160}).resize(540).png().toBuffer()
await sharp({create:{width:1200,height:630,channels:3,background:'#0b1020'}}).composite([{input:logo,left:330,top:22},{input:shot,left:183,top:135}]).jpeg({quality:90}).toFile(out+'/share.jpg')
fs.writeFileSync('src/generated.json',JSON.stringify(data))
console.log(data)
