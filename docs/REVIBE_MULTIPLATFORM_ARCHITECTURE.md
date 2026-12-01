# Revibe Multiplatform Architecture

Status: first Apple migration slice, 2026-12-01.

## Target map

```text
                 ┌─────────────────────────────┐
                 │ shared/commonMain            │
                 │ catalog · library · queue    │
                 │ auth · sync · lyrics · UI    │
                 │ InnerTubeX · Ktor · Compose  │
                 └─────────────┬───────────────┘
                               │
        ┌──────────────────────┼──────────────────────┐
        │                      │                      │
┌───────▼────────┐   ┌─────────▼─────────┐   ┌────────▼────────┐
│ desktopMain    │   │ androidMain       │   │ iosMain         │
│ JDBC SQLite    │   │ Android SQLite    │   │ Apple SQLite    │
│ FFmpeg + Sound │   │ Media3            │   │ AVFoundation    │
│ DPAPI/Keychain │   │ Keystore          │   │ Keychain        │
│ desktop UI     │   │ Android UI        │   │ iOS mobile UI   │
└───────┬────────┘   └─────────┬─────────┘   └────────┬────────┘
        │                      │                      │
┌───────▼────────┐   ┌─────────▼─────────┐   ┌────────▼────────┐
│ desktopApp JVM │   │ androidApp        │   │ iosApp SwiftUI  │
│ Windows + macOS│   │ Compose + service │   │ Compose host    │
└────────────────┘   └───────────────────┘   └─────────────────┘
```

## Source-set ownership

| Concern | commonMain | desktopMain | androidMain | iosMain |
| --- | --- | --- | --- | --- |
| Catalog/search | yes | — | — | — |
| Stream resolution | yes | desktop caching | default | AAC/MP4-only extractor mode |
| Queue/autoplay | yes | — | — | — |
| Playback interface | yes | FFmpeg | Media3 | AVPlayer |
| Library contract | yes | JDBC | Android SQLite | system SQLite |
| Auth/sync | yes | DPAPI/Keychain | Keystore | Keychain |
| Artwork | interface | Skia | Coil | Skia |
| Lyrics | yes | — | — | — |
| Desktop UI | Compose | host/chrome | — | — |
| Mobile UI | — | — | Compose | Compose |
| File picker | interface | Swing | SAF | none (returns null) |
| Updates | policy | Windows EXE | APK | disabled/App Store later |

## Non-negotiable boundaries

1. `commonMain` must not acquire JVM- or Android-only APIs.
2. Windows playback remains FFmpeg + Java Sound.
3. Android playback remains Media3; no Apple change may touch it.
4. iOS uses AVFoundation; Media3 is not placed on the iOS classpath.
5. macOS is the existing JVM desktop app, not a Kotlin/Native target.
6. Platform secure storage is never replaced by a plaintext file.
7. The existing Windows updater and signing identity remain untouched.

## Current implementation state

- `shared` configures `jvm("desktop")`, Android, `iosArm64` and
  `iosSimulatorArm64`.
- iOS frameworks are static and named `Shared`.
- `iosMain` has clock/date, PKCE, secondary-click and cursor actuals.
- The 12 direct JVM clock calls in `commonMain` were replaced with the shared
  clock.
- macOS source paths exist in `desktopMain`/`desktopApp`, but no macOS artifact
  has been built.
- `iosMain` also implements SQLite storage, Keychain auth, PKCE OAuth,
  AVPlayer playback, artwork, the dependency graph and a mobile Compose shell.
- `iosApp` is an XcodeGen project with a SwiftUI host and app icon.
- None of the iOS code has been compiled or run; no Apple artifact exists.
- macOS source paths exist in `desktopMain`/`desktopApp`, but no macOS artifact
  has been built.

## Why not one shared UI for all platforms

Revibe's current user interface is a three-pane desktop shell with a minimum
width of 1120 dp, hover affordances and a desktop player bar. Android already
uses a separate mobile UI. iOS must use a mobile composition as well; sharing
state and repositories is correct, sharing the desktop layout is not.
