# Apple Build and Release

Status: workflows and the iOS Xcode host are written; **none of the Apple jobs
has run**. No DMG and no IPA exists.

## Cost policy

- Repository: public, so standard GitHub-hosted runners are within the free
  public-repository allowance.
- Runner: `macos-15` (Apple Silicon) only.
- No larger/paid runner, no Blacksmith runner, no paid overage.
- Apple jobs are manual or path-triggered on `feature/macos-ios-migration`.
- The existing Windows/Android release workflow is untouched.

Confirm the account's Actions billing page before enabling workflows on a
private fork; macOS minutes are billed at a higher multiplier there.

## Workflow

`.github/workflows/apple.yml` has three jobs.

### `macos-dmg`

1. checkout;
2. Temurin JDK 21 and Gradle cache;
3. `:shared:desktopTest` and `:shared:compileCommonMainKotlinMetadata`;
4. `:desktopApp:packageDmg -PrevibeVersion=1.0.0`;
5. verify `Revibe.app`, its launcher, icon and DMG;
6. upload `revibe-macos-arm64-dmg`.

Expected artifact: `Revibe-macOS.dmg`, staged into
`desktopApp/build/artifacts/` and uploaded as `revibe-macos-dmg`. Size unknown
until built.

### `ios-framework`

1. checkout;
2. JDK 21 and Gradle cache;
3. `:shared:linkDebugFrameworkIosSimulatorArm64`;
4. verify `Shared.framework` and run `lipo -info`;
5. upload `revibe-ios-simulator-framework`.

This is the first Kotlin/Native compile of `commonMain` + `iosMain`, so it is
also the first place cinterop errors will surface.

### `ios-app`

1. checkout, JDK 21, Gradle cache;
2. `brew install xcodegen`;
3. `xcodegen generate` in `iosApp`;
4. simulator build with `CODE_SIGNING_ALLOWED=NO`;
5. package `Revibe.app` as `Revibe-iOS-Simulator.zip`;
6. device build for `iphoneos` with signing disabled;
7. package `Payload/Revibe.app` as `Revibe-iOS.ipa`;
8. upload `revibe-ios-simulator-app` and `revibe-ios-unsigned-ipa`.

Expected artifacts:

- `iosApp/build/Revibe-iOS-Simulator.zip`
- `iosApp/build-ipa/Revibe-iOS.ipa`

Sizes unknown until built. `Revibe-iOS.ipa` is unsigned and is not installable
on a stock iPhone.

## Why no artifact exists yet

An Apple build requires macOS with Xcode. This environment is Windows. The
workflow cannot run until the branch is pushed, and the user has not authorized
a commit or push.

## macOS signing and Gatekeeper

The DMG is unsigned and unnotarized. Users must:

1. verify the download/checksum;
2. open the DMG and drag Revibe to Applications;
3. attempt to open it;
4. use System Settings → Privacy & Security → Open Anyway for Revibe;
5. not disable Gatekeeper globally.

No Developer ID or notarization is claimed. Obtaining those requires a paid
Apple Developer account, which the project forbids.

## iOS signing and sideloading

An unsigned IPA must be signed for a specific device:

- free Apple ID: 7-day development signing, registered devices only;
- paid Apple Developer Program: Ad Hoc/TestFlight/App Store;
- sideloading tools (AltStore, SideStore, Sideloadly) re-sign but do not remove
  Apple's signing requirement.

Set `DEVELOPMENT_TEAM` and a matching provisioning profile to archive a signed
IPA. The bundle identifier is `com.revibe.ios`.

## Release gates

A macOS release is not publishable until:

- the DMG job passes on a real macOS runner;
- the app launches;
- playback works;
- the database and Keychain survive restart;
- Gatekeeper instructions are verified;
- the artifact checksum is recorded.

An iOS release is not publishable until:

- the framework links and the Swift host compiles;
- the app launches in a simulator;
- storage survives restart;
- auth, search and playback work;
- background audio and lock-screen controls are tested on a device;
- an IPA is produced and its signing limits are documented.
