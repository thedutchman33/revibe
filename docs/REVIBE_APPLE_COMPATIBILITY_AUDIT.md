# Revibe Apple Compatibility Audit

Audit date: 2026-12-01

Baseline commit: `52168a9` (`ghee khatam`)
Working branch: `feature/macos-ios-migration`

This audit distinguishes:

- **Verified** — built or tested on this Windows host.
- **Prepared** — code/build configuration exists but cannot be compiled here.
- **Blocked** — requires macOS/Xcode, Apple hardware, or an explicit CI push.

## 1. Baseline (verified)

Before any Apple change:

| Check | Result |
| --- | --- |
| `./gradlew :shared:desktopTest :androidApp:assembleDebug -PrevibeLiveTests=false` | **PASS** |
| Desktop tests | Passed |
| Android debug APK | Built |
| Existing branch | `main` at `52168a9` |
| Existing tracked modifications | None |
| Untracked | `shared/bin/` generated test media |

No Windows or Android source behavior was intentionally changed.

## 2. Current target graph

After the first migration slice:

```text
shared/
├── commonMain        repositories, queue, auth, sync, Compose UI
├── desktopMain       JDBC SQLite, FFmpeg/Java Sound, Windows updater
├── androidMain       Media3, Android SQLite, Keystore, services
└── iosMain           clock, PKCE, iOS UI modifiers (added)

targets:
├── jvm("desktop")    Windows + macOS + Linux JVM
├── android           existing Android app
├── iosArm64          added, static Shared.framework
└── iosSimulatorArm64 added, static Shared.framework
```

Gradle now applies the default hierarchy template so `iosMain` exists. On
Windows the iOS compile/test tasks are correctly disabled; configuration still
succeeds and the existing desktop/Android builds remain green.

## 3. Common-code readiness

`shared/src/commonMain` contains 89 Kotlin files. The audit found:

- no `java.*` or `javax.*` imports;
- one JVM-only timestamp API, `System.currentTimeMillis()`, used in 12 files;
- six `expect` declarations: clock/date formatting, PKCE randomness and S256,
  secondary click, and resize cursor.

Completed in this slice:

- all 12 direct `System.currentTimeMillis()` calls now use
  `com.revibe.platform.currentTimeMillis`;
- iOS actuals added for clock/date formatting, PKCE, secondary click and cursor;
- iOS framework targets added with the Darwin Ktor engine.

The existing Android and desktop implementations remain unchanged. Post-change
desktop compile and Android APK build passed.

A stricter `:shared:compileCommonMainKotlinMetadata` run then found six JVM-only
standard-library uses that desktop/Android compilation had hidden. All were
made common-compatible without changing Windows/Android intent:

- `MutableMap.merge` → explicit `maxOf` assignment;
- `Charsets.UTF_8` on a Ktor JSON body → Ktor's UTF-8 JSON content type;
- `RegexOption.DOT_MATCHES_ALL` → explicit `[\s\S]` character classes;
- `LinkageError` → common `Error` plus a class-name check;
- access-ordered `LinkedHashMap(32, 0.75f, true)` → explicit remove/re-insert LRU.

`compileCommonMainKotlinMetadata` now **passes**.

**Not yet verified:** Kotlin/Native compilation of `iosMain` actuals or the iOS
framework. That requires a macOS/Xcode toolchain.

## 4. Dependency compatibility matrix

| Dependency | Current use | iOS status | macOS status | Decision |
| --- | --- | --- | --- | --- |
| InnerTubeX `v0.13.1` | catalog + stream extraction | **Published** `iosArm64`, `iosSimulatorArm64` variants (verified in the JitPack module metadata) | desktop JVM variant | Keep |
| QuackJS `0.1.4` | InnerTubeX transitive cipher runtime | transitive KMP artifact | JVM artifact | Keep; verify in iOS link |
| Compose Multiplatform `1.12.2` | shared UI | supported | supported | Keep |
| Compose resources | shared UI resources | supported | supported | Keep |
| Ktor `3.6.0` | HTTP | needs `ktor-client-darwin` (added) | CIO | Keep |
| kotlinx.serialization `1.12.0` | JSON | supported | supported | Keep |
| kotlinx.coroutines `1.11.0` | concurrency | supported | supported | Keep |
| Ktor Darwin | iOS HTTP | added in `iosMain` | n/a | Keep |
| SQLite JDBC `3.49.1.0` | desktop database | **JVM only** | JVM | Replace on iOS |
| Android `SQLiteOpenHelper` | Android database | **Android only** | n/a | Replace on iOS |
| Media3 ExoPlayer | Android audio | **Android only** | n/a | Do not use on iOS |
| FFmpeg/JavaCV | desktop audio | **JVM only** | mac native classifiers available | Keep on macOS; no iOS |
| Java Sound | desktop output | **JVM only** | JVM/AWT | Keep on macOS, verify CoreAudio line |
| JNA platform | DPAPI, taskbar, Windows install | **JVM/Windows** | JNA itself supports macOS | Isolate Windows usages |
| JNativeHook | Windows media keys | JVM | macOS support exists but raw VK codes are Windows | Disabled on macOS |
| Coil 3 | Android artwork | KMP variants exist | desktop uses Skia | Use Skia/Coil on iOS later |
| Supabase via Ktor | auth/sync | network layer compatible | compatible | Reuse, replace secure storage |
| JAudioTagger | desktop local files | JVM | JVM | Keep on macOS |
| SQLiter/Room/SQLDelight | none | candidate for iOS store | n/a | Decision required |

### InnerTubeX verification

The published `innertubex-v0.13.1.module` contains variants for:

- `androidApiElements`
- `desktopApiElements`
- `iosArm64ApiElements`
- `iosSimulatorArm64ApiElements`
- common metadata

This is the critical compatibility result: Revibe does not need to duplicate or
replace its YouTube Music backend for iOS. Stream *decode* support is a separate
problem and remains blocking for Opus.

## 5. Storage compatibility

`LibraryStore` exposes approximately 60 persistence operations covering likes,
albums, artists, playlists, playlist entries, history, search, lyrics, settings,
local tracks, recommendation cache and sync. `SyncStore` and `ImportStore`
extend the same database responsibilities.

Current implementations:

| Platform | Class | Size |
| --- | --- | --- |
| Desktop | `JdbcLibraryStore` | 3,339 lines |
| Android | `AndroidLibraryStore` | 2,057 lines |
| iOS | `IosLibraryStore` | ~1,230 lines |

The iOS target cannot construct `AppGraph` without an implementation of all
three contracts. This is the largest non-UI blocker.

Options:

1. **Room 3 KMP** — closest to Metrolist; requires a schema, DAOs, KSP and a
   migration from the existing SQL. Large but maintainable.
2. **SQLDelight** — generate a shared schema and implement the contracts; also
   large, but avoids AndroidX/Room alignment risk.
3. **File-backed JSON store** — fastest functional path, but does not satisfy
   the database/offline/migration requirements and should not be presented as
   the final architecture.
4. **Port the Android SQLite implementation** — requires replacing
   `SQLiteOpenHelper` with a KMP driver and reproducing 2,057 lines of SQL.

**Chosen:** option 4, using Kotlin/Native's system `platform.sqlite3` rather than
JDBC. It reproduces the existing schema and sync rules without adding Room/KSP
or a database driver to the released Android build. The implementation is
`shared/src/iosMain/kotlin/com/revibe/data/IosLibraryStore.kt`.

Recommendation: Room 3 KMP or SQLDelight, not JSON. A JSON store would make a
demo work while failing the stated persistence and sync architecture.

## 6. iOS playback compatibility

Revibe's free-account resolver currently prefers:

```
251 (Opus/WebM) -> 140 (AAC/MP4) -> 250 (Opus) -> 249 (Opus) -> 139 (AAC)
```

AVPlayer cannot decode raw WebM/Opus. Therefore iOS needs one of:

1. **AAC-first iOS resolver** — select 140/139, reject Opus-only rows. Simple,
   lower quality ceiling, but real playback on all supported iOS versions.
2. **Opus remux** — demux WebM/Opus and remux into MP4 for iOS 17+, with AAC
   fallback. This is Metrolist's approach and is a substantial subsystem.
3. **Custom AVAudioEngine + Opus decoder** — largest effort; only justified if
   Opus parity is a hard requirement.

The existing `PlaybackEngine` interface is suitable for an AVPlayer
implementation. Required work:

- `AVPlayer` load/play/pause/seek/volume/stop/release;
- KVO for status, timeControlStatus, duration and end notification;
- periodic time observer;
- `AVAudioSession` category `.playback`, activation and interruption handling;
- Now Playing info and remote commands;
- route-change/headphone handling;
- error and stale-URL recovery.

Implemented in `shared/src/iosMain/kotlin/com/revibe/playback/IosPlaybackEngine.kt`:
AVPlayer, AVAudioSession playback category, interruptions, route changes, Now
Playing metadata, remote commands and a 250 ms progress observer. The AAC-first
requirement is handled by a `preferAac` flag on `YouTubeMusicSource` (default
`false`), so Windows and Android keep their exact existing format order.

Opus remux and Now Playing artwork are **not** implemented. The engine has never
been compiled or run.

## 7. iOS UI compatibility

`shared/src/commonMain/kotlin/com/revibe/ui` contains a desktop shell:

- fixed three-pane layout with minimum width 1120 dp;
- library sidebar, right rail, player bar, window-style top bar;
- 9,575 lines across `AppState.kt`, `RevibeApp.kt` and the screen files;
- desktop hover, context-menu, resize-gutter and keyboard assumptions.

The Android app uses a separate native mobile UI (`androidApp/src/main`) rather
than `RevibeApp`. iOS must do the same or add an adaptive mobile shell. Simply
hosting `RevibeApp` in `ComposeUIViewController` would violate the requirement
that iOS is not a desktop UI in a mobile window.

A separate mobile shell now exists in
`shared/src/iosMain/kotlin/com/revibe/ui/IosRoot.kt`: bottom navigation for Home,
Search, Library and Settings, a compact back bar for detail routes, a mini
player, a full-screen player with queue and lyrics, and shared screens from
`commonMain`. It does not host the desktop three-pane `RevibeApp`.

Limitations: one adaptive shell rather than a dedicated iPad split layout; the
shared screens were designed for wide panels, so phone spacing is unverified; no
Files-app import. The shell has never been compiled or run.

## 8. macOS compatibility

macOS is a JVM Compose Desktop target, matching Metrolist's approach.

Implemented in this slice:

- host-aware JavaCPP/FFmpeg platform selection;
- DMG target format and macOS icon/bundle identity;
- native decorated window on macOS; custom Windows chrome retained on Windows;
- Command-key shortcuts on macOS; Ctrl shortcuts retained on Windows;
- macOS menu bar with a close action;
- Keychain-backed `AuthSessionStore` on macOS;
- Windows DPAPI store retained on Windows;
- Windows WebView2 Spotify sign-in disabled on macOS; link imports remain;
- Windows media-key hook disabled on macOS;
- Windows taskbar identity guarded to Windows.

Still required for a complete macOS release:

- build and launch the DMG on real macOS via CI;
- verify FFmpeg macOS natives and Java Sound output;
- verify Keychain access in a signed/unsigned app context;
- native macOS app menu (Playback, View, Help) and dock behavior;
- automatic updates on macOS or explicitly disable them in the UI;
- Spotify account sign-in on macOS or clearly scope it to link imports;
- Intel DMG if the selected FFmpeg/JavaCPP artifacts support it;
- Gatekeeper/unsigned-app instructions.

## 9. Verification status

| Area | Status |
| --- | --- |
| Windows compile | **Verified** after changes |
| Android debug APK | **Verified** after changes |
| Desktop full test suite | **Verified** — 254 tests, 0 failures, 4 skipped |
| iOS target configuration | **Verified** on Windows (tasks disabled by host) |
| iOS Kotlin/Native compile | **Blocked** — needs macOS/Xcode |
| iOS app source | **Implemented, never compiled** |
| iOS IPA | **Not produced** |
| macOS source compile | **Verified** on Windows JVM |
| macOS app runtime | **Blocked** — needs macOS |
| macOS DMG | **Workflow prepared, not run** |
| Physical Apple device | **Impossible** — no device |

## 10. Zero-cost assessment

The repository is public, so standard GitHub-hosted macOS runners are available
within the public-repo free allowance. The added `.github/workflows/apple.yml`
uses `macos-15` and manual/path triggers only. It does not use paid larger
runners or enable overages.

The workflow cannot run until the migration branch is pushed. The user has
explicitly forbidden commits and pushes without permission.

## 11. Bottom line

- **macOS:** a real, shared-code implementation is feasible and the first
  source/build slice is in place. It is unverified because no macOS host is
  available.
- **iOS:** storage, Keychain auth, PKCE, AVPlayer playback, artwork, the graph,
  a mobile shell and the XcodeGen host are written. None of it has been compiled
  or run, and no IPA exists. The first macOS CI run will be the first real
  verification.
- **Windows/Android:** no intentional behavior changes; builds pass.
