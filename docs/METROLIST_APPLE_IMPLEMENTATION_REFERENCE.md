# Metrolist Apple Implementation Reference

This document records the Metrolist facts Revibe's Apple work is based on. It is
a reference, not a source-code copy. Metrolist is GPL-3.0; Revibe is also
GPL-3.0, and no Metrolist source was copied into this slice.

Reference checkout: `MetrolistGroup/Metrolist` at `18bdcce2a` (cloned to the
ignored `build/metrolist-reference` directory during research).

## Verified module layout

| Module | Platform | Notes |
| --- | --- | --- |
| `shared` | KMP | app logic, Room database, Ktor clients, Compose UI |
| `androidApp` | Android | Media3 playback and mobile UI |
| `desktopApp` | JVM | Compose Desktop, macOS DMG |
| `iosApp` | iOS | SwiftUI host around Compose |

Gradle targets in `shared`:

- JVM (`desktop`)
- `iosArm64`
- `iosSimulatorArm64`

There is **no** Kotlin/Native macOS target. macOS is the JVM desktop app. Revibe
follows this exactly.

## Verified iOS integration

- `iosApp` is a SwiftUI `App` whose root is a
  `UIViewControllerRepresentable` wrapping `ComposeUIViewController`.
- `shared` exposes a static `Shared.framework`.
- Networking uses Ktor Darwin.
- Persistence uses Room KMP with `androidx.sqlite:sqlite-bundled`.
- Image loading uses Coil 3.
- Playback uses AVFoundation `AVPlayer`, `AVAudioSession`, Now Playing and
  remote commands.
- The iOS build produces an unsigned IPA in CI.
- Metrolist CI uses Blacksmith runners; Revibe deliberately uses only standard
  GitHub-hosted `macos-15` runners to stay within the free allowance.

## Verified macOS integration

- JVM Compose Desktop, packaged as a DMG.
- FFmpeg/JavaCV native decoding, matching Revibe's desktop engine family.
- Unsigned distribution.
- macOS 15+ in Metrolist's build because of its FFmpeg dylibs.

Revibe keeps its existing FFmpeg engine and adds host-aware JavaCPP classifiers
instead of replacing the released Windows engine.

## Format constraint

AVPlayer cannot decode raw WebM/Opus. Metrolist either remuxes Opus into MP4 for
iOS 17+ or falls back to AAC. Revibe's first slice takes the simpler, verified
safe path: an AAC/MP4-only resolver mode on iOS, with the existing order
unchanged on Windows and Android.

## What Revibe implements independently

| Area | Revibe implementation |
| --- | --- |
| iOS storage | SQLite through Kotlin/Native `platform.sqlite3`, same schema and sync rules as desktop |
| iOS audio | `IosPlaybackEngine` on AVPlayer/AVAudioSession |
| iOS auth | Supabase PKCE + Keychain + `revibe://auth-callback` |
| iOS UI | Compose mobile shell around shared screens |
| iOS packaging | XcodeGen project, SwiftUI host, unsigned IPA CI |
| macOS packaging | Existing Compose Desktop DMG config |

## Deliberate differences

1. **Room KMP is not introduced.** Revibe already has its own SQLite schema and
   two hand-written stores. Adding Room + KSP would add a compiler plugin and
   native SQLite artifacts to the released Android build. The iOS store reuses
   the existing schema instead.
2. **Opus remux is not implemented.** AAC-first is safer and smaller; remux is a
   documented follow-up.
3. **No copied Metrolist code.** Architecture and API choices were studied;
   implementations are Revibe's own.

## Licensing

Metrolist: GPL-3.0. Revibe: GPL-3.0. Any future code copied from Metrolist must
retain the license notice and be recorded in `docs/LICENSE_AND_COMPLIANCE.md`.
