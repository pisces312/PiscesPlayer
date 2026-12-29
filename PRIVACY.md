# Privacy Policy

PiscesPlayer is local-first and does not include analytics, advertising SDKs, Firebase, Crashlytics, or Google Play Services runtime dependencies.

## Data Stored On Device

The app stores music library metadata, playlists, favorites, lyrics, preferences, playback state, artwork cache, and optional backup/restore data on the device.

## Network Access

Network features are optional and user-controlled:

- Navidrome/Subsonic and Jellyfin are used only after the user signs in to a self-hosted server. Those servers may receive the authentication, library, playback state, and play history requests needed for their protocols.
- MusicBrainz lookup runs only when the user requests enrichment for a track. The app sends that track's title and, when available, artist, album, and duration to the public MusicBrainz search API; applying a result stores the selected MusicBrainz identifiers locally.
- LRCLIB lyric lookup is used only when online lyrics are enabled.
- Deezer artist artwork lookup is used only when online artist images are enabled.
- CoverArtArchive cover lookup runs only as part of a MusicBrainz enrichment the user requests. The app fetches an image for the selected MusicBrainz release or release-group identifier and caches it locally; no account data is sent.
- Serendipity's optional weather context queries `api.open-meteo.com` with latitude/longitude parameters. When the user picks a city in Settings, the bundled catalogue supplies that city's coordinates. When the user selects the **device location** source instead, the app uses the device's last known coarse position (the bundled catalogue only supplies a display name) and sends those coordinates to Open-Meteo. A city name is sent to `geocoding-api.open-meteo.com` only when a restored or custom city name is missing from the bundled catalogue. No location history is stored, and the weather source can be set to Off.
- ListenBrainz scrobbling is optional and disabled by default. It activates only after the user connects a ListenBrainz account with their own user token. While connected, the app submits listening activity (track title, artist, album, duration, listen timestamps, and MusicBrainz identifiers when available) to the configured ListenBrainz server for the playback sources the user has enabled — listenbrainz.org by default, or a user-supplied custom URL for self-hosted ListenBrainz-compatible servers such as Maloja; per-source toggles cover local files, Navidrome/Subsonic, and Jellyfin playback. Disconnecting stops submissions and deletes any queued listens. Last.fm is not supported.
- AI Q&A is optional and only sends data after the user configures an AI provider in Settings → AI. Questions, the visible conversation, and the chosen song metadata are sent to that provider to answer; file paths, media URIs, cloud track ids, artwork, favorites, ratings and playback history are not included. Stored lyrics are sent only when the user explicitly enables the lyrics option or asks the lyrics question. The provider may be Xiaomi MiMo, Volcano Engine Ark, or a user-supplied OpenAI-compatible endpoint. Requests are logged locally for diagnostics and token accounting, including their prompt and response text, and can be cleared from the AI request log.
- The main melody score uses a GAME model stored in the app’s private storage. Tapping Download model fetches the official release archive from GitHub. Song audio and transcription stay on the device.
- Original audio scores use a Basic Pitch model stored in the app’s private storage. Tapping Download model fetches its pinned ONNX file from the Spotify Basic Pitch repository via the GitHub API. Song audio and transcription stay on the device.
- ChordMini chord analysis downloads a pinned ONNX model when you choose Download and analyze. AI settings let you choose the official Hugging Face site or the third-party HF-Mirror. The model is stored privately. Audio and chord versions stay on the device.
- The offline voice assistant downloads four checksum-verified model files from ModelScope when you approve the first download. The model is kept in private storage and can be removed in Playback settings.
- Offline lyric generation installs checksum-verified SenseVoiceSmall and Silero VAD files from a folder you select, or downloads them from Hugging Face and GitHub when you choose to download. It can also fetch the existing vocal separation model if needed. Audio and lyric drafts are processed and stored locally.
- Vocal separation and solo piano transcription can download their Spleeter and Transkun model files from GitHub when requested. The app runs these models on the device.
- The optional classical MIDI collection is downloaded from Sound Toolkit GitHub Releases when requested. The bundled offline inference service processes audio and model weights locally in a separate Android app process.
- The optional sleep soundscape pack is downloaded from Sound Toolkit GitHub Releases only when requested on the Sleep sounds screen (or imported from a local ZIP). Downloaded audio is stored in the app's private files area and playback stays on the device.
- Update checks contact the GitHub Releases API when the user opens the Updates screen or taps Check, and once a day if automatic checks are enabled (off by default). Installing an update downloads the APK from GitHub. These requests carry no account or library data, only the standard request headers including the app version.

Server credentials and preferences are stored locally. The app does not sell or share user data.

## Files And Media

PiscesPlayer requests media/file permissions to scan and play local music, read artwork, edit metadata, and export/import user backups. It also declares `ACCESS_COARSE_LOCATION` for the optional device-location weather source described above (read only when the user requests that context, never in the background); `ACCESS_FINE_LOCATION` is declared with maxSdkVersion 30 for older Android builds only. Optional Navidrome/Subsonic and Jellyfin downloads are stored in the app's private files area for offline playback and are excluded from Android cloud backup and device transfer.

Karaoke requests microphone permission when you choose to record. It records only during the foreground karaoke session and mixes the microphone audio and accompaniment on the device. The app retains one completed draft in private storage. Android system backups and device transfers exclude it. You can include it in a `.pxpc` creative backup that you save locally. A WAV or MP3 export is saved to the folder you choose in Android's folder picker.

Talking Piano requests microphone permission when you choose to record. It analyzes up to 30 seconds of recorded or imported audio on the device. If the offline speech model is already installed, it uses the microphone recording to generate a short title. Recognition uses app-private temporary audio that is deleted afterward. Converted MIDI, the date, duration, and title or source details are stored in the app's private history until you delete the result. Original audio is available for the session. For library vocals, history can reopen the selected section from the existing separated track. When you export, the app saves a copy of the MIDI file to the location you choose in Android's file picker.

The offline voice assistant requests microphone permission when enabled. It listens with PiscesPlayer in the foreground and the screen on and unlocked. The assistant stores the chosen wake phrase in local settings and detects it and fixed playback commands locally. Microphone samples are processed in memory and are never saved or uploaded. Android's diagnostic log records assistant state changes and accepted playback actions, without microphone samples or the configured wake phrase.

## Crash Reports

The app keeps crash logs locally for troubleshooting. It does not automatically upload crash reports.

## Contact

Open a GitHub issue for privacy questions that do not contain sensitive personal data.
