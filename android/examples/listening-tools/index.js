export function activate(ctx) {
  for (const step of [-10,10]) {
    ctx.ui.playerbar.register({
      id: step < 0 ? 'back' : 'forward',
      title: (step < 0 ? '后退' : '前进')+' 10 秒',
      onClick: () => ctx.player.seek(Math.max(0, Math.min(ctx.player.duration.value, ctx.player.currentTime.value + step)))
    })
  }
  ctx.ui.addSongContextMenuItem({
    id:'title',label:'查看曲名与演唱者',
    onSelect: song => ctx.toast.info(song.title+' · '+song.artist)
  })
  ctx.events.onTrackChange(async track=>{
    if(track) await ctx.storage.set('changes',(await ctx.storage.get('changes')||0)+1)
  })
  ctx.commands.register('count',async()=>ctx.toast.info('切换曲目 '+(await ctx.storage.get('changes')||0)+' 次'),{title:'查看切歌次数'})
}
