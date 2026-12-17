// Android adaptation of T-T2333/github-accelerator. GPL-3.0, see NOTICE.
// The host only presents these public mirror candidates on an explicit tap.
const bundled = [
  {
    "base": "https://cdn.crashmc.com",
    "region": "美国"
  },
  {
    "base": "https://gh-proxy.org",
    "region": "美国"
  },
  {
    "base": "https://gh.chjina.com",
    "region": "美国"
  },
  {
    "base": "https://gh.ddlc.top",
    "region": "美国"
  },
  {
    "base": "https://gh.idayer.com",
    "region": "美国"
  },
  {
    "base": "https://gh.monlor.com",
    "region": "美国"
  },
  {
    "base": "https://gh.xxooo.cf",
    "region": "美国"
  },
  {
    "base": "https://gh.zwy.one",
    "region": "美国"
  },
  {
    "base": "https://ghfile.geekertao.top",
    "region": "美国"
  },
  {
    "base": "https://ghproxy.cxkpro.top",
    "region": "美国"
  },
  {
    "base": "https://ghpxy.hwinzniej.top",
    "region": "美国"
  },
  {
    "base": "https://git.yylx.win",
    "region": "美国"
  },
  {
    "base": "https://github.boki.moe",
    "region": "美国"
  },
  {
    "base": "https://github.ednovas.xyz",
    "region": "美国"
  },
  {
    "base": "https://github.geekery.cn",
    "region": "美国"
  },
  {
    "base": "https://gitproxy.mrhjx.cn",
    "region": "美国"
  },
  {
    "base": "https://hk.gh-proxy.org",
    "region": "香港"
  },
  {
    "base": "https://cdn.gh-proxy.org",
    "region": "其他"
  },
  {
    "base": "https://edgeone.gh-proxy.org",
    "region": "其他"
  },
  {
    "base": "https://ghproxy.net",
    "region": "其他"
  },
  {
    "base": "https://wget.la",
    "region": "其他"
  }
]

export function activate(ctx) {
  if (!ctx.githubAccelerator) {
    ctx.commands.register("upgrade", () => ctx.toast.info("请将 EchoMusic Android 更新至 0.1.7 或以上，保留插件即可。"),
      {title: "需要 EchoMusic Android 0.1.7 或以上"})
    return
  }
  const open = () => ctx.githubAccelerator.open(bundled)
  ctx.commands.register("mirrors", open, {title: "选择加速源与测速"})
  ctx.commands.register("direct", () => ctx.githubAccelerator.direct(), {title: "恢复 GitHub 直连"})
  ctx.ui.sidebar.addItem({id: "mirrors", label: "GitHub 加速源", onClick: open})
}
