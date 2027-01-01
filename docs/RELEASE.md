# Release Checklist

PiscesPlayer releases are tagged from `main` — `main` is the release starting point, not the
only branch development happens on. Feature branches are merged into `main` before a release
is cut, otherwise the tag would miss their work. Every release candidate then passes the local
checks below and a basic device smoke test.

## Versioning

Version values live in `gradle.properties`:

```properties
APP_VERSION_NAME=1.0.0
APP_VERSION_CODE=1000001
```

For every public release:

1. Update `APP_VERSION_NAME` to a plain semantic version (`X.Y.Z`).
2. Increment `APP_VERSION_CODE`.
3. Move the relevant `CHANGELOG.md` entries from `Unreleased` to the release version.
4. Tag the release as `v<APP_VERSION_NAME>`, for example `v1.0.0`.

## Required Local Checks

After checking out the release commit, run these from the repository root.

```shell
git submodule update --init --recursive
git submodule status --recursive
```

Verify that `tools/sound-toolkit` matches the gitlink from `git ls-tree HEAD tools/sound-toolkit`
and that the pinned commit is reachable in the public [Sound Toolkit repository](https://github.com/pisces312/sound-toolkit).
Gradle includes `tools/sound-toolkit` for the JVM modules and
`tools/sound-toolkit/android` for the Media3 car lyrics library.
The GitHub-generated source archives omit submodule contents. Attach a complete source
archive to the release or provide clear links next to the APKs to the corresponding app
and pinned library source.

Run these before tagging:

```shell
./gradlew :app:compileDebugKotlin :app:lintDebug :app:testDebugUnitTest
```

Set `JAVA_HOME` to the repository's JDK 25 before building. The regular signed test build
(`build-release.bat` on Windows) produces one `arm64-v8a` APK. Build both publication APKs
with `build-release.bat -GitHubApks` on Windows. With signing variables already loaded on Linux, run:

```shell
./gradlew :app:assembleRelease -Ppixelplayer.publishArmSplits=true
```

GitHub releases ship one `arm64-v8a` APK and one `armeabi-v7a` APK. Verify both packages,
including the declared ABI, package name, version, and v2 signing certificate. Check that
each APK includes `libonnxruntime.so` and `libonnxruntime4j_jni.so` for its ABI and declares
the app-private `:inference` service. Run `gradlew --stop` after the final Gradle task.

## Signing

Release signing is driven by `KEY_*` environment variables and nothing else. No
`keystore.properties` file is read, so no plaintext password ever has to touch the disk:

```sh
export KEY_STORE_LOCATION=/absolute/path/to/release.jks
export KEY_STORE_PASSWORD=...
export KEY_ALIAS=...
export KEY_PASSWORD=...
```

`KEY_STORE_LOCATION` is resolved against the repository root when it is relative. If any of
the four is unset, or the keystore file does not exist, release builds come out **unsigned
rather than failing** — always confirm with
`apksigner verify --print-certs -v <apk>`. There is no fallback to a properties file, and no
keystore is ever committed.

This repository has no CI: the upstream build workflows were removed when the project became
independent, and nothing here signs or publishes automatically. Releasing is a local build
followed by a local `gh release create`.

For unsigned local verification builds, pass `-Ppixelplayer.disableReleaseSigning=true` even when the environment variables are set.

## Device Smoke Test

Install the release candidate and verify:

1. First launch and setup complete.
2. Local library scan finds music.
3. Playback starts, pauses, resumes, skips, and survives backgrounding.
4. Full player opens and closes smoothly.
5. Widget controls still reach the playback service.
6. Navidrome and Jellyfin login screens open.
7. Backup export flow creates a file.

## In-App Updates

The Updates screen (`data/update/`) checks the [PiscesPlay GitHub releases](https://github.com/pisces312/PiscesPlay/releases).
Older builds use the original `pisces312/PiscesPlayer` path and follow GitHub's redirect.
Keep the original repository name reserved to preserve updates for those builds.

Keep these formats stable:

- **Tags:** `v<X.Y.Z>`, for example `v1.0.0`.
- **APK assets:** `piscesplayer-<abi>-<X.Y.Z>-release.apk`, for example
  `piscesplayer-arm64-v8a-1.0.0-release.apk`.
- **Release visibility:** publish the release as a normal (non-draft) GitHub release.

The updater accepts both plain semantic versions and historical prerelease tags such as
`v<X.Y.Z>-alpha.<N>` or `v<X.Y.Z>-pisces.<N>`, but new releases should use plain `v<X.Y.Z>`.
It matches APK assets by ABI as a whole filename segment and installs only releases whose
package name and signing key match the running app.

## Optional packages

Publish the classical collection in [Sound Toolkit](https://github.com/pisces312/sound-toolkit/releases/tag/assets-classical-v1)
before the player version that downloads it. Keep that asset release available and use
`--prerelease --latest=false`. The release includes `classical-midi-v1.zip` and the track-level
`CLASSICAL_LICENSES.md`. The player pins the ZIP by size and SHA-256.

Publish the optional sleep soundscape pack in [Sound Toolkit](https://github.com/pisces312/sound-toolkit/releases/tag/assets-soundscape-v1)
before the player version that offers it on the Sleep sounds screen. Keep that
asset release available with `--prerelease --latest=false`; it contains
`soundscape-pack-v1.zip` (with `soundscape_index.json` and
`SOUNDSCAPE_LICENSES.md` inside) and the standalone `SOUNDSCAPE_LICENSES.md`.
The player pins `SOUNDSCAPE_ZIP_BYTES` and `SOUNDSCAPE_ZIP_SHA256` in
`SoundscapePackManager.kt`. Rebuild the zip with
`release-assets/build-soundscape-pack.ps1` in Sound Toolkit.

The player APK delivers its inference service, ONNX Runtime, and the small piano-solo
classifier. The Spleeter, GAME, Basic Pitch and Transkun weights are downloaded or
imported by the respective features. On a signed build, verify separation and
transcription, along with the classical and soundscape pack download and import.


## Publishing

1. Merge the feature branch being released into `main`, then ensure `main` is clean and pushed.
2. Create a tag: `git tag v<APP_VERSION_NAME>`.
3. Push the tag: `git push origin v<APP_VERSION_NAME>`.
4. Create a GitHub release from the tag.
5. Attach both ARM APKs named `piscesplayer-<abi>-<APP_VERSION_NAME>-release.apk`. If the
   release has screenshots, put the notes in `docs/releases/<APP_VERSION_NAME>.md` and the
   screenshots in `docs/images/`. Use tag-pinned image URLs in the notes, and pass the notes
   file with `gh release create --notes-file`. Otherwise use the changelog section.

## F-Droid Metadata

This fork is not published on F-Droid. The Fastlane metadata under
`fastlane/metadata/android/en-US` is still maintained for release-page presentation and any
future store submission, but no F-Droid build recipe is expected for `com.pisces312.piscesplayer`.
When preparing a release, still update `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`
and check that `PRIVACY.md` matches the optional network services present in the app.
