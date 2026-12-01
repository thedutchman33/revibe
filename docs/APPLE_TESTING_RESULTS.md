# Apple Testing Results

Date: 2026-12-01
Host: Windows, JDK 21
Apple hardware: none. No Mac, no Xcode, no iPhone, no iPad.

## Summary

| Deliverable | Result |
| --- | --- |
| iOS Kotlin/Native compile | **Not run** — requires macOS/Xcode |
| iOS framework link | **Not run** |
| iOS Simulator app | **Not built** |
| `Revibe-iOS.ipa` | **Not produced** |
| `Revibe-macOS.dmg` | **Not produced** |
| macOS app launch | **Not run** |
| Physical device testing | **Not performed** |
| Windows/Android regression | **Passed** |

No artifact in this repository should be treated as a successful Apple build.

## Commands actually run

### 1. Common metadata compile

```bash
./gradlew :shared:compileCommonMainKotlinMetadata
```

Result: **PASS**. The first run exposed a missing task dependency on
`generateRevibeBuildInfo`; `shared/build.gradle.kts` now declares it for
`KotlinCompile` and `compileCommonMainKotlinMetadata`. The task then completed
successfully.

### 2. Required Windows/Android regression command

```bash
./gradlew :shared:desktopTest :androidApp:assembleDebug -PrevibeLiveTests=false
```

Result: **PASS** (`BUILD SUCCESSFUL`).

### 3. Required Android unit-test command

```bash
./gradlew :shared:desktopTest :androidApp:testDebugUnitTest -PrevibeLiveTests=false
```

Result: **PASS** (`BUILD SUCCESSFUL`). `:androidApp:testDebugUnitTest` executed
in this run.

### 4. Forced desktop test execution

The desktop test task was cached in the commands above, so it was rerun:

```bash
./gradlew :shared:desktopTest --rerun-tasks -PrevibeLiveTests=false
```

Result: **PASS**, 1m 10s.

Test report totals: **254 tests, 0 failures, 4 skipped** across 67 suites.
Live-network tests are excluded by `-PrevibeLiveTests=false`, matching CI.

### 5. Static artifact checks

- `.github/workflows/apple.yml` parses as YAML.
- `iosApp/iosApp/Info.plist` parses with `plistlib`.
- Both asset-catalog `Contents.json` files parse as JSON.
- `git diff --check` reports no whitespace errors.

These checks do not validate Kotlin, Swift or Xcode behaviour.

## What was not run, and why

- **Kotlin/Native compile/link:** the Apple targets need an Apple SDK and Xcode,
  which cannot run on Windows.
- **Xcode build, simulator launch, IPA:** same macOS requirement.
- **DMG:** `:desktopApp:packageDmg` requires macOS.
- **Apple runtime tests:** no Mac and no iOS device.
- **GitHub Actions:** the branch has not been pushed; the user has not
  authorized a commit or push.

## Artifact paths (expected, not present)

The CI workflow is written to produce:

- `iosApp/build/artifacts/Revibe-iOS-Simulator.zip`
- `iosApp/build-ipa/Revibe-iOS.ipa`
- `desktopApp/build/artifacts/Revibe-macOS.dmg`

None of these exists today. File sizes are therefore not reported.

## Windows/Android regression isolation

Shared-code changes in this branch are limited to:

- replacing direct `System.currentTimeMillis()` calls with the shared clock
  (JVM actual is `System.currentTimeMillis()`);
- JVM-only API replacements that preserve behaviour:
  - `DOT_MATCHES_ALL` → `[\s\S]`;
  - `MutableMap.merge` → explicit max;
  - access-ordered `LinkedHashMap` → explicit remove/reinsert LRU;
  - `Charsets`/`LinkageError`/`FilePathSeparator` portability;
- adding an opt-in AAC-first resolver flag that defaults to the existing order.

No Windows or Android UI, playback, database, auth, download, library or sync
behaviour was intentionally changed. The release workflows and application IDs
are untouched.

## Known limitations carried into the next step

- The iOS implementation has never been type-checked by a Kotlin/Native
  compiler. Expect first-build fixes in cinterop signatures, Swift export names
  and Xcode framework embedding.
- The unsigned IPA, once produced, will not install on a stock iPhone.
- The macOS DMG, once produced, is unsigned and unnotarized.
- iPad layout, background audio, lock-screen controls, interruptions and
  Bluetooth routing remain unverified until tested on Apple hardware.
