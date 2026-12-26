<div align="center">

<img src="docs/icon.png" width="128" height="128" alt="EchoMusic For Android">

# EchoMusic For Android

一款用 Kotlin、Jetpack Compose 和 Media3 构建的 Android 音乐播放器。
在同一个曲库里听在线音乐、管理本地文件和酷狗音乐云盘。

**[下载最新版](https://github.com/orangetree618/EchoMusic-For-Android/releases/latest)** · [更新日志](docs/versions.md) · [历史版本](https://github.com/orangetree618/EchoMusic-For-Android/releases) · [从源码构建](#从源码构建)

[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](android/app/build.gradle)
[![Version](https://img.shields.io/badge/version-0.1.33-4C8DFF)](https://github.com/orangetree618/EchoMusic-For-Android/releases/tag/v0.1.33)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.3.10-7F52FF?logo=kotlin&logoColor=white)](android/build.gradle)
[![License](https://img.shields.io/badge/license-GPL--3.0--only-blue)](LICENSE)
[![Status](https://img.shields.io/badge/status-%E6%B5%8B%E8%AF%95%E7%89%88-orange)](https://github.com/orangetree618/EchoMusic-For-Android/releases)

</div>

这是 [EchoMusic 桌面版](https://github.com/hoowhoami/EchoMusic) 的非官方 Android 移植，与酷狗无官方隶属关系。在线内容、音质和下载权限取决于账号、地区及服务可用性。

## 下载与安装

[下载 v0.1.33 标准版 APK](https://github.com/orangetree618/EchoMusic-For-Android/releases/download/v0.1.33/EchoMusic-Android-0.1.33-standard.apk) · [查看发布说明与 SHA-256](https://github.com/orangetree618/EchoMusic-For-Android/releases/tag/v0.1.33) · [查看对应源码](https://github.com/orangetree618/EchoMusic-For-Android/tree/v0.1.33)

| 项目 | 说明 |
| --- | --- |
| 系统要求 | Android 8.0（API 26）及以上 |
| 处理器架构 | arm64-v8a、armeabi-v7a、x86、x86_64，一个 APK 覆盖以上架构 |
| 应用 ID | `com.hoowhoami.echomusic.mobile` |
| 版本 | 0.1.33（34） |

> [!IMPORTANT]
> 当前为测试版，APK 使用调试签名。与上一个发布版本 0.1.32 签名一致，可覆盖安装。更新前建议备份本机歌单和设置。自行构建的 APK 可能使用不同签名，建议用下方的并行安装方式测试。

## 快速上手

| 想做什么 | 在哪里操作 |
| --- | --- |
| 播放手机里的音乐 | 打开「我的 → 本地音乐」，选择「扫描歌曲」或「从设备导入音乐」。本地歌曲可添加到本机歌单。 |
| 导入已有歌单 | 登录后，在「我的」页面找到「自建歌单」标题右侧的「导入歌单」，支持链接、截图和歌名列表。 |
| 浏览排行榜 | 从首页进入「排行榜」，左右滑动切换分类。 |
| 返回刚才的搜索结果 | 再次点击搜索词打开建议列表后，使用系统返回键或返回手势。搜索框左侧箭头会退出搜索页。 |
| 找到本地音频文件 | 打开歌曲右侧的「⋯ → 定位歌曲所在位置」。应用会高亮该文件，「歌曲信息」中也可查看本机位置。 |
| 更换歌词字体 | 在「设置 → 歌词设置 → 歌词字体」中预览或导入 TTF、OTF、TTC 文件。 |

### 给本地和云盘歌曲补全封面与歌词

1. 在「我的 → 本地音乐」或「我的 → 音乐云盘」点击 **一键刮削封面和歌词**。本地扫描时也会尝试自动匹配。
2. 有多个候选时，点击歌曲右侧「⋯」前的 **圆圈感叹号**，预览版本后再确认。云盘歌曲也可以单独搜索封面或歌词。
3. 如果选错了，打开「⋯」选择 **重新匹配** 或 **删除匹配信息**。删除后可通过「重新匹配」再次选择。

匹配时会向酷狗查询歌曲信息。结果保存在本机应用数据中，原音频和云盘文件保持不变。系统文件管理器能否直接打开所在目录取决于设备和文件提供方。

## 更多功能

- **播放与音质**　支持锁屏、通知栏和耳机控制，可调整音质、歌曲过渡、音量均衡、播放速度及下载备用音质。
- **歌词与音效**　支持逐字或逐行歌词、翻译与音译、状态栏悬浮歌词、均衡器和音效管理。
- **在线曲库**　支持推荐、歌单、歌手、专辑、有声内容、MV、评论和分类搜索。可通过验证码或扫码登录酷狗账号。
- **投放与扩展**　支持在局域网内发现兼容的 DLNA 设备，也可通过插件管理导入扩展。

### GitHub 访问加速

打开「设置 → 下载设置 → GitHub 加速源」，点击「一键测速」，可手动选择线路、应用最快线路或开启自动选择。选择「恢复直连」即可停用镜像。

测速使用公开插件目录。镜像服务可看到请求链接，请仅选择可信线路。此设置用于访问 GitHub 公开资源，**当前版本仍需从发布页下载安装包更新**。

## 从源码构建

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
| [android/core](android/core) | 数据模型、接口适配、传输逻辑和 JVM 测试 |
| [android/api](android/api) 与 [server](server) | 接口打包脚本及 KuGouMusicApi 源码，已包含在仓库中 |
| [android/examples](android/examples) | 插件示例 |
| [src](src)、[native](native)、[tests](tests)、[build](build) | 保留的桌面版源码、原生模块、测试和打包资源，常规 Android 构建无需编译这些目录 |

## 文档与兼容性

[版本记录](docs/versions.md) · [功能对照与验收说明](android/PARITY.md) · [插件指南](android/PLUGINS.md) · [桌面版说明](docs/desktop.md) · [第三方声明](THIRD_PARTY_NOTICES.md)

Android 版与桌面版的功能仍有差异。真实账号读写、会员内容、短信登录、设备投放及部分音效仍需在具体设备和网络环境下验证。应用不附带歌曲或登录凭据，请仅使用已获授权的内容。

## 🙏 致谢

衷心感谢 **[hoowhoami](https://github.com/hoowhoami)** 开发并开源 **[EchoMusic 桌面版](https://github.com/hoowhoami/EchoMusic)**。本项目建立在原作者的项目设计、功能实现、接口适配和视觉资源之上；没有桌面版，就没有这次 Android 原生移植。

同时感谢：

- **[MakcRe/KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi)**：接口逻辑来源。
- EchoMusic 所使用及保留的开源依赖、字体、图标和资源作者。
- 各测试版本的使用者与反馈者。

原桌面版基线为 `b23bf3130e2af496af6dd4e477ec44ed3728d0a2`，接口基线为 `795b67b58a050c4411bc12dd746118f5031ebf4c`。原作者与本项目的发布决定无关。

## 📄 许可证

本项目沿用 **[GPL-3.0-only](LICENSE)**。分发修改版或二进制文件时，请同时遵守许可证、原项目版权及 [第三方声明](THIRD_PARTY_NOTICES.md)。
