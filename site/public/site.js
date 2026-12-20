(()=>{
'use strict'
const $=(q,scope=document)=>scope.querySelector(q),all=(q,scope=document)=>Array.from(scope.querySelectorAll(q))
const motion=matchMedia('(prefers-reduced-motion: reduce)')
// the combat replay (captures/combat, recorded in the app): hero gallery slide, its lightbox and the Try the table button
const combatClip=v=>'/media/combat.'+(v.canPlayType('video/mp4')?'mp4':'webm')
const nav=$('#nav'),menu=$('.hamburger'),pop=$('.pop'),sound=$('#sound')
const toggleNav=open=>{nav.classList.toggle('open',open);menu.setAttribute('aria-expanded',String(open))}
menu.onclick=()=>toggleNav(!nav.classList.contains('open'))
document.addEventListener('keydown',e=>{if(e.key==='Escape'){if(nav.classList.contains('open')) menu.focus();toggleNav(false);pop.hidden=true}})
document.addEventListener('click',e=>{
 if(!e.target.closest('.hamburger'))toggleNav(false)
 if(!e.target.closest('.sound-area'))pop.hidden=true
})
const bar=$('.sticky-cta')
if(bar){
 const update=()=>{
 const demo=$('#demo').getBoundingClientRect()
 const controlsAtBottom=all('.gallerybar,[data-theme],.pads').some(el=>{const r=el.getBoundingClientRect();return r.bottom>innerHeight-88&&r.top<innerHeight})
 bar.hidden=$('.hero').getBoundingClientRect().bottom>65 || (demo.top<innerHeight&&demo.bottom>64) || $('#platforms').getBoundingClientRect().top<innerHeight || controlsAtBottom
 }
 addEventListener('scroll',update,{passive:true});addEventListener('resize',update);update()
}
all('[data-gallery]').forEach(g=>{
 const slides=all('[data-caption]',g),tabs=all('[data-slide]',g)
 const seq=$('.sequence',g)
 let current=0
 function playback(on){
 const video=$('video',seq),control=$('button',seq)
 if(on){if(!video.src)video.src=combatClip(video);video.play().catch(()=>playback(false))}
 else video.pause()
 control.setAttribute('aria-label',on?'Pause replay':'Play replay')
 }
 if(seq){
 const v=$('video',seq)
 $('button',seq).onclick=()=>playback(v.paused)
 v.onplay=()=>window.siteEvent('video_play',{chapter:'illustrated-combat'})
 // captions follow the beats of captures/combat (make-clip.mjs): to combat, three attackers, Attack, the block, damage
 v.ontimeupdate=()=>{const t=v.currentTime;$('span',seq).textContent=t<1.9?'Your main phase':t<11?'Choose attackers':t<14?'Rowan blocks':t<16.3?'Combat damage':'The blocker dies'}
 v.style.cursor='zoom-in'
 v.onclick=()=>{playback(false);openCombat()}
 document.addEventListener('visibilitychange',()=>{if(document.hidden)playback(false)})
 }
 
 function show(i){
 current=(i+slides.length)%slides.length
 slides.forEach((s,k)=>{s.hidden=k!==current;tabs[k].setAttribute('aria-pressed',String(k===current))})
 if(seq){
 seq.hidden=current!==1
 $('.shot',slides[1]).inert=!seq.hidden
 playback(!seq.hidden&&!motion.matches)
 }
 $('[data-current]',g).textContent=slides[current].dataset.caption
 }
 tabs.forEach((t,k)=>t.onclick=()=>show(k))
 $('[data-next]',g).onclick=()=>show(current+1)
 $('[data-prev]',g).onclick=()=>show(current-1)
 g.addEventListener('keydown',e=>{if(['ArrowRight','ArrowLeft'].includes(e.key)){e.preventDefault();show(current+(e.key==='ArrowRight'?1:-1));tabs[current].focus()}})
})
if(!motion.matches&&'IntersectionObserver'in window){
 const observer=new IntersectionObserver(entries=>entries.forEach(({target,isIntersecting})=>{
 if(!isIntersecting)return
 observer.unobserve(target)
 const t=performance.now(),n=Number(target.dataset.count)
 function frame(now){const x=Math.min(1,Math.max(0,(now-t)/820));target.textContent=Math.round(n*(1-(1-x)**3));if(x<1)requestAnimationFrame(frame)}
 requestAnimationFrame(frame)
 }))
 all('[data-count]').forEach(el=>observer.observe(el))
}
const dialog=$('dialog'),viewer=$('#enlarged')
function open(node,title){viewer.replaceChildren(node);$('#caption').textContent=title;dialog.showModal()}
$('.lightbox button').onclick=()=>dialog.close()
dialog.onclick=e=>{if(e.target===dialog)dialog.close()}
dialog.onclose=()=>{viewer.querySelector('video')?.pause();viewer.replaceChildren()}
all('[data-image]').forEach(b=>b.onclick=()=>{const img=new Image();img.src=b.dataset.image;img.alt=$('img',b).alt;open(img,img.alt)})
function openCombat(){
 const v=document.createElement('video');v.controls=true;v.muted=true;v.playsInline=true;v.loop=!motion.matches;v.src=combatClip(v)
 v.onplay=()=>window.siteEvent('video_play',{chapter:'combat'})
 open(v,'Combat capture · Attackers are declared and the red arrows point at the defending player. Rowan blocks, and the blocker dies.')
 v.play().catch(()=>{})
}
// "Watch it play" (owner Dec 19): the real gameplay recording, full size with controls, not the interactive demo
function openGameplay(){
 const v=document.createElement('video');v.controls=true;v.muted=true;v.playsInline=true
 const small=innerWidth<=700,webm=!v.canPlayType('video/mp4')
 v.src='/media/gameplay'+(small?'-960':'')+(webm?'.webm':'.mp4');v.poster='/media/gameplay-poster.webp'
 v.onplay=()=>window.siteEvent('video_play',{chapter:'gameplay'})
 open(v,'Real gameplay, recorded in the app: a four-player Commander turn against AI rivals.')
 v.play().catch(()=>{})
}
all('[data-watch]').forEach(a=>a.onclick=e=>{e.preventDefault();openGameplay()})
// "Watch it in action" (2026-12-20): nothing loads from YouTube until this click, then the privacy-enhanced
// youtube-nocookie.com player replaces the local thumbnail. Ctrl/middle click still opens YouTube in a new tab.
all('[data-yt]').forEach(a=>a.onclick=e=>{
 if(e.ctrlKey||e.metaKey||e.shiftKey||e.button)return
 e.preventDefault()
 const f=document.createElement('iframe')
 f.src='https://www.youtube-nocookie.com/embed/'+encodeURIComponent(a.dataset.yt)+'?autoplay=1&rel=0&modestbranding=1'
 f.title=a.getAttribute('aria-label').replace(/^Play the video: /,'').replace(/ \(plays from YouTube\)$/,'')
 f.allow='autoplay; encrypted-media; picture-in-picture; fullscreen';f.allowFullscreen=true;f.referrerPolicy='strict-origin-when-cross-origin'
 f.className='yt-player'
 a.replaceWith(f);f.focus()
 window.siteEvent?.('video_play',{chapter:'promo'})
})
// phones, tablets and Macs can't install a Windows app: offer to send the page to their PC instead
const onWindowsPC=/Windows NT/.test(navigator.userAgent)&&!/Mobile|Xbox/.test(navigator.userAgent)
// 2026-12-20 Mac app: a Mac (not a touch tablet that reports itself as one) gets the Mac download when there is one
const onMac=/Macintosh/.test(navigator.userAgent)&&!(navigator.maxTouchPoints>1)&&!!$('[data-mac-panel]')
if(onMac){
 all('[data-cta="get-store"]').forEach(a=>a.classList.replace('primary','secondary'))
 const p=$('[data-mac-panel]');p.parentNode.insertBefore(p,$('#platforms'))
 all('[data-install]').forEach(a=>{a.href='/download/#mac';a.querySelector('svg')?.remove();const s=a.querySelector('span');if(s)s.textContent='Download for Mac'})
}else if(!onWindowsPC){
 all('[data-not-windows]').forEach(el=>el.hidden=false)
 all('[data-cta="get-store"]').forEach(a=>a.classList.replace('primary','secondary'))
}
all('[data-send-link]').forEach(b=>b.onclick=async()=>{
 const url=b.dataset.sendLink,label=$('span',b)
 try{
  if(navigator.share){await navigator.share({title:'Proliferate: free Commander for Windows',text:'Install this on my PC:',url});return}
  await navigator.clipboard.writeText(url);label.textContent='Link copied. Paste it to yourself'
 }catch(e){if(e&&e.name!=='AbortError')label.textContent=url}
})
const film=$('[data-video]')
if(film)film.onclick=openCombat
const search=$('input[type=search]')
if(search)search.oninput=()=>{
 const q=search.value.toLowerCase().trim();let count=0
 all('.feature').forEach(el=>{el.hidden=!el.textContent.toLowerCase().includes(q);if(!el.hidden)count++})
 $('[data-results]').textContent=q?(count?count+' matching '+(count===1?'category':'categories'):'No matches. Try “deck” or “online”.'):''
}
const draw=$('.draw')
if(draw){let index=0;draw.onclick=()=>{if(!motion.matches)$('img',draw).animate([{transform:'rotateY(0)'},{transform:'rotateY(360deg)'}],{duration:580});$('.lost p').textContent=['You drew a land. Head home to play it.','You drew a map. The guide is a good place to start.','You drew a second chance.'][index++%3]}}
// Music and sounds (2026-12-17): one switch (#sound, and "Play with sound" on the hero video) for both. Off until the
// visitor turns it on (owner: music that starts on a random first click felt wrong). Nothing loads with the page: the
// game's battle theme is fetched and fades in when they press a sound button. Once on, it carries on across the site's
// pages (from their next click there: browsers need one per page). Muting stops everything at once; a hidden tab is
// silent (the audio context is suspended) and picks up where it was when the tab comes back.
const AUDIO_KEY='proliferate-audio',POS_KEY='proliferate-music-at'
let on=true,ctx,meta,playing=false,engaged=false,epoch=0,want='battle',music=null
const files=new Map(),voices=new Set()
try{on=localStorage.getItem(AUDIO_KEY)==='on'}catch{}
const probe=new Audio()
const format=probe.canPlayType('audio/ogg; codecs="vorbis"')?'ogg':'mp3'
// the battle theme (bridge/web/app/assets/music/battle.ogg) as Opus, MP3 for browsers without Ogg Opus; loop = the track's loopEnd
const TRACKS={battle:{url:'/media/music/battle.'+(probe.canPlayType('audio/ogg; codecs="opus"')?'ogg':'mp3'),loop:150,level:.35},menu:{url:'/media/menu.'+format,loop:120,level:.35}}
const toggles=()=>all('#sound,[data-music-toggle]')
function state(){
 const live=on&&playing
 sound.setAttribute('aria-pressed',String(on))
 sound.setAttribute('aria-label','Music and sounds')
 sound.title=!on?'Turn on music and sounds':live?'Mute music and sounds':'Play the music'
 all('[data-music-toggle]').forEach(b=>{b.setAttribute('aria-pressed',String(live));b.classList.toggle('is-playing',live);$('span',b).textContent=live?'Sound on':'Play with sound';b.title=live?'Mute music and sounds':'Play the music'})
 document.body.classList.toggle('playing',live)
 all('[data-theme]').forEach(b=>{const s=$('span',b);s.dataset.label??=s.textContent;s.textContent=live&&want==='menu'?'Back to the battle theme':s.dataset.label;b.setAttribute('aria-pressed',String(live&&want==='menu'))})
}
function context(){
 if(!window.AudioContext)return null
 ctx??=new AudioContext()
 if(ctx.state==='suspended'&&!document.hidden)ctx.resume().catch(()=>{})
 return ctx
}
function buffer(url){
 if(!files.has(url))files.set(url,fetch(url).then(r=>{if(!r.ok)throw Error(r.status);return r.arrayBuffer()}).then(a=>ctx.decodeAudioData(a)).catch(e=>{files.delete(url);throw e}))
 return files.get(url)
}
async function play(key,level=1){
 if(!context())return
 try{
 meta??=fetch('/media/audio.json').then(r=>r.json()).catch(()=>({gains:{}}))
 const [manifest,buf]=await Promise.all([meta,buffer('/media/'+key+'.'+format)])
 if(document.hidden)return
 const src=ctx.createBufferSource(),amp=ctx.createGain()
 src.buffer=buf;src.connect(amp);amp.connect(ctx.destination)
 amp.gain.value=Math.pow(10,(manifest.gains?.[key]||0)/20)*level
 voices.add(src);src.onended=()=>voices.delete(src)
 src.start()
 }catch{}
}
function position(){
 if(!music)return 0
 return ((ctx.currentTime-music.t0)%music.loop+music.loop)%music.loop
}
function remember(){try{if(music)sessionStorage.setItem(POS_KEY,JSON.stringify({key:music.key,at:position()}))}catch{}}
async function startMusic(){
 if(!on||document.hidden||!context())return
 if(music&&music.key===want){if(ctx.state!=='running')ctx.resume().catch(()=>{});return}
 const token=++epoch,key=want,track=TRACKS[key]
 engaged=true
 try{
 const buf=await buffer(track.url)
 if(token!==epoch||!on||document.hidden)return
 stopMusic(.25)
 // decoders that keep the MP3 encoder delay start with a few ms of silence: the loop skips it and stays track.loop long
 let lead=0
 if(buf.duration>track.loop+.004){const d=buf.getChannelData(0),max=Math.min(d.length,buf.sampleRate*.2);while(lead<max&&Math.abs(d[lead])<1e-4)lead++;lead/=buf.sampleRate}
 const src=ctx.createBufferSource(),amp=ctx.createGain()
 src.buffer=buf;src.loop=true;src.loopStart=lead;src.loopEnd=Math.min(buf.duration,lead+track.loop)
 src.connect(amp);amp.connect(ctx.destination)
 let at=0
 try{const saved=JSON.parse(sessionStorage.getItem(POS_KEY)||'null');if(saved?.key===key)at=Math.max(0,Math.min(track.loop-1,+saved.at||0))}catch{}
 const now=ctx.currentTime
 amp.gain.setValueAtTime(0,now);amp.gain.linearRampToValueAtTime(track.level,now+(motion.matches?.4:1.6))
 src.start(now,lead+at)
 music={src,amp,key,loop:track.loop,t0:now-at}
 playing=true;state()
 window.siteEvent?.('music_play',{track:key})
 }catch{if(token===epoch){engaged=false;playing=false;state()}}
}
function stopMusic(fade=0){
 if(!music)return
 remember()
 const {src,amp}=music,t=ctx.currentTime
 music=null;playing=false
 try{
 if(fade){amp.gain.cancelScheduledValues(t);amp.gain.setValueAtTime(amp.gain.value,t);amp.gain.linearRampToValueAtTime(0,t+fade);src.stop(t+fade+.02)}
 else src.stop()
 }catch{}
}
function setOn(value){
 on=value;epoch++
 try{localStorage.setItem(AUDIO_KEY,on?'on':'off')}catch{}
 if(on){startMusic();play('ui_open',.5);window.siteEvent?.('sound_on')}
 else{stopMusic();for(const v of voices){try{v.stop()}catch{}}voices.clear();pop.hidden=true;try{sessionStorage.removeItem(POS_KEY)}catch{}}
 state()
}
// music that was playing on the previous page of the site carries on with the visitor's first click, tap or key here
// (browsers allow sound only after one). Safari unlocks audio on touchend / click rather than pointerdown, so the
// listeners stay until the context really runs. A visitor who never turned the music on never hears it this way.
const firsts=['pointerdown','keydown','touchend','click']
function kick(e){
 if(e.type==='keydown'&&['Escape','Shift','Control','Alt','Meta','CapsLock'].includes(e.key))return
 if(e.target.closest?.('#sound,[data-music-toggle],[data-theme]'))return   // they act on their own (below)
 if(!on||document.hidden)return
 startMusic()
 if(music&&ctx?.state==='running')firsts.forEach(t=>removeEventListener(t,kick,true))
}
let carried=false
try{carried=on&&!!sessionStorage.getItem(POS_KEY)}catch{}
if(carried)firsts.forEach(t=>addEventListener(t,kick,{capture:true,passive:true}))
// the switch: the first press starts the music (it is on), then it mutes / unmutes everything
function toggle(){
 if(on&&!playing&&!engaged){startMusic();return}
 setOn(!on)
}
sound.onclick=()=>{toggle();if(on)pop.hidden=false}
document.addEventListener('click',e=>{if(e.target.closest('[data-music-toggle]'))toggle()})
all('[data-theme]').forEach(b=>b.onclick=()=>{
 want=playing&&want==='menu'?'battle':'menu'
 if(!on)setOn(true);else startMusic()
 pop.hidden=true;state()
})
all('[data-sample]').forEach(b=>b.onclick=()=>play(b.dataset.sample))
document.addEventListener('visibilitychange',()=>{
 if(!ctx)return
 if(document.hidden){remember();ctx.suspend().catch(()=>{})}
 else if(on){ctx.resume().catch(()=>{});if(engaged&&!music)startMusic()}
})
addEventListener('pagehide',remember)
// a small "Music" switch by the hero, so the control is easy to find (a [data-music-toggle] in the page is used instead)
const hero=$('.hero')
if(hero&&!$('[data-music-toggle]')){
 const b=document.createElement('button')
 b.type='button';b.className='music-chip';b.dataset.musicToggle=''
 b.innerHTML='<i aria-hidden="true">♪</i><span>Play music</span><b aria-hidden="true"><s></s><s></s><s></s></b>'
 const micro=$('.hero .micro')
 if(micro)micro.after(b);else{b.classList.add('music-chip-float');hero.append(b)}
}
state()
document.addEventListener('click',e=>{if(on&&e.target.closest('button,a,summary')&&!e.target.closest('.taste,#sound,[data-theme],[data-sample],[data-music-toggle]'))play(e.target.closest('.primary')?'ui_confirm':'ui_click',.4)})
all('.primary').forEach(b=>b.onpointerenter=e=>{if(on&&ctx&&e.pointerType==='mouse'&&navigator.userActivation?.hasBeenActive)play('ui_hover',.1)})
addEventListener('demo-event',({detail:d})=>{if(on&&d.sound)play(d.sound);window.siteEvent(d.event,{seconds:d.seconds,step:d.step})})
})()
