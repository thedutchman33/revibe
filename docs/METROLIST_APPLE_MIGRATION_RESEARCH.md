# Metrolist Apple Migration Research

Research date: 2026-12-01

Reference checkout: `build/metrolist-reference`, cloned from
`https://github.com/MetrolistGroup/Metrolist.git` at
`18bdcce2a` (`feat(desktop): add portable mode`).

This report records only what is present in the inspected repository. It does
not claim that Metrolist performed a particular sequence of refactors when that
sequence is not present in the public history.

## 1. Migration history: what can and cannot be established

The public repository's first commit is:

```
6f7351ca5  feat!: release the Metrolist v14 rewrite [skip ci]
```

That commit has no parent and already contains `androidApp`, `desktopApp`,
`iosApp`, and the multiplatform `shared` module. The tags `v14.0.1` and
`nightly` contain that commit. Subsequent commits add iOS capabilities (animated
Lock Screen artwork, Device Connect actuals, recognition intents, WidgetKit), but
they are not the original Android-to-KMP migration.

Consequences:

- The public history **cannot** show which Android classes were moved into
  `commonMain`, in what order, or which intermediate refactors failed.
- Any claim of a commit-by-commit migration would be invented.
- What can be verified is the resulting architecture and how later Apple work
  was added on top of it.

The migration strategy must therefore be inferred from the current source tree,
not from a sequence that the squashed history does not contain.

## 2. Current module and target structure

`settings.gradle.kts` includes:

- `:shared`
- `:listenTogetherProto`
- `:opusDecoder`
- `:androidApp`
- `:desktopApp`

There is no Gradle `macos` target. macOS is a JVM desktop build, not Kotlin/Native.
`shared/build.gradle.kts` configures:

- `android { ... }` through the Android KMP library plugin
- `jvm("desktop")`
- `iosArm64()`
- `iosSimulatorArm64()`

The iOS targets publish a static framework named `Shared`. There is no
`iosX64` target; `iosApp/Configuration/Config.xcconfig` explicitly excludes
`x86_64` for the simulator SDK.

The shared source sets are:

| Source set | Purpose |
| --- | --- |
| `commonMain` | Compose UI, repositories, models, queue, settings, networking contracts |
| `jvmSharedMain` | JVM code shared by Android and desktop |
| `skikoMain` | Rendering/shared Skia code used by desktop and iOS |
| `commonTest` | Multiplatform tests |
| `jvmSharedTest` | JVM tests shared by Android host tests and desktop tests |
| `androidMain` | Media3, Room, Android services, Keystore |
| `androidHostTest` / `androidDeviceTest` | Android host and device tests |
| `desktopMain` | FFmpeg/JavaCV, JDBC SQLite, JNA, desktop UI integration |
| `desktopTest` | Desktop tests |
| `iosMain` | AVFoundation, UIKit host, iOS Room/SQLite driver, Keychain, Darwin HTTP |
| `iosTest` | iOS database/backup/device tests |

This is the key architectural pattern: **Apple UI is Compose Multiplatform, not a
second SwiftUI implementation of the product UI**. SwiftUI is the host shell,
lifecycle bridge, and platform-integration layer.

## 3. iOS architecture

### Application entry point

`iosApp/iosApp.swift` contains the SwiftUI `@main` app. It:

- configures `AVAudioSession` with `.playback` before the UI starts;
- constructs the KMP `MetrolistPlatform`;
- creates a `ComposeView: UIViewControllerRepresentable`;
- returns `MainViewControllerKt.MainViewController()` from
  `shared/src/iosMain/.../MainViewController.kt`;
- forwards OAuth URLs through `MainViewControllerKt.handleOpenUrl`;
- installs Now Playing / remote-command and WidgetKit bridges;
- declares background audio and background processing in `Info.plist`.

`MainViewController.kt` builds the Compose app with
`ComposeUIViewController { MetrolistIOSApp() }`. `MetrolistIOSApp` composes
`MobileApp`, which is the mobile UI family; it does not reuse the desktop shell.

### Playback

The iOS playback implementation is in:

- `shared/src/iosMain/.../playback/MusicPlayer.kt`
- `shared/src/iosMain/.../playback/IosPlaybackController.kt`
- `shared/src/iosMain/.../playback/IosPlayerPlatformServices.kt`
- `shared/src/commonMain/.../playback/IosAudioProcessing.kt`
- `shared/src/commonMain/.../playback/IosAudioRecovery.kt`
- `shared/src/commonMain/.../playback/IosPlaybackClock.kt`

It is AVFoundation-based, not Media3. `MusicPlayer` uses `AVPlayer`,
`AVPlayerItem`, `AVAudioSession`, `MPNowPlayingInfoCenter`, and
`MPRemoteCommandCenter`. It handles:

- play, pause, seek and queue transitions;
- background audio;
- lock-screen metadata and artwork;
- audio-session interruptions and route changes;
- headphone/Bluetooth disconnection;
- Now Playing progress and playback rate;
- iOS 17+ remuxed Opus in MP4, with AAC fallback;
- native HLS and SABR-adjacent paths where available.

The Opus path is not a direct `AVPlayer` WebM feature. Metrolist documents a
WebM/Opus demuxer and an indexed Opus-in-MP4 remuxer, then gives AVPlayer the
remuxed file. The documented limits are worth preserving in Revibe's design:

- iOS 16 decodes remuxed Opus as silence, so AAC is required there.
- Opus needs a complete bounded input (32 MiB in Metrolist) before remuxing.
- Raw WebM is not handed to AVPlayer.
- A failed remux retries once as AAC while preserving queue/position/intent.

Metrolist's own `docs/ios-opus.md` is the source for those constraints.

### Storage, account and networking

- Room 3 KMP is used for the shared database; `androidx.sqlite:sqlite-bundled`
  is the iOS driver.
- KSP is configured for `iosArm64` and `iosSimulatorArm64`, not just Android.
- Ktor uses `ktor-client-darwin` on iOS.
- Coil 3 is the image loader with a custom disk cache.
- Koin supplies platform services.
- Credentials and settings use a platform settings/Keychain path, not Android
  Keystore and not a plaintext file.

### UI

`shared/src/iosMain/.../ui/mobile/` contains the iOS mobile surfaces
(`MobileApp`, iOS login, lyrics sharing, playlist cover picker, haptics,
VoiceOver helpers). It is a dedicated mobile composition, not the desktop
three-pane layout. `iosApp/iosApp.swift` only hosts it.

### Packaging and distribution

- `build_ios.sh --ipa` builds the archive/IPA.
- The IPA is unsigned; installation requires AltStore, SideStore, Sideloadly,
  TrollStore, or an equivalent signing tool.
- The bundle declares background audio, URL schemes, and the app group used by
  the WidgetKit extension.
- The build targets arm64 device and arm64 simulator. Intel simulator is not
  built.

## 4. macOS architecture

macOS is the **same JVM Compose Desktop application** as Windows and Linux, not
an iOS-style Kotlin/Native target. `desktopApp/build.gradle.kts`:

- selects `TargetFormat.Dmg` on macOS;
- sets `macOS { iconFile = logo.icns }`;
- builds a universal application bundle only after architecture-specific native
  dependencies are selected;
- uses JavaCV/FFmpeg natives chosen by host OS and architecture;
- packages a private JVM and native libraries;
- verifies the app bundle and DMG with `lipo`, `file`, and
  `.github/scripts/verify_macos_arch.py`.

The real macOS constraints are native dependency and packaging constraints:

- FFmpeg/JavaCV dylibs are macOS 15+ in the inspected configuration.
- The Intel DMG is produced separately (or under Rosetta) because native
  libraries are architecture-specific.
- The DMG is unsigned and unnotarized. Gatekeeper requires per-app approval.
- Windows-only helpers (WebView2, taskbar identity, Windows updater) are guarded
  or supplied by different desktop implementations.

The desktop code uses `skikoMain` for code that both desktop JVM and iOS can
render. That is the reusable seam for Revibe's existing Compose UI.

## 5. CI/CD implementation

### iOS

`.github/workflows/build-ios.yml` calls
`.github/workflows/reusable-ios-build.yml`. The verified flow is:

1. check out the repository;
2. install a JDK;
3. prepare Gradle/Kotlin/Native caches;
4. fingerprint Xcode and Kotlin;
5. validate Swift syntax with `xcrun swiftc -parse`;
6. install a virtual audio device for simulator tests;
7. boot an iPhone simulator and run `:shared:iosSimulatorArm64Test --device`;
8. for packaging, build `:shared:linkReleaseFrameworkIosArm64`;
9. run `scripts/build_ios.sh --ipa`;
10. upload `dist/Metrolist.ipa`.

The workflow uses Blacksmith macOS runners in the inspected revision. Standard
GitHub-hosted macOS runners are the zero-cost equivalent for a public repo; the
commands and Xcode toolchain steps remain the same.

### macOS

`.github/workflows/reusable-desktop-macos.yml` runs a matrix of arm64 and x64,
builds `:desktopApp:packageReleaseDmg`, verifies architecture with `lipo`, mounts
the DMG, checks every native library with `verify_macos_arch.py`, and launches
the packaged app with `scripts/desktop_smoke.py`.

This is stronger than a compile-only check: it verifies the actual `.app` inside
the DMG and launches it.

## 6. What is directly applicable to Revibe

| Metrolist approach | Applicable to Revibe? | Reason |
| --- | --- | --- |
| Shared KMP `commonMain` + platform source sets | Yes | Revibe already has this shape |
| JVM desktop reused for macOS | Yes | Revibe desktop is already Compose Desktop/JVM |
| Compose Multiplatform iOS hosted by SwiftUI | Yes | Revibe UI is Compose Multiplatform |
| `skikoMain` for desktop/iOS rendering code | Yes | Needed for artwork and shared Skia paths |
| AVFoundation `AVPlayer` engine behind a shared playback interface | Yes | Revibe already has `PlaybackEngine` |
| Opus-in-MP4 remuxer | Only if Revibe needs Opus on iOS | Revibe can initially select AAC (itag 140/139) |
| Room 3 KMP | Requires a storage migration | Revibe currently has hand-written JDBC/Android SQLite |
| Dedicated mobile UI | Yes | Revibe's existing shell is desktop-only |
| Unsigned IPA + sideloading | Yes | No paid Apple Developer account |
| Unsigned DMG | Yes | No notarization credentials |
| macOS architecture verification | Yes | Native FFmpeg and JNA libraries differ by arch |

## 7. What must not be copied blindly

- Metrolist's `MusicPlayer.kt` depends on its queue, database, settings, SABR,
  crossfade, downloads and processing architecture. It cannot be dropped into
  Revibe.
- Revibe's free-account stream ladder starts with Opus (251), which AVPlayer
  cannot play directly. iOS needs an AAC-first resolver or an Opus remux path.
- Revibe has a single `AppViewModel` and desktop-shaped screens. Metrolist has
  per-screen mobile view models and a separate mobile UI family.
- Revibe's `LibraryStore` contract is implemented by a 3,339-line JDBC store and
  a 2,057-line Android store. A Room/SQLDelight migration is a project, not a
  build-file edit.

## 8. Evidence index

| Claim | File |
| --- | --- |
| iOS and desktop targets | `build/metrolist-reference/shared/build.gradle.kts` |
| Static `Shared` framework | same |
| SwiftUI host and Compose bridge | `build/metrolist-reference/iosApp/iosApp.swift` |
| iOS Compose entry point | `build/metrolist-reference/shared/src/iosMain/.../MainViewController.kt` |
| AVFoundation player | `build/metrolist-reference/shared/src/iosMain/.../playback/MusicPlayer.kt` |
| iOS Opus constraints | `build/metrolist-reference/docs/ios-opus.md` |
| macOS DMG packaging | `build/metrolist-reference/desktopApp/build.gradle.kts` |
| macOS verification | `build/metrolist-reference/.github/workflows/reusable-desktop-macos.yml` |
| iOS IPA workflow | `build/metrolist-reference/.github/workflows/reusable-ios-build.yml` |
| Squashed history | `git log --reverse` in the reference checkout |
