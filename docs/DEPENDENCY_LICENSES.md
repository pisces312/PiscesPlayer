# Dependency License Review

This is a review aid for F-Droid/app-store submission. It is not legal advice. Re-run it whenever `gradle/libs.versions.toml`, `app/build.gradle.kts`, or Android Gradle Plugin versions change.

## Regenerate The Runtime Graph

```sh
JAVA_HOME=/usr/lib/jvm/java-21-openjdk ./gradlew :app:dependencies --configuration releaseRuntimeClasspath > /tmp/opencode/piscesplayer-releaseRuntimeClasspath.txt
rg -o "[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[A-Za-z0-9_.+:-]+" /tmp/opencode/piscesplayer-releaseRuntimeClasspath.txt | sort -u | wc -l
```

Last local review result: 631 unique runtime coordinates in `releaseRuntimeClasspath`.

The About page uses [the release artifact index](../app/src/main/assets/licenses/runtime-libraries.tsv). Its 220 entries cover the release class artifacts resolved on 2026-12-14, including the included build and the selected Material icons JAR. Refresh it when changing dependencies or bundled artifacts. Use the `android-classes-jar` artifact view of `releaseRuntimeClasspath` to identify selected artifacts. Record each artifact's declared license and license URL from its POM or upstream source. The graph can also contain alignment constraints and metadata-only dependencies.

## Exact Review Items

These are the dependencies most likely to trigger manual review because they ship native code, come from JitPack, or have stronger copyleft obligations.

| Coordinate | Why reviewed | License/source evidence |
| --- | --- | --- |
| `org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1` | Ships `libffmpegJNI.so`; GPL component in APK | POM declares GPL-3.0; source `https://github.com/jellyfin/jellyfin-androidx-media` |
| `io.github.kyant0:taglib:1.0.6` | Ships `libtaglib.so` | POM declares Apache-2.0; source `https://github.com/Kyant0/taglib` |
| `androidx.graphics:graphics-shapes:1.1.0` | Ships `libandroidx.graphics.path.so` through `graphics-shapes-android` | POM declares Apache-2.0; source `https://android.googlesource.com/platform/frameworks/support` |
| `com.github.racra:smooth-corner-rect-android-compose:v1.0.0` | Direct JitPack dependency | POM/upstream declare MIT; source `https://github.com/racra/smooth-corner-rect-android-compose` |
| `com.github.philburk:jsyn:3f6b44b853bccc0d2e3027104d575fcc5ccb6d4e` | Transitive JitPack dependency of `androidx.media3:media3-exoplayer-midi` | POM declares Apache-2.0; source `https://github.com/philburk/jsyn` |

## Local MP3 Encoding and Decoding

Saved stems, karaoke drafts and karaoke MP3 export use LAME 3.100 (GNU Library General Public License v2 or later), including the HIP decoder from the same source archive. It is built as a separate shared library for `arm64-v8a` and `x86_64`. The bridge uses the app's GPL-3.0-or-later license. The LAME license text is in `app/src/main/assets/licenses/LAME-COPYING.txt`. [Upstream source](https://sourceforge.net/projects/lame/files/lame/3.100/lame-3.100.tar.gz/download) · [Matching archived source](../tools/karaoke-mp3/lame-3.100.tar.gz)

To rebuild `app/src/main/jniLibs/<abi>/libmp3lame.so` and `libkaraoke_mp3.so`, use Python 3.11.8 or newer and Android NDK `29.0.14206865`. The script validates the archive hash before compiling. Gradle packages the checked-in libraries during regular Android builds.

```sh
python tools/karaoke-mp3/build.py /path/to/android-sdk/ndk/29.0.14206865
```

## Direct Dependency Families

| Family | Direct dependencies in this project | License/source expectation |
| --- | --- | --- |
| AndroidX app/platform | `androidx.core`, `androidx.appcompat`, `androidx.activity`, `androidx.profileinstaller`, `androidx.media`, `androidx.security`, `androidx.work` | Apache-2.0, AndroidX/AOSP source |
| AndroidX Compose/UI | Compose BOM, UI, UI graphics/tooling, Foundation, Animation, Material icons, Material3, ConstraintLayout Compose, Glance | Apache-2.0, AndroidX source |
| AndroidX architecture/data | Lifecycle, Navigation, Paging, Room, Hilt integration, Benchmark/profile modules | Apache-2.0, AndroidX source |
| Media playback | AndroidX Media3 ExoPlayer/session/UI/MIDI/Transformer, Jellyfin FFmpeg decoder | Apache-2.0 for AndroidX; Jellyfin FFmpeg decoder GPL-3.0 |
| Offline inference core | [Sound Toolkit inference modules](https://github.com/pisces312/sound-toolkit) | GPL-3.0-or-later. The player uses `inference-core` and `inference-onnx`; the latter retains the MIT notice for the Transkun adaptation. |
| Offline inference engine | ONNX Runtime Android | MIT. The player APK includes ONNX Runtime and the [MIT license](../app/src/main/assets/licenses/ONNX-Runtime-LICENSE.txt) and [upstream notices](../app/src/main/assets/licenses/ONNX-Runtime-ThirdPartyNotices.txt). GAME model files are downloaded from the upstream release on request or imported from a local folder. |
| Offline voice assistant | [Sherpa-ONNX 1.13.4](https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.13.4) and [Zipformer KWS zh-en-3M](https://modelscope.cn/models/pkufool/icefall-kws-zipformer-zh-en-3M-2025-12-20) | [Apache-2.0](../app/src/main/assets/licenses/Sherpa-ONNX-LICENSE.txt) for Sherpa-ONNX and the [model directory](https://github.com/k2-fsa/sherpa-onnx/issues/3802). The build binds Sherpa's JNI to the player's ONNX Runtime Android 1.28.0 by updating its ELF version requirement for `OrtGetApiBase`. The pinned voice model files download on request. The APK bundles the model's [token table](../app/src/main/assets/voice/tokens.txt) to validate custom wake phrases offline. |
| Offline lyric generation | [SenseVoiceSmall INT8](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/tree/2365baeacb507f821a0c8120fcee3d484dba7a07) by Alibaba Group / FunAudioLLM, exported by the Sherpa-ONNX project, and [Silero VAD](https://k2-fsa.github.io/sherpa/onnx/vad/silero-vad.html) by Silero, exported by k2-fsa | [FunASR Model Open Source License v1.1](../app/src/main/assets/licenses/SenseVoice-MODEL_LICENSE.txt) and [MIT](../app/src/main/assets/licenses/Silero-VAD-LICENSE.txt), respectively. The player verifies downloaded or imported model files and loads them with the existing Sherpa-ONNX runtime. |
| Soundscape PCM mixer | Sound Toolkit `soundscape` | Apache-2.0. The dependency includes its license in `META-INF/LICENSE-pisces-soundscape.txt`. |
| Soundscape noise synthesis | Sound Toolkit `soundscape-noise` | GPL-3.0-or-later. The dependency includes its license and the SleepRadio provenance notice in `META-INF`. |
| Serendipity playlist prompts | Sound Toolkit `serendipity` | Apache-2.0. The dependency includes its license in `META-INF/LICENSE-pisces-serendipity.txt`. |
| PCM rhythm chart generation, chart parsing, derivation and scoring | Sound Toolkit `rhythm` | Apache-2.0. The dependency includes its license in `META-INF/LICENSE-pisces-rhythm.txt`. |
| MIDI and MusicXML export, MIDI fingerprints and tap tempo | Sound Toolkit `music` | Apache-2.0. The dependency includes its license in `META-INF/LICENSE-pisces-music.txt`. |
| Optional classical MIDI collection | [Mutopia Project, distributed by Sound Toolkit](https://github.com/pisces312/sound-toolkit/releases/tag/assets-classical-v1) | 880 Public Domain tracks and 152 CC BY tracks. The release and ZIP include the track-level credits, license links, and modification notice. |
| Bluetooth car lyrics | Sound Toolkit `car-lyrics` and `car-lyrics-android` | GPL-3.0-or-later. The cue timeline dependency includes its license in `META-INF/LICENSE-pisces-car-lyrics.txt`. |
| Solo piano transcription | [Transkun V2 2.0.1](https://github.com/Yujia-Yan/Transkun) | MIT, Copyright (c) 2021 Yujia Yan. See [license](../app/src/main/assets/licenses/Transkun.txt). The split ONNX package is a [model-only GitHub release](https://github.com/pisces312/PiscesPlayer/releases/tag/model-transkun-2.0.1-16s) and supports local import. No weights are included in the APK. |
| Sheet music suggestions | [GiantMIDI-Piano PianoSoloDetector](https://github.com/bytedance/GiantMIDI-Piano/tree/930d535a3882f301f7dd8b4c1389072e04989037) | CC BY 4.0. The packaged classifier was converted from the upstream checkpoint to ONNX. See [attribution and changes](../app/src/main/assets/licenses/GiantMIDI-Piano.txt). |
| Local polyphonic transcription | [Spotify Basic Pitch ICASSP 2022](https://github.com/spotify/basic-pitch/tree/v0.4.0) | Apache-2.0. The official v0.4.0 ONNX file is downloaded on request or imported. The APK contains no Basic Pitch weights. |
| Optional chord analysis | [Musetric ChordMini 2E1D ONNX and CQT plan](https://huggingface.co/musetric/chordmini-onnx/tree/8ab85fc0f61439900cd07ac21257a43eac57075c) | MIT per the pinned model card. The player includes the CQT plan and vocabulary and downloads the ONNX weights on request. See the [Musetric license](../app/src/main/assets/licenses/Musetric.txt). |
| Dependency injection | Dagger/Hilt and compilers | Apache-2.0 |
| Kotlin/KSP/serialization | Kotlin stdlib/test, coroutines, serialization, immutable collections, KSP | Apache-2.0 |
| Networking | Retrofit, Gson converter, OkHttp, logging interceptor, Gson | Apache-2.0 |
| Ktor/server transitive stack | Ktor CIO/core, Netty constraints | Apache-2.0 |
| Media metadata/audio parsing | TagLib, JAudioTagger, Vorbis Java | TagLib Apache-2.0; verify JAudioTagger/Vorbis Java POMs when versions change |
| UI utilities | Coil, Accompanist, Capturable, CodeView, Reorderables, Wavy Slider, smooth-corner JitPack | Apache-2.0/MIT-compatible; smooth-corner is MIT |
| Text/search utilities | Kuromoji IPADIC, pinyin4j | Apache-2.0/BSD-style; verify POMs when versions change |
| Security and compatibility constraints | Bouncy Castle, Commons Lang, JDOM2, jose4j, Apache HttpClient | Permissive library licenses; verify POMs when versions change |
| Testing | JUnit 4/5, AndroidX test, MockK, Turbine, Truth, Room testing, coroutines test, org.json | EPL/Apache-2.0/MIT/permissive; test-only and not shipped in release APK |

## Current JitPack Allowlist

`settings.gradle.kts` allows only:

| Group | Required by |
| --- | --- |
| `com.github.racra` | Direct smooth corner Compose dependency |
| `com.github.philburk` | Transitive JSyn dependency from Media3 MIDI |

No `FaceOnLive` JitPack dependency is currently allowed.

## Bundled Asset Licenses

The "入梦" sleep soundscape ships natural field recordings derived from
`awr1001/natures-music-android` (`https://github.com/awr1001/natures-music-android`,
source snapshot `d67b19f3d84af53e438d5668b938196f0947a033`). The upstream
repository's `LICENSE-ASSETS` releases the audio under **CC BY 4.0**
(© Aaron Roberts / App-O-Matic): <https://creativecommons.org/licenses/by/4.0/>.
Attribution is reproduced in-app via the sound names and here.

Derived works in `app/src/main/res/raw/`: trimmed to 11–30 s loops,
loudness-normalized to a -21 dBFS bed level, faded at both ends, resampled to
48 kHz, re-encoded as OGG Vorbis. The seamless-loop crossfade is applied at
playback time (`PcmLoopPlayer`), not baked into the files.

| App resource | Upstream source | Upstream file |
| --- | --- | --- |
| `soundscape_rain.ogg` | `app/src/main/res/raw/rain1.wav` | rain |
| `soundscape_wind.ogg` | `app/src/main/res/raw/wind8.mp3` | wind |
| `soundscape_thunder.ogg` | `app/src/main/res/raw/dthunder1.mp3` | distant thunder |
| `soundscape_fire.ogg` | `app/src/main/res/raw/campfire1.mp3` | campfire |
| `soundscape_ocean.ogg` | `app/src/main/res/raw/owaves1.mp3` | ocean waves |
| `soundscape_crickets.ogg` | `app/src/main/res/raw/crickets.mp3` | crickets |

An optional downloadable sleep-soundscape pack (7 additional loops and 7
random-interval event groups, 45 clips) is published as
[`soundscape-pack-v1.zip`](https://github.com/pisces312/sound-toolkit/releases/tag/assets-soundscape-v1)
from the same `natures-music-android` snapshot under the same **CC BY 4.0**
license (© Aaron Roberts / App-O-Matic), with the same -21 LUFS / 48 kHz OGG
processing. Per-file source mapping and modification notices ship inside the
zip (`SOUNDSCAPE_LICENSES.md`) and in
[`release-assets/SOUNDSCAPE_LICENSES.md`](https://github.com/pisces312/sound-toolkit/blob/main/release-assets/SOUNDSCAPE_LICENSES.md).
