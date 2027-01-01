// Bundle only the original KuGouMusicApi modules used by the native client.
// Android supplies the transport. This never starts a server or a browser.
const fs = require('node:fs')
const path = require('node:path')
const esbuild = require('esbuild')
const modules = `
 effects_artist effects_brand effects_brand_detail effects_match get_model privilege_lite search audio_match search_hot search_suggest top_song top_album artist_lists playlist_tags top_playlist rank_list rank_audio
 playlist_detail album_detail album_songs artist_audios_new artist_detail artist_follow artist_unfollow user_follow krm_audio playlist_track_all playlist_track_all_new
 everyday_recommend everyday_style_recommend personal_fm recommend_songs
 youth_union_vip youth_day_vip youth_day_vip_upgrade youth_listen_song user_verify song_auth song_url_auth song_url search_lyric lyric
 user_playlist user_vip_detail user_detail user_grade_info user_history user_cloud user_cloud_url user_cloud_del user_cloud_upload import_playlist
 comment_music comment_floor login_qq_qr_create login_qq_qr_check login_wx_check login_qr_key login_qr_check captcha_sent login_cellphone
 longaudio_search longaudio_album_audios video_url
 playlist_tracks_add playlist_tracks_del playlist_add playlist_update playlist_del
`.trim().split(/\s+/)
const base = path.resolve(__dirname, '../../server')
const out = path.resolve(__dirname, '../app/src/main/assets')
const entry = `
globalThis.self = globalThis
globalThis.ascii = s => s.replace(/[^ -~]/g, c => String.fromCharCode(92)+'u'+c.charCodeAt(0).toString(16).padStart(4,'0'))
globalThis.URLSearchParams = class {
  constructor(values){this.values=values}
  toString(){return Object.entries(this.values).map(([k,v])=>encodeURIComponent(k)+'='+encodeURIComponent(v)).join('&')}
}
globalThis.URL = class {
  constructor(path,base){this.href=path.startsWith('auth://tauth.qq.com/') ? path : resolveUrl(base,path)}
  toString(){return this.href}
}
globalThis.navigator = {}
globalThis.window = undefined
globalThis.console = {log(){}, info(){}, warn(){}, error(){}, debug(){}}
globalThis.process = {env:{platform:'lite'}, argv:[], browser:true}
globalThis.Buffer = require('buffer/').Buffer
globalThis.crypto = {getRandomValues(a) {
    new Uint8Array(a.buffer, a.byteOffset, a.byteLength).set(Buffer.from(randomHex(a.byteLength), 'hex'))
    return a
}}
const {createRequest, calculateMid} = require('../../server/util')
const api = { ${modules.map(id=>id+":require('../../server/module/"+id+"')").join(',')} }
globalThis.invoke = async () => {
  const {module, args, profile, installation} = JSON.parse(input())
  const cookie = {KUGOU_API_MID:calculateMid(installation), ...profile}
  // Use a stable per-install ID for the login modules, as the desktop server does.
  // No hardware identifiers, phone number, or prior account are used as a device ID.
  if (module.startsWith("login_") || module === "captcha_sent") {
    cookie.KUGOU_API_GUID = installation
    cookie.KUGOU_API_DEV = installation.slice(0, 10).toUpperCase()
    cookie.KUGOU_API_MAC = "02:00:00:00:00:00"
  }
  if (module === "audio_match") args.data = Buffer.from(args.data,"base64")
  // Only byte ranges cross the JS boundary. The host reads the selected file.
  if (module === 'user_cloud_upload') {
    args.data = {length:args.size, slice(start,end){return {nativePart:true,start,end}}}
  }
  try {
    // captcha_sent passes mid under a short name. Normalize it for the shared client.
    const request = module === "captcha_sent"
      ? options => createRequest({...options, baseURL: "https://login-user.kugou.com",
          cookie: {KUGOU_API_MID:cookie.KUGOU_API_MID}})
      : module === "youth_listen_song"
        ? options => createRequest({...options, encryptType:"android"})
        // The desktop HTTP CDN has no matching TLS certificate. Use the same
        // public catalogue on the HTTPS mobile service.
        : ["effects_artist", "effects_brand", "effects_brand_detail", "effects_match"].includes(module)
          ? options => createRequest({...options, baseURL:"https://mobileservice.kugou.com"})
          : createRequest
    let saved
    const res = await api[module]({...args, cookie}, !['user_cloud_upload', 'user_cloud_del'].includes(module) ? request : async options => {
      const response = await request(options)
      // createRequest already parses plaintext JSON. Preserve it before the upload
      // module attempts to decode the binary response.
      if (['/v1/add_files', '/v1/del_files'].includes(options.url) && !Buffer.isBuffer(response.body)) saved = response.body?.status
      return response
    })
    if (module === 'user_cloud_upload' || module === 'user_cloud_del') {
      return JSON.stringify({body:{status:Number(saved ?? res.body?.status) || 0}})
    }
    if (res.headers?.['ssa-code']) throw Error('需在酷狗完成安全验证')
    return JSON.stringify({body:res.body})
  } catch (e) {
    const code = Number(e?.body?.error_code || e?.body?.errcode) || 0
    if (module.startsWith("youth_")) return JSON.stringify({error: e?.body?.status === 0 ? "接口状态 0" : "奖励请求失败", code})
    if (module === "login_cellphone" && code === 34175 && Array.isArray(e.body?.data?.info_list)) {
      return JSON.stringify({body: e.body})
    }
    if (module.startsWith("login_") || module === "captcha_sent") {
      // Do not echo service messages, phone numbers or request payloads into the UI.
      const msg = e?.body?.msg
      const challenge = typeof msg === 'string' && msg.includes('安全验证')
      const network = typeof msg === 'string' && msg.includes('无法连接')
      const error = challenge ? '请在酷狗客户端完成安全验证' :
        network ? '无法连接酷狗，请检查网络' :
        (module === "captcha_sent" ? "验证码发送失败，请稍后重试" :
         module === "login_cellphone" ? "登录失败，请检查验证码或重新获取" : "无法查询扫码状态")
      return JSON.stringify({error: error + (code ? '（' + code + '）' : ''), code, challenge})
    }
    if (["user_verify", "song_auth", "song_url_auth", "song_url", "user_cloud_url"].includes(module)) {
      return JSON.stringify({error:"酷狗未返回可播放的音频", code})
    }
    if (module === "playlist_update" || module === "playlist_del" || module === "import_playlist" || module === "user_cloud_upload" || module === "user_cloud_del")
      return JSON.stringify({error:"酷狗未接受该操作" + (code ? "（"+code+"）" : ""), code})
    const reason = e?.body?.errmsg || e?.body?.error_msg || e?.body?.error || e?.body?.msg || e?.message
    return JSON.stringify({error: typeof reason === 'string' ? reason.slice(0,120) : '服务暂不可用，请稍后重试'})
  }
}
`
async function build(){
  fs.mkdirSync(out, {recursive: true})
  await esbuild.build({
    stdin:{contents:entry, resolveDir:__dirname}, target:'es2020', platform:'browser',
    outfile:path.join(out,'music-api.js'), bundle:true, minify:true,
    nodePaths:[path.resolve('node_modules')], legalComments:'eof',
    plugins:[{name:'android', setup(build){
      // Use the default FM mode only. Do not bundle the optional native token extension.
      // Keep the temporary QQ cookies separate from the KuGou login request.
      build.onLoad({filter:/login_qq_qr_check[.]js$/},({path})=>({
        contents:fs.readFileSync(path,"utf8").replace('cookieToString(params?.cookie)', 'cookieToString(params.qqCookie)')
      }))
      build.onLoad({filter:/personal_fm\.js$/},({path})=>({contents:fs.readFileSync(path,"utf8").replace(/const U_INFO_KEY[\s\S]*?const parseJSONParam =/,"const buildUInfo = () => { throw Error(); }; const parseJSONParam =")}))
      build.onResolve({filter:/^(axios|url|crypto|\.\/generate_simulate)$/}, ({path})=>({path, namespace:'native'}))
      build.onLoad({filter:/.*/,namespace:'native'}, ({path})=>{
        const contents = path==='axios' ? `
          module.exports = async options=>{
            if (options.data?.nativePart) {
              options.partStart = options.data.start
              options.partEnd = options.data.end
              delete options.data
            }
            if (options.data && typeof options.data === "object" && !Buffer.isBuffer(options.data)) options.data = JSON.stringify(options.data)
            const result = JSON.parse(http(ascii(JSON.stringify(options))))
            if (result.error) throw result.error
            if (result.binary) result.data = Buffer.from(result.binary,'base64')
            return result
          }` : path==='./generate_simulate' ?
          'exports.generateSimulate = () => { throw "请在酷狗客户端完成验证" }' :
          path==="crypto" ? `
          exports.createHash = algorithm => {
            if (algorithm !== "md5") throw Error("Unsupported digest")
            return {update: value => ({digest: () => require("crypto-js/md5")(value).toString()})}
          }` : "module.exports = {}"
        return {contents, resolveDir: __dirname}
      })
      build.onLoad({filter:/util[\\/]config\.json$/}, ({path})=>{
        const config = JSON.parse(fs.readFileSync(path))
        return {loader:'json', contents:JSON.stringify(Object.fromEntries(
            ['apiver','appid','liteAppid','clientver','liteClientver','srcappid','qq_lite_appid','qq_appid'].map(k=>[k,config[k]])
        ))}
      })
    }}]
  })
  const names = 'home search heart heart-filled music music-plus playlist list-details clock history skip-back skip-forward player-skip-back player-skip-forward player-play player-pause player-play-filled player-pause-filled player-track-next player-track-prev volume volume-2 volume-3 player-stop brand-netease-music message-circle share dots arrow-left chevron-down chevron-right chevron-left chevron-up x plus minus check moon sun settings adjustments adjusters sliders playlist-add playlist-x repeat repeat-once arrows-shuffle sort-ascending switch-horizontal player-record disc headphones microphone radio compass user user-circle cloud folder folder-plus device-mobile logout login qrcode star trash arrow-down arrow-up refresh dots-vertical download filter external-link album chart-bar video device-tv bolt calendar headphones-filled player-playlist bars-three menu-2 bell info-circle pencil copy palette language world equal-sign wave-sine waves clock-pause grip-vertical brand-android diamond puzzle brand-qq brand-wechat clipboard-list vinyl brush upload'.split(' ')
  const file = {}
  for(const name of names){
    const filled = name.endsWith('-filled')
    const svg = path.resolve('node_modules/@tabler/icons/icons',filled?'filled':'outline',name.replace(/-filled$/,'')+'.svg')
    if(!fs.existsSync(svg)) continue
    const paths = Array.from(fs.readFileSync(svg,'utf8').matchAll(/<path d="([^"]+)"/g),m=>m[1])
    if(paths.length) file[name]=paths.join(' ')
  }
  fs.writeFileSync(path.join(out,'icons.json'), JSON.stringify(file))
  const notices = ['@tabler/icons','buffer','base64-js','ieee754','big-integer','crypto-js','node-forge','pako'].map(n=>{
    const dir = 'node_modules/'+n
    const license = fs.readdirSync(dir).find(x=>/^license(\.|$)/i.test(x))
    if (!license) throw Error(n)
    return n+'\n'+fs.readFileSync(dir+'/'+license,'utf8')
  })
  fs.writeFileSync(path.join(out,'notices.txt'), 'KuGouMusicApi\n'+fs.readFileSync(base+'/LICENSE','utf8')+'\n'+notices.join('\n')+'\nRE2/J 1.8\n'+fs.readFileSync('re2j-LICENSE.txt','utf8'))
}
build().catch(e=>{console.error(e);process.exitCode=1})
