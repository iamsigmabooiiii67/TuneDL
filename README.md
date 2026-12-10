<p align="center">
  <img src="docs/banner.png" alt="TuneDL" width="100%">
</p>

<p align="center">
  <strong>Music &amp; video downloader powered by yt-dlp — running entirely on your phone.</strong><br>
  Paste a link or search, pick a format, and the file lands in a folder you choose,
  with thumbnail embedded, lyrics attached, and a built-in player waiting.
</p>

<p align="center">
  <a href="https://github.com/iamsigmabooiiii67/TuneDL/actions/workflows/build.yml"><img src="https://github.com/iamsigmabooiiii67/TuneDL/actions/workflows/build.yml/badge.svg" alt="CI"></a>
  <a href="https://github.com/iamsigmabooiiii67/TuneDL/releases/latest"><img src="https://img.shields.io/github/downloads/iamsigmabooiiii67/TuneDL/total?label=downloads" alt="Downloads"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-blue" alt="GPLv3"></a>
</p>

<table align="center">
  <tr>
    <td align="center"><img src="docs/screenshots/download.jpg" width="300" alt="Download screen"><br><sub>Download screen</sub></td>
    <td align="center"><img src="docs/screenshots/settings.jpg" width="300" alt="Settings screen"><br><sub>Formats, save location &amp; update settings</sub></td>
  </tr>
</table>

## Download

**Easiest:** install the [latest build](https://github.com/iamsigmabooiiii67/TuneDL/releases/tag/latest),
then let the app update itself from there (Settings → App updates).

Direct APK links (rolling `latest` release):

| Device | APK |
| --- | --- |
| Most phones (arm64) | [app-arm64-v8a-release.apk](https://github.com/iamsigmabooiiii67/TuneDL/releases/download/latest/app-arm64-v8a-release.apk) |
| Older 32-bit phones | [app-armeabi-v7a-release.apk](https://github.com/iamsigmabooiiii67/TuneDL/releases/download/latest/app-armeabi-v7a-release.apk) |
| Emulators / x86_64 | [app-x86_64-release.apk](https://github.com/iamsigmabooiiii67/TuneDL/releases/download/latest/app-x86_64-release.apk) |
| Any device | [app-universal-release.apk](https://github.com/iamsigmabooiiii67/TuneDL/releases/download/latest/app-universal-release.apk) |

## Features

- **Paste a link or search** — YouTube, SoundCloud, Bandcamp, Vimeo and 1000+ more sites via yt-dlp. Sharing a link into the app works too.
- **Audio:** Opus best (native stream, no re-encode) · MP3 320 kbps · M4A/AAC 256 kbps · FLAC lossless
- **Video:** MP4 best quality (up to 4K merge) · up to 1080p / 720p / 480p
- **Exact format picker** — every stream yt-dlp reports, grouped audio-only / video-only / combined with bitrate, resolution and size
- **Thumbnail + metadata embedded** in every downloaded file
- **Save location your choice** — Music, Downloads, Movies, or any custom folder (system picker), plus a subfolder name
- **Lyrics three ways** — LRCLib synced search, YouTube captions via yt-dlp, or any public lyrics link you paste; optionally saved as `.lrc`/`.txt` next to the track
- **Integrated player** — mini-player + full screen (Media3/ExoPlayer), background playback with notification controls, queue, shuffle/repeat/speed, and auto-lyrics
- **Foreground download service** — queue, live progress notifications, cancel, automatic fallback-format retries for 403s, and a WakeLock so downloads don't stall when the screen sleeps
- **Self-updating** — checks the rolling GitHub release on startup, downloads in the background, and prompts to install; yt-dlp itself auto-updates twice a day
- **Cookies support** — import a browser `cookies.txt` in Settings when a site demands login

Only download content you have the rights to save.

## Build from source

Requires JDK 17 and Android SDK 35.

```bash
./gradlew assembleRelease   # split APKs -> app/build/outputs/apk/release/
./gradlew testReleaseUnitTest
```

CI passes `-PversionCode=<run_number> -PversionName=1.0.<run_number>` so the
in-app updater can compare builds against the rolling `latest` release.

### GitHub Actions

`.github/workflows/build.yml` runs unit tests and builds signed release APKs
on every push, publishing them to the rolling [`latest`](https://github.com/iamsigmabooiiii67/TuneDL/releases/tag/latest)
prerelease (the in-app updater's source). Pushing a `v*` tag publishes a
versioned release instead.

Release signing uses repo secrets:

| Secret | Value |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | base64-encoded `.jks` file |
| `ANDROID_KEYSTORE_PASSWORD` | keystore password |
| `ANDROID_KEY_ALIAS` | key alias |
| `ANDROID_KEY_PASSWORD` | key password |

Without them, releases fall back to the debug key so artifacts stay installable.

## How it works

- `io.github.junkfood02.youtubedl-android` bundles CPython, yt-dlp, ffmpeg and
  mutagen — that's what makes full yt-dlp (and thumbnail embedding) work
  on-device with no server.
- Downloads go to app-private temp storage, then are copied into the chosen
  MediaStore collection (Music / Download / Movies) or your custom SAF folder,
  so no storage permission is needed on Android 10+. Media access can still be
  granted in Settings for stricter OEMs.
- Updates: the app reads `releases/tags/latest`, compares the build number in
  the release body with its own versionCode, downloads the APK for its ABI,
  and hands it to the system installer.

## Tech stack

Kotlin · Jetpack Compose (Material 3) · Media3 ExoPlayer · Coil ·
youtubedl-android (yt-dlp + ffmpeg) · minSdk 26 / targetSdk 35

## License

GPLv3 — see [LICENSE](LICENSE). yt-dlp itself is Unlicense; the bundled
youtubedl-android library is GPLv3.
