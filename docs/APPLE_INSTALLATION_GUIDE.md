# Apple Installation Guide

No Apple artifact has been produced yet. This guide describes what exists, what
is missing, and what installation will require once the builds run on a Mac.

## macOS

### Current state

`Revibe-macOS.dmg` does **not** exist. The DMG configuration and CI job are
written, but `:desktopApp:packageDmg` requires macOS.

### Once a DMG is built

1. Open the DMG.
2. Drag `Revibe.app` into `Applications`.
3. Eject the DMG.
4. Launch Revibe from Applications.

The build is unsigned and unnotarized. Gatekeeper will block the first launch:

1. Open System Settings → Privacy & Security.
2. Find the Revibe notice and choose **Open Anyway**.
3. Confirm and launch again.

Do not disable Gatekeeper globally. No Developer ID or notarization is claimed;
both require a paid Apple Developer account.

### Data locations

- Database and caches: `~/.revibe` (or `REVIBE_HOME`).
- Account session: macOS login Keychain, service `com.revibe.account.session`.
- FFmpeg natives: extracted by JavaCPP into its cache.

## iOS Simulator

Requires macOS with Xcode 16+, JDK 21 and XcodeGen.

```bash
cd iosApp
xcodegen generate
open Revibe.xcodeproj
```

Choose an iPhone or iPad simulator and Run. Alternatively:

```bash
cd iosApp
xcodegen generate
xcodebuild -project Revibe.xcodeproj -scheme Revibe \
  -configuration Debug -sdk iphonesimulator \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath build CODE_SIGNING_ALLOWED=NO build
open build/Build/Products/Debug-iphonesimulator/Revibe.app
```

The simulator build does not need an Apple Developer account.

## iOS device / IPA

`Revibe-iOS.ipa` does **not** exist. The CI job would produce
`Revibe-iOS.ipa` (unsigned) with this structure:

```
Payload/Revibe.app
```

An unsigned IPA **cannot be installed on a stock iPhone**. Options:

### Free Apple ID (development)

- Xcode can sign a development build with a free Apple ID.
- The provisioning profile expires after 7 days and must be refreshed.
- The device must be registered in the profile.
- This is suitable for personal testing only.

### Paid Apple Developer Program

- Required for Ad Hoc distribution beyond the free limits, TestFlight and the
  App Store.
- Requires an annual fee, which this project forbids.

### Sideloading tools

AltStore, SideStore or Sideloadly can re-sign an IPA with a personal
certificate. They do not remove Apple's signing requirement or the 7-day expiry
for free accounts.

To build a signed IPA with a team, set `DEVELOPMENT_TEAM` in
`iosApp/project.yml` (or Xcode) and archive with a matching provisioning
profile. The bundle identifier is `com.revibe.ios`; change it if the team
already uses that identifier.

## iOS background audio

`Info.plist` declares `UIBackgroundModes = audio`, and the audio session uses
the `playback` category. Background playback, lock-screen controls,
interruptions and Bluetooth routing are implemented in code but **unverified**
because no device or simulator has run.

## App identity

| Item | Value |
| --- | --- |
| iOS bundle id | `com.revibe.ios` |
| URL scheme | `revibe://auth-callback` |
| Display name | Revibe |
| Deployment target | iOS 16.0 (unverified) |
| macOS bundle id | `com.revibe.desktop` |
