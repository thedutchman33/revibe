# Apple Testing Limitations

This project has a Windows PC, no Mac, no iPhone and no iPad.

## Verification levels

| Level | Meaning | macOS | iOS |
| --- | --- | --- | --- |
| Source configured | Gradle target exists | Yes | Yes |
| Source written | Full platform implementation exists | Yes | Yes |
| Compiled on Windows | JVM compile/tests pass | Yes | Not possible |
| Compiled on macOS | Kotlin/Native + Xcode build | Not run | **Not run** |
| Unit tested | Shared tests pass | 254 tests, 0 failures | Shared only |
| Simulator tested | Launches in Simulator | n/a | **Not run** |
| Packaged | DMG/IPA produced | **Not produced** | **Not produced** |
| Signed | Installable on a device | No | No |
| Device tested | Audio/session/lock screen | No | No |

"Source written" is not "builds". The iOS implementation has never been
type-checked by a Kotlin/Native compiler.

## What was actually verified

- `:shared:compileCommonMainKotlinMetadata` passes.
- `:shared:desktopTest :androidApp:assembleDebug -PrevibeLiveTests=false`
  passes.
- `:shared:desktopTest :androidApp:testDebugUnitTest -PrevibeLiveTests=false`
  passes.
- Forced rerun: 254 desktop tests, 0 failures, 4 skipped.
- Workflow YAML, `Info.plist`, asset-catalog JSON parse successfully.
- `git diff --check` is clean.
- The iOS Gradle targets configure on Windows; their compile tasks are disabled
  because the host has no Apple SDK.

## What was not verified

- Kotlin/Native compilation of `commonMain` or `iosMain`.
- Any iOS framework link, Swift compile, Xcode project generation or app launch.
- AVPlayer, AVAudioSession, background audio, Now Playing, lock-screen controls,
  interruptions or route changes.
- Keychain reads/writes from an app context.
- PKCE callback handling on a device or simulator.
- Supabase auth or sync on iOS.
- SQLite behaviour on iOS.
- Artwork decoding and disk caching on iOS.
- macOS DMG production, launch, Gatekeeper, FFmpeg dylib loading, Java Sound,
  Keychain access or Intel packaging.
- Any physical Apple device.

## Why this cannot be completed locally

Kotlin/Native Apple targets require an Apple SDK and Xcode, which do not run on
Windows. An iOS Simulator requires macOS. A physical iPhone additionally
requires signing and the device.

The only zero-cost path is a GitHub-hosted macOS runner. The repository is
public, so standard `macos-15` minutes are free. The workflow is written but
cannot run until the branch is pushed, which requires explicit user permission.

## Honesty rules for the final report

- "Compiled on Windows" must not be reported as "iOS builds".
- "Source written" must not be reported as "iOS app works".
- "Unsigned IPA" must not be reported as "installable".
- "DMG workflow prepared" must not be reported as "macOS release ready".
- Device-only behaviour must remain listed as untested.

## Next verification step

After permission to push `feature/macos-ios-migration`:

1. run `.github/workflows/apple.yml` manually;
2. fix the macOS DMG job from its logs;
3. compile/link the iOS framework and fix cinterop errors;
4. generate the Xcode project and build the simulator app;
5. run the app in a simulator, then test auth, search, playback, queue and
   lyrics;
6. test background audio and lock-screen controls on a device if one becomes
   available;
7. produce the unsigned IPA and record its signing limitations.
