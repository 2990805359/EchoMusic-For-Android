<div align="center">

<img src="docs/icon.png" width="128" height="128" alt="EchoMusic For Android">

# EchoMusic For Android

一款用 Kotlin、Jetpack Compose 和 Media3 构建的 Android 音乐播放器。
听在线音乐，管理本地音频和酷狗音乐云盘。

**[下载最新版](https://github.com/orangetree618/EchoMusic-For-Android/releases/latest)** · [更新日志](docs/versions.md) · [历史版本](https://github.com/orangetree618/EchoMusic-For-Android/releases) · [从源码构建](#从源码构建)

[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](android/app/build.gradle)
[![已发布版本](https://img.shields.io/badge/release-0.1.43-4C8DFF)](https://github.com/orangetree618/EchoMusic-For-Android/releases/tag/v0.1.43)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.3.10-7F52FF?logo=kotlin&logoColor=white)](android/build.gradle)
[![License](https://img.shields.io/badge/license-GPL--3.0--only-blue)](LICENSE)
[![Status](https://img.shields.io/badge/status-%E6%B5%8B%E8%AF%95%E7%89%88-orange)](https://github.com/orangetree618/EchoMusic-For-Android/releases)

</div>

这是 [EchoMusic 桌面版](https://github.com/hoowhoami/EchoMusic) 的非官方 Android 移植，与酷狗无官方隶属关系。在线内容、音质和下载权限取决于账号、地区及服务可用性。

> [!IMPORTANT]
> **本项目由作者在 AI 辅助下开发，目前处于测试阶段。** 部分功能可能出现错误或与设备不兼容。使用前请备份本机歌单、设置和重要文件，涉及账号、云盘或文件删除的操作请仔细确认。
>
> 本项目按现状提供，不保证功能始终可用或数据不会丢失。请自行评估使用风险。在适用法律允许的范围内，作者对因使用或无法使用本软件造成的数据丢失、账号异常及其他损失不承担责任。

## 下载与安装

[下载 v0.1.43 标准版 APK](https://github.com/orangetree618/EchoMusic-For-Android/releases/download/v0.1.43/EchoMusic-Android-0.1.43-standard.apk) · [查看发布说明与 SHA-256](https://github.com/orangetree618/EchoMusic-For-Android/releases/tag/v0.1.43) · [查看对应源码](https://github.com/orangetree618/EchoMusic-For-Android/tree/v0.1.43)

| 项目 | 说明 |
| --- | --- |
| 系统要求 | Android 8.0（API 26）及以上 |
| 处理器架构 | arm64-v8a、armeabi-v7a、x86、x86_64，一个 APK 覆盖以上架构 |
| 应用 ID | `com.hoowhoami.echomusic.mobile` |
| 源码版本 | 0.1.43（44） |

**已安装早期 0.1.43 的用户请重新下载并覆盖安装。** 本次沿用 0.1.43（44），应用内检查更新不会提示同版本修复。标准版使用与原版一致的调试签名，自行构建的 APK 可能使用不同签名。

## 快速上手

| 想做什么 | 在哪里操作 |
| --- | --- |
| 播放手机里的音乐 | 打开「我的 → 本地音乐」，点右上角「⋮」，选择「扫描歌曲」或「从设备导入音乐」。本地歌曲可添加到本机歌单。 |
| 备份本机歌单 | 打开本机歌单，点「⋮ → 导出歌单」保存 TXT。配置只记录曲目信息和匹配线索，不包含音频、封面图片或歌词正文。 |
| 恢复本机歌单 | 点「我的 → 本机歌单 → 导入」选择 TXT。只关联已收录的本地音源。灰色歌曲可在「本地音乐」扫描或导入对应文件后自动恢复。重名歌单会另存。 |
| 歌单内搜索 | 点放大镜，直接输入歌名、歌手或专辑。已载入的歌曲立即参与筛选，其余歌曲在后台加载。搜索时「全选」只选择匹配的歌曲。 |
| 调整歌曲顺序 | 在歌单的「⋮ → 歌曲排序」选择排序方式。自建和本机歌单支持手动排序，长按歌曲进入多选，再长按右侧三横线拖动。靠近上下边缘会自动滚动。自建歌单的手动顺序按账号保存在本机。 |
| 修改歌单信息 | 在普通自建歌单或本机歌单点「⋮ → 编辑歌单」，可以更换封面、改名和填写简介。 |
| 清空歌单下载 | 在自建或收藏歌单点「⋮ → 清空下载文件」。确认后删除本应用下载的对应文件，保留在线歌单。共用这些文件的其他歌单也会受到影响。 |
| 导入已有歌单 | 登录后，在「我的」页面找到「自建歌单」标题右侧的「导入歌单」，支持链接、截图和歌名列表。 |
| 切换首页歌单 | 点首页「推荐歌单」标题，选择「推荐歌单」或「Hi-Res 歌单」。点右侧「更多」查看当前分类的完整列表。 |
| 按分类选歌单 | 「发现 → 歌单」默认展示推荐。点左侧「全部分类」选择标签。再次打开分类，点右上角「重置」或「场景」上方的「推荐」返回默认列表。 |
| 浏览排行榜 | 从首页或发现页进入「排行榜」，左右滑动切换分类。 |
| 查看新专辑和新歌 | 发现页默认打开「新歌速递」。点「新碟上架」可浏览专辑。两个页面都可按华语、欧美、日本或韩国筛选。 |
| 查找歌手 | 在「发现 → 歌手」选择性别和类型，横滑下方的字母栏，按首字母筛选。点头像查看作品数量、粉丝、生日和简介，点「查看详情」展开资料。登录后可关注或取消关注。单曲默认按「最新」排序，点下拉菜单可切换到「最热」。 |
| 打开酷狗分享 | 将歌曲、歌手或公开歌单的酷狗链接粘贴到搜索框，点「搜索」。整段分享文案也可以。歌曲默认在播放页暂停，想直接播放可在「设置 → 播放体验」开启「跳转歌曲分享链接后自动播放」。 |
| 回到顶部或刷新 | 在首页或发现再次点当前底部标签可回到顶部，已在顶部时再点刷新。首页的风格推荐可以一直向下滚动查看本次返回的全部歌曲。 |
| 减少动画和调整缓存 | 「设置 → 外观 → 减少动画」可减少页面过渡、排序和播放动画。「设置 → 缓存管理 → 页面缓存上限」支持不限，内存紧张时建议保留上限。 |
| 导出排错日志 | 在「设置 → 其他」开启「获取日志」，复现问题后进入「查看日志」。右上角依次是下载、复制、清空。日志过大时请用下载，导出前请检查隐私。 |
| 隐藏封面上的歌词 | 打开播放页的「歌词设置」，关闭默认开启的「封面歌词」。仍可切换到歌词页查看完整歌词。 |
| 切换歌曲封面 | 打开「设置 → 外观 → 歌曲封面设置」。首次开启默认使用全屏封面，也可选择唱片或黑胶。关闭后恢复默认封面，重新开启时恢复上次选择。全屏优先加载原图，唱片封面在播放时居中放大，暂停后从右侧露出少量唱片。 |
| 展开设置项 | 进入设置时所有分类默认收起，点标题展开或收起。从子页面返回时保留展开状态。「下载设置」位于「缓存管理」下方，插件管理和通知权限位于「其他」，版本信息和检查更新位于「关于」。 |
| 查看播放音质 | 恢复上次播放的在线歌曲时，应用会先读取缓存并查询可用音质。打开播放页，在进度条下方查看音质，无需先点播放。 |
| 调整歌单权限 | 打开酷狗自建歌单，点刷新按钮旁的「⋯ → 歌单隐私权限」，选择公开或私密并确认同步。 |
| 返回刚才的搜索结果 | 点搜索词可查看联想建议。收起键盘后建议仍保留，再按系统返回键可恢复结果。点左侧箭头退出后，从首页重新搜索时输入框会清空。 |
| 定位正在播放的歌曲 | 在歌单或播放队列中点右下方的唱片按钮。停止滚动 2.5 秒后按钮会隐藏，滑动列表即可再次显示。 |
| 切换播放页歌词样式 | 打开「设置 → 歌词 → 仿 Apple Music 歌词样式」。逐字歌词支持扫光、上浮、长音辉光和错落滚动，Android 12 及以上支持距离模糊。当前歌词和译文一起居中。减少动画时保留扫光。通过「导入本地歌词」选择带时间轴的 UTF-8 TTML，可显示文件提供的对唱、和声和振假名。默认关闭，不影响封面、桌面和状态栏歌词。 |
| 歌词 HDR 增强 | 开启仿 Apple Music 样式后可见，默认关闭。需要 Android 16 及以上、硬件加速和能报告 HDR/SDR 亮度比的 HDR 屏幕。开启后随可用亮度增强已唱部分的长音辉光。减少动画、使用 Ultra HDR 封面或只有逐行时间时沿用普通亮度。 |
| 调整歌词排版 | 进入播放页的「歌词设置」或「设置 → 歌词 → 歌词设置」，选择居左、居中或居右，分别调整原文字号和译文字号。封面页歌词有独立的字号设置。 |
| 解锁桌面歌词 | 下拉通知栏，点播放卡片上的锁。也可以在「设置 → 歌词 → 歌词设置 → 桌面歌词」中解锁。 |
| 找到本地音频文件 | 打开歌曲右侧的「⋯ → 定位歌曲所在位置」。应用会高亮该文件，「歌曲信息」中也可查看本机位置。 |
| 更换歌词字体 | 在「设置 → 歌词 → 歌词设置 → 歌词字体」中预览或导入 TTF、OTF、TTC 文件。 |

### 给本地和云盘歌曲补全封面与歌词

1. 在「我的 → 本地音乐」点右上角「⋮ → 一键刮削封面和歌词」。在「我的 → 音乐云盘」点刷新旁的刷子即可刮削，点向上箭头可上传音乐。长按图标可查看功能名。本地扫描时也会尝试自动匹配。
2. 有多个候选时，点击歌曲右侧「⋯」前的 **圆圈感叹号**，预览版本后再确认。云盘歌曲也可以单独搜索封面或歌词。
3. 如果选错了，打开「⋯」选择 **重新匹配** 或 **删除匹配信息**。删除后可通过「重新匹配」再次选择。

匹配时会向酷狗查询歌曲信息。结果保存在本机应用数据中，原音频和云盘文件保持不变。系统文件管理器能否直接打开所在目录取决于设备和文件提供方。

## 更多功能

- **播放与音质**　启动应用后，通知栏会显示上次播放的歌曲，队列为空时提示选歌。支持锁屏、通知栏和耳机控制，可调整音质、歌曲过渡、音量均衡、播放速度及下载备用音质。
- **歌词与音效**　歌词页、桌面和状态栏支持卡拉 OK 式连续高亮。优先使用逐字时间，只有逐行时间时，仿 Apple Music 样式会整行高亮，其他样式会估算进度。另支持翻译、音译、均衡器和音效管理。
- **在线曲库**　支持推荐、歌单、歌手、专辑、有声内容、MV、评论和分类搜索。可通过验证码或扫码登录酷狗账号。
- **投放与扩展**　支持在局域网内发现兼容的 DLNA 设备，也可通过插件管理导入扩展。

### 插件模块的开发计划

最初临时起意，想把桌面端的插件模块移植到 Android 上。实际动手后发现，移植比预想中复杂得多，所以暂时不打算继续开发。**应用里的插件模块目前还是半成品，但不影响其他功能的正常使用。**

点首页搜索栏旁的「酷狗奖励」图标即可打开内置的酷狗奖励助手。开启「进入应用自动领取概念 VIP」后，每个账号每天（北京时间）首次显示首页约一秒后会尝试领取奖励。若只获得畅听 VIP，助手会尝试升级。顶部提示显示核实后的概念 VIP 到期时间或失败原因，失败后可在助手中手动重试。

「听完歌曲自动上报」可单独开关。自然播放完符合条件的在线歌曲后，助手会提交听歌记录，上报成功后显示「完成」。

### 播放页歌词

在「设置 → 歌词」开启「仿 Apple Music 歌词样式」后，原文和译文在上下边缘以相同的速度淡出。拖动进度条可预览目标位置的歌词，松手后跳转。点击歌词行也可跳到对应时间。

已有歌词时，在播放页打开「歌词设置 → 导入歌词」，选择 UTF-8 编码的 LRC、YRC、已解码 KRC 或带时间轴的 TTML。没有歌词时可直接点「导入本地歌词」。

### 桌面与状态栏歌词

首次开启时，请按提示授予悬浮窗权限。桌面歌词开启后立即显示，暂停时也会保留。锁定后，触摸会穿透歌词区域，锁定或解锁时会返回桌面并显示提示。

在「设置 → 歌词 → 状态栏歌词」中可调整位置、宽度、字号和双色高亮，也可重置所有参数。长句会跟随演唱进度横向移动。默认暂停约 3 秒后隐藏，开启「暂停时显示歌词 / 歌名」即可常显。

### 本机歌单备份与恢复

TXT 文件采用 UTF-8 编码，包含歌单名称、简介、曲目顺序、歌名、歌手、专辑、时长和可用的刮削定位信息。请单独备份音乐文件和手动导入的歌词。自定义本机歌单封面保存在当前设备上。

可以先导入 TXT，再把音频复制到手机并在「本地音乐」中扫描。匹配会优先使用歌曲哈希，再核对标题、歌手、专辑和时长。多个版本难以区分时保留灰色条目，播放全部会跳过这些歌曲。点灰色条目会提示「本地没有此歌曲音源」。

在线刮削的封面和歌词需要相应资源仍可访问。旧版只在设备上保存了歌词正文时，导出会记录内容指纹，恢复时尝试在候选版本中查找相同内容。手动导入的歌词文件需要另行导入。

### 应用更新与 GitHub 加速

标准版默认在打开应用或从后台返回时检查 GitHub 正式版。在「设置 → 关于」开启「关闭更新」后，不再自动检查或弹出更新提醒。选择「稍后」会在下次打开时再次提醒。勾选「此版本不再提示」只会跳过该版本的自动提醒，后续新版本仍会提示。随时可在「设置 → 关于 → 检查更新」手动检查。有新版本时，弹窗会列出更新内容、安装包大小和下载线路。下载时可在进度条右下角查看实时速度。

下载中点线路右侧的「切换源」可临时换源，不会改变默认线路。网络中断后可继续下载同一个安装包。支持断点续传的线路会从上次的位置继续，若线路只返回完整文件，仍需传输已下载部分。系统清除缓存后需重新下载。

「设置 → 下载设置 → 更新下载低速自动换源」默认每 8 秒检查一次平均速度，低于 100 KB/s 时尝试其他线路。可调整阈值或关闭自动换源。

打开「设置 → 下载设置 → GitHub 加速源」，点击「一键测速」，可手动选择线路、应用最快线路或开启自动选择。选择「恢复直连」即可停用镜像。

测速使用公开插件目录。版本信息直接从 GitHub 获取，APK 按所选线路下载。镜像服务可看到请求链接，请仅选择可信线路。应用会核对安装包大小、SHA-256 和包名，再交给系统确认安装。若系统提示需要授权，请允许 EchoMusic 安装应用，返回后点「安装」。

### 本机诊断日志

「获取日志」默认关闭。开启后会在应用私有目录中记录页面切换、触摸动作与时长、播放状态、接口名称、响应码、耗时和异常类型等信息。不会记录登录凭据、请求正文或搜索原文。默认上限为 10 MB，达到上限后清理旧记录。可选预设容量、不限或自定义 KB、MB、GB。关闭开关停止新增记录，若需删除已有记录，请先在日志页点清空。

## 从源码构建

本仓库独立维护 Android 版。使用 Android Studio 时，请打开 [android/](android/) 目录。命令行构建无需另行克隆桌面版或启动接口服务器。

准备 JDK 17 或 21、Android SDK Platform 36 和 Build Tools 35.0.1。以下命令从仓库根目录开始执行。首次运行 Gradle 和 Robolectric 需要联网下载依赖。

**Windows PowerShell**

```powershell
Set-Location android
.\gradlew.bat :app:assembleOptimized
```

**macOS / Linux**

```bash
cd android
./gradlew :app:assembleOptimized
```

生成的安装包位于 `android/app/build/outputs/apk/optimized/app-optimized.apk`。该构建类型关闭了调试功能，仍使用调试签名。

<details>
<summary>并行安装、自动化测试与接口资源构建</summary>

以下命令在 `android/` 目录执行。Windows PowerShell 下将 `./gradlew` 替换为 `.\gradlew.bat`。

```bash
# 使用 .preview 应用 ID，与标准版共存
./gradlew -PparallelInstall :app:assembleOptimized

# 核心模块与 Android 单元测试
./gradlew :core:test :app:testDebugUnitTest

# 静态检查
./gradlew :app:lintDebug
```

常规 Android 构建直接使用随仓库提供的接口资源，无需 Node.js、Electron 或 Rust。只有重新打包接口资源时才需要 Node.js，执行以下命令会更新应用内置资源。

```bash
cd api
npm ci
npm run build
```

</details>

### 目录说明

| 目录 | 用途 |
| --- | --- |
| [android/app](android/app) | Compose 界面、播放服务、系统集成与应用测试 |
| [android/lyrics](android/lyrics) | 原生歌词渲染、TTML 解析与相关测试，随 app 模块编译 |
| [android/core](android/core) | 数据模型、接口适配、传输逻辑和 JVM 测试 |
| [android/api](android/api) 与 [server](server) | 接口打包脚本及 KuGouMusicApi 源码，已包含在仓库中 |
| [android/examples](android/examples) | 插件示例 |
| [RELEASE_NOTES](RELEASE_NOTES) | 各版本更新内容、安装包校验值与对应源码 |

## 文档与兼容性

[版本记录](docs/versions.md) · [功能对照（0.1.26）](android/PARITY.md) · [插件指南（0.1.15）](android/PLUGINS.md) · [桌面版上游](https://github.com/hoowhoami/EchoMusic) · [第三方声明](THIRD_PARTY_NOTICES.md)

Android 版与桌面版的功能仍有差异。真实账号读写、会员内容、短信登录、设备投放及部分音效仍需在具体设备和网络环境下验证。应用不附带歌曲或登录凭据，请仅使用已获授权的内容。

## 致谢

感谢 **[hoowhoami/EchoMusic](https://github.com/hoowhoami/EchoMusic)** 开源桌面版。Android 版沿用了原项目的产品设计、部分接口逻辑与视觉资源，并用 Kotlin 和 Jetpack Compose 实现移动端界面。

### 源码与资源来源

- [MakcRe/KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi) 提供酷狗接口实现。[server/](server/) 保留接口源码，Android 打包脚本从中选取所需模块。
- [hoowhoami/EchoMusicPlugins](https://github.com/hoowhoami/EchoMusicPlugins) 提供插件目录和开发接口参考。黑胶唱片、静态主题和频谱可视化等功能参考了对应插件的设计与配置。
- [T-T2333/github-accelerator](https://github.com/T-T2333/github-accelerator) 提供镜像数据与加速插件设计，镜像来源可追溯至 [XIU2/UserScript](https://github.com/XIU2/UserScript)。详见[原始署名说明](android/examples/github-accelerator/NOTICE)。
- [Tabler Icons](https://github.com/tabler/tabler-icons) 提供界面图标。感谢 AndroidX、Media3、Coil、OkHttp、QuickJS 等开源项目及其贡献者。

### 原生歌词组件

感谢 [Zennmn/AM++](https://github.com/Zennmn/AM-plus-plus) 提供 Android 原生歌词组件与 HDR 实现，感谢 [Fantastic-Android](https://github.com/kid141252010/Fantastic-Android)、[AMLL Core](https://github.com/amll-dev/applemusic-like-lyrics) 和 MusicPlus 的歌词渲染工作，以及 [Google BudouX](https://github.com/google/budoux) 提供的离线断句支持。 具体来源、修改内容与许可证见[第三方声明](THIRD_PARTY_NOTICES.md#android-原生歌词组件)。

### 功能设计参考

- **酷狗奖励助手** 参考 [DeH40/echomusic-kugou-reward](https://github.com/DeH40/echomusic-kugou-reward) 的功能流程，在 Android 端实现原生交互。
- **封面取色歌词** 参考 [rinnki-L/cover-color-lyric](https://github.com/rinnki-L/cover-color-lyric) 的设计，用专辑封面色调渲染歌词页面。
- **音乐刮削** 参考 [xhongc/music-tag-web](https://github.com/xhongc/music-tag-web) 的音乐元数据刮削与候选筛选思路。Android 版自行实现匹配与确认流程，结果保存在应用内。

感谢参与测试和反馈的用户。以上项目的作者不参与本移植版的发布决策。

移植基线见 [EchoMusic b23bf31](https://github.com/hoowhoami/EchoMusic/tree/b23bf3130e2af496af6dd4e477ec44ed3728d0a2) 和 [KuGouMusicApi 795b67b](https://github.com/MakcRe/KuGouMusicApi/tree/795b67b58a050c4411bc12dd746118f5031ebf4c)。

## 许可证

本项目沿用 **[GPL-3.0-only](LICENSE)**。原生歌词相关代码保留 [AGPL-3.0](android/lyrics/AGPL-3.0.txt) 和 [Apache-2.0](android/lyrics/LICENSE) 声明。各组件来源和适用许可见[第三方声明](THIRD_PARTY_NOTICES.md)。
