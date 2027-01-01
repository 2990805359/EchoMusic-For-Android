# Android 第三方声明

本项目基于 [EchoMusic](https://github.com/hoowhoami/EchoMusic/tree/b23bf3130e2af496af6dd4e477ec44ed3728d0a2) 移植，沿用 [GPL-3.0-only](LICENSE)。

- Android 依赖及版本见 [app](android/app/build.gradle) 和 [core](android/core/build.gradle) 的 Gradle 配置。
- [KuGouMusicApi 许可](server/LICENSE) 和[接口资源、图标及 RE2/J 声明](android/app/src/main/assets/notices.txt)随源码提供。接口打包依赖见 [package-lock.json](android/api/package-lock.json)。
- [EchoMusicPlugins 许可](android/app/src/main/assets/plugin-license.txt)及 GitHub 加速插件的[许可](android/examples/github-accelerator/LICENSE)与[署名](android/examples/github-accelerator/NOTICE)保留在对应目录。

## Android 原生歌词组件

本次适配还为歌词视口增加了底部渐隐，复用顶部的透明度曲线，并为末行保留滚动空间。

[android/lyrics](android/lyrics) 包含 [AM++ 的 lyrics 模块](https://github.com/Zennmn/AM-plus-plus/tree/4225bb1a9245704c5c40d4a193ecfd7c7d809e3f/lyrics) 和部分测试。EchoMusic 于 2027-01-01 增加居中排版，移除未使用的序列化注解，并适配播放进度、字体与歌词数据。同日移植 AM++ 播放器的 LyricHdrWindow、PlayerComponents 中的 HDR 混合算法和相关测试，适配窗口生命周期与居中定位。

- AM++ 与 [AMLL Core](https://github.com/amll-dev/applemusic-like-lyrics) 的相关代码保留 [AGPL-3.0](android/lyrics/AGPL-3.0.txt)。AMLL Core 源于 MusicPlus 所附 0.6.0 快照。
- 原组件来自 [Fantastic-Android](https://github.com/kid141252010/Fantastic-Android)，保留 [Apache-2.0](android/lyrics/LICENSE)。
- [BudouX](https://github.com/google/budoux) 0.10.5 用于离线断句，采用 Apache-2.0。

以下为移植基线的桌面版第三方声明，出于署名和来源追溯目的保留。文中的桌面路径均相对于上游基线，所列组件不代表 Android APK 的依赖清单。

---

## Desktop Third-Party Notices

EchoMusic is distributed under the GNU General Public License v3.0. See [LICENSE](LICENSE).

This file summarizes important third-party components used by EchoMusic, especially components that are bundled with the application or affect redistribution terms. It is not a full dependency lockfile. For complete dependency trees, see [pnpm-lock.yaml](https://github.com/hoowhoami/EchoMusic/blob/b23bf3130e2af496af6dd4e477ec44ed3728d0a2/pnpm-lock.yaml) and the Cargo lockfiles under `native/`.

## Bundled And License-Relevant Components

| Component         | Use                                                            | License                                                              | Source / Notice                                                                                                                                  |
| ----------------- | -------------------------------------------------------------- | -------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------ |
| `ffmpeg-audio`    | FFmpeg-based audio decoding in `echo-audio-player`             | GPL-3.0-only                                                         | Vendored at `native/echo-audio-player/vendor/ffmpeg-audio`; upstream: https://github.com/apoint123/ffmpeg-audio                                  |
| `soundtouch-rs`   | Tempo and playback-speed processing in `echo-audio-player`     | LGPL-2.1                                                             | Vendored at `native/echo-audio-player/vendor/soundtouch-rs`; upstream: https://github.com/apoint123/soundtouch-rs; see `LICENSES/LGPL-2.1.txt`   |
| `rupnp`           | DLNA / UPnP device description, SOAP action and GENA support   | MIT OR Apache-2.0                                                    | Vendored at `native/echo-upnp/vendor/rupnp`; upstream: https://github.com/jakobhellermann/rupnp; see vendored `LICENSE-MIT` and `LICENSE-APACHE` |
| `airplay2-rs`     | AirPlay discovery, pairing, RTSP/RTP session and PCM streaming | GPL-3.0-or-later                                                     | Vendored at `native/echo-upnp/vendor/airplay2-rs`; upstream: https://github.com/lmcgartland/airplay2-rs; see vendored `LICENSE`                  |
| FFmpeg            | Audio demuxing, decoding and resampling through `ffmpeg-audio` | LGPL-2.1-or-later / GPL-2.0-or-later depending on enabled components | https://ffmpeg.org/; see `LICENSES/LGPL-2.1.txt`                                                                                                 |
| Electron          | Desktop runtime                                                | MIT                                                                  | https://www.electronjs.org/                                                                                                                      |
| Vue               | Renderer UI framework                                          | MIT                                                                  | https://vuejs.org/                                                                                                                               |
| `yzs-keep-alive-v3` 0.1.4 | Source of the locally maintained `RouteKeepAlive` component | MIT | Adapted from the npm release by hnwangzhenwei; see `src/renderer/components/app/RouteKeepAlive.ts` and `LICENSES/yzs-keep-alive-v3-MIT.txt` |
| Vite              | Build tooling                                                  | MIT                                                                  | https://vite.dev/                                                                                                                                |
| OpenCC dictionaries | Chinese lyric character and phrase conversion | Apache-2.0 | https://github.com/BYVoid/OpenCC; see `native/echo-opencc/dicts/README.md` and `LICENSES/OpenCC-Apache-2.0.txt` |
| napi-rs           | Native Node addon framework                                    | MIT                                                                  | https://napi.rs/                                                                                                                                 |
| cpal              | Native audio input/output and system loopback abstraction      | Apache-2.0 OR MIT                                                    | https://github.com/RustAudio/cpal                                                                                                                |
| rubato            | Sample-rate conversion for captured PCM audio                  | MIT                                                                  | https://github.com/HEnquist/rubato                                                                                                               |
| rusqlite / SQLite | Local persistent storage                                       | MIT for `rusqlite`; SQLite is public domain                          | https://github.com/rusqlite/rusqlite / https://sqlite.org/                                                                                       |

## Native Modules

- `native/echo-audio-player` embeds the playback engine and depends on vendored `ffmpeg-audio` and `soundtouch-rs`.
- `native/echo-audio-capture` captures system output and microphone/input-device audio through native platform APIs.
- `native/echo-media-controls` integrates platform media controls.
- `native/echo-sqlite-store` provides local SQLite-backed storage.
- `native/echo-upnp` provides the DLNA / UPnP control bridge and depends on vendored `rupnp` 3.0.0 with EchoMusic hardening patches.
- `native/echo-airplay` provides AirPlay sender support and depends on vendored `airplay2-rs` crates through `native/echo-upnp/vendor/airplay2-rs`.

## GPLv3 Distribution Note

Because EchoMusic links and distributes GPL-licensed playback components, EchoMusic distribution builds are provided under GPLv3-compatible terms, with the project license set to GNU GPL v3.0.

When redistributing EchoMusic binaries, provide the corresponding source code, this notice file, and the full GPLv3 license text.
