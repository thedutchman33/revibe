# Server-controlled Android version policy

Revibe can require a minimum Android `versionCode` without shipping another APK.
The policy lives in Supabase, a public Edge Function returns it to guests and
signed-in users alike, and the 1.7.3+ client merges it with the GitHub release
manifest before deciding whether to show the blocking update screen.

**Scope:** Android only. `public.app_update_policy` also accepts a `windows` row
for a future desktop policy, but nothing in the Windows updater reads it, and
macOS/iOS, playback, FCM, analytics and authentication are unchanged.

**Status:** implementation and tests are complete locally. The migration and
function have **not** been applied to the hosted project, no policy change has
been made, and the repository has not been committed or pushed.

## Files

| File | Purpose |
| --- | --- |
| `supabase/migrations/20261208000900_android_update_policy.sql` | Policy table, admin-only RLS, disabled Android seed row |
| `supabase/functions/android-version-check/index.ts` | Public HTTP endpoint: validation, rate limit, policy lookup |
| `supabase/functions/android-version-check/policy.ts` | Pure validation and response builder |
| `supabase/functions/android-version-check/policy_test.ts` | Node tests for validation and response shape |
| `supabase/config.toml` | Declares `verify_jwt = false` for the public function |
| `shared/src/commonMain/kotlin/com/revibe/update/RemoteUpdatePolicy.kt` | Response model and manifest merge rules |
| `shared/src/androidMain/kotlin/com/revibe/update/AndroidUpdates.kt` | Calls the endpoint and falls back to GitHub |
| `shared/src/desktopTest/kotlin/com/revibe/update/RemoteUpdatePolicyTest.kt` | Merge-rule tests |
| `docs/AUTOMATIC_UPDATES.md` | Links here from the release-manifest documentation |

## Request contract

```http
POST https://gvwcgewdyflumqbajwvm.supabase.co/functions/v1/android-version-check
Content-Type: application/json

{ "platform": "android", "versionName": "1.7.2", "versionCode": 10702 }
```

`GET` with `?platform=android&versionName=1.7.2&versionCode=10702` is equivalent
and useful for a manual curl.

- No `Authorization` header, API key, account, email or device identifier is
  required or read. Guests and signed-in users receive the same answer.
- `platform` must be `android` or `windows`.
- `versionName` must look like `1.7.2`, optionally with `v`, a prerelease suffix
  or a build suffix; it is capped at 40 characters.
- `versionCode` must be an integer between 1 and 2,000,000,000. Booleans,
  fractions, negatives and missing values are rejected.
- Body limit is 4 KiB.
- Invalid input returns `400` with
  `{ "error": "invalid_request", "fields": [...] }`; it never throws or returns a
  stack trace.

## Response contract

The shape is stable; the same keys always exist.

```json
{
  "updateRequired": true,
  "policyEnabled": true,
  "minimumSupportedVersion": "1.7.3",
  "minimumSupportedVersionCode": 10703,
  "latestVersion": "1.7.4",
  "latestVersionCode": 10704,
  "downloadUrl": "https://github.com/thedutchman33/revibe/releases/download/v1.7.4/Revibe-1.7.4.apk",
  "releaseNotes": "Critical fixes and stability improvements.",
  "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
  "checkedAt": "2026-12-08T00:00:00.000Z"
}
```

`updateRequired` is true only when the row is enabled, the minimum is above zero
and the reported code is below it. A disabled row still returns the configured
values with `policyEnabled: false`; clients treat that as advisory. Responses are
sent with `Cache-Control: no-store` because the answer depends on the reported
`versionCode`; a policy change applies on the next check.

## Policy storage and authorization

`public.app_update_policy` holds one row per platform:

| Column | Meaning |
| --- | --- |
| `platform` | `android` or `windows`, primary key |
| `enabled` | Hard switch; false makes the policy advisory only |
| `minimum_supported_version_code` | `versionCode` that must be installed (10703 = 1.7.3) |
| `minimum_supported_version_name` | Display name of that version |
| `latest_version_code` / `latest_version_name` | Latest release, optional |
| `download_url` | HTTPS APK URL, optional |
| `sha256` | 64 lowercase hex characters, optional |
| `release_notes` | Shown on the update screen |
| `updated_at` / `updated_by` | Audit fields |

- RLS is enabled. `anon` and `authenticated` are revoked, then
  `authenticated` is granted `select/insert/update` through policies that call
  `public.is_admin()`. Only administrators can read or change the row.
- The Edge Function uses the service-role key from its own environment. That key
  is never returned, logged or shipped in the APK.
- The migration seeds Android with `enabled = false`, so applying it cannot
  block anyone. An administrator enables it when 1.7.3 is actually downloadable.
- Changing the policy needs no APK and no deployment: update the row (dashboard,
  SQL editor or an authenticated admin session). The next check uses it.

## Deployment steps (executed 2026-12-08)

The project has no migration ledger; migrations are applied explicitly and
verified afterwards. The steps below were run once for Supabase project
`gvwcgewdyflumqbajwvm`, and the policy row is now enabled (see *Current state*).

```bash
# 1. Apply the table and seed row.
npx --yes supabase@latest db query --remote=gvwcgewdyflumqbajwvm --yes \
  --file supabase/migrations/20261208000900_android_update_policy.sql

# 2. Deploy the public function (no JWT, because guests must reach it).
npx --yes supabase@latest functions deploy android-version-check \
  --project-ref gvwcgewdyflumqbajwvm --no-verify-jwt

# 3. Check the disabled seed row is safe.
curl -sS -X POST \
  "https://gvwcgewdyflumqbajwvm.supabase.co/functions/v1/android-version-check" \
  -H 'Content-Type: application/json' \
  -d '{"platform":"android","versionName":"1.7.2","versionCode":10702}'
# Expect updateRequired:false, policyEnabled:false, minimumSupportedVersionCode:10703
```

Enable enforcement only after 1.7.3 is published and its URL/hash are in the
release manifest:

```sql
update public.app_update_policy set
  enabled = true,
  minimum_supported_version_code = 10703,
  minimum_supported_version_name = '1.7.3',
  latest_version_code = 10703,
  latest_version_name = '1.7.3',
  download_url = 'https://github.com/thedutchman33/revibe/releases/download/v1.7.3/Revibe-1.7.3.apk',
  sha256 = '<APK SHA-256 from the release SHA256SUMS.txt>',
  release_notes = '<release notes>'
where platform = 'android';
```

Roll back by setting `enabled = false`; the client then stops forcing, while the
GitHub manifest's `minimumVersionCode` still applies until it is lowered.

## Client behavior (1.7.3+)

1. The client calls the endpoint with `platform`, its `versionName` and its
   installed `versionCode`. Debug builds report no code and skip the call.
2. It fetches the static GitHub release manifest as before.
3. It merges both: the effective minimum is the **larger** of
   `minimumVersionCode` from the manifest and the enabled server minimum. A lower
   or malformed server value can never unlock an install that release metadata
   already blocks, and vice versa.
4. A server-provided release replaces the GitHub asset only when it is at least
   as new and both its HTTPS `.apk` URL and 64-hex SHA-256 are valid. Otherwise
   GitHub stays authoritative.
5. If either source fails, the other keeps the check working. The cached policy
   (highest minimum seen) is still restored at startup, so a failed or malformed
   response cannot unlock the app.
6. Below the minimum the full-screen gate shows the required version, release
   notes, `Update now`, download/verify/install progress and errors, and no
   dismiss action. Back is ignored. The installer uses the existing GitHub APK
   download, SHA-256 check and Android package installer; data is preserved.
7. At or above the minimum the app opens normally and the existing optional
   update button remains. Future releases stay optional until the policy changes.
8. FCM token registration runs in `RevibeApplication` and `onResume`, outside
   the gated composition, so the gate does not stop notification registration or
   delivery.

## Offline and failure behavior

| Situation | What happens |
| --- | --- |
| Device offline | No request. The cached minimum still gates a known-unsupported install. A newly raised minimum cannot reach the device until it reconnects. |
| Supabase unavailable or slow | The 8-second policy call fails silently; the GitHub manifest and cached policy decide. |
| GitHub unavailable | The policy row can still supply the minimum, latest release and APK URL/hash. If it lacks them, the gate stays visible with a working recheck and an explicit error. |
| Version-check timeout | Treated as unavailable; no unlock, no crash. |
| APK download fails | Error text appears on the gate; the gate remains and the user can retry. |
| User cancels installation | On resume the app re-reads the installed `versionCode`; if still below the minimum, the gate remains. |
| Successful install | The higher `versionCode` clears the gate and the cached mandatory entry. |
| Permanently offline | Cannot be forced to update. The gate applies only once policy metadata has been cached or fetched. |

## Old-client compatibility (1.7.2 and older)

This was checked against the actual published `Revibe-1.7.2.apk`, not a
recompiled copy:

- Its dex files contain the GitHub endpoint
  `https://api.github.com/repos/thedutchman33/revibe/releases/latest` and no
  `version-check` path at all.
- Its update dialog is `UpdateAvailableDialog(version, notes, mandatory, busy,
  onInstall, onLater)`, and that release's `AndroidUpdateManifestClient`
  hard-codes `mandatory = false`. The prompt is dismissible.
- It does contain the Supabase URL, but only for auth/sync REST calls; there is no
  remote-config fetch and no server response that it interprets as "block the
  app". Playback and the local library keep working when those calls fail.

**Consequence:** the new Edge Function cannot make an already-installed 1.7.2 or
older client call it, and cannot force one to update. The only reachable
behaviour for those builds is the dismissible "Update available" dialog that
appears once a newer GitHub release exists. Enforcement begins with 1.7.3.

The closest viable alternative was rejected: refusing sync/auth requests below a
minimum would break account features but leave playback working, and those
clients show a generic error rather than an update screen. It would harm
production users without achieving the goal.

## Security review

- Public endpoint accepts no credentials; it reads only the columns returned in
  the response. Service-role credentials stay in server environment variables.
- Inputs are validated and bounded; malformed bodies cannot raise unhandled
  errors. Body size is capped before parsing.
- Fixed-window rate limit of 60 requests per minute per hashed client address.
  It is per edge instance and best-effort; the endpoint is read-only and cheap.
- No device ID, account ID or raw IP is stored or returned. Logs contain only
  failure summaries.
- Existing RLS policies and grants are untouched; the new table is admin-only
  and the migration grants nothing to `anon`.
- The migration grants `select` on the table to `service_role` explicitly. This
  project gives new tables no `service_role` privileges by default, and without
  that line PostgREST rejects the function's lookup and every check answers 503.
- APK integrity still uses the release SHA-256 (both streaming and on-disk) and
  Android's package-signature check; the server SHA is validated before use.
- The endpoint never returns release-manifest Windows fields, credentials or
  database errors.

## Current state (2026-12-08)

- Migration applied; `public.app_update_policy` exists with RLS on, `anon`
  denied, and `service_role` granted only `select`.
- `android-version-check` is deployed with `--no-verify-jwt`.
- The published release is **1.8.0** (versionCode 10800), not 1.7.3: the release
  workflow auto-increments the minor version for `feat:` commits, so the two
  feature commits since v1.7.2 produced 1.8.0. The gate ships in that build.
- Policy row: `enabled = true`, minimum 10703 / `1.7.3`, latest 10800 / `1.8.0`,
  APK URL and SHA-256 `ee2aa4fb…` taken from the release's `SHA256SUMS.txt`.
- Live checks: versionCode 10702 answers `updateRequired: true`; 10703 and
  10800 answer `false`. The released 1.8.0 APK installs over 1.7.3 and opens
  straight to Home.

## Tests run

- `node --test supabase/functions/android-version-check/policy_test.ts` — 7
  tests pass: guest request parsing, version-name variants, malformed input
  matrix, required/allowed thresholds, disabled policy, missing row shape, GET
  mapping.
- `./gradlew :shared:desktopTest --tests "com.revibe.update.*"` — passes,
  including 8 new merge tests and the existing 29 update-service tests.
- `./gradlew :androidApp:compileDebugKotlin` — passes after the client wiring.
- Full suites on 2026-12-08: `:shared:desktopTest` 285 tests / 0 failures / 4
  live-service skips, `:androidApp:testDebugUnitTest`, `assembleDebug`,
  `assembleRelease` (with `lintVitalRelease`) and `:desktopApp:compileKotlinDesktop`
  all pass.
- Hosted endpoint, verified with curl and no credentials: valid guest requests
  answer 200; 10702 answers `updateRequired: true` while 10703 and 10800 answer
  `false`; bad input answers 400, `DELETE` answers 405, a >4 KiB body answers
  413, and `platform: windows` returns the stable shape with nulls.
- Release `v1.8.0` published: the APK is `versionCode` 10800 signed with the
  existing release certificate, its SHA-256 matches `SHA256SUMS.txt` and the
  manifest's `androidSha256`, and `minimumVersionCode` is still 10703.
- Device (Realme RMX3660, Android 16): the released 1.8.0 APK installs over
  1.7.3 with data preserved and opens to Home both before and after the policy
  was enabled.
- Earlier gate checks still stand: a test build carried the blocking screen
  (required versionCode 10703, Back ignored, gate restored after force-stop).

Not run: the real 1.7.2 install on the test device (Android refuses a version
code downgrade, and clearing it would wipe the account's local library), so the
dismissible 1.7.2 dialog is documented from its shipped dex rather than from a
new device run. A gate screenshot on the released build would need the minimum
raised above 10800, which caches permanently on the device until a newer release
exists, so it was deliberately not done on production.
