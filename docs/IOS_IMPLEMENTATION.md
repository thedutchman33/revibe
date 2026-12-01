# iOS Implementation

Status: **implementation written, never compiled or run**. No macOS/Xcode host
is available in this environment, so no iOS framework, simulator app, IPA or
device build has been produced. Nothing in this document should be read as a
successful build claim.

## Architecture

The iOS app follows Metrolist's verified shape: one Kotlin Multiplatform shared
framework, a SwiftUI application host, and Compose Multiplatform UI inside
`ComposeUIViewController`. Revibe's repositories, queue, sync engine, auth
client and catalogue stay in `commonMain`.

Source layout:

| Path | Purpose |
| --- | --- |
| `shared/src/iosMain/kotlin/com/revibe/IosGraph.kt` | iOS dependency graph (Ktor Darwin, SQLite store, auth, sync, player) |
| `shared/src/iosMain/kotlin/com/revibe/data/IosSqlite.kt` | minimal `platform.sqlite3` wrapper |
| `shared/src/iosMain/kotlin/com/revibe/data/IosLibraryStore.kt` | `LibraryStore`, `SyncStore`, `ImportStore` on SQLite |
| `shared/src/iosMain/kotlin/com/revibe/account/IosKeychainAuthSessionStore.kt` | Keychain session storage |
| `shared/src/iosMain/kotlin/com/revibe/account/IosOAuthLauncher.kt` | Supabase PKCE browser flow and callback bridge |
| `shared/src/iosMain/kotlin/com/revibe/playback/IosPlaybackEngine.kt` | AVPlayer engine, audio session, Now Playing, remote commands |
| `shared/src/iosMain/kotlin/com/revibe/image/IosArtworkLoader.kt` | Skia artwork decode, palette and disk cache |
| `shared/src/iosMain/kotlin/com/revibe/local/IosLocalLibrary.kt` | local-library contract (no filesystem scanning) |
| `shared/src/iosMain/kotlin/com/revibe/platform/IosPlatform.kt` | folder picker and local-data reset |
| `shared/src/iosMain/kotlin/com/revibe/update/IosUpdates.kt` | App Store update policy (updater disabled) |
| `shared/src/iosMain/kotlin/com/revibe/ui/IosRoot.kt` | mobile Compose shell and `MainViewController` |
| `iosApp/project.yml` | XcodeGen project definition |
| `iosApp/iosApp/iOSApp.swift` | SwiftUI host and OAuth URL handling |
| `iosApp/iosApp/Info.plist` | bundle id, URL scheme, background audio, orientations |
| `iosApp/iosApp/Assets.xcassets` | app icon (1024×1024, generated from the Revibe ICNS) |

## Storage

`IosLibraryStore` implements all three persistence contracts with the same
schema version (v5) and the same sync rules as the desktop JDBC store:

- tracks, likes, albums, followed artists, playlists and ordered playlist
  entries (unique entry ids, duplicate tracks allowed);
- history with behaviour flags and stable sync ids;
- settings, lyrics cache, recommendation cache, scan folders and local-file
  mtimes;
- sync outbox, tombstones, account association, bootstrap-on-first-login,
  cursors and last-sync timestamps;
- import batches, import records, provenance columns, saved Spotify matches and
  undo semantics.

Implementation notes:

- Apple's system SQLite is used through Kotlin/Native; no JDBC, no Android
  SQLite, and no new Gradle dependency.
- One connection is serialised by a `Mutex` and runs on `Dispatchers.IO`,
  matching the desktop store's single-connection policy.
- The database lives in `Application Support/Revibe/revibe.db` with WAL mode.
- Imported history/search ids are deterministic, derived from the same input as
  the desktop MD5 UUID. They are formatted as valid UUIDs but are not
  byte-identical to the JVM's UUID v3 values.
- There are no legacy migrations because iOS starts at schema v5.

This deviates from Metrolist's Room KMP choice. Room/KSP would add a Kotlin
compiler plugin and native SQLite artifacts to a project that deliberately has
none, which is a larger regression risk for the released Android build. The
trade-off is documented in `REVIBE_APPLE_COMPATIBILITY_AUDIT.md`.

## Playback

`IosPlaybackEngine` uses `AVPlayer` and implements the shared `PlaybackEngine`
contract:

- `AVAudioSession` category `playback`, activated at startup and deactivated on
  release, with `UIBackgroundModes = audio`;
- readiness polling instead of KVO, with duration reporting and buffering state;
- a 250 ms periodic time observer for progress;
- end-of-item notification mapped to `onEnded`;
- interruption begin/end handling, resuming only when the system says to;
- route-change handling that pauses when headphones or Bluetooth disconnect;
- Now Playing metadata (title, artist, album, duration, elapsed time, rate);
- remote play, pause, toggle, next and previous commands;
- volume, seek, stop and release.

Stream compatibility: iOS asks the catalogue for **AAC/MP4 only** through a new
`preferAac` flag on `YouTubeMusicSource`. The flag defaults to `false`, so
Windows and Android keep their exact existing format order. Opus-only results
are rejected on iOS instead of being handed to AVPlayer.

Not implemented in the engine: Now Playing artwork, Opus remux/decoding,
`AVAudioEngine` output, gapless transitions, and explicit stale-URL recovery
beyond the controller's normal re-resolve path.

## Authentication and networking

- Supabase auth uses the existing `AuthApi` over Ktor Darwin.
- Sessions are stored in the iOS Keychain as a device-only generic-password item
  (`kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`).
- Google sign-in uses Supabase PKCE. Safari opens the consent page and returns
  through `revibe://auth-callback`; SwiftUI's `onOpenURL` forwards the URL to
  `IosOAuthBridge`.
- The OAuth state and PKCE verifier are validated in `IosOAuthLauncher`.
- Session restore and cloud sync use the same `AuthManager`/`SyncEngine` as the
  other platforms, with `clientInfo = "revibe-ios"`.
- No secrets are added to source; the publishable Supabase URL/key come from the
  existing generated `RevibeBuildInfo`.

Not implemented: password-recovery email deep links (the redirect is `null`), and
Spotify account sign-in (link/playlist import remains available).

## UI

`IosRoot.kt` provides a mobile shell rather than hosting the desktop
three-pane `RevibeApp`:

- bottom navigation for Home, Search, Library and Settings;
- a compact back bar for album, artist, playlist, liked, local and account
  routes;
- shared screens reused from `commonMain` (`HomeScreen`, `SearchScreen`,
  `LibraryScreen`, `LikedScreen`, `SettingsScreen`, `AccountScreen`,
  `AlbumScreen`, `ArtistScreen`, `PlaylistScreen`, `LocalScreen`);
- a mini player and a full-screen player with artwork, title, transport,
  seek bar, queue, and a Lyrics tab with current-line highlighting;
- safe-area and navigation-bar insets handled with Compose window insets.

Gaps: this is one adaptive shell, not a separately designed iPad layout; there
is no dedicated tablet split view, no drag-and-drop, and no Files-app import.
The shared screens were originally laid out for wide desktop panels, so their
spacing on a phone is unverified.

## Packaging

`iosApp/project.yml` defines the Xcode project and is generated with XcodeGen.
Deliberate choices:

- bundle identifier `com.revibe.ios`;
- display name `Revibe`;
- deployment target iOS 16.0 (chosen to match Compose 1.12 and AVPlayer needs;
  **not verified against a real link**);
- `UIBackgroundModes = audio`;
- URL scheme `revibe`;
- iPhone and iPad orientations;
- single 1024×1024 app icon;
- pre-build phase runs `:shared:embedAndSignAppleFrameworkForXcode`;
- static `Shared.framework`, linked with `-framework Shared`.

No `.xcodeproj` is committed; the CI job installs XcodeGen and generates it.
The unsigned IPA job is defined in `.github/workflows/apple.yml` but has never
run.

## Build commands

See `iosApp/README.md` and `APPLE_BUILD_AND_RELEASE.md`. The simulator build and
unsigned IPA commands are written but unexecuted.

## Known first-build risks

Because none of this code has been compiled with Kotlin/Native, the first macOS
run should expect to fix:

- Kotlin/Native cinterop signatures (SQLite, Security, AVFoundation,
  MediaPlayer, UIKit) and missing opt-ins;
- Swift export names for top-level Kotlin functions and the `IosOAuthBridge`
  object;
- static-framework search paths and the `embedAndSignAppleFrameworkForXcode`
  phase;
- XcodeGen scheme/Info.plist integration;
- unsigned device-framework embedding.

These are compile-time issues, not evidence that the design is wrong, but they
must not be reported as complete until the workflow passes.
