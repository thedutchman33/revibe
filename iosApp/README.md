# Revibe iOS host

The iOS application is a SwiftUI shell around the shared Compose Multiplatform
UI. Everything except the window host lives in `shared/src/iosMain` and
`shared/src/commonMain`.

## Requirements

- macOS with Xcode 16 or newer
- JDK 21
- [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`brew install xcodegen`)

## Generate and run

```bash
cd iosApp
xcodegen generate
open Revibe.xcodeproj
```

Select an iPhone or iPad simulator and run. The project's pre-build phase runs

```bash
./gradlew :shared:embedAndSignAppleFrameworkForXcode
```

which compiles the Kotlin framework for the selected architecture and embeds it
in the app bundle.

## Command-line simulator build

```bash
cd iosApp
xcodegen generate
xcodebuild -project Revibe.xcodeproj -scheme Revibe \
  -configuration Debug -sdk iphonesimulator \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath build CODE_SIGNING_ALLOWED=NO build
```

## Unsigned IPA

```bash
xcodebuild -project Revibe.xcodeproj -scheme Revibe \
  -configuration Release -sdk iphoneos \
  -destination 'generic/platform=iOS' -derivedDataPath build-device \
  CODE_SIGNING_ALLOWED=NO CODE_SIGNING_REQUIRED=NO build
mkdir -p build-ipa/Payload
cp -R build-device/Build/Products/Release-iphoneos/Revibe.app build-ipa/Payload/
(cd build-ipa && zip -qry Revibe-iOS.ipa Payload)
```

The result has the correct IPA structure but is **not signed**. It cannot be
installed on a stock iPhone. Installing on a physical device requires an Apple
Development certificate and a provisioning profile containing that device.
A free Apple ID can sign a development build for a limited number of devices;
App Store distribution requires a paid Apple Developer membership.

## Bundle identity

- Bundle identifier: `com.revibe.ios`
- URL scheme: `revibe` (`revibe://auth-callback`)
- Background mode: `audio`
- Deployment target: iOS 16.0
- App icon: `iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png`
