<p align="center">
  <img src="docs/images/logo.png" width="88" alt="Revibe app icon">
</p>

<h1 align="center">Revibe</h1>

<p align="center">
  <b>Your music. Your vibe.</b><br>
  A native YouTube Music player for Windows, with an Android companion — built on one Kotlin Multiplatform core.
</p>

<p align="center">
  <a href="https://reelhouse1.vercel.app/revibe"><b>Project website → reelhouse1.vercel.app/revibe</b></a>
</p>

<p align="center">
  <img alt="Windows 10/11" src="https://img.shields.io/badge/Windows-10%2F11-0b6bcb?style=for-the-badge&logo=windows11&logoColor=white">
  <img alt="Android" src="https://img.shields.io/badge/Android-15-2f9e44?style=for-the-badge&logo=android&logoColor=white">
  <img alt="Kotlin Multiplatform" src="https://img.shields.io/badge/Kotlin-Multiplatform-7f52ff?style=for-the-badge&logo=kotlin&logoColor=white">
  <img alt="Compose" src="https://img.shields.io/badge/Compose-Multiplatform-4285f4?style=for-the-badge&logo=jetpackcompose&logoColor=white">
  <img alt="GPL-3.0" src="https://img.shields.io/badge/License-GPL--3.0-9be15d?style=for-the-badge">
</p>

<p align="center">
  <a href="https://github.com/thedutchman33/revibe/releases/latest">
    <img alt="Download the Windows installer" src="https://img.shields.io/badge/Download-Windows%20installer-9be15d?style=for-the-badge&logo=windows11&logoColor=07100a">
  </a>
  <a href="https://github.com/thedutchman33/revibe/actions/workflows/release.yml">
    <img alt="Release workflow" src="https://github.com/thedutchman33/revibe/actions/workflows/release.yml/badge.svg">
  </a>
  <a href="https://reelhouse1.vercel.app/revibe">
    <img alt="Revibe website" src="https://img.shields.io/badge/Website-reelhouse1.vercel.app%2Frevibe-0b0f0c?style=for-the-badge&logo=vercel&logoColor=white">
  </a>
</p>

<p align="center">
  <img src="docs/images/hero.jpg" alt="Revibe running on Windows and Android" width="100%">
</p>

> **Revibe is a working application, not a mockup.** The Windows app has been installed, driven through real playback, upgraded from the previous release, and tested against a clean Windows runner. The Android companion has been exercised on a realme RMX3660. The limits are documented rather than hidden.
>
> See the public landing page linked above for the product overview. This README and the docs in this repository remain the source of truth for the code in this branch.

<p align="center">
  <a href="https://reelhouse1.vercel.app/revibe"><b>Website</b></a> ·
  <a href="#a-look-inside">Screenshots</a> ·
  <a href="#architecture">Architecture</a> ·
  <a href="#the-playback-workflow">Playback</a> ·
  <a href="#the-import-workflow">Imports</a> ·
  <a href="#from-commit-to-release">Release pipeline</a> ·
  <a href="#install">Install</a> ·
  <a href="#honest-status">Status</a>
</p>

## Why Revibe

- **Real catalog, real audio.** Search, browse and play YouTube Music through InnerTubeX. No preview-only catalog and no fake progress bars.
- **Two native shells, one core.** Windows uses Compose Desktop with FFmpeg + Java Sound. Android uses Compose + Media3/ExoPlayer. Queue, library, lyrics, imports, recommendations and sync logic are shared.
- **A player that feels like a player.** A three-pane desktop shell, native Up Next queue, cross-track prefetch, synced lyrics, a miniplayer and an Android lock-screen session.
- **Local-first data.** Likes, playlists, history and settings live in SQLite on your machine. Accounts and multi-device sync are optional.

| **197** | **13** | **5** | **0** |
|:---:|:---:|:---:|:---:|
| deterministic tests | FFmpeg format checks | compatible free-audio itags | external media runtimes |

## A look inside

<table>
  <tr>
    <td width="50%">
      <img src="docs/images/desktop-home.png" alt="Revibe desktop home screen">
    </td>
    <td width="50%">
      <img src="docs/images/desktop-queue.png" alt="Revibe desktop queue and now-playing rail">
    </td>
  </tr>
  <tr>
    <td align="center"><sub><b>Home</b> — real YouTube Music shelves, artwork and a Made for You mix.</sub></td>
    <td align="center"><sub><b>Queue</b> — native Up Next, manual queue and autoplay in one rail.</sub></td>
  </tr>
</table>

<p align="center">
  <img src="docs/images/android-home.jpg" alt="Revibe Android home screen" width="24%">
  &nbsp;
  <img src="docs/images/android-player.jpg" alt="Revibe Android full-screen player" width="24%">
  &nbsp;
  <img src="docs/images/android-lyrics.jpg" alt="Revibe Android synced lyrics" width="24%">
</p>

<p align="center">
  <sub><b>Android companion</b> — Material 3 home, full-screen player with lyrics preview, and synced lyrics. Verified on a realme RMX3660 debug build; this repository does not publish a release APK yet.</sub>
</p>

## What it does

### Discover

- YouTube Music search across songs, albums, artists and playlists.
- Album and artist pages with artwork, metadata, discography and top songs.
- A maturity-driven home: new listeners get catalog shelves; established listeners get personalised mixes and recent-playlist shortcuts.
- Artwork enrichment from YouTube Music, with MusicBrainz/Cover Art Archive and Deezer fallbacks.
- Artwork-driven palette theming and high-resolution covers.

### Play

- Native YouTube Music queue and continuation through InnerTubeX `next()`, with provider order preserved.
- Manual **Play Next**, **Add to Queue**, remove, reorder, clear and autoplay controls.
- FFmpeg 8.1.2 → native-rate PCM → Java Sound on Windows, with no VLC, GStreamer, JavaFX or external `ffmpeg.exe`.
- Media3/ExoPlayer on Android, including a foreground `MediaSessionService`, lock-screen controls, Bluetooth handling and a 256 MiB stream cache.
- Cross-track prefetch on Windows: the next track is resolved and pre-decoded before you press Next.
- Free-account audio ladder: **251 → 140 → 250 → 249 → 139**, with progressive MP4/AAC as the final fallback.
- Signed-URL recovery: an expired stream is re-resolved once before an error is shown.
- Synced lyrics from LRCLIB, with lrc.red and Unison fallbacks, line and word timing, and an SQLite cache.
- Local library playback for MP3, M4A/AAC, WAV, AIFF, FLAC, OGG and Opus.

### Keep

- SQLite library for likes, saved albums, followed artists, playlists, history and search history.
- Spotify playlist import: public links work anonymously; account-library import uses the session that Spotify's own web player mints.
- Optional Supabase accounts and multi-device sync, with DPAPI on Windows and Keystore-backed AES on Android.
- Automatic Windows updates: HTTPS manifest, SHA-256 verification, optional Authenticode publisher pin, silent Inno Setup handoff and relaunch.
- Desktop keyboard shortcuts and global media keys; a compact always-on-top miniplayer.

## Architecture

The domain layer and most state are shared. The native shells, audio output, storage and secure auth are platform-specific.

```mermaid
flowchart LR
    subgraph Shells["Native shells"]
        WIN["Windows desktop<br/>Compose Desktop"]
        AND["Android companion<br/>Compose + Media3"]
    end

    subgraph Core["shared · commonMain"]
        VM["AppViewModel"]
        PC["PlayerController<br/>queue + autoplay"]
        CAT["CatalogRepository"]
        LIB["LibraryRepository"]
        LYR["LyricsRepository"]
        SYNC["SyncEngine"]
    end

    subgraph Adapters["Providers and platform adapters"]
        YT["InnerTubeX<br/>YouTube Music"]
        DB["SQLite<br/>JDBC / Android"]
        FF["FFmpeg + Java Sound"]
        M3["Media3 ExoPlayer"]
        SB["Supabase<br/>GoTrue + PostgREST"]
    end

    WIN --> VM
    AND --> VM
    VM --> CAT
    VM --> LIB
    VM --> LYR
    VM --> PC
    VM --> SYNC
    CAT --> YT
    LYR --> YT
    PC --> FF
    PC --> M3
    LIB --> DB
    SYNC --> SB

    classDef shell stroke:#2da44e,stroke-width:1.5px
    classDef core stroke:#8250df,stroke-width:1.5px
    classDef adapter stroke:#6e7781,stroke-width:1px
    class WIN,AND shell
    class VM,PC,CAT,LIB,LYR,SYNC core
    class YT,DB,FF,M3,SB adapter
```

`MusicSourceManager` currently wraps one playback catalog but remains multi-source, so a local or licensed source can be added without touching the UI. `CatalogRepository` routes album and artist IDs to their owning source. `PlayerController` asks `TrackStreamResolver` for a URI only when a track is loaded, so a 50-track queue does not resolve 50 streams up front.

Read more: [architecture](docs/REVIBE_ARCHITECTURE.md) · [music sources](docs/MUSIC_SOURCE_ARCHITECTURE.md) · [queue engine](docs/QUEUE_ENGINE.md) · [playback engine](docs/PLAYBACK_ENGINE.md).

## The playback workflow

```mermaid
sequenceDiagram
    autonumber
    participant UI as Compose UI
    participant PC as PlayerController
    participant SRC as YouTubeMusicSource
    participant IT as InnerTubeX
    participant DEC as FFmpeg / Media3
    participant OUT as Java Sound / device

    UI->>PC: play(track)
    PC->>SRC: resolveStream(track)
    SRC->>IT: extract audio stream
    IT-->>SRC: signed URL + headers
    SRC-->>PC: URI + selected itag
    PC->>DEC: open(URL, headers)
    DEC-->>OUT: decoded PCM / audio

    Note over PC,DEC: On Windows, the next track is resolved and pre-decoded in the background.
    Note over SRC,PC: If a signed URL expires, it is refreshed once before surfacing an error.
```

On Windows, the signed URL is opened directly by FFmpeg with the extraction headers, which keeps it out of the playback API and UI and gives FFmpeg a seekable input. The next queue row is prefetched and cached until shortly before URL expiry; pressing Next adopts the preloaded player and writes its PCM lead-in instead of repeating extraction and native initialization.

## The import workflow

Spotify imports are matched against the YouTube Music catalog rather than copied blindly. Confident matches are cached, so repeat imports can skip the catalog search for tracks that have already been resolved.

```mermaid
flowchart TD
    A["Spotify playlist link<br/>or account library"] --> B["Fetch + normalize<br/>title, artist, album, duration"]
    B --> C{"Saved match?"}
    C -->|yes| D["Reuse YouTube mapping"]
    C -->|no| E["Search YouTube Music<br/>+ score candidates"]
    E --> F{"Confident match?"}
    F -->|yes| G["Import + save mapping"]
    F -->|no| H["Needs review"]
    H --> I["User confirms"]
    I --> J["Import confirmed track"]
    D --> G

    classDef ok stroke:#2da44e,stroke-width:1.5px
    classDef review stroke:#bf8700,stroke-width:1.5px
    class G,D ok
    class H,I review
```

Mappings are keyed by normalized title, artist, album, duration and version tokens. Only confident `MATCHED` rows are persisted; ambiguous or unmatched rows are searched again on later imports so improved scoring can fix them. The review UI keeps those rows explicit instead of silently importing the wrong song.

## From commit to release

Every push to `main` is a release candidate. Nothing is tagged until the app has been installed and upgraded on a fresh Windows runner.

```mermaid
flowchart TD
    A["push to main"] --> B["read latest tag<br/>derive next SemVer"]
    B --> C["desktop tests<br/>197 deterministic checks"]
    C --> D["createDistributable<br/>bundled JRE + FFmpeg"]
    D --> E["Inno Setup 6<br/>per-user EXE"]
    E --> F["clean install<br/>fresh Windows runner"]
    F --> G["upgrade previous release<br/>verify data + relaunch"]
    G --> H{"all gates green?"}
    H -->|yes| I["tag + GitHub Release"]
    I --> J["EXE + SHA256SUMS<br/>+ update-manifest.json"]
    H -->|no| K["stop before tagging"]

    classDef gate stroke:#2da44e,stroke-width:1.5px
    classDef stop stroke:#cf222e,stroke-width:1.5px
    class H gate
    class K stop
```

Release builds currently opt in to the unsigned SHA-256 path because no Authenticode certificate is configured. Installed builds download the EXE over HTTPS, verify its hash, optionally verify the publisher, close through the normal shutdown path, run the silent Inno installer and relaunch. Accounts, playlists, settings and local data live outside the install directory and are preserved.

Read more: [automatic updates](docs/AUTOMATIC_UPDATES.md) · [build and release](docs/BUILD_AND_RELEASE.md).

## Capability chart

The checklist behind this chart is the 30-area capability matrix further down. It is a snapshot, not a promise: **first pass** means the path works but still has named gaps.

<p align="center">
  <img src="docs/images/capability-chart.svg" alt="Capability status: 22 implemented, 2 first pass, 5 not shipped, 1 blocked out of 30 tracked areas" width="100%">
</p>

## Install

### Windows

[**Download the latest per-user installer →**](https://github.com/thedutchman33/revibe/releases/latest)

Prefer the landing page? Visit **[reelhouse1.vercel.app/revibe](https://reelhouse1.vercel.app/revibe)** for the product tour and platform overview.

- Installs under `%LOCALAPPDATA%\Programs\Revibe`; no administrator rights required.
- Bundles its own Java runtime; Java, a JDK and Gradle are not required to run it.
- Creates Start Menu and desktop shortcuts with the `Revibe.Desktop` taskbar identity.
- Data lives in `%USERPROFILE%\.revibe` and is left untouched by updates and uninstall.

The first EXE release is `v1.0.0`. Older `v0.9.0` builds were MSI-only and must be replaced manually once; later releases update through the verified EXE path.

### Android

The Android companion is a debug-verified build; this repository does not publish a release APK yet. Build it from source with Android Studio or:

```bash
./gradlew :androidApp:assembleDebug
# androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

### Optional accounts and sync

Revibe works fully signed out. To enable accounts and multi-device sync, apply the SQL migration in [`supabase/migrations/`](supabase/migrations/) and launch with a publishable/anon key:

```bash
REVIBE_SUPABASE_URL="https://<project-ref>.supabase.co" \
REVIBE_SUPABASE_ANON_KEY="<publishable-or-anon-key>" \
./gradlew :desktopApp:run
```

Open **profile → Account & sync**. The client, RLS migration, DPAPI session and two-device sync tests are implemented; a live Supabase project end-to-end run is still pending. Setup and conflict semantics are in [docs/ACCOUNT_SYNC.md](docs/ACCOUNT_SYNC.md).

## Build from source

**Requirements:** Windows 10/11, JDK 21+, the .NET 10 SDK for the WebView2 Spotify helper, and network access. Inno Setup 6 is only needed to build the installer. Android builds also need the Android SDK.

```bash
git clone https://github.com/thedutchman33/revibe.git
cd revibe
./gradlew :desktopApp:run
```

Common commands:

```bash
# Deterministic desktop suite (live network checks opt in separately)
./gradlew :shared:desktopTest -PrevibeLiveTests=false

# Full suite, including live YouTube Music transport checks
./gradlew :shared:desktopTest

# Build the Windows app image and installer
powershell -ExecutionPolicy Bypass -File tools/build-windows-installer.ps1
# desktopApp/build/installer/Revibe-<version>-Setup.exe

# Local-only installer with no update checks
powershell -ExecutionPolicy Bypass -File tools/build-windows-installer.ps1 -DevelopmentBuild

# Android debug APK
./gradlew :androidApp:assembleDebug
```

The first FFmpeg load extracts JavaCPP natives to `%USERPROFILE%\.javacpp\cache`, so the first launch is slightly slower. Set `REVIBE_HOME` to relocate all app data.

## Project layout

```text
Revibe/
├── shared/                 Kotlin Multiplatform core
│   ├── commonMain/         domain, repositories, player controller, queue,
│   │                       lyrics, imports, Compose UI
│   ├── desktopMain/        FFmpeg engine, Java Sound, JDBC SQLite,
│   │                       DPAPI, Windows updater, desktop file dialogs
│   └── androidMain/        Media3 engine, Android SQLite, Keystore,
│                           Coil artwork, SAF pickers, OAuth deep links
├── desktopApp/             Windows Compose Desktop shell
├── androidApp/             Android Compose app + MediaSessionService
├── docs/                   architecture, research, QA and release evidence
├── tools/                  installer and development helpers
└── supabase/               SQL migration, RLS policies and RPCs
```

## Honest status

**Working now:** YouTube Music search, browse and playback; native and manual queue; prefetch and seek; local library; synced lyrics; artwork enrichment; miniplayer; three-pane desktop shell; SQLite library; Spotify playlist import; Windows automatic updates with a verified upgrade path; Android background playback and sync client.

**Not shipped yet:**

- Last.fm and ListenBrainz scrobbling/enrichment.
- Spotify Canvas (no official API; undocumented access was refused).
- Music recognition on Windows (ShazamKit is Apple-only; no licensed provider chosen).
- Device selection, notifications and friends.
- SABR/UMP playback, gapless, crossfade, EQ and Windows SMTC integration.
- A public Android APK from this repository's release pipeline.
- A live Supabase project end-to-end test and Authenticode-signed Windows releases.

<details>
<summary><b>Full capability matrix — 30 tracked areas</b></summary>

<br>

| Area | Status | Notes |
| --- | --- | --- |
| YouTube Music search | **Implemented** | Songs, albums, artists and playlists through InnerTubeX v0.13.1 |
| Album / artist pages | **Implemented** | Artwork, metadata, discography and top songs |
| Playlist search / details | **Implemented** | Real playlist browse and track lists |
| YouTube playlist import | **Implemented** | Copies a YouTube playlist into a local SQLite-backed playlist |
| Spotify playlist import | **Implemented** | Public links anonymously; account library uses Spotify's web-player session |
| YouTube full playback | **Implemented** | Progressive audio with next-track prefetch and a pre-decoded PCM lead-in |
| Native audio engine | **Implemented** | FFmpeg 8.1.2 via JavaCV 1.5.14 → Java Sound |
| Stream compatibility | **Implemented** | Direct signed URL + resolver headers; URLs stay out of the UI |
| Native Up Next / radio | **Implemented** | InnerTubeX `next()` + continuation, provider order preserved |
| Manual queue | **Implemented** | Play Next, Add to Queue, remove, reorder, clear |
| Local library | **Implemented** | MP3/M4A/AAC/WAV/AIFF/FLAC/OGG/Opus through FFmpeg |
| Synced lyrics | **Implemented** | LRCLIB primary; lrc.red + Unison fallbacks; line and word timing |
| Desktop shell | **Implemented** | Resizable library/right rail, collapse, persisted widths |
| Dynamic home | **Implemented (first pass)** | Maturity from real activity; recent-playlist grid; provider-seeded mixes |
| Artwork enrichment | **Implemented** | YouTube primary; MusicBrainz/CAA and Deezer fallbacks |
| Miniplayer | **Implemented** | Always-on-top compact window sharing the playback session |
| Automatic updates | **Implemented** | HTTPS manifest, SHA-256, optional publisher pin, silent Inno handoff |
| Keyboard shortcuts | **Implemented** | Search, play/pause, next/previous, volume, like, Esc |
| Right contextual sidebar | **Implemented** | Now Playing, lyrics preview, About, credits, queue, recently played |
| Library persistence | **Implemented** | Likes, saved albums, followed artists, playlists, history |
| Artwork + palette theming | **Implemented** | Skia memory/disk cache and dominant-colour accent |
| Media keys | **Implemented** | Global play/pause, next and previous |
| New/established home | **Implemented (first pass)** | Real activity thresholds and real playlist shortcuts |
| Provider enrichment | **Not shipped** | MusicBrainz/CAA artwork is live; Last.fm and ListenBrainz remain planned |
| Spotify Canvas | **Not integrated** | No official API; undocumented access refused |
| Music recognition | **Blocked** | ShazamKit is Apple-only; no licensed Windows-capable provider selected |
| Supabase accounts / sync | **Implemented (client)** | GoTrue/PostgREST, DPAPI/Keystore session, outbox, RLS migration; live E2E pending |
| Device selection / notifications / friends | **Not shipped** | Planned Windows pass |
| SABR / UMP playback | **Not shipped** | Needs a dedicated transport |
| Gapless, crossfade, EQ, SMTC | **Not shipped** | Needs player-specific DSP / a WinRT bridge |

</details>

## Quality and evidence

- **197 deterministic desktop tests, 0 failures**, covering playback, queue, account/sync, artwork, imports and updates.
- **13 FFmpeg format/seek checks**, including MP4/AAC, AAC/ADTS, MP3, WAV, FLAC, OGG/WebM/Opus, forward/backward seek, restart-to-zero, pause/resume, prefetch, rapid switching and end-of-track.
- **Installed Windows run:** real InnerTubeX playback through the Compose UI, including pause/resume, multiple seeks, next/previous, rapid switching, artwork, lyrics and sustained playback. Streams were itag 251 Opus at 48 kHz stereo.
- **Real upgrade:** the release workflow installs the previous EXE over a clean install through the production updater helper, then verifies the version, install directory, database, marker data and relaunch.
- **Android device run:** realme RMX3660, Android 15 — online playback, Media3 background/lock-screen controls, Bluetooth disconnect recovery, network-loss recovery and a 32-minute locked playback session.
- **Live checks are opt-in:** GitHub's datacenter IPs can receive SABR-only responses, so the live YouTube transport checks are excluded from the deterministic gate. MusicBrainz/CAA live behavior is also opt-in.

The full test and verification matrix is in [docs/BUILD_AND_RELEASE.md](docs/BUILD_AND_RELEASE.md), [docs/ANDROID_DEVICE_VERIFICATION.md](docs/ANDROID_DEVICE_VERIFICATION.md) and [docs/QUEUE_ENGINE.md](docs/QUEUE_ENGINE.md).

## Documentation

| Document | What it covers |
| --- | --- |
| [docs/README.md](docs/README.md) | Complete documentation index |
| [docs/REVIBE_ARCHITECTURE.md](docs/REVIBE_ARCHITECTURE.md) | Modules, layers, threading and decisions |
| [docs/PLAYBACK_ENGINE.md](docs/PLAYBACK_ENGINE.md) | FFmpeg + Java Sound, preload/seek behavior and latency |
| [docs/ANDROID_ARCHITECTURE.md](docs/ANDROID_ARCHITECTURE.md) | Media3 playback, Android storage, UI and service |
| [docs/AUTOMATIC_UPDATES.md](docs/AUTOMATIC_UPDATES.md) | Release versioning, manifest, security and updater handoff |
| [docs/ACCOUNT_SYNC.md](docs/ACCOUNT_SYNC.md) | Supabase setup, session security, sync and conflicts |
| [docs/DATABASE_SCHEMA.md](docs/DATABASE_SCHEMA.md) | Local and cloud tables, indexes and migrations |
| [docs/LICENSE_AND_COMPLIANCE.md](docs/LICENSE_AND_COMPLIANCE.md) | GPL analysis, service terms and privacy |

## Legal and licensing

Revibe is **not affiliated with Spotify, Apple, YouTube or any other service**. It does not bypass DRM or paid access. YouTube requests use anonymous sessions.

Linking **InnerTubeX** and **QuackJS** (both GPL-3.0) makes the combined Revibe distribution **GPL-3.0**. JavaCV and JavaCPP are Apache-2.0; the bundled FFmpeg 8.1.2 natives are **LGPL-2.1-or-later**. Packaged builds must ship the FFmpeg licence/notice and corresponding-source offer. The original Revibe code was MIT through commit `b48101a`; that snapshot remains available under MIT. No code from VIVI Music was copied. The Spotify import client is a GPL-3.0-compatible port from Metrolist; the web-player token harvest is adapted from BitChord v1.9.2.

Direct Spotify playlist import is the documented exception to the no-cookie rule: after the user signs in on Spotify's own page, Revibe keeps Spotify's `sp_dc` session cookie, `sp_t` device cookie and short-lived web-player token locally, sends them only to Spotify's endpoints, never uses them for audio, and deletes the session on sign-out. On Windows the page runs in a bundled WebView2 helper with a private profile, not the user's normal browser. That path depends on Spotify's private web-player interface and is subject to Spotify's Terms of Service.

Spotify Canvas remains unintegrated because it has no official API. Lyrics come from LRCLIB, with lrc.red and Unison fallbacks. Biographies come from Wikipedia (CC BY-SA 4.0, attributed). The player-bar layout takes visual cues from Spotify, but no Spotify branding, logo or proprietary Circular font is bundled; Revibe ships Inter under the SIL Open Font License 1.1.

YouTube Music extraction relies on InnerTube's web endpoints and is subject to YouTube's Terms of Service. Review the current terms before distributing or commercialising the app.

See [LICENSE](LICENSE) and [docs/LICENSE_AND_COMPLIANCE.md](docs/LICENSE_AND_COMPLIANCE.md) for the full notices.

<p align="center">
  <a href="https://reelhouse1.vercel.app/revibe"><b>Website</b></a> ·
  <a href="https://github.com/thedutchman33/revibe/releases"><b>Releases</b></a> ·
  <a href="docs/README.md"><b>Documentation</b></a>
</p>

<p align="center">
  <sub>Built with Kotlin Multiplatform, Compose, InnerTubeX and FFmpeg.</sub><br>
  <sub><b>If Revibe earns a place in your library, star the repository.</b></sub>
</p>
