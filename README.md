<div align="center">

<img src="docs/icon.png" width="128" height="128" alt="EchoMusic For Android">

# EchoMusic For Android

**让 EchoMusic 在 Android 上自然运行。**

基于 EchoMusic 桌面版的非官方 Android 原生移植。
使用 Kotlin 与 Jetpack Compose 构建界面，以 Media3 负责播放。

[下载最新版](../../releases/latest) · [全部版本](../../releases) · [更新日志](docs/versions.md) · [功能对照](android/PARITY.md)

[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](android/app/build.gradle)
[![Version](https://img.shields.io/badge/version-0.1.12-4C8DFF)](../../releases/tag/v0.1.12)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.3.10-7F52FF?logo=kotlin&logoColor=white)](android/build.gradle)
[![License](https://img.shields.io/badge/license-GPL--3.0--only-blue)](LICENSE)
[![Status](https://img.shields.io/badge/status-%E6%B5%8B%E8%AF%95%E7%89%88-orange)](../../releases)

</div>

> [!IMPORTANT]
> 本项目处于测试阶段。当前 APK 使用**调试签名**，不用于正式商店分发。登录、会员内容、设备兼容性和部分播放能力仍需真实账号与实体设备验证。

## ✨ 为移动端而做

- **原生播放体验**：Media3 ExoPlayer、音频焦点、媒体通知、锁屏与耳机控制。
- **完整音乐浏览**：推荐、排行榜、歌单、歌手、专辑、有声内容、MV 与多维搜索。
- **账号与歌单**：验证码或扫码登录，支持自建歌单、收藏、「我喜欢」和音乐云盘。
- **本地音乐**：通过系统文件选择器导入，保留系统授权的读取方式。
- **沉浸式播放页**：封面与歌词切换、逐字/逐行歌词、翻译与音译、进度和播放模式控制。
- **音效与扩展**：均衡器、低音和响度增强，以及独立进程运行的本地插件。
- **跨设备播放**：在可信局域网内发现兼容的 DLNA 接收设备。
- **持续加载**：搜索、榜单、歌单、评论等在线列表支持滚动分页与失败重试。

## 📥 下载与安装

前往 **[Releases](../../releases)** 获取已整理的 **0.1.4–0.1.12** 版本。最新版为 **v0.1.12**。

| 安装包 | 应用 ID | 适用场景 |
| --- | --- | --- |
| **standard** | `com.hoowhoami.echomusic.mobile` | 标准版本，更新同一安装来源的标准版 |
| **preview** | `com.hoowhoami.echomusic.mobile.preview` | 与标准版并存；登录、设置及本地数据相互独立 |

1. 下载对应版本的 APK，允许系统安装来自当前来源的应用。
2. 更新时选择与已安装应用相同的 **standard / preview** 版本。
3. 若提示签名冲突，请先备份数据，不要为安装另一版本而直接卸载旧版。
4. 每个 Release 都附有完整源码 ZIP 和 SHA-256，可用于核对文件完整性。

**系统要求：** Android 8.0（API 26）及以上。

## 🚀 快速使用

- 在「我的 → 登录酷狗」中选择验证码登录或扫码登录。
- 在首页、发现和搜索中浏览内容；点击歌曲进入播放页。
- 通过歌曲菜单管理播放队列、本机歌单、评论和分享。
- 在「我的 → 本地音乐」导入设备中的音频。
- 在「设置」中调整外观、音质、播放行为、歌词和音效。

账号权限、地区和网络状况会影响在线内容。应用不附带歌曲文件或登录凭据，请仅使用已获授权的内容。

## 🧩 GitHub 加速源插件

从 **0.1.7** 起提供配套插件，支持同步镜像列表、一键测速、选择加速源和恢复直连。

可在应用内插件源安装，或在 Release 下载 `github-accelerator-1.2.0-android.1.zip` 后通过「导入本地插件」安装。它只处理插件市场的公开 GitHub 请求，镜像失败时重试原地址。

详见 [插件指南](android/PLUGINS.md)。

## 🛠️ 从源码构建

### 环境

- JDK 17 或 21
- Android SDK Platform 36
- Android Build Tools 35.0.1
- 普通构建不需要 Electron、Node.js 或 Rust；接口资源已打包

### 构建标准版

```bash
cd android
./gradlew :app:assembleDebug
```

Windows 使用：

```bash
cd android
gradlew.bat :app:assembleDebug
```

构建并存预览版：

```bash
cd android
gradlew.bat :app:assembleDebug -PparallelInstall
```

输出位于 `android/app/build/outputs/apk/debug/app-debug.apk`。

### 测试与检查

```bash
cd android
gradlew.bat :core:test :app:testDebugUnitTest :app:lintDebug
```

首次构建和 Robolectric 首次运行需要下载依赖。正式发行前请配置自己的 release 签名，不要提交签名密钥。

### 工程结构

```text
android/
├── app/          Compose 界面、Media3 播放与系统服务
├── core/         数据模型、接口适配、传输和 JVM 测试
├── api/          接口资源构建脚本
└── examples/     随包插件示例
```

桌面版基线源码也保留在仓库中；`server/` 已展开为普通源码目录，不再要求初始化 Git 子模块。只有重新构建接口资源时才需要 Node.js：

```bash
cd android/api
npm ci
npm run build
```

## 📚 文档

- [完整版本记录](docs/versions.md)
- [功能对照与验收说明](android/PARITY.md)
- [插件使用指南](android/PLUGINS.md)
- [原桌面版说明](docs/desktop.md)
- [第三方声明](THIRD_PARTY_NOTICES.md)

## ⚠️ 项目边界

当前版本覆盖主要浏览、搜索、播放、收藏、歌单和歌词功能，尚未与桌面版完全对齐。真实账号读写、会员歌曲、短信流程、实体设备投放和部分音效仍有未完成的验证。

原桌面版的 Electron、Rust 音频引擎、桌面歌词、多窗口、托盘、任务栏及全局快捷键不属于 Android 原生构建。本项目与酷狗无官方隶属关系。

## 🙏 致谢

衷心感谢 **[hoowhoami](https://github.com/hoowhoami)** 开发并开源 **[EchoMusic 桌面版](https://github.com/hoowhoami/EchoMusic)**。本项目建立在原作者的项目设计、功能实现、接口适配和视觉资源之上；没有桌面版，就没有这次 Android 原生移植。

同时感谢：

- **[MakcRe/KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi)**：接口逻辑来源。
- EchoMusic 所使用及保留的开源依赖、字体、图标和资源作者。
- 各测试版本的使用者与反馈者。

原桌面版基线为 `b23bf3130e2af496af6dd4e477ec44ed3728d0a2`，接口基线为 `795b67b58a050c4411bc12dd746118f5031ebf4c`。原作者与本项目的发布决定无关。

## 📄 许可证

本项目沿用 **[GPL-3.0-only](LICENSE)**。分发修改版或二进制文件时，请同时遵守许可证、原项目版权及 [第三方声明](THIRD_PARTY_NOTICES.md)。

各 Release 的 `source.zip` 是对应版本的完整源码快照，随 APK 一并提供。
