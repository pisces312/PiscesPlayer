
<p align="center">
  <img src="assets/piscesplayer-icon.png" alt="PiscesPlay icon" height="250"/>
</p>

<h1 align="center">PiscesPlay</h1>

<p align="center">
  <b>English</b> | <a href="README.zh-CN.md">简体中文</a>
</p>

<p align="center">
  <a href="https://github.com/pisces312/PiscesPlayer/releases/latest">
    <img src="https://img.shields.io/github/v/release/pisces312/PiscesPlayer?logo=github&style=for-the-badge&label=Latest%20Release" alt="Latest release">
  </a>
  <a href="https://github.com/pisces312/PiscesPlayer/releases">
    <img src="https://img.shields.io/github/downloads/pisces312/PiscesPlayer/total?logo=github&style=for-the-badge" alt="Total downloads">
  </a>
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 10+">
  <img src="https://img.shields.io/badge/License-GPLv3-blue?style=for-the-badge" alt="GPLv3 license">
  <a href="https://afdian.com/a/pisces312">
    <img src="https://img.shields.io/badge/Support%20on-Afdian%20%E7%88%B1%E5%8F%91%E7%94%B5-946CE6?style=for-the-badge" alt="Support on Afdian">
  </a>
</p>

<p align="center">
  <img src="assets/screenshot-home.jpg" alt="PiscesPlay home screen" width="165"/>
  <img src="assets/screenshot-nowplaying.jpg" alt="PiscesPlay now playing screen" width="165"/>
  <img src="assets/screenshot-lyrics.jpg" alt="PiscesPlay lyrics screen" width="165"/>
  <img src="assets/screenshot-playlist.jpg" alt="PiscesPlay playlist" width="165"/>
  <img src="assets/screenshot-rhythm-charts.jpg" alt="PiscesPlay rhythm chart library" width="165"/>
  <img src="assets/screenshot-rhythm-play.jpg" alt="PiscesPlay rhythm game" width="165"/>
</p>

## What It Is

PiscesPlay (formerly PiscesPlayer) is a local-first Android music player with **on-device sheet music extraction**, **karaoke**, and a **built-in rhythm game**. It supports self-hosted music libraries and optional AI tools. It is maintained by [@pisces312](https://github.com/pisces312) and based on [PixelPlayerOSS](https://github.com/PixelPlayerHQ/PixelPlayerOSS), maintained by [@lostf1sh](https://github.com/lostf1sh).

PiscesPlay keeps the Android package (`com.pisces312.piscesplayer`) and signing key used by earlier PiscesPlayer releases. It can be installed alongside PixelPlayerOSS. See [Release builds](#release-builds). It is developed as an independent project rather than a tracking fork of upstream; the upstream relationship and fork baseline are documented in [PROVENANCE.md](PROVENANCE.md).

The app works offline by default. Optional online services are disabled until you enable them in setup or settings.

## The icon

The PiscesPlay icon pairs two beamed eighth notes with a gamepad's directional pad and two action buttons. The notes stand for listening to music, and the cutouts stand for playing music games. The release and debug builds share a rainbow background, with white notes for release and black notes for debug.

## Highlights

### Sheet music and song tools

- Open **Tools** from a song menu or Now Playing to separate vocals and accompaniment, analyze and correct a chord progression, or transcribe local audio into editable sheet music.
- **Lead melody** uses Spleeter and GAME, with optional chord-based MIDI accompaniment. **Original audio** uses Basic Pitch for polyphonic transcription. **Solo piano** uses Transkun V2 to detect notes and pedal events and build a grand staff, with detailed and sight-reading layouts.
- Get an on-device score mode recommendation and rerun detection when needed. Edit and save score versions, listen to a MIDI preview, or export MusicXML. Models can be downloaded or imported on demand, and inference runs on the device.

### Karaoke, practice, and listening games

- **Karaoke** follows synced lyrics, with separate backing and guide-vocal levels, key changes, and a recording draft you can remix and export.
- **Music Learning** includes a tap-tempo metronome and a [downloadable classical MIDI collection](https://github.com/pisces312/sound-toolkit/releases/tag/assets-classical-v1) of 1,032 Mutopia Project tracks. Download it in the app or import the ZIP.
- **Music Quiz** turns your music into a guessing game. Share Music Quiz and Rhythm Game results as posters. **Sleep Soundscape** mixes ambient sound for bedtime.

### 🎮 Rhythm game — any song, one tap

<p align="center">
  <img src="docs/images/release-1.0.0-rhythm-game-play.jpg" width="270" alt="Rhythm game play"/>
</p>

Pick any song in your library and generate a playable 4-lane chart from the audio itself with on-the-fly DSP:

- **One master chart per song, unlimited derived difficulties** — Easy / Normal / Hard are derived from the master chart, never regenerated from scratch.
- **Two derivation families, freely combinable** — *raw onsets* (notes land exactly where the audio says, melody-first selection) and *beat grid* (notes snap to a piecewise grid that tracks the song's real tempo changes, simultaneous onsets become double/triple notes). The legacy fixed-BPM behavior is preserved as a **Classic** mode.
- **A play-logic picker at game start** — adaptive grid, osu!-style single-BPM snap, the legacy piecewise estimator, or exactly as stored. The run title records the logic so you can A/B two placements of the same song.
- **Feel tuning** — latency calibration stepped in ±10 ms, note-drop (scroll) time, delay compensation; per chart, applied live.
- Every generation and derivation method explains itself behind an ⓘ button, in English and Simplified Chinese.

### 🤖 AI music tools

<p align="center">
  <img src="docs/images/release-0.4.1-ai-playlist.jpg" width="270" alt="AI playlist"/>
</p>

- **AI playlists** — describe a mood and let the AI build the playlist, or roll **Serendipity** for a surprise mix. The request streams and the model's thought process is visible while it thinks, then saved with the playlist for later read-back.
- **Ask about the song that is playing** — a conversation sheet with the song attached as context, quick prompts (song / artist / album / style / lyrics), streamed follow-ups, and a one-tap switch to general chat. Sends only song metadata by default; lyrics are opt-in per question.
- **AI translation** of the song title and the lyrics.
- **Japanese romaji reading** for lyrics, with an on-demand dictionary download.

### 🎧 A full-featured player

- Media3 / ExoPlayer engine with FFmpeg extension decoders, gapless playback, crossfade, custom transitions, ReplayGain, sleep timer, queue controls, shuffle/repeat, external file playback.
- Library: albums, artists, genres, folders, favorites, playlists, listening stats, and in-place metadata editing (including five-star ratings written to the file tags).
- Lyrics: embedded lyrics, local `.lrc` files, lyrics import/editing, optional LRCLIB lookup, and a **Bluetooth car lyric title** mode that scrolls the current lyric line on head units that only render Title/Artist/Album.

### 🏠 Self-hosted first

- Navidrome/Subsonic and Jellyfin: login, sync, streaming, artwork, and app-private offline downloads.
- Cloud playback is limited to self-hosted sources. Everything else — MusicBrainz matching, LRCLIB lyrics, Deezer artist artwork — runs only when you ask for it.

### 🎨 Material 3 UI

- Jetpack Compose, dynamic color, light/dark themes, Glance home-screen widgets, animated player surfaces, complete Simplified Chinese localization.

## Features

| Area | Highlights |
| --- | --- |
| Rhythm game | DSP master chart generation, Easy/Normal/Hard derivations, play-logic picker, latency calibration, scroll speed, note density |
| AI | AI playlists (describe / Serendipity), song Q&A, title & lyrics translation, Japanese romaji |
| Playback | Media3 playback engine, FFmpeg support, gapless playback, crossfade, custom transitions, queue controls, shuffle, repeat, sleep timer, external file playback |
| Library | Local scanning for MP3, FLAC, AAC, OGG, WAV, M4A, albums, artists, genres, folders, favorites, playlists, stats, metadata editing |
| Self-hosted | Navidrome/Subsonic and Jellyfin login, sync, streaming, artwork, and app-private offline downloads |
| Lyrics | Embedded lyrics, local `.lrc` files, lyrics import/editing, optional LRCLIB lookup, car lyric title |
| Artwork | Local artwork, album-art palette extraction, optional Deezer artist image lookup |
| Metadata | On-demand MusicBrainz matching for recording, release, and artist identifiers |
| UI | Jetpack Compose, Material 3, dynamic color, light/dark themes, Glance widgets, animated player surfaces |
| Backup | `.pxpl` for settings and library data. `.pxpc` for stems, saved score and chord versions, rhythm charts, karaoke drafts, and classical favorites. |
| Updates | In-app updater against this fork's GitHub releases, with optional daily check |

## Reuse the code with Sound Toolkit

Reusable Kotlin code from PiscesPlay now lives in [Sound Toolkit](https://github.com/pisces312/sound-toolkit). Other projects can use its modules independently through Gradle.

| License | Modules |
| --- | --- |
| Apache-2.0 | `soundscape` PCM mixing, `serendipity` playlist prompts, `rhythm` chart generation and scoring, `music` MIDI/MusicXML and tap tempo, and `postcard` sound postcard generation |
| GPL-3.0-or-later | `soundscape-noise`, `inference-core`, `inference-onnx`, `car-lyrics`, and `car-lyrics-android` |

PiscesPlay is licensed under GPL-3.0-or-later. Sound Toolkit licenses apply by module, and bundled or downloadable resources carry their own terms. The `postcard` module is available separately to Toolkit users. See the [Toolkit module and build guide](https://github.com/pisces312/sound-toolkit#modules) and [PiscesPlay dependency licenses](docs/DEPENDENCY_LICENSES.md).

## Performance & Optimizations

- **Baseline profiles** for fast startup, plus R8 shrinking that ships only the referenced `material-icons-extended` classes — noticeably smaller APK.
- **Listening stats are computed on demand** and cached per calendar period; opening the stats page no longer rewrites the whole playback history (this is what used to stutter audio over Bluetooth).
- **Compose stability tuning** — strong skipping, explicit stability config, state slicing with `distinctUntilChanged`, and `ImmutableList` state to keep recomposition cheap.
- **Rhythm clock drift recovery** modelled on osu!'s `InterpolatingFramedClock`: a stable start, a one-second lead-in, and notes that stay in step with the audio.
- **Artwork pipeline hardening** — concurrent cache writes no longer corrupt each other, server error responses are never cached as covers, and the cloud-artwork placeholder freeze is fixed ([#138](https://github.com/PixelPlayerHQ/PixelPlayerOSS/issues/138)).

## Online Services

PiscesPlay separates offline playback from network lookups.

| Service | Purpose | Default |
| --- | --- | --- |
| Navidrome/Subsonic | Self-hosted library sync, streaming, and offline downloads | User login required |
| Jellyfin | Self-hosted library sync, streaming, and offline downloads | User login required |
| AI providers | AI playlists, song Q&A, translation (user-configured endpoint) | User configuration required |
| MusicBrainz | On-demand metadata matching and identifier enrichment | Only when requested |
| LRCLIB | Search online lyrics when local or embedded lyrics are missing | Off |
| Deezer | Fetch missing artist artwork and cache it locally | Off |
| Feature downloads | Optional inference models and classical MIDI collection | Only when requested |

LRCLIB and Deezer can be enabled during first-run setup or later from `Settings > Music Management > Optional online services`. MusicBrainz searches run only when you choose the lookup action for a track.

## Requirements

| Requirement | Version |
| --- | --- |
| Android | 10 or newer, API 29+ |
| JDK | 25 |
| Android SDK | compile/target 37 |

## Build From Source

Clone the repository:

```sh
git clone --recurse-submodules https://github.com/pisces312/PiscesPlayer.git PiscesPlayer
cd PiscesPlayer
```

After updating an existing checkout, run `git submodule update --init --recursive`
to sync the pinned [Sound Toolkit](https://github.com/pisces312/sound-toolkit) source.
Gradle includes `tools/sound-toolkit` for the JVM modules and `tools/sound-toolkit/android` for Bluetooth car lyrics.

Build the debug APK:

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:assembleDebug
```

Build one universal debug APK for local installation:

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:assembleDebug -Ppixelplayer.enableAbiSplits=false
```

Build a universal unsigned release APK for local verification:

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:assembleRelease -Ppixelplayer.enableAbiSplits=false -Ppixelplayer.disableReleaseSigning=true
```

Run unit tests:

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:testDebugUnitTest
```

Generate the baseline profile with a connected device or emulator:

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :baselineprofile:generateBaselineProfile
```

For a signed Windows ARM64 build, run `build-release.bat` with JDK 25 and the release
signing environment. The player APK bundles ONNX Runtime for offline inference.
See the [release checklist](docs/RELEASE.md) for signing and ABI verification.

## Download

APKs are published on the GitHub releases page:

```text
https://github.com/pisces312/PiscesPlayer/releases
```

Obtainium app id:

```text
com.pisces312.piscesplayer
```

Releases are cut from `main` once a batch of changes is ready, rather than on a fixed cadence.

### Release builds

Releases are cut by hand from `main` and published on the [releases page](https://github.com/pisces312/PiscesPlayer/releases) as `X.Y.Z`. There is no automated pre-release pipeline here, so no `vX.Y.Z-alpha.N` builds are published.

Download the APK from the release assets for your device. GitHub releases provide `arm64-v8a` for 64-bit ARM and `armeabi-v7a` for 32-bit ARM.

Release builds are signed with a personal key, so they update over each other. PiscesPlay uses its own package name and signing key, so it cannot be installed over a PixelPlayerOSS build (upstream or F-Droid) and vice versa; moving a library between them uses the in-app backup and restore.

PiscesPlay releases and in-app updates are distributed through this project's GitHub Releases.

## Support

PiscesPlay is a hobby fork maintained independently. Starring the repository, reporting issues, and sending pull requests are all support.

If you would also like to support it financially, there is an **Afdian (爱发电)** page:

<p align="center">
  <a href="https://afdian.com/a/pisces312">
    <img src="https://img.shields.io/badge/Afdian-%E7%88%B1%E5%8F%91%E7%94%B5-946CE6?style=flat-square" alt="Afdian">
  </a>
</p>

```text
https://afdian.com/a/pisces312
```

Donations can be one-off or monthly. They pay for the time spent on the app and for test hardware, and they unlock nothing — every feature stays available to everyone under GPL-3.0-or-later. There is no in-app payment SDK, no purchase history, and no personal payment QR code in the repository or the APK. See [DONATE.md](DONATE.md) for the details.

PiscesPlay is based on [PixelPlayerOSS](https://github.com/PixelPlayerHQ/PixelPlayerOSS) by @lostf1sh; attribution and provenance are recorded in [NOTICE](NOTICE) and [PROVENANCE.md](PROVENANCE.md).

## Project Structure

```text
app/src/main/java/com/pisces312/piscesplayer/
- data/             Room, repositories, preferences, services, workers
- di/               Hilt modules and qualifiers
- presentation/     Compose screens, components, navigation, ViewModels
- ui/               Theme and Glance widgets
- utils/            Shared utilities

baselineprofile/      Macrobenchmark and baseline profile generation
```

## Tech Stack

| Area | Technology |
| --- | --- |
| Language | Kotlin |
| UI | Jetpack Compose |
| Design | Material 3 |
| Playback | AndroidX Media3, ExoPlayer, FFmpeg |
| Database | Room |
| Dependency Injection | Hilt |
| Preferences | DataStore |
| Background Work | WorkManager |
| Networking | Retrofit, OkHttp |
| Images | Coil |
| Metadata | TagLib |

## Contributing

Contributions are welcome. Open an issue or pull request with a focused change and include test/build results when possible.

Useful local checks:

```sh
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:compileDebugKotlin
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:lintDebug
JAVA_HOME=/usr/lib/jvm/java-25-openjdk ./gradlew :app:testDebugUnitTest
```

Release process: [docs/RELEASE.md](docs/RELEASE.md)

Historical F-Droid build notes are available in [docs/FDROID.md](docs/FDROID.md).

Privacy policy: [PRIVACY.md](PRIVACY.md)

Security policy: [SECURITY.md](SECURITY.md)

## License

PiscesPlay is licensed under the [GNU General Public License v3.0](LICENSE) (`SPDX-License-Identifier: GPL-3.0-or-later`). It is a modified version of [PixelPlayerOSS](https://github.com/PixelPlayerHQ/PixelPlayerOSS) by Theo Vilardo (@lostf1sh); see [NOTICE](NOTICE) and [PROVENANCE.md](PROVENANCE.md).

```
PiscesPlay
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

Distributed APKs include third-party components under their own licenses. In particular, the optional FFmpeg decoder dependency `org.jellyfin.media3:media3-ffmpeg-decoder` is GPL-3.0; see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

<p align="center">
  PiscesPlay maintained by <a href="https://github.com/pisces312">pisces312</a> · upstream <a href="https://github.com/PixelPlayerHQ/PixelPlayerOSS">PixelPlayerOSS</a> maintained by <a href="https://github.com/lostf1sh">lostf1sh</a>
</p>
<p align="center">
  Original PixelPlayerOSS logo designed by <a href="https://github.com/NPSummers">Aureal</a>. PiscesPlay icon by pisces312.
</p>
