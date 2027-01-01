
<p align="center">
  <img src="assets/piscesplayer-icon.png" alt="双娱音乐 图标" height="250"/>
</p>

<h1 align="center">双娱音乐 · PiscesPlay</h1>

<p align="center">
  <a href="README.md">English</a> | <b>简体中文</b>
</p>

<p align="center">
  <a href="https://github.com/pisces312/PiscesPlayer/releases/latest">
    <img src="https://img.shields.io/github/v/release/pisces312/PiscesPlayer?logo=github&style=for-the-badge&label=Latest%20Release" alt="最新版本">
  </a>
  <a href="https://github.com/pisces312/PiscesPlayer/releases">
    <img src="https://img.shields.io/github/downloads/pisces312/PiscesPlayer/total?logo=github&style=for-the-badge" alt="累计下载">
  </a>
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 10+">
  <img src="https://img.shields.io/badge/License-GPLv3-blue?style=for-the-badge" alt="GPLv3 许可证">
  <a href="https://afdian.com/a/pisces312">
    <img src="https://img.shields.io/badge/%E8%B5%9E%E5%8A%A9-%E7%88%B1%E5%8F%91%E7%94%B5-946CE6?style=for-the-badge" alt="爱发电赞助">
  </a>
</p>

<p align="center">
  <img src="assets/screenshot-home.jpg" alt="双娱音乐 首页" width="165"/>
  <img src="assets/screenshot-nowplaying.jpg" alt="双娱音乐 正在播放" width="165"/>
  <img src="assets/screenshot-lyrics.jpg" alt="双娱音乐 歌词" width="165"/>
  <img src="assets/screenshot-playlist.jpg" alt="双娱音乐 播放列表" width="165"/>
  <img src="assets/screenshot-rhythm-charts.jpg" alt="双娱音乐 谱面库" width="165"/>
  <img src="assets/screenshot-rhythm-play.jpg" alt="双娱音乐 节奏游戏" width="165"/>
</p>

## 这是什么

双娱音乐（PiscesPlay）是一款以本地播放为主的 Android 音乐播放器，支持**离线提取五线谱**、**卡拉 OK**、**内置节奏游戏**、自建音乐库和可选 AI 音乐工具。由 [@pisces312](https://github.com/pisces312) 维护，基于 [@lostf1sh](https://github.com/lostf1sh) 维护的开源播放器 [PixelPlayerOSS](https://github.com/PixelPlayerHQ/PixelPlayerOSS)。

双娱音乐沿用 PiscesPlayer 的包名（`com.pisces312.piscesplayer`）与签名，可以覆盖升级旧版，也能与 PixelPlayerOSS 共存。详见 [Release 构建](#release-构建)。本项目作为独立项目维护，而非持续跟随上游的 fork；与上游的关系及分叉基线见 [PROVENANCE.md](PROVENANCE.md)。

应用默认离线可用；可选在线服务在你于初始设置或设置中开启前保持关闭。

## 图标含义

图标把一对连梁八分音符的符头画成两条鱼，叉尾接上符杆。鱼身镂空成十字方向键和两颗操作键。双鱼呼应 Pisces，而「鱼」和「娱」同音。音符代表听音乐，按键代表玩音乐游戏，合在一起就是「双娱」。

## 亮点功能

### 五线谱与歌曲工具

- 从歌曲菜单或正在播放页打开「工具」，可以分离人声与伴奏、分析和修正和弦走向，也可以将本地音频转成可编辑的五线谱。
- **主旋律**用 Spleeter 和 GAME 提取人声旋律，可按和弦生成 MIDI 伴奏。**普通曲目原声**用 Basic Pitch 识别同时响起的音符。**钢琴独奏**用 Transkun V2 识别按键和踏板，生成钢琴双谱表，支持详细版和视奏版。
- 应用可离线检测录音并推荐制谱模式，也可手动重新检测。支持编辑、保存多个版本、MIDI 试听和 MusicXML 导出。模型按需下载或导入，推理在设备本地完成。

### 卡拉 OK、音乐练习与听歌游戏

- **卡拉 OK**支持同步歌词、分别调节伴奏和原唱参考音量、升降调，以及录音草稿回听、重新混音和导出。
- **音乐学习**提供支持手拍测速的节拍器，以及来自 Mutopia Project 的 [1,032 首古典 MIDI 乐曲](https://github.com/pisces312/sound-toolkit/releases/tag/assets-classical-v1)。可在应用内下载，也可手动导入 ZIP。
- **猜歌闯关**用你的曲库出题，猜歌和节奏游戏成绩都可分享为海报。**入梦**可混合多种环境音，作为睡前声景。

### 🎮 节奏游戏 —— 任意歌曲，一键成谱

<p align="center">
  <img src="docs/images/release-1.0.0-rhythm-game-play.jpg" width="270" alt="节奏游戏游玩画面"/>
</p>

在曲库里任选一首歌，即可由音频实时 DSP 生成可玩的四轨谱面：

- **一首歌一份主谱面，难度无限派生** —— Easy / Normal / Hard 全部由主谱面派生，不需重新生成。
- **两种派生路线可自由组合** —— *原声对齐*（不移动任何时间戳，音符与音频完全一致，旋律优先选音）与*拍格网格*（吸附到跟随歌曲真实速度变化的分段网格，同时发生的 onset 合成双音 / 三音）。旧版固定 BPM 行为保留为 **Classic（经典网格）** 模式。
- **开局可选播放逻辑** —— 自适应格点、osu! 式单曲 BPM 吸附、旧版分段拟合、按谱面原样。运行标题会记录所用逻辑，同一首歌可以现场 A/B。
- **手感微调** —— ±10 ms 延迟校准、下落（滚动）时间、延迟补偿，逐谱面保存、即时生效。
- 每种生成 / 派生方式都有 ⓘ 详细说明，中英双语。

### 🤖 AI 音乐工具

<p align="center">
  <img src="docs/images/release-0.4.1-ai-playlist.jpg" width="270" alt="AI 歌单"/>
</p>

- **AI 歌单** —— 描述心情让 AI 生成歌单，或用**不期而遇（Serendipity）**来一份惊喜混音。请求流式返回，模型的思考过程实时可见，并随歌单保存、随时回看。
- **问歌** —— 以当前歌曲为上下文的对话面板，内置歌曲 / 歌手 / 专辑 / 风格 / 歌词快捷提问，支持流式追问，可一键切换到不带歌曲上下文的通用对话。默认只发送歌曲元数据，歌词按次授权。
- **AI 翻译**歌名与歌词。
- **日语歌词罗马音**标注，词典按需下载。

### 🎧 全功能播放器

- Media3 / ExoPlayer 引擎 + FFmpeg 扩展解码器，无缝播放、淡入淡出、自定义过渡、ReplayGain、睡眠定时、队列控制、随机 / 循环、外部文件播放。
- 曲库：专辑、艺术家、流派、文件夹、收藏、播放列表、听歌统计，以及原位元数据编辑（含写入文件标签的五星评分）。
- 歌词：内嵌歌词、本地 `.lrc`、导入 / 编辑、可选 LRCLIB 查询，以及**车机歌词标题**模式——让只显示「标题 / 歌手 / 专辑」的车机滚动显示当前歌词行。

### 🏠 自建优先

- Navidrome/Subsonic 与 Jellyfin：登录、同步、流媒体、封面、应用私有离线下载。
- 云端播放仅限自建源；其余在线能力（MusicBrainz 匹配、LRCLIB 歌词、Deezer 艺术家图片）只在你主动使用时才运行。

### 🎨 Material 3 界面

- Jetpack Compose、动态取色、亮 / 暗主题、Glance 桌面小组件、动态播放器界面，简体中文完整本地化。

## 功能一览

| 领域 | 亮点 |
| --- | --- |
| 节奏游戏 | DSP 主谱面生成、Easy/Normal/Hard 派生、播放逻辑选择器、延迟校准、下落速度、音符密度 |
| AI | AI 歌单（描述 / 不期而遇）、问歌、歌名与歌词翻译、日语罗马音 |
| 播放 | Media3 引擎、FFmpeg、无缝播放、淡入淡出、自定义过渡、队列控制、随机、循环、睡眠定时、外部文件播放 |
| 曲库 | 本地扫描 MP3、FLAC、AAC、OGG、WAV、M4A，专辑、艺术家、流派、文件夹、收藏、播放列表、统计、元数据编辑 |
| 自建 | Navidrome/Subsonic 与 Jellyfin 登录、同步、流媒体、封面、应用私有离线下载 |
| 歌词 | 内嵌歌词、本地 `.lrc`、导入 / 编辑、可选 LRCLIB 查询、车机歌词标题 |
| 封面 | 本地封面、专辑封面取色、可选 Deezer 艺术家图片查询 |
| 元数据 | 按需 MusicBrainz 匹配 recording / release / artist 标识 |
| 界面 | Jetpack Compose、Material 3、动态取色、亮 / 暗主题、Glance 小组件、动态播放器界面 |
| 备份 | `.pxpl` 备份设置和曲库数据。`.pxpc` 备份分轨、乐谱和和弦版本、节奏谱、卡拉 OK 草稿和古典收藏。 |
| 更新 | 应用内更新器对接本 fork 的 GitHub Release，可选每日检查 |

## 通过 Sound Toolkit 复用代码

双娱音乐 的可复用 Kotlin 代码已迁入独立的 [Sound Toolkit](https://github.com/pisces312/sound-toolkit) 仓库。其他项目可以通过 Gradle 单独使用各模块。

| 许可 | 模块 |
| --- | --- |
| Apache-2.0 | `soundscape` PCM 混音、`serendipity`「不期而遇」歌单提示词、`rhythm` 节奏谱生成与判定、`music` MIDI / MusicXML 与手拍测速、`postcard`「远方来信」生成 |
| GPL-3.0-or-later | `soundscape-noise`、`inference-core`、`inference-onnx`、`car-lyrics`、`car-lyrics-android` |

双娱音乐 应用采用 GPL-3.0-or-later。Sound Toolkit 按模块授权，随包或按需下载的资源适用各自的许可。`postcard` 供 Toolkit 使用者独立集成。详见 [Toolkit 模块与构建指南](https://github.com/pisces312/sound-toolkit#modules)和 [双娱音乐 依赖许可](docs/DEPENDENCY_LICENSES.md)。

## 性能与优化

- **Baseline profile** 加速启动；R8 只打包实际引用的 `material-icons-extended` 类，APK 明显更小。
- **听歌统计按需计算**并按周期缓存；打开统计页不再重写整份播放历史（过去正是它导致蓝牙播放卡顿）。
- **Compose 稳定性调优** —— strong skipping、显式稳定性配置、`distinctUntilChanged` 状态切片、`ImmutableList` 状态，降低重组成本。
- **节奏游戏时钟漂移恢复**，参考 osu! 的 `InterpolatingFramedClock`：稳定起步、一秒预备、音符始终与音频同步。
- **封面管线加固** —— 并发缓存写入不再互相损坏，服务器错误响应不会被缓存成封面，云端封面卡占位图问题修复（[#138](https://github.com/PixelPlayerHQ/PixelPlayerOSS/issues/138)）。

## 在线服务

双娱音乐 把离线播放与网络查询分开。

| 服务 | 用途 | 默认 |
| --- | --- | --- |
| Navidrome/Subsonic | 自建曲库同步、流媒体、离线下载 | 需用户登录 |
| Jellyfin | 自建曲库同步、流媒体、离线下载 | 需用户登录 |
| AI 服务 | AI 歌单、问歌、翻译（用户自备端点） | 需用户配置 |
| MusicBrainz | 按需元数据匹配与标识回填 | 仅主动使用时 |
| LRCLIB | 本地 / 内嵌歌词缺失时在线查找歌词 | 关闭 |
| Deezer | 补全缺失的艺术家图片并本地缓存 | 关闭 |
| 功能下载 | 可选推理模型与古典 MIDI 曲库 | 仅主动下载时 |

LRCLIB 与 Deezer 可在首次启动向导中开启，或之后在 `设置 > 音乐管理 > 可选在线服务` 中开启。MusicBrainz 搜索只在你对单曲发起查询时运行。

## 系统要求

| 要求 | 版本 |
| --- | --- |
| Android | 10 及以上，API 29+ |
| JDK | 25 |
| Android SDK | compile/target 37 |

## 从源码构建

克隆仓库：

```sh
git clone --recurse-submodules https://github.com/pisces312/PiscesPlayer.git PiscesPlayer
cd PiscesPlayer
```

已有检出更新后，运行 `git submodule update --init --recursive` 同步固定版本的 [Sound Toolkit](https://github.com/pisces312/sound-toolkit) 源码。
Gradle 通过 `tools/sound-toolkit` 引入 JVM 模块，并通过 `tools/sound-toolkit/android` 引入蓝牙车载歌词模块。

构建 debug APK：

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:assembleDebug
```

构建单个 universal debug APK 便于本地安装：

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:assembleDebug -Ppixelplayer.enableAbiSplits=false
```

构建 universal 未签名 release APK（用于本地校验）：

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:assembleRelease -Ppixelplayer.enableAbiSplits=false -Ppixelplayer.disableReleaseSigning=true
```

运行单元测试：

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:testDebugUnitTest
```

连接设备 / 模拟器生成 baseline profile：

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :baselineprofile:generateBaselineProfile
```

Windows 上使用 JDK 25 和发布签名环境运行 `build-release.bat`，生成签名 ARM64 包。播放器 APK 内置 ONNX Runtime，用于离线推理。签名与 ABI 校验见 [发版检查清单](docs/RELEASE.md)。

## 下载

APK 发布在 GitHub Releases 页面：

```text
https://github.com/pisces312/PiscesPlayer/releases
```

Obtainium 应用 id：

```text
com.pisces312.piscesplayer
```

攒够一批改动后从 `main` 发布，没有固定周期。

### Release 构建

Release 由人工从 `main` 切出，以 `X.Y.Z` 发布到 [Releases 页面](https://github.com/pisces312/PiscesPlayer/releases)。没有自动预发布流水线，因此不会发布 `vX.Y.Z-alpha.N` 构建。

从 GitHub Release 下载与设备对应的 APK 安装。64 位 ARM 设备用 `arm64-v8a`，32 位 ARM 设备用 `armeabi-v7a`。

Release 使用个人密钥签名，可相互覆盖升级。双娱音乐 使用独立包名与签名，无法覆盖安装 PixelPlayerOSS（上游或 F-Droid）反之亦然；两边迁移曲库使用应用内备份与恢复。

双娱音乐 的 APK 发布和应用内更新均通过本项目的 GitHub Releases 提供。

## 支持

双娱音乐 是独立维护的业余分支。给仓库点 Star、反馈问题、提交 PR，都是支持。

如果愿意在经济上也支持一下，这里有**爱发电**主页：

<p align="center">
  <a href="https://afdian.com/a/pisces312">
    <img src="https://img.shields.io/badge/Afdian-%E7%88%B1%E5%8F%91%E7%94%B5-946CE6?style=flat-square" alt="爱发电">
  </a>
</p>

```text
https://afdian.com/a/pisces312
```

支持可以是单次或按月。它用于支付开发时间与测试设备，并且不兑换任何东西——所有功能始终对所有人免费，许可证始终是 GPL-3.0-or-later。应用内没有支付 SDK、没有购买记录，仓库和 APK 里也不会出现个人收款码。细节见 [DONATE.md](DONATE.md)。

本项目基于 @lostf1sh 的 [PixelPlayerOSS](https://github.com/PixelPlayerHQ/PixelPlayerOSS)，署名与来源见 [NOTICE](NOTICE) 与 [PROVENANCE.md](PROVENANCE.md)。

## 项目结构

```text
app/src/main/java/com/pisces312/piscesplayer/
- data/             Room、仓库、偏好、服务、Worker
- di/               Hilt 模块与限定符
- presentation/     Compose 页面、组件、导航、ViewModel
- ui/               主题与 Glance 小组件
- utils/            共享工具

baselineprofile/      Macrobenchmark 与 baseline profile 生成
```

## 技术栈

| 领域 | 技术 |
| --- | --- |
| 语言 | Kotlin |
| UI | Jetpack Compose |
| 设计 | Material 3 |
| 播放 | AndroidX Media3、ExoPlayer、FFmpeg |
| 数据库 | Room |
| 依赖注入 | Hilt |
| 偏好 | DataStore |
| 后台任务 | WorkManager |
| 网络 | Retrofit、OkHttp |
| 图片 | Coil |
| 元数据 | TagLib |

## 参与贡献

欢迎贡献。请开 issue 或提交聚焦的改动，尽量附上测试 / 构建结果。

常用本地检查：

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:compileDebugKotlin
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:lintDebug
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:testDebugUnitTest
```

发版流程：[docs/RELEASE.md](docs/RELEASE.md)

历史 F-Droid 构建说明见 [docs/FDROID.md](docs/FDROID.md)。

隐私政策：[PRIVACY.md](PRIVACY.md)

安全政策：[SECURITY.md](SECURITY.md)

## 许可证

双娱音乐 以 [GNU General Public License v3.0](LICENSE) 许可发布（`SPDX-License-Identifier: GPL-3.0-or-later`），是 Theo Vilardo（@lostf1sh）的 [PixelPlayerOSS](https://github.com/PixelPlayerHQ/PixelPlayerOSS) 的修改版本；详见 [NOTICE](NOTICE) 与 [PROVENANCE.md](PROVENANCE.md)。

```
双娱音乐
Copyright (C) 2026 pisces312
Based on PixelPlayerOSS, Copyright (C) 2026 Theo Vilardo

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program.  If not, see <https://www.gnu.org/licenses/>.
```

分发的 APK 包含按各自许可证发布的第三方组件。其中可选 FFmpeg 解码依赖 `org.jellyfin.media3:media3-ffmpeg-decoder` 为 GPL-3.0；详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

<p align="center">
  双娱音乐 由 <a href="https://github.com/pisces312">pisces312</a> 独立维护 · 上游 <a href="https://github.com/PixelPlayerHQ/PixelPlayerOSS">PixelPlayerOSS</a> 由 <a href="https://github.com/lostf1sh">lostf1sh</a> 维护
</p>
<p align="center">
  PixelPlayerOSS 原始 logo 由 <a href="https://github.com/NPSummers">Aureal</a> 设计；双娱音乐的图标由 pisces312 设计。
</p>
