# AGENTS.md

PiscesPlayer — Android 音乐播放器（100% Kotlin，Jetpack Compose + Material 3）。
本仓库是 `PixelPlayerHQ/PixelPlayerOSS` 的**独立维护分支**：`pisces312/PiscesPlayer`（上游链接见 `README.md` 与 `PROVENANCE.md`）。Gradle 模块：`:app`、`:baselineprofile`。
包名 `com.pisces312.piscesplayer`，许可证 **GPL-3.0-or-later**。

## 开工速查

- 确认当前分支和平台；手机只在 `/root/PiscesPlayer` 改代码。`main` 是发版起点，合并推送不等于打 tag 或发布。
- 新检出用 `git clone --recurse-submodules`。已有检出切换分支或更新提交后，先在仓库根运行 `git submodule update --init --recursive` 同步 Sound Toolkit，再构建。
- 代码改动默认验证 `release`；Windows 交付用 `build-release.bat`。最后一次 Gradle 任务结束后（即使失败）执行 `gradlew --stop`。
- 不自动装包做冒烟；界面由用户在真机验收。应用文案只维护中英双语；构建和自动化脚本用 ASCII 英文。
- 新页面显式传入共享 `PlayerViewModel`，不要在路由作用域创建第二个实例。

## 开发环境与路径引用（两套，2026-11-23 起）

本项目在 **PC（Windows）** 与 **手机（DSH Go · proot Ubuntu 24.04 aarch64）** 两套环境开发，
共用同一 git 仓库。**两套环境的路径不同 —— PC 用 `D:\...`，手机用 `/storage/...` / `/root/...`，引用路径必须先认准环境，手机侧不要照抄 `D:\...`**。下表是权威换算表；本文散落的路径引用一律双写「PC / 手机」两式，漏写的按下表换算。

| 概念 | PC（Windows） | 手机（proot Ubuntu） |
|---|---|---|
| 工作区（私有文档仓库 `my-projects`，本文 `D:\workspace` 即它） | `D:\workspace` | `/storage/emulated/0/my-git-projects/workspace`¹ |
| 项目根（PiscesPlayer、RhythmChartLab 等） | `D:\3rd-party-projects\<项目>` 等² | `/storage/emulated/0/my-git-projects/<项目>`³ |
| JDK | `D:\dev\jdk-25` | apt `openjdk-25`（`JAVA_HOME=/usr/lib/jvm/java-25-openjdk-arm64`） |
| Android SDK | `D:/dev/android_sdk`（`ANDROID_HOME`） | `/root/android-sdk`（`ANDROID_HOME`） |
| GRADLE_USER_HOME | `D:\dev\.gradle` | `~/.gradle`（默认，无需设置） |
| 签名 `KEY_*` 变量 | Windows 用户环境变量（注册表 `HKCU:\Environment`） | `/root/.secrets.env`（`chmod 600`，由 `~/.bashrc` source；所有项目共享） |
| 产物 APK | 仓库 `app/build/outputs/apk/...` | 同左；交付时拷到 `/sdcard/Download/DSH-Go/` |

- ¹ proot 内即 `/sdcard/my-git-projects/workspace`（`/root/手机存储/my-git-projects/workspace` 是同一位置）。
  它是 Codeup `my-projects` 的克隆，与 PC 的 `D:\workspace` **同一仓库**，`design/piscesplayer/docs` 结构一致。
- ² 例：节奏游戏文档库 PC 在 `D:\3rd-party-projects\RhythmChartLab\docs`、手机在 `/storage/emulated/0/my-git-projects/rhythm-chart-lab/docs`。
- ³ 目录名小写连字符风格（如 `rhythm-chart-lab` 对应 PC 的 `RhythmChartLab`）；内部结构一致，文档间相对引用两边通用。
- **PiscesPlayer 手机侧唯一工作克隆 = `/root/PiscesPlayer`**（2026-11-23 定）：`/sdcard` 是 FUSE
  大容量存储，Gradle 在其上构建慢且易卡，`/root` 还随运行时升级保留。
  `/sdcard/my-git-projects/PiscesPlayer` 只作镜像 / 同步副本，**不在其上改动**；其他项目仍在
  `/storage/emulated/0/my-git-projects/<项目>`。
- **文档仓库手机侧同步差异（2026-11-24 核对，2026-11-26 更新）**：`workspace/design/piscesplayer/docs` 与
  `rhythm-chart-lab/docs` 手机上都在、结构与本文一致，可直接读写、git pull/push 均可用
  （`rhythm-chart-lab` remote 是 GitHub，`workspace`/my-projects 是 Codeup SSH；此前
  `Permission denied (publickey)` 的问题已解决，2026-11-26 实测手机侧 push Codeup 成功）。
  另：`/sdcard` FUSE 偶尔 `ls` 不到
  实际存在的目录，核对目录存否用 `git ls-tree HEAD`，别单凭一次 `ls` 判定不存在。

### 构建命令差异

- **PC**：`.\build-release.bat` 签名并验证单个 ARM64 测试包，GitHub 发版用 `.\build-release.bat -GitHubApks`。裸跑 `assembleRelease` 可能生成未签名 APK。
- **手机**：`source ~/.bashrc && ./gradlew :app:assembleRelease` —— DSH 对话里执行命令的是**非交互 shell，
  不读 `.bashrc`**，必须先 source（终端 App 里则已自动生效）。
- daemon JVM 两套环境都钉 **JDK 25**（`gradle/gradle-daemon-jvm.properties`，故意不带 foojay 下载链接，
  靠本机 `JAVA_HOME` 指向 JDK 25）；编译目标仍是 jvmTarget / sourceCompatibility **21**，不受影响。
- **手机侧已知差异**：项目 `gradle.properties` 的 `-XX:+ParallelRefParsingEnabled` 是 JBR 系 JVM 的
  flag，Ubuntu apt 的 OpenJDK 25 不认识（daemon 直接拒绝启动）。手机侧在 `~/.gradle/gradle.properties`
  用 `org.gradle.jvmargs` 覆盖（**用户级优先于项目级**，已实测）；PC 的 JBR 不受影响。
  不要"顺手"删项目文件里的这个 flag——它是上游为 JBR 加的。
- 凭据（`KEY_*` 的值、keystore 文件）**只放环境变量与仓库外路径，严禁写进本文件或任何入库文件**。

## 仓库历史关系（重要，动手前必读）

| 仓库 | 许可 | 关系 |
|---|---|---|
| `PixelPlayerHQ/PixelPlayer` | **专有**（禁止再分发源码/二进制及衍生作品） | 上游闭源版，含 Telegram / QQ 音乐 / Gemini / GMS 等集成 |
| `PixelPlayerHQ/PixelPlayerOSS` | GPL-3.0-or-later | 官方开源版，**已剥离** Telegram、NetEase、QQ 音乐、Google Drive、Gemini、Cast、Wear OS、Play 计费、Firebase、Crashlytics、GMS。**本仓库的直接上游**，基线见 `PROVENANCE.md`。本 fork 在此基线上另有**用户可选**的在线服务（LRCLIB、Deezer、MusicBrainz / CoverArtArchive、ListenBrainz、Open-Meteo、OpenAI 兼容 LLM）与自建 Navidrome/Subsonic、Jellyfin 集成，清单见 `PRIVACY.md`；这些均非上游专有服务 |

- **专有 PixelPlayer 与 OSS 的 git 历史完全独立**：`git merge-base` 为空 → **不能 cherry-pick / merge**，跨仓库只能手工重新落地。本仓库与 OSS 有共同历史，可按需 merge upstream。
- **AI 子系统**：本 fork 自研 `data/ai/`（OpenAI 兼容协议，用户自配 endpoint / key / 模型，请求日志只存本地）与 OSS 基线的本地 NLP（`data/playlist/nlp/PlaylistIntentEngine`）**并存**；没有内置云端 AI 凭据或默认上报。
- **版权红线**：从**专有 `PixelPlayerHQ/PixelPlayer`** 或其派生实现搬功能时，**原创算法/解析层**（parser、matcher、分桶、日志收集等）可搬，提交注明 `Original work, GPL-3.0-or-later`；**glue 层**（ViewModel / DI / DAO / 设置项 / UI 接线 / strings）必须在本仓库重写；**禁止整文件复制专有 PixelPlayer 的实现**。

## 设计文档（私有仓库 workspace）

PiscesPlayer 的设计、调研、计划、评审类文档统一存放在**私有仓库 workspace**
（PC `D:\workspace` / 手机 `/storage/emulated/0/my-git-projects/workspace`，
Codeup `my-projects`，远端 `git@codeup.aliyun.com:63f6dbf33c5c77b98fc5cfd1/my-projects.git`）
的 `design/piscesplayer` 子目录，不入本仓库；文档在其 `docs/` 子目录下
（沿用原目录结构，文档间互引 `docs/xxx.md` 依旧有效）。2026-11-17 起本仓库 `docs/` 只保留
运维/发布类文档（`RELEASE.md`、`REBRAND.md`、`FDROID.md`、`DEPENDENCY_LICENSES.md`、
`RELEASE_ARCHIVE.md`、`releases/`、`images/`）；存量设计文档已整体迁往该仓库。

- **新设计文档写入** `D:\workspace\design\piscesplayer\docs\`（手机：`/storage/emulated/0/my-git-projects/workspace/design/piscesplayer/docs/`），不要在本仓库 `docs/` 新建。
- 代码注释与旧文档中的 `docs/<设计文档>.md` 引用一律对应
  `design/piscesplayer/docs/<设计文档>.md`（PC 前缀 `D:\workspace\`、手机前缀
  `/storage/emulated/0/my-git-projects/workspace/`；散落引用不逐个改）；
  引用运维文档（RELEASE/REBRAND/FDROID 等）的仍指本仓库 `docs/`。

## 节奏游戏文档

节奏游戏相关的设计、调研与实施文档统一存放在 `D:\3rd-party-projects\RhythmChartLab\docs`（手机：`/storage/emulated/0/my-git-projects/rhythm-chart-lab/docs`），本仓库 `docs/` 不再保存这类文档。后续新增节奏游戏相关设计文档也放入该目录，不要在 PiscesPlayer 内另建副本。

## 分支

- `main`：**不是唯一的开发分支，而是发版起点** —— release 一般从 `main` 打 tag 构建。
  日常开发可以直接提交到 `main`，也可以开特性分支，开不开按需决定（2026-09-11 起不再要求
  经 `pisces/port` 中转）。每功能一个 commit，英文 message。
- 特性分支上的改动**发版前要先并回 `main`**，否则从 `main` 打出的 tag 会缺内容。

## 技术栈与版本

- Gradle 9.6.1（wrapper 已改腾讯云镜像）；AGP / Kotlin / KSP 版本以 `gradle/libs.versions.toml` 为准（本文不抄写具体值）。
  JDK **25**（PC `D:\dev\jdk-25`、手机 apt `openjdk-25`，daemon 钉 25，见「开发环境与路径引用」），编译目标 jvmTarget / sourceCompatibility **21** 不变。
- compileSdk = targetSdk = 37，minSdk = 29（Android 10，2026-11-19 起）；版本号在 `gradle.properties` 的 `APP_VERSION_NAME` / `APP_VERSION_CODE`
  （**以该文件为准，本文不抄写具体值** —— 每发一版就变，抄在这里必然过期）。
- **minSdk 29 的 Android 10 特例（只有 API 29 受影响，30+ 行为不变）**：MediaStore 的
  write/delete request 是 API 30，29 上回退直接文件访问，依赖
  `requestLegacyExternalStorage` + `WRITE_EXTERNAL_STORAGE`（manifest `maxSdkVersion=29`，
  Setup 时与 READ 同一批申请，见 `SetupScreen.MediaPermissionPage` / `MainActivity` 的
  权限列表；**30+ 切勿申请 WRITE**，manifest 里没有该权限会直接拒绝）。
  `StorageVolume.directory`、per-volume `getContentUri(volume, id)` 都是 API 30，
  29 上的分支见 `StorageUtils.getVolumePath`（反射 `getPath`）与
  `MediaStorePermissionHelper`。给写/删路径加代码时保持这些回退可用。
- Media3 1.11.0（`libs.versions.toml` 的 `media3Session` / `media3Transformer` **保持一致**，不要只升其中一个）、
  Room 2.8.5（**数据库 schema 版本以 `PiscesPlayerDatabase.kt` 的 `version` 为准，本文不抄写**；
  任何实体变更都要把 `version` +1 并新增 migration）、Hilt、OkHttp/Retrofit、TagLib + JAudioTagger 元数据。
- 依赖仓库为官方 `google()` / `mavenCentral()`（首次构建较慢，无国内镜像）。
- **Compose 栈由 `material3` 锚定**：它当前钉在 `1.5.0-alpha27`。升它的 alpha 号会经传递依赖
  拖动整条 Compose 栈（`alpha28` 会把栈从 `1.12.1` stable 顶进 `1.13.0-alpha01`），
  而 `composeBom` 与显式声明的 `composeUi` / `foundation` / `animation` **取较高者**、
  必须同批改。动之前先读（私有文档仓库 PC `D:\workspace\design\piscesplayer\docs\` /
  手机 `/storage/emulated/0/my-git-projects/workspace/design/piscesplayer/docs/`）
  `dependency-upgrade-2026-09.md` §9 / §10。

## 目标设备与屏幕尺寸（UI 布局前提）

**只针对一类设备：主流直板手机竖屏。** 参照机 = 本机 AVD `pixel6`（411 × 914 dp）。
**明确不作为目标**（2026-09-16 定；此后不再为它们加兜底）：

- 短屏 —— 横屏、分屏 / 多窗口、小折叠外屏，即竖屏可用高度明显低于 ~640 dp 的情况；
- 极值字体缩放（系统字体 ≥ 1.3）；
- 平板 / 折叠屏展开态。

推论（照此判断，不必逐个重新论证）：

- 布局按参照机的可用高度设计即可，**不为"更小的屏幕还塞不塞得下"预留弹性**；
- 某处布局在小屏被裁 → **默认不算缺陷**：说一句即可，不要顺手改成
  `weight(1f, fill = false)` 之类的自适应；
- **既有兜底保留，不要回退**：`AiMixSheet.InputPhase` 的 `verticalScroll` 同时服务软键盘弹出
  （主流机型也需要），sheet 的 `skipPartiallyExpanded` 与各处 `heightIn(max = …)` 同理 ——
  它们同时改善主流机型的观感，不属于纯小屏适配。

已确认接受的代价：`AiMixSheet.ResultPhase` 是「固定行 + `heightIn(max = 320.dp)` 列表」，
短屏 / 大字号下底部「重新生成」理论上会被裁。**决定不修**；备选方案（滚动区改
`weight(1f, fill = false)`）见（私有文档仓库 PC `D:\workspace\design\piscesplayer\docs\` /
手机 `/storage/emulated/0/my-git-projects/workspace/design/piscesplayer/docs/`）
`ai-thinking-persistence-plan.md` §7.6，已否决。

## Sound Toolkit 与离线推理

- `tools/sound-toolkit` 是固定 Git 提交的公开子模块，`settings.gradle.kts` 用 `includeBuild` 从源码解析 `io.github.pisces312` 依赖。可复用代码先在 [Sound Toolkit](https://github.com/pisces312/sound-toolkit) 提交并推送，再提交播放器的子模块指针。**GitHub 推拉一律用 SSH**（`git@github.com:...`，含 `tools/sound-toolkit` 的 `origin`）；`.gitmodules` 里的 HTTPS URL 仅供公开克隆，不要用于推送。
- 蓝牙车载歌词使用 Sound Toolkit 的 `car-lyrics-android`，依赖 JVM 模块 `car-lyrics` 生成歌词时间线。播放器的 `MusicService` 提供歌曲、歌词设置和媒体会话。
- 首批迁出 60 个文件，含 34 个生产源码、21 个测试源码或辅助文件和 5 个样例或生成脚本。迁出范围包括入梦混音与噪声、不期而遇提示词、节奏谱面与生谱、MIDI 和 MusicXML、TapTempo、人声分离和五线谱转录的复用核心。「远方来信」另从功能分支提取 16 个文件，作为独立工具库交付。
- 播放器 APK 内置 ONNX Runtime 和应用私有的 `:inference` 服务。Android PCM 解码、模型下载导入、曲谱编辑和结果保存由播放器负责。Spleeter、GAME、Basic Pitch 和 Transkun 权重按功能下载或导入，钢琴独奏检测用的小型分类器随 APK 打包。
- **SenseVoice 歌词识别模型（`data/lyrics/LyricModels.kt`）**：依赖三个固定文件——`model.int8.onnx`（239,233,841 B）、`tokens.txt`（315,894 B）（前两者同来自 HF `csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17`，commit `2365bae…`）与 `silero_vad.onnx`（643,854 B，来自 GitHub `k2-fsa/sherpa-onnx` release `asr-models`），均校验精确字节数与 SHA-256。App 内「下载模型」的 HF 链接跟随 **设置 → AI → 模型下载 →「Hugging Face 下载站点」**（`HuggingFaceEndpoint`：`OFFICIAL`=`https://huggingface.co`、`HF_MIRROR`=`https://hf-mirror.com`，与 ChordMini 同一设置项）；`silero_vad.onnx` 不在 HF 上，始终走 GitHub。也可在歌词「更多 → 校对歌词」里选「导入模型文件夹」，但**所选目录内必须平铺齐这三个文件**；导入或下载后落在应用私有 `noBackupFilesDir/models/sensevoice-small-2024-07-17/`（release 包非 root 无法直接 adb push 进去，往手机传模型请走共享存储 + 应用内导入）。
  - **PC 本机测试模型与推理运行时位置（2026-12-25 起）**：语音测试模型与便携运行时统一放在 **`E:\models\`** 下（原 `D:\software\sherpa-onnx` 与 `D:\software\whisper.cpp` 均已整体迁出、旧路径失效；外部仓库 `audio2score` 的 `run.py` / `run_ab.py` 与设计文档 `automatic-lyrics-transcription-design.md` 中的模型路径及 `PYTHONPATH` 引用均已同步为新路径）。
    - `E:\models\sherpa-onnx\models\sense-voice-2024-07-17\`：`model.int8.onnx` + `tokens.txt`；`silero_vad.onnx` 在上一级 `E:\models\sherpa-onnx\models\`；sherpa-onnx 1.13.4 Python 包在 `E:\models\sherpa-onnx\1.13.4\python`（加入 `PYTHONPATH` 即可 `import sherpa_onnx`）。
    - `E:\models\sherpa-onnx\models\piscesplayer-sensevoice-import\`：已合并好的三文件同目录副本（SHA-256 与 `LyricModels.kt` 一致），拷到手机共享存储后可直接用「导入模型文件夹」导入。
    - `E:\models\whisper.cpp\`：whisper.cpp b5907 CPU 便携运行时（可执行文件在 `b5907-cpu\Release\`，含 `whisper-cli.exe` 与 `whisper-vad-speech-segments.exe`）及 GGML 模型（`models\ggml-small-q5_1.bin`、`models\ggml-silero-v6.2.0.bin`）。
    - 勿混用 `D:\dev\.cache\modelscope\hub\models\iic\SenseVoiceSmall`：那是 FunASR 原始权重（非 sherpa-onnx int8 ONNX）。
- 发布源码时提供含子模块的对应源码包，或在 APK 下载处列明播放器提交与工具库固定提交。各模块授权见 [依赖许可](docs/DEPENDENCY_LICENSES.md)。

## 构建和验证

```powershell
git submodule update --init --recursive
.\build-release.bat
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:lintDebug
.\gradlew.bat :app:connectedDebugAndroidTest '-Ppixelplayer.enableDebugMinify=false'
.\gradlew.bat --stop
```

手机使用 `./gradlew`，先 `source ~/.bashrc`。PowerShell 调用 `.bat` 时给带点号的 `-P...` 参数加引号，避免被拆成 Gradle 任务。只跑指定机上测试可加 `'-Pandroid.testInstrumentationRunnerArguments.class=全限定类名'`（多类用逗号分隔）。

- **debug / release 可共存**：`debug` 带 `applicationIdSuffix = ".debug"` + `versionNameSuffix = "-debug"`，应用名 `PiscesPlayer [D]`（`app/src/debug/res/values/strings.xml`），
  图标走 `app/src/debug/res` 的「琥珀橙渐变 + 玫红主体」覆盖（`ic_launcher_background` / `ic_launcher_foreground` / legacy 方、圆图标四层）：
  foreground 自带不透明青色渐变，**只染 background 层是看不见的**；且 launcher 圆形遮罩只留 16.3% 背景、主体占 83.7%，
  所以还要把深蓝鱼腹/圆盘/尾鳍的 HSV 色相转到 325°（只改 H，保留 S/V 与白鱼），圆内平均色差从 27.6 提到约 91。
  `mipmap-anydpi-v26` 的 XML 在 debug 源集覆盖一份、故意去掉 `monochrome`，否则 Android 13+ 主题图标会把颜色差异抹平。
  改了 main 图标后重跑根目录 `gen_debug_icons.py`（Pillow + numpy + scipy，默认 `amber` / `--subject-hue 325`，可用 `--colorway` 换配色）；
  脚本自带断言：白鱼像素零变化、圆内色差 ≥ 80。
- **默认构建 `release`，仅按需构建 `debug` 排查**。debug 的 R8 只裁剪、不混淆、不优化，保留栈符号和日志（`app/proguard-debug.pro`）；release 崩溃用**对应那次构建**的 `app/build/outputs/mapping/release/mapping.txt` 还原，同版本号不代表映射相同。
- **机上测试**用 debug（保持默认 `testBuildType`）并加 `'-Ppixelplayer.enableDebugMinify=false'`：否则 R8 可能裁剪独立测试 APK 直接调用的成员。`SyncWorkerTest` 另有已知的 MockK inline/JVMTI 加载问题，不是构建配置问题。只编译机上测试，不等于跑过手势。
- **日常构建只打 `arm64-v8a`**。GitHub 发版只打 `arm64-v8a` 和 `armeabi-v7a`，每个 ABI 一个 APK。直接调用 Gradle 时用 `-Ppixelplayer.publishArmSplits=true`。APK 命名为 `piscesplayer-<abi>-<APP_VERSION_NAME>-<buildtype>.apk`，由 `app/build.gradle.kts` 设置。
- **不自动做冒烟测试**：除非用户要求，或改动涉及启动链路/崩溃且用户要求复现或确认。手工验证使用签名 release；`pixel6` 的 Google x86_64 镜像可翻译 arm64，无须改打 universal，冷启动会更慢。模拟器只做冒烟，目视验收由用户真机完成。

## 签名与发布（自用 fork）

- **签名只读 `KEY_*` 环境变量**：`KEY_STORE_LOCATION`（仓库外 keystore 的绝对路径）、`KEY_STORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`；`KEY_STORE` 是脚本用的文件名。不要提交 keystore 或 `keystore.properties`，不要打印口令。变量已声明为配置缓存输入，无须关闭配置缓存。
- **Windows 交付用 `build-release.bat`**：进程缺变量时从 `HKCU:\Environment` 补齐，仍缺则在构建前退出；成功后自动验签。手机先 `source ~/.bashrc`。长驻终端未必继承新变量；手动注入变量与 Gradle 调用必须放在同一个进程中。裸跑 `assembleRelease` 可能静默产出未签名 APK。
- **交付前验签**：`apksigner verify --print-certs -v <apk>` 必须显示 `Verifies`、v2 为 `true`、`CN=pisces312`（v1 为 `false` 正常）；用 `aapt2 dump badging` 核对包名、版本号、版本码及 ABI。工具在两端 Android SDK 的 `build-tools/37.0.0/` 下。
- **debug 签名两端统一**：AGP 默认读取 `~/.android/debug.keystore`；使用私有仓库 `keys/engine/debug.keystore` 的同一把 debug key，才能跨机覆盖安装。旧引擎 key 留档于 `keys/engine/debug-cde0-legacy.keystore`；旧签名包换 key 时要卸载重装。不改构建配置。
- **发布是单独操作**：`main` → 更新版本和 fork 的 changelog → 构建、验签并测试发布 APK → tag `v<X.Y.Z>` → `gh release create`。有截图的发布说明放在 `docs/releases/`，截图放在 `docs/images/`。版本名不加 `-pisces.N`；版本码沿用项目现有序列。
- **无 CI**：合并上游时保持 workflows 删除。日后若新增 CI，只建 lint / 单测入口，不负责签名或发布；本地发布不用加 `[skip ci]`。

## 新增一个设置开关（必读，缺一不可）

OSS 有**设置搜索**，开关不注册就搜不到：

1. `data/preferences/UserPreferencesRepository.kt`：`PreferencesKeys` 加 key → `xxxFlow` → `setXxx()`。
2. `presentation/viewmodel/SettingsViewModel.kt`：`SettingsUiState` 字段 → `SettingsUiUpdate.Group2` 字段 → `init` 里 combine 的 flow 列表**末尾**追加 → `values[N]`（索引按位置对应，只能追加不能插队）→ `state.copy()` → `setXxx()`。
3. `presentation/screens/SettingsCategoryScreen.kt`：对应 `SettingsCategory` 分支里加 `SettingsSubsection` + `SwitchSettingItem`，带 `Modifier.settingHighlight("item_xxx", highlightKey)`。
4. `presentation/settings/search/SettingsRegistry.kt`：注册 `SettingSpec`（`type = SettingType.SWITCH`，带 `getValue` / `onToggle` 与关键词），`itemKey` 与第 3 步的 highlight key 一致。
5. `res/values/strings_settings.xml` 加 title/subtitle，同时加 `values-zh-rCN/` 中文版；只维护中英两语，不加其他语言。

## 共享 PlayerViewModel（必读：别加回 `= hiltViewModel()` 默认值）

全应用**只有一个** `PlayerViewModel`：`MainActivity` 以 `by viewModels()` 持有（activity 级），传给
`AppNavigation`，再经 `ScreenWrapper` 与显式参数逐层下传。**screen / component 的参数上不要写
`playerViewModel: PlayerViewModel = hiltViewModel()`** —— 这不是"方便的默认值"，是 bug：

- 在 `composable(route) { }` 内部，`hiltViewModel()` 解析的是**该路由自己的 `NavBackStackEntry`** → 新建**第二个**实例；
- 该实例随路由出栈销毁，其 `onCleared()` 会连带清理 `SearchStateHolder`、`PlaybackStateHolder` 等 `@Singleton` →
  **全局状态被静默拆掉**（不崩溃、无异常日志）。实测：进一次 AI 混音页再返回，搜索从此永远返回空列表，只能重启应用恢复。

三条约束，缺一即回归：

1. `PlayerViewModel` 型参数**一律不写默认值**（现在全仓 `grep 'PlayerViewModel = hiltViewModel()'` 为 0），
   调用点显式传入，让编译器强制接线。
   `PlaylistViewModel` / `SettingsViewModel` / `EqualizerViewModel` 等的默认值**保留** —— 它们没有清理单例状态的行为。
   **已知例外（待修）**：`ExternalPlayerActivity.kt` 仍独立持有第二个实例（`by viewModels()`），
   是上面第 1 条约束的现存违反案例，修复方案见（私有文档仓库 PC `D:\workspace\design\piscesplayer\docs\` /
   手机 `/storage/emulated/0/my-git-projects/workspace/design/piscesplayer/docs/`）
   `implementation-review-0.4.2-critical-verdict.md` §1.3。
   **注意 owner 协议挡不住冷启顺序**：首个 owner 若恰好是短命 VM，它死亡时 owner 匹配、照样拆 holder ——
   所以 owner 校验只是纵深防御，**不能替代消除第二 owner**。
2. **新增屏幕 / 覆盖层要接进传递链**：`AppNavigation` 的 `composable(route)` → `ScreenWrapper` → 目标 composable；
   播放器覆盖层走 `UnifiedPlayerOverlaysLayer.kt` 的 host → `UnifiedPlayerQueueLayer` → `QueueBottomSheet`。
3. **新增 `@Singleton` StateHolder 照抄 `SearchStateHolder` 的所有权校验**：`initialize(owner, scope)` /
   `onCleared(owner)`，**首个 owner 胜出**（"接管"语义无效：第二个 VM 会拿到所有权，销毁时照样清空），
   非 owner 的调用忽略并打 `Timber.w`，调用点传 `this@PlayerViewModel`。回归测试见 `SearchStateHolderTest`。

**探针**：`logcat` / `files/logs/piscesplayer.log` 里 grep `SearchStateHolder` 的 `Timber.w` 告警 ——
有告警就说明又有第二个 VM 在调 `initialize`/`onCleared`，即传递链又漏了一处。

## 关键架构速查

- **节拍器**：进页只收起/隐藏底部播放器；开始打拍前由 `MetronomeService` 暂停音乐。`DualPlayerEngine.pauseForMetronome()` 要暂停两路并取消进行中的交叉淡化；迟到的切歌请求不能重新启动播放，停拍也不自动续播。两个标签使用稳定 key，各自排序；拖动先更新本地顺序，松手才持久化。
- **节拍器拖动崩溃防回归**：`ReorderableItem` 中保留非点击版 Material 3 `Card` + Foundation `Modifier.clickable`；删除按钮也用 Foundation 点击。当前 Material 3 的可点击 `Card` / `IconButton` 会加 `ChildSemanticsNode`，拖动重排时可能触发 `visitAncestors called on an unattached node`。参考 `TempoCardsTest`；设备上重点确认横向/纵向重排、松手后保存顺序及点击不误触。
- **听歌统计的唯一驱动方是 `MusicService`，不是 `PlayerViewModel`**（后者只有注入/暴露/`initialize`/`onCleared` 四处引用）：
  `MusicService` 给 `engine.masterPlayer` 挂 listener → `syncLocalListeningStatsFromPlayer` → `ListeningStatsTracker`
  → `finalizeCurrentSession` → JSON + Room engagement → 最近播放 UI 与 AI 选歌。**要过滤某类播放，只改这一处即四处同时生效。**
- **Quick play（外部一次性预览）不计入统计**：标记 `MediaItemBuilder.EXTRA_QUICK_PLAY` 随 MediaItem 流动，
  在 `syncLocalListeningStatsFromPlayer` 开头拦截。**不要用 `EXTERNAL_EXTRA_FLAG` 代替** —— 它由 media id 前缀反推，
  MediaStore 索引到的文件 id 是纯数字，该 flag 为 false（而这正是从文件管理器打开的常见情形）。
- **删除歌曲**：所有 UI 的 `onDeleteFromDevice` 最终都走 `PlayerViewModel.deleteSelectedFromDevice`（批量）/ `deleteFromDevice`（单曲）—— 拦截删除只需改这两处。`removeSongFromLibrary` 是"仅移出曲库、不删文件"。
- **五星评分**：入口 `SongInfoBottomSheet`（Info/Edit 两页）→ `EditSongSheet`，写**音频文件内嵌标签**（`SongMetadataEditor`，读键 `RATING` / `POPULARIMETER`），不是数据库字段；云端曲目无法写入。
- **设备能力**：`DeviceCapabilitiesScreen` 展示解码器支持（`supportedCodecs` / `isDecoderAvailable`）。
- **返回键**：`LibraryScreen` 的文件夹返回 / 选择态清除走 `PlayerSheetAwareBackHandler` + `PlayerViewModel.playerSheetBackCoordinator`
  （主线程直接改 `OnBackPressedCallback.isEnabled`，绕开 Flow→重组的一帧延迟），播放器或队列展开时它让位给播放器。
  **不要把它改回普通 `BackHandler`**：会重现 #136 —— 文件夹内按返回退出文件夹而不是收起播放器（该机制是三步修成的，见 2026-10-11 记录）。
- **应用内更新器**：`data/update/` —— 只认本 fork 的 GitHub releases：`AppReleaseSource.parseLatestRelease()` 按 ABI 整段匹配 asset（`-x86` 不能命中 `-x86_64`），`AppUpdateManager` 下载后走 `PackageInstaller` 安装。
  **没有 F-Droid/Stable 通道**（2026-10-11 移除）：本 fork 没上架 F-Droid、国内也访问不到，所以 `UpdateChannel`、`update_channel` 偏好、跨签名「备份→下载→卸载」引导与 `REQUEST_DELETE_PACKAGES` 都已删除，**不要从上游恢复**。无法覆盖安装的场景（debug 包 / 异签名）只提示并打开发布页。
- **性能诊断**：`data/diagnostics/`（`AdvancedPerformanceDiagnostics`、`MainThreadStallMonitor`）。
- 提示统一走 `PlayerViewModel._toastEvents`；脚本 `run-tests.bat` / `test_summary.py` 尚未移植（历史参考实现有）。

## 约定

- commit message 用英文；不修改上游 `CHANGELOG.md`（自用分支不提 PR，**指不向上游仓库提 PR；fork 自己的 `CHANGELOG.md` 每版都要改**）。
- **合并上游后必须人工补 CHANGELOG**：上游的条目写在它自己的 `## [Unreleased]` 段，合并时只有上下文能对上 fork 段落的那条会被带进来，**其余 `### Fixed` 会静默丢失**（2026-10-11 那次丢了 4 条，只捞回 Updates 一条）。
  合并后先 `git show upstream/main:CHANGELOG.md` 看它的 Unreleased 段，把丢掉的条目补进 fork 的 `## [Unreleased]` 段（`ChangelogParser` 会跳过无日期的块，应用内 changelog 不显示）；发版时把该段标题改成 `## [<版本名>] - <日期>`。
  上游条目里与 fork 已有条目重复的（例：Jellyfin playlists 那条 0.3.0 段已有）不重复补。
- **应用内语言只支持中文和英文两种**（2026-11-21 定）：跟随系统 / English / 简体中文。
  新功能字符串同时加中文（`values-zh-rCN/`）与英文（`values/`）两种语言，不手写其他语言；
  上游的其他语言译文（`values-ar` 等 10 个目录）已删除 —— 它们只覆盖 ~63% 字符串，
  会造成本 fork 新界面半中半英的混杂观感。合并上游时若这些目录被带回来，保持删除。
