# TuneDL

Android music/video downloader powered by real **yt-dlp** running on-device
(Python via youtubedl-android + bundled ffmpeg). Paste a link or search,
pick a format, and the file lands in a folder you choose — with thumbnail
and metadata embedded, plus an integrated player for everything you grab.

## Features

- Paste a link (YouTube, SoundCloud, Bandcamp, Vimeo, …) or search YouTube
  and tap a result. Sharing a link into the app also works.
- **Audio presets:** Opus best (native stream, no re-encode), MP3 320 kbps,
  M4A/AAC 256 kbps, FLAC lossless conversion.
- **Video presets:** MP4 best (up to 4K merge), MP4 up to 1080p / 720p / 480p.
- **All formats list:** every stream yt-dlp reports, grouped audio-only /
  video-only / combined, with bitrate, resolution and approx. size. Pick an
  exact format id if you want it.
- Thumbnail + metadata embedded in the downloaded file.
- **Save location:** Music, Downloads, Movies, or any custom folder picked
  with the system folder picker, plus a subfolder name.
- Foreground download service with queue, progress notifications, cancel,
  and one automatic retry without thumbnail embed for containers that
  reject it.
- **Lyrics:** LRCLib search/best match (synced `.lrc`), YouTube captions via
  yt-dlp, or any public lyrics URL pasted in. Optionally saves a `.lrc`/`.txt`
  sidecar next to the track.
- **Integrated player:** mini-player + full player (ExoPlayer/Media3),
  background playback with media-session notification controls, queue,
  shuffle/repeat/speed, video surface for MP4s, and auto lyrics lookup.
- Library tab scans your save folder (MediaStore or the custom tree),
  with play/share/delete and filtering.
- In-app yt-dlp updater for when extractors break, plus automatic background
  updates twice a day (Settings), optional `cookies.txt` import for
  YouTube 403/bot-check cases, and automatic fallback-format retries when a
  source rejects the first attempt.

Only download content you have the rights to save. yt-dlp changes often —
update the engine from Settings when a site stops working.

## Build

Requires JDK 17 and Android SDK 35.

```bash
./gradlew assembleDebug          # split APKs land in app/build/outputs/apk/debug/
./gradlew assembleRelease
./gradlew testReleaseUnitTest
```

Install the APK matching your phone's ABI (`arm64-v8a` for almost everything
modern; a universal APK is also produced).

### GitHub Actions

`.github/workflows/build.yml` runs unit tests and builds release split
APKs on every push, uploading them as the `tunedl-release-apks-<ref>` artifact.
Pushing a `v*` tag also creates a GitHub release with the APKs attached.

Optional release signing via repo secrets:

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | base64-encoded `.jks` file |
| `ANDROID_KEYSTORE_PASSWORD` | keystore password |
| `ANDROID_KEY_ALIAS` | key alias |
| `ANDROID_KEY_PASSWORD` | key password |

Without those secrets the release APK is signed with the debug key so CI
artifacts stay installable. Add the secrets before shipping to anyone else.

## Tech notes

- `io.github.junkfood02.youtubedl-android` 0.18.1 (`library` + `ffmpeg`)
  bundles CPython, yt-dlp and mutagen — that is what makes thumbnail
  embedding and metadata work offline of any server.
- Downloads go to app-private temp storage first, then are copied into the
  chosen MediaStore collection (Music / Download / Movies) or your custom
  SAF folder, so no storage permission is needed on Android 10+.
- minSdk 26, targetSdk 35, Kotlin + Jetpack Compose (Material 3), Coil
  for artwork, Media3 ExoPlayer for playback.
