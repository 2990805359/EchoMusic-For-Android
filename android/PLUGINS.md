# EchoMusic Android 插件指南 · 0.1.7

打开「我的 → 设置 → 插件管理」。首次使用可以先安装「黑胶唱片」，再点底部歌曲打开封面页。开始播放时唱片旋转、唱针落下，暂停时停在当前位置。更改速度或卸载不影响原始封面与歌曲文件。

## 安卓适配

| 项目 | 可用操作 | 与桌面插件的区别 |
| --- | --- | --- |
| GitHub 加速源 | 镜像列表同步、测速、应用最快线路、恢复直连 | 适用于插件市场，客户端尚无应用自更新通道 |
| 黑胶唱片 | 旋转唱片、唱针动画，选择 12、24 或 36 秒每圈 | 用 Compose 重绘，支持封面页和同步歌词 |
| 静态主题 | 切换恋空和哈尼粉 | 使用原主题的色值生成渐变，未使用桌面图案和壁纸 |
| 界面与播放控件 | 调换播放页左右的模式和队列按钮 | 目前只提供两个预设顺序，未移植完整侧栏布局编辑器 |
| 取色歌词 | 播放页和歌词页使用封面色调 | 用低分辨率封面取样，无可用颜色时保留默认渐变 |
| 频谱可视化 | 播放页展示 36 段频谱 | 使用 Android Visualizer，离开前台时释放，不采集麦克风音频 |
| 随听工具 | 快进、后退、展示歌曲信息、统计切歌次数 | 附带的单文件 JS 示例，实际通过插件运行时注册，不需要网络 |

「官方插件源」可浏览 [EchoMusicPlugins](https://github.com/hoowhoami/EchoMusicPlugins) 的目录，点「在线刷新」从 GitHub 更新本次浏览的索引。初始列表来自版本 87443bb。标有安卓适配的项目使用内置原生实现，其他条目可在应用内查看详情和下载。目录更新不会自动安装或执行第三方脚本。

## GitHub 加速源

1. 先更新至 0.1.7。旧版缺少切换下载线路的接口。已安装同名桌面脚本时，请先卸载该脚本。
2. 在「可用插件」点「导入本地插件」，选择完整的 github-accelerator-1.2.0-android.1.zip 文件，点「安装但暂不启用」。也可打开「官方插件源」中的「GitHub 加速源」安装内置版本。两种方式任选一种。
3. 在「已安装」启用插件，点「选择加速源与测速」。也可以从「我的 → GitHub 加速源」进入。
4. 点「一键测速」测量各镜像读取公开插件目录的耗时。确认信任该服务后，点选线路或「应用最快」。新请求会使用所选线路。点「恢复直连」清除选择。停用插件或开启安全模式会暂停加速。

列表初始包含 21 个镜像，打开面板时每日尝试同步一次，也可以手动同步。第三方镜像可以看到请求链接并影响返回内容，请只使用可信服务。酷狗、音频和带查询参数的链接均不走镜像。

插件目录位于 examples/github-accelerator。运行 `python examples/github-accelerator/build.py` 可生成 app/src/main/assets/github-accelerator.zip。应用只接受与内置版本脚本一致的加速插件。修改脚本后请重新打包并构建应用。

## 添加仓库与下载

在「官方插件源」点「添加自定义仓库源」，输入 GitHub 仓库主页、作者/仓库名、分支目录或 HTTPS 索引直链。仓库根目录应提供 echo-plugins.json。验证成功后可切换和移除来源。移除来源不会卸载插件。

索引示例

```json
{"plugins":[{"id":"my-plugin","name":"我的插件","path":"my-plugin"}]}
```

目录中放置 manifest.json 和 main 指向的单文件 JS 模块。索引也可用 repo 指向独立 GitHub 仓库，或用 downloadUrl 提供 ZIP。ZIP 可用 sha256 声明摘要。在线下载上限为 1 MiB，入口上限为 128 KiB。下载期间显示已传输字节，服务器提供总大小时显示百分比。完成校验后自动安装，第三方脚本需在「已安装」手动开启。

安卓内置版本可直接离线安装。需要 Electron、桌面窗口、多文件依赖或未适配接口的插件可能无法安装或运行。

## 本地安装和使用

1. 点「导入本地插件」选择 ZIP，或直接在「可用插件」中安装示例「随听工具」。检查名称及权限，确认安装。
2. 在「已安装」中手动打开脚本开关。出现「正在运行」后，底部播放条、封面页的拼图图标可用。歌曲的更多菜单会出现插件的歌曲操作。命令也可从插件管理页运行。
3. 可停用、卸载，或打开安全模式暂停全部插件。安全模式保留启用状态，卸载会清除该插件的本机数据。更新本地插件前需先卸载旧版本。
4. 仅安装信任的插件。脚本在单独的 Android 隔离进程中运行，接口只提供有限曲目资料和播放状态，不提供酷狗账号、临时播放链接、原始文件路径、任意网络或文件读写。脚本超时会停止隔离进程并触发安全模式。尚需在不同机型上验证隔离进程、休眠恢复和后台播放的组合行为。

## 兼容范围

ZIP 中应包含唯一的 manifest.json 和一个打包好的 ES 模块入口，示例在 android/examples/listening-tools。清单包含 id、name、version、main，入口导出 activate(ctx)，可选 deactivate(ctx)。最多 80 项，展开后总计 1 MiB，入口最大 128 KiB，可同时安装 20 个项目。文件只在内存解析，不释放到共享存储。桌面组件、原生库、外部模块或动态导入不受支持。

- 支持 ctx.commands.register、ctx.ui.playerbar.register、ctx.ui.titlebar.register、ctx.ui.addSongContextMenuItem、ctx.ui.sidebar.addItem 的文字操作。标题栏命令合并到插件操作，侧栏入口放在「我的」。每个脚本最多 32 项。
- 支持 ctx.events.onTrackChange、onPlay、onPause、onTimeUpdate、onSeek、onError、onEnded 等播放通知。进度事件以秒级频率通知。当前实现会把队列位置变化也计作跳转。
- ctx.player 支持 currentTrack、currentTrackId.value、currentTime.value、duration.value、isPlaying、isLoading。播放时间使用秒。用户点选操作后可调用 seek、play、pause、next、prev、toggle 或 ctx.toast.info 等提示。每次点击执行一项效果。
- ctx.storage.get/set/remove 提供小型 JSON 数据存储，每个插件限约 12000 个字符。未实现完整 Vue 组件、网页 DOM、窗口、网络、音源、歌词解析器、备份、TCP、频谱、全局快捷键等桌面能力。只注册后台事件、没有菜单或命令的插件目前不能启用。

## 来源

接口参照 EchoMusic 的 docs/plugin-system.md 和 EchoMusicPlugins 的 docs/plugin-development.md。原生适配参考对应插件的说明和配置。插件目录和适配参考项目的 MIT 许可保存在 app/src/main/assets/plugin-license.txt 中。
