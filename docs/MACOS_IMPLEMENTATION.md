# macOS Implementation

Status: source/build slice implemented, runtime unverified.

## Approach

macOS uses the existing JVM Compose Desktop application. This mirrors
Metrolist's desktop architecture: one JVM application, host-specific native
libraries and packaging, not a Kotlin/Native macOS target.

The Windows branch is preserved. Every change is either host-guarded or an
additive macOS branch.

## Implemented

### Packaging

`desktopApp/build.gradle.kts` now:

- selects `TargetFormat.Dmg` on macOS and keeps `Msi`/`Exe` on Windows;
- uses `desktopApp/icons/revibe.icns`;
- sets `bundleID = "com.revibe.desktop"` and `dockName = "Revibe"`.

The `.icns` was generated from the existing Revibe PNG.

### Native FFmpeg platform

`shared/build.gradle.kts` now derives the JavaCPP classifier from the host:

- Windows: `windows-x86_64`
- Apple Silicon: `macosx-arm64`
- Intel Mac: `macosx-x86_64`
- Linux: `linux-arm64` / `linux-x86_64`

`-PrevibeJavacppPlatform=...` still overrides it. A Windows release therefore
continues to resolve exactly the same Windows natives as before.

### Window and menu

- macOS keeps the native traffic-light title bar (`undecorated = false`).
- Windows keeps the custom undecorated chrome, drag handling, resize handles and
  minimize/maximize/close controls.
- macOS gets a minimal native `MenuBar` with a close action.
- Keyboard shortcuts use Command on macOS and Ctrl on Windows.

### Credentials

`MacKeychainAuthSessionStore` stores the session JSON in the login Keychain via
`/usr/bin/security`. It never writes a reusable session file beside the
database. `DpapiAuthSessionStore` remains the Windows implementation.

### Spotify and Windows integrations

- WebView2 Spotify account login is Windows-only and is now explicitly `null` on
  macOS. Public playlist-link import remains available.
- The global media-key hook is disabled on macOS; its raw virtual-key codes are
  Windows values.
- Windows taskbar identity is guarded to Windows.
- Windows update classes remain compiled but are not a macOS installation path.

## Expected data locations

- Database and caches: `~/.revibe` or `REVIBE_HOME`.
- Account session: macOS login Keychain, service `com.revibe.account.session`.
- FFmpeg/JavaCPP natives: extracted through the JavaCPP cache.
- Packaged app: `Revibe.app` inside a DMG.

## Not verified

No macOS host or free macOS CI run has been used. Therefore the following are
**unverified**:

- DMG generation;
- app launch and Gatekeeper behavior;
- FFmpeg native loading on macOS;
- Java Sound/CoreAudio output and seeking;
- Keychain access from the unsigned app;
- native menu behavior and window lifecycle;
- Intel build;
- automatic updates on macOS.

The added `.github/workflows/apple.yml` is the intended verification path. It
must not be described as passing until it has actually run.

## Remaining macOS work

1. Run the Apple workflow on a free `macos-15` runner.
2. Fix any Kotlin/Native-unrelated macOS JVM compile or packaging errors.
3. Launch the packaged app and test playback, storage, sync and Keychain.
4. Add native Playback/View/Help menus and dock behavior.
5. Decide whether to disable the Windows updater UI on macOS or implement a
   signed/unsigned DMG update path.
6. Add an Intel DMG only after the arm64 DMG is verified.
7. Document Gatekeeper's per-app "Open Anyway" flow.
