<div align="center">
  <a href="https://reelhouse1.vercel.app/revibe">
    <img src="docs/readme/hero.svg" alt="Revibe — your music, every screen, no noise" width="100%">
  </a>
</div>

<p align="center">
  <a href="https://github.com/thedutchman33/revibe/releases/latest">
    <img alt="Download Revibe for Windows" src="https://img.shields.io/badge/Windows-Download-9BE15D?style=for-the-badge&logo=windows11&logoColor=07100A">
  </a>
  <a href="https://github.com/thedutchman33/revibe/releases/latest">
    <img alt="Download Revibe for Android" src="https://img.shields.io/badge/Android-Download-9BE15D?style=for-the-badge&logo=android&logoColor=07100A">
  </a>
  <a href="https://reelhouse1.vercel.app/revibe">
    <img alt="Revibe website" src="https://img.shields.io/badge/Website-reelhouse1.vercel.app%2Frevibe-101A14?style=for-the-badge&logo=vercel&logoColor=white">
  </a>
</p>

<p align="center">
  <sub><b>Free</b> · No ads · No account needed · Windows 10/11 & Android 8+</sub><br>
  <sub>macOS and iOS builds are available as <a href="https://github.com/thedutchman33/revibe/actions/runs/46847938813">unsigned CI artifacts</a>.</sub>
</p>

<p align="center">
  <a href="https://github.com/thedutchman33/revibe/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/thedutchman33/revibe?style=flat-square&color=9BE15D&labelColor=101A14"></a>
  <a href="https://github.com/thedutchman33/revibe/blob/main/LICENSE"><img alt="GPL-3.0" src="https://img.shields.io/badge/license-GPL--3.0-9BE15D?style=flat-square&labelColor=101A14"></a>
  <a href="https://github.com/thedutchman33/revibe/actions/workflows/release.yml"><img alt="Release pipeline" src="https://github.com/thedutchman33/revibe/actions/workflows/release.yml/badge.svg"></a>
</p>

<p align="center">
  <img src="docs/readme/showcase.gif" alt="Revibe on Android — Home, Player with synced lyrics preview, and full Lyrics" width="92%">
</p>

<p align="center"><sub>Real screenshots. Real playback. No mockups.</sub></p>

<br>

<h2 align="center">Everything you need. Nothing you don't.</h2>

<table>
  <tr>
    <td width="33%" valign="top">
      <h3>🎧 The whole catalog</h3>
      <p>Search and play songs, albums, artists and playlists from YouTube Music. Real streams, real artwork, no previews.</p>
    </td>
    <td width="33%" valign="top">
      <h3>🚫 No ads. No paywall.</h3>
      <p>Your music plays without audio ads, banners or a subscription. Revibe stays out of the way.</p>
    </td>
    <td width="33%" valign="top">
      <h3>🎤 Lyrics that follow</h3>
      <p>Timed, line-by-line lyrics with word timing when available, cached on your device for the tracks you love.</p>
    </td>
  </tr>
  <tr>
    <td width="33%" valign="top">
      <h3>⚡ A queue that thinks ahead</h3>
      <p>Native Up Next, autoplay and next-track prefetch. Skips feel instant because the next song is already ready.</p>
    </td>
    <td width="33%" valign="top">
      <h3>📥 Bring your playlists</h3>
      <p>Spotify links, your Spotify library, or CSV, TXT, M3U and XSPF exports — matched to YouTube Music.</p>
    </td>
    <td width="33%" valign="top">
      <h3>📱 Phone to desktop</h3>
      <p>Your likes, playlists and history live locally, with optional sync so your library follows you.</p>
    </td>
  </tr>
</table>

<br>

<h2 align="center">Spotify playlists in.<br>YouTube Music playback out.</h2>

<table>
  <tr>
    <td width="58%" valign="middle">
      <p><b>Your playlists already have a home.</b> Paste a public Spotify link and import it without signing in. Sign in to pull playlists and liked songs straight from your Spotify library.</p>
      <p>Already exported with TuneMyMusic? Drop in a CSV, TXT, M3U or XSPF file instead.</p>
      <p>Every track is matched against the YouTube Music catalog. Confident matches import automatically; uncertain ones wait for your review, so the wrong song never slips into your library.</p>
      <sub>Spotify import is metadata-only. Connecting your account never routes audio or controls a Spotify device.</sub>
    </td>
    <td width="42%" align="center" valign="middle">
      <img src="docs/readme/import.png" alt="Connecting Spotify and importing a playlist on Android" width="92%">
    </td>
  </tr>
</table>

<br>

<h2 align="center">Desktop, done properly.</h2>

<p align="center">
  <img src="docs/readme/desktop.png" alt="Revibe for Windows — library, home shelves, artist sidebar and player" width="100%">
</p>

<p align="center">
  <sub><b>Three-pane library</b> · Native Up Next · Synced lyrics · Miniplayer · Global media keys · Verified auto-updates</sub>
</p>

<br>

<h2 align="center">Pick your screen.</h2>

| | Platform | What you get | Download |
| :---: | :--- | :--- | :---: |
| 🪟 | **Windows 10/11** | Per-user installer, bundled Java + FFmpeg, automatic verified updates | [**Download EXE →**](https://github.com/thedutchman33/revibe/releases/latest) |
| 🤖 | **Android 8.0+** | Media3 playback, lock-screen and Bluetooth controls, 256 MiB stream cache | [**Download APK →**](https://github.com/thedutchman33/revibe/releases/latest) |
| 🍎 | **macOS** | Native desktop shell — unsigned CI build | [DMG artifact](https://github.com/thedutchman33/revibe/actions/runs/46847938813) |
| 📱 | **iOS 18.5+** | arm64, SwiftUI host — unsigned CI build | [IPA artifact](https://github.com/thedutchman33/revibe/actions/runs/46847938813) |

<p align="center">
  <sub>Apple builds are unsigned GitHub Actions artifacts. Install them with your own signing tool.</sub>
</p>

<details>
<summary><b>Install notes</b></summary>

<br>

**Windows** — run the installer. It installs under `%LOCALAPPDATA%\Programs\Revibe`, needs no administrator rights and leaves your data in `%USERPROFILE%\.revibe` during updates and uninstall.

**Android** — download the APK and allow installs from your browser or file manager. Android 8.0 or newer is required.

**macOS / iOS** — download the artifact from the Apple CI run, unzip it, and sign it with your own Apple developer identity and provisioning profile before installing.

</details>

<br>

<h2 align="center">Your files. Your lyrics. Your library.</h2>

<table>
  <tr>
    <td width="50%" valign="top">
      <h3>📂 Local files welcome</h3>
      <p>Play MP3, M4A/AAC, WAV, AIFF, FLAC, OGG and Opus alongside your streaming catalog. One library, no switching apps.</p>
    </td>
    <td width="50%" valign="top">
      <h3>🎨 Artwork that fits the mood</h3>
      <p>High-resolution covers with palette-driven accents, artwork enrichment fallbacks and a player that changes colour with the album.</p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <h3>🔒 Local-first by default</h3>
      <p>Likes, playlists, history and settings stay in SQLite on your device. Accounts and multi-device sync are optional.</p>
    </td>
    <td width="50%" valign="top">
      <h3>⌨️ The little things</h3>
      <p>Keyboard shortcuts, global media keys, an always-on-top miniplayer and uninterrupted background playback.</p>
    </td>
  </tr>
</table>

<br>

<details>
<summary><b>Under the hood</b> — Kotlin Multiplatform, Compose, FFmpeg and Media3</summary>

<br>

Revibe is one Kotlin Multiplatform core with native shells. Windows uses Compose Desktop with FFmpeg 8.1.2 decoded to native-rate PCM and Java Sound. Android uses Compose with Media3/ExoPlayer, a foreground `MediaSessionService` and a 256 MiB stream cache. Apple uses Compose Multiplatform inside SwiftUI with AVPlayer.

The shared layer owns the catalog, queue, autoplay, lyrics, imports, recommendations, library and sync. SQLite keeps everything local; Supabase accounts and sync are optional, with DPAPI, Keystore and Keychain protecting sessions.

**Verified:** 197 deterministic desktop tests, 13 FFmpeg format/seek checks, a clean Windows install and a real previous-version upgrade, plus a realme RMX3660 Android run.

[Architecture](docs/REVIBE_ARCHITECTURE.md) · [Playback engine](docs/PLAYBACK_ENGINE.md) · [Queue engine](docs/QUEUE_ENGINE.md) · [Android](docs/ANDROID_ARCHITECTURE.md) · [Build & release](docs/BUILD_AND_RELEASE.md) · [All docs](docs/README.md)

</details>

<details>
<summary><b>Licensing & disclaimers</b></summary>

<br>

Revibe is **GPL-3.0** and is **not affiliated with Spotify, Apple, YouTube or any other service**. It does not bypass DRM or paid access. YouTube requests use anonymous sessions and remain subject to YouTube's Terms of Service. Linking InnerTubeX and QuackJS (both GPL-3.0) makes the combined distribution GPL-3.0. JavaCV and JavaCPP are Apache-2.0; bundled FFmpeg 8.1.2 natives are LGPL-2.1-or-later, so packaged builds ship the FFmpeg licence/notice and source offer. The original Revibe code was MIT through commit `b48101a`.

Spotify playlist import is the documented exception to the no-cookie rule: after signing in on Spotify's own page, Revibe keeps Spotify's `sp_dc` and `sp_t` cookies and a short-lived web-player token locally, sends them only to Spotify's endpoints, never uses them for audio, and deletes the session on sign-out. This path depends on Spotify's private web-player interface and is subject to Spotify's Terms of Service. Lyrics come from LRCLIB with lrc.red and Unison fallbacks; biographies come from Wikipedia (CC BY-SA 4.0). Revibe ships Inter under the SIL Open Font License 1.1.

[Full licence and compliance notes](docs/LICENSE_AND_COMPLIANCE.md) · [LICENSE](LICENSE)

</details>

<br>

<div align="center">
  <img src="docs/images/logo.png" alt="Revibe" width="56">
  <h3>Your music. Your vibe.</h3>
  <p>
    <a href="https://reelhouse1.vercel.app/revibe"><b>Website</b></a> ·
    <a href="https://github.com/thedutchman33/revibe/releases"><b>Releases</b></a> ·
    <a href="docs/README.md"><b>Documentation</b></a> ·
    <a href="https://github.com/thedutchman33/revibe"><b>Star the repo</b></a>
  </p>
  <sub>Built with Kotlin Multiplatform, Compose and FFmpeg. If Revibe earns a place in your library, give it a star.</sub>
</div>
