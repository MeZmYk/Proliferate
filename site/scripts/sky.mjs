import fs from 'node:fs'
let seed=418
const rand=()=>((seed=seed*16807%2147483647)/2147483647)
const many=(n,f)=>Array.from({length:n},(_,i)=>f(i)).join('')
const svg=(size,body)=>'<svg xmlns="http://www.w3.org/2000/svg" viewBox="'+size+'">'+body+'</svg>'
fs.writeFileSync('public/media/dial.svg',svg('-500 -500 1000 1000','<g stroke="#ebbf79" fill="none">'+
[302,313,373,379,425,438,440,471].map(r=>'<circle r="'+r+'" opacity="'+(r%2?.55:.24)+'"/>').join('')+
many(240,i=>'<path transform="rotate('+i*1.5+')" d="M0 439v'+(i%10===0?28:i%2?6:11)+'" opacity=".54"/>')+
many(12,i=>'<g transform="rotate('+i*30+')"><path d="M0 471 8 441 0 412 -8 441Z M0 426V303 M-108 409 0 313 108 409 M0 350 Q180 311 303 175" opacity=".72"/><circle cy="401" r="8"/><circle cy="401" r="3" fill="#f2c270"/><path d="M0 397l5 8h-10Z" transform="rotate(15)"/></g>')+
many(8,i=>'<path transform="rotate('+i*45+')" d="M0 371 263 -263 -371 0 263 263Z" opacity=".24"/>')+'</g>'))
fs.writeFileSync('public/media/dust.svg',svg('0 0 1300 760',many(360,i=>'<g fill="'+(i%3?'#ffd28b':'#d1c5ff')+'" opacity="'+(.1+rand()*.77).toFixed(2)+'" transform="translate('+Math.floor(rand()*1300)+' '+Math.floor(rand()*760)+')">'+(i%28?'<circle r="'+(.3+rand()*1.15).toFixed(1)+'"/>':'<path d="M0-6 1-1 5 0 1 1 0 6 -1 1 -5 0 -1-1Z"/>')+'</g>')))
