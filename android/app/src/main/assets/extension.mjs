// Host bindings for single-file EchoMusic ESM extensions. Only JSON crosses the process boundary.
import * as entry from 'echo-plugin.js'
const hooks = new Map(), actions = new Map()
let state = {}, store = {}, result = []
const push = (type,value) => { if(result.length<8) result.push({type,value}) }
const toast = text => push('message',String(text).slice(0,128))
function register(kind, item) {
  const id = String(item.id || '')
  const label = String(item.title || item.label || id)
  const callback = item.onClick || item.onSelect || item.handler
  if(!id || typeof callback !== 'function' || actions.size >= 32) throw Error('Unsupported action')
  const key=kind+'/'+id
  actions.set(key,{kind,id:key,label,callback})
  return ()=>actions.delete(key)
}
const on = (name, fn) => {
  const key=name.toLowerCase()
  if(!hooks.has(key)) hooks.set(key,new Set())
  hooks.get(key).add(fn)
  return ()=>hooks.get(key).delete(fn)
}
const events={on}
for(const key of ['TrackChange','Play','Pause','Seek','TimeUpdate','Ended','Error'])
  events['on'+key]=fn=>on(key,fn)
const ctx = {
  id:'',events,
  githubAccelerator:{
    open:mirrors=>push('githubMirrors', mirrors.slice(0,48)),
    direct:()=>push('githubDirect',true)
  },
  storage:{get:async key=>store[key],set:async(key,value)=>{store[key]=value},remove:async key=>{delete store[key]}},
  toast:{info:toast,success:toast,error:toast,warning:toast},
  player:{
    get currentTime(){return {value:state.position/1000}},
    get duration(){return {value:state.duration/1000}},
    get currentTrack(){return state.track},
    get currentTrackId(){return {value:state.track?.id}},
    get isPlaying(){return state.playing},
    get isLoading(){return state.loading},
    seek:s=>push('seek',Math.round(Number(s)*1000)),
    toggle:()=>push('toggle'),next:()=>push('next'),prev:()=>push('previous'),
    play:()=>push('play'),pause:()=>push('pause')
  },
  commands:{register:(id,handler,meta={})=>register('command',{id,title:meta.title,handler})},
  ui:{
    addSongContextMenuItem:item=>register('song',item),
    playerbar:{register:item=>register('player',item)},
    sidebar:{addItem:item=>register('sidebar',item)},
    titlebar:{register:item=>register('title',item)}
  }
}
globalThis.dispatchEcho = async input=>{
  result=[]
  state=input.state
  if(input.event==='activate'){
    ctx.id=input.id
    store=Object.assign(Object.create(null),input.storage)
    await entry.activate(ctx)
  } else if(input.event==='action') await actions.get(input.action)?.callback(input.song || state.track)
  else if(input.event==='deactivate') await entry.deactivate?.(ctx)
  else for(const f of hooks.get(input.event)||[]) await f(input.event==='trackchange'?state.track:state)
  const out=JSON.stringify({actions:[...actions.values()].map(({id,kind,label})=>({id,kind,label})),storage:store,result})
  if(out.length>24000) throw Error("Result too large")
  return out.replace(/[^ -~]/g,c=>String.fromCharCode(92)+'u'+c.charCodeAt(0).toString(16).padStart(4,'0'))
}
