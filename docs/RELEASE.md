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

After checking out the release commit, run `git submodule update --init --recursive`
to fetch its pinned Sound Toolkit source. Verify that the pinned commit can be
fetched from its published repository. The GitHub-generated source archives omit
submodule contents. Attach a complete source archive to the release or provide
clear links next to the APKs to the corresponding app and pinned library source.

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
including the declared ABI, package name, version, and v2 signing certificate. Run
`gradlew --stop` after the final Gradle task.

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

The Updates screen (`data/update/`) checks this fork's GitHub releases. Keep these formats stable:

- **Tags:** `v<X.Y.Z>`, for example `v1.0.0`.
- **APK assets:** `piscesplayer-<abi>-<X.Y.Z>-release.apk`, for example
  `piscesplayer-arm64-v8a-1.0.0-release.apk`.
- **Release visibility:** publish the release as a normal (non-draft) GitHub release.

The updater accepts both plain semantic versions and historical prerelease tags such as
`v<X.Y.Z>-alpha.<N>` or `v<X.Y.Z>-pisces.<N>`, but new releases should use plain `v<X.Y.Z>`.
It matches APK assets by ABI as a whole filename segment and installs only releases whose
package name and signing key match the running app.

## Optional packages

The classical collection and the shared offline inference engine have their own asset releases.
Publish these assets before the player version that downloads them. Keep the asset releases
available for existing installations and set `--latest=false` so the player release remains
the repository's latest release.

- `assets-classical-v1` carries `release-assets/classical-midi-v1.zip` and
  `release-assets/CLASSICAL_LICENSES.md`. The ZIP also contains the track-level attribution
  and is pinned by size and SHA-256 in `ClassicalLibraryInitializer.kt`.
- Build the signed engine APKs on Windows with `build-release.bat -InferenceEngine`. On Linux
  with the signing variables loaded, use `./gradlew :inference-engine:assembleRelease`.
  Publish both `piscesplayer-inference-<abi>-<version>.apk` assets on `engine-ort-<version>`
  in [Sound Toolkit Releases](https://github.com/pisces312/sound-toolkit/releases) with
  `--latest=false`. The player offers regular engine releases for new installs and upgrades.
  Include the buildable engine sources with the exact Toolkit revision, license notices,
  and the two signed APKs. The player reads the assets' SHA-256 digests from GitHub's Releases API.
- Increment the engine APK version code and change its version name for new binaries. Preserve
  the AIDL contract for a compatible engine update. Both the engine and the player use the
  same release certificate. `-GitHubApks` still builds the player for both ARM ABIs.

Before publishing, verify fresh offline playback, classical pack download and import, migration of an
existing downloaded collection, first model use, Android installation confirmation, engine update
and reinstall, and each inference feature on the release build. The two packages can be selected
locally from the classical collection and engine installer dialogs during device testing.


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
