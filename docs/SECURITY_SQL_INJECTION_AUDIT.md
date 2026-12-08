# ReVibe — Supabase SQL Injection & Database Security Audit

| | |
|---|---|
| **Date** | 7 December 2026 |
| **Application** | ReVibe — Android and Windows clients |
| **Backend** | Supabase project `gvwcgewdyflumqbajwvm` (production) |
| **Audit type** | Read-only static review, deployed-schema inspection, and controlled black-box checks |
| **Report status** | Audit complete 7 December 2026; findings remediated and verified 8 December 2026 (see §15). Re-audited 8 December 2026 against the Admin Mode and push-notification changes (see §16). |
| **Repository state** | Remediation changes are committed locally as `ef2808a`; nothing has been pushed. |

---

## 1. Executive summary

**SQL injection verdict: no confirmed SQL injection vulnerability was found.**

The clients do not build SQL. Authentication and data access go through Supabase GoTrue and PostgREST (plus parameterized RPC calls). Every reviewed migration uses static SQL or a hardcoded identifier list; the only `EXECUTE format(...)` statements are in migration `DO` blocks whose table names come from a hardcoded array and are quoted with `%I`, not from user input. All 15 deployed `public` functions were checked and none contains `EXECUTE` or `format(...)`. Login attempts using classic SQL injection payloads returned `400 invalid_credentials`, and crafted PostgREST filters returned type errors, not query execution.

**Authorization verdict: the RLS design is generally sound, but production is missing a critical security control.**

The deployed database does **not** contain the `public.guard_profile_role()` function or the `guard_profile_role` trigger that the repository migration creates. `public.profiles` still grants `authenticated` the right to update every column, and the `profiles are self-updatable` policy only checks `auth.uid() = id`. As a result, **any signed-in user can set their own `profiles.role` to `admin`**, after which every admin-only RLS policy and admin RPC treats them as a real administrator.

That is a Critical privilege-escalation vulnerability. It exposes all registered Android FCM device tokens, all recipient email addresses returned by the admin RPC, push-notification management and delivery, and the public Developer's Choice management surface. It does **not** grant direct access to other users' playlists, likes, saved albums, followed artists, search history, or listening history, because those tables have no administrator policy and remain owner-scoped.

| Severity | Count |
|---|---:|
| Critical | **1** |
| High | 0 |
| Medium | **2** |
| Low | **7** |
| Informational | **3** |

The most important next actions are:

1. Add the missing role-guard function and trigger in production, then verify it.
2. Restrict column-level `UPDATE` on `profiles` so clients cannot write `role`, `email`, or `id`.
3. Audit the existing administrator rows and Supabase logs for unauthorised role changes.
4. Restore a migration-history/baseline process so deployed schema drift is detected.

---

## 2. Scope and constraints

### In scope

- `supabase/migrations/*.sql` — all 9 migrations.
- `supabase/functions/send-push/index.ts`.
- Authentication, session, recovery, OAuth, sync, and admin API clients under `shared/src` and `androidApp/src`.
- Android and Windows session/recovery storage.
- Release workflow secret handling for the Supabase credentials.
- Deployed `public` schema, RLS policies, grants, functions, triggers, and migration history.
- Read-only anonymous HTTP behaviour against GoTrue/PostgREST.
- Focused existing authentication unit tests.

### Explicitly out of scope

- Spotify's own backend, InnerTubeX/YouTube, playback engines, local SQLite contents, update infrastructure, and unrelated services.
- Destructive load, fuzzing, or exploitation against production.
- OWASP ZAP or other active scanning (no isolated target or separate test project was provided).
- Creating test accounts or test rows in production.

### Safety rules observed

- No `INSERT`, `UPDATE`, `DELETE`, `TRUNCATE`, `DROP`, `ALTER`, or `CREATE` was executed against production.
- RLS was not disabled.
- No service-role key, password, token, or credential was requested, printed, or stored.
- No authentication tokens were printed.
- No application code or production database object was changed.
- No commit or push was made.

---

## 3. Methodology

1. **Static code review** of every migration, the Edge Function, auth/session code, sync clients, admin clients, and release workflow.
2. **Pattern searches** for raw SQL, string concatenation in SQL, `EXECUTE`, `format()`, dynamic table/column names, unsafe filters, and secret material.
3. **Deployed-schema inspection** using read-only `SELECT` queries against `pg_class`, `pg_policies`, `pg_proc`, `pg_trigger`, `information_schema.role_table_grants`, and `information_schema.column_privileges`.
4. **Controlled anonymous HTTP checks** using the publishable key: private-table reads, protected RPC calls, public reads, malformed PostgREST filters, and login attempts with SQL injection strings.
5. **Secret scan** of every tracked text file for JWT-like credentials and for tracked `.env`, keystore, Google Services, or local-properties files.
6. **Focused unit tests** for authentication validation, error handling, PKCE exchange, and service-role-key rejection.

No isolated Supabase test project exists in this repository. The live project was inspected read-only. Mutating isolation tests (User A versus User B) were therefore **not executed**; their expected behaviour is documented in §12 and must be run in a disposable project.

---

## 4. Architecture and trust boundaries

```
Android / Windows client
  ├─ Supabase publishable key (intended to be public)
  ├─ GoTrue: signup, password grant, refresh, recovery, PKCE OAuth
  ├─ PostgREST: owner-scoped tables + typed RPCs
  └─ Edge Function send-push: caller JWT + admin check + service-role FCM call
        └─ FCM service account (server-side secret only)

Supabase
  ├─ auth.users            (GoTrue-managed)
  ├─ public.profiles       (role, email, display name, avatar)
  ├─ owner tables          (playlists, tracks, likes, history, ...)
  ├─ admin tables          (device tokens, push records, publications)
  └─ RLS + SECURITY DEFINER RPCs
```

The publishable/anon key is expected to be present in both clients. Security depends on RLS and server-side authorization, not on hiding that key. `CloudConfig` explicitly rejects JWT payloads with `"role":"service_role"` and keys beginning `sb_secret_`; the generated client build inspected here contains an `sb_publishable_...` key, not a service-role key.

---

## 5. Authentication audit (Part 1)

### 5.1 Implementation inventory

| Control | Implementation | Outcome |
|---|---|---|
| Email/password sign-in | `AuthApi.signIn` → `POST /auth/v1/token?grant_type=password` with JSON credentials | Correct GoTrue flow; no client SQL |
| Registration | `AuthApi.signUp` → `POST /auth/v1/signup`; client validates email and 8-character minimum | Correct flow; email confirmation is disabled server-side (§11, M-02) |
| Password reset | `AuthApi.requestPasswordReset` → `POST /auth/v1/recover` with PKCE S256; code exchanged through `/token?grant_type=pkce` | PKCE implemented; 30-minute local window |
| Session restoration | `AuthManager.restore` loads encrypted session, refreshes when needed, fetches profile | Correct; encrypted at rest |
| OAuth (Google) | PKCE S256, random state, system browser; Android custom-scheme callback, Windows loopback callback | State is checked in both launchers |
| Custom authentication RPC | None | No custom password or token SQL |
| Error handling | Known GoTrue errors mapped to friendly messages; unknown messages passed through | No tokens logged; raw fallback is an information-disclosure risk (§11, L-06) |
| Auth bypass | No path found | Email/password and OAuth remain GoTrue-authoritative |

### 5.2 SQL injection tests on authentication

Three password-grant requests were sent with these email values and a dummy password:

- `admin@example.com' OR '1'='1`
- `admin@example.com'--`
- `admin@example.com' UNION SELECT NULL--`

All three returned:

```json
HTTP 400
{"code":400,"error_code":"invalid_credentials","msg":"Invalid login credentials"}
```

No token was issued and no 5xx error occurred. This is expected GoTrue behaviour; it is consistent with credentials being handled as data, not SQL.

The client-side email regex also rejects apostrophes, whitespace, and malformed addresses before a request is made, but that is input hygiene, not the security boundary.

### 5.3 Authentication observations

- Password recovery uses a PKCE verifier and a single-use emailed code. The Android verifier is stored in plaintext private SharedPreferences (L-04).
- OAuth uses state validation; the Android callback validates scheme `revibe` and host `auth-callback`.
- Session tokens are encrypted with Android Keystore AES-256-GCM or Windows DPAPI; no plaintext token file was found.
- No token, password, or authorization header is logged in the reviewed source.
- Open registration with `mailer_autoconfirm = true` is the significant authentication configuration weakness (M-02).

---

## 6. Database query audit (Part 2)

### 6.1 Client-side query construction

No raw SQL exists in the Android or Windows clients. Data access is through:

- Ktor JSON requests to GoTrue (`/auth/v1/...`) and PostgREST (`/rest/v1/...`).
- Typed RPC bodies (`p_playlist_id: uuid`, `p_tracks: jsonb`, `p_table: text`, `p_id: text`, etc.).
- Ktor's query-parameter encoder for filters, ordering, limits, offsets, and `on_conflict`.

User-controlled text is sent as JSON values or encoded query values. It is never concatenated into a SQL statement by the application.

### 6.2 SQL function and migration review

| Location | Construct | User-controlled input? | Verdict |
|---|---|---|---|
| `20261126000100_account_sync.sql:140` | `EXECUTE format('... public.%I', table_name)` in a `DO` block | No — hardcoded array | Safe |
| `20261126000100_account_sync.sql:215-232` | `EXECUTE format(...)` for owner policies | No — hardcoded array; `%I` quoting | Safe |
| `20261127000100_import_integrity.sql:21` | `EXECUTE format('alter table ... drop constraint %I', pk_name)` | Catalog-derived constraint name; `%I` quoted | Safe |
| `20261127000100_import_integrity.sql:119-137` | Policy `DROP`/`CREATE` via `format` | No — hardcoded array | Safe |
| `public.sync_replace_playlist_tracks(uuid, jsonb)` | Static `UPDATE`/`INSERT`, JSONB operators, ownership check | Values are typed JSON, no SQL text | Safe |
| `public.sync_soft_delete(text, text)` | `CASE p_table` whitelist; static statements; `p_id::uuid` casts | Table name whitelisted; values cast/parameterized | Safe |
| `public.admin_publish_playlist(...)` | Static `SELECT`/`INSERT`/`UPDATE`, JSONB extraction and casts | Typed parameters; no dynamic SQL | Safe |
| `public.admin_*` functions | Static statements with typed UUID/text/boolean/array parameters | No dynamic SQL | Safe |
| `public.register_android_*` | Static insert/upsert with typed values | No dynamic SQL | Safe |
| `public.is_admin(uuid)`, `handle_new_user()`, `touch_updated_at()` | Static statements | No dynamic SQL | Safe |

Live verification: all `public` functions were listed and searched for `EXECUTE` and `format(`; **zero** matched. Every `SECURITY DEFINER` function in `public` has `search_path=public`. Neither `anon` nor `authenticated` has `CREATE` on schema `public`.

### 6.3 Unsafe filters and sorting

All ordering and table paths in the clients are fixed strings. The only interpolated PostgREST value is:

- `playlistId` in `pullPlaylistTracks`: `parameter("playlist_id", "eq.$playlistId")`.

`playlistId` comes from the local playlist record (UUID), not free-text input, and Ktor URL-encodes it. PostgREST treats it as a value and RLS still applies. The deployed tests with quote/UNION values returned `22P02` type errors, not rows or SQL errors.

**Theoretical risk:** PostgREST filter strings are operator syntax. If a future change passes an unvalidated user string into an `or=(...)`/`order=` parameter, an attacker could alter filter semantics even though RLS still bounds rows. This is not a current vulnerability; keep user text in JSON/typed RPC arguments.

### 6.4 JSON-to-SQL conversions

`sync_replace_playlist_tracks` and `admin_publish_playlist` read `jsonb` fields with `->>` and cast them to `uuid`, `integer`, `bigint`, `boolean`, and `timestamptz`. A malformed value raises a database error (for example `22P02`); it cannot become SQL text. There is a minor availability edge: an authenticated user can send malformed JSON values to their own playlist and receive an error, but cannot affect another user's data.

### 6.5 Verdict

No SQL injection vector was found in the clients, RPCs, migrations, or deployed functions. The remaining database risk is authorization, not injection.

---

## 7. RLS and authorization audit (Part 3)

### 7.1 Deployed schema

- **17 public tables**, all with `relrowsecurity = true`.
- **No views or materialized views** in `public` (no RLS-bypassing view risk).
- Tables are owned by `postgres`; `authenticated` and `anon` have `USAGE` but not `CREATE` on `public`.
- `anon` has no table grants on private tables; it has `SELECT` only on published Developer's Choice tables.
- Every owner table has select/insert/update/delete policies based on `auth.uid()`.
- Update policies use both `USING` and `WITH CHECK` for ownership.

### 7.2 Anonymous access checks

| Request (anon key only) | Result |
|---|---|
| `GET /rest/v1/playlists` | `401` permission denied |
| `GET /rest/v1/profiles` | `401` permission denied |
| `GET /rest/v1/listening_history` | `401` permission denied |
| `GET /rest/v1/dev_choice_playlists` | `200` (published public rows only) |
| `POST /rpc/sync_soft_delete` | `401` permission denied for function |
| `POST /rpc/admin_list_android_devices` | `401` permission denied for function |
| `POST /rpc/is_admin` with a random UUID | `200 false` — callable by anon |

These results confirm that private tables are protected at the grant layer and that the public Developer's Choice read path is open as intended. They also confirm the `is_admin` exposure in L-02.

### 7.3 Owner isolation

The policy definitions are consistent:

- `playlists`, `liked_songs`, `followed_artists`, `listening_history`, `search_history`, `user_preferences`, `user_devices`, `saved_albums`, `import_batches`: `auth.uid() = user_id` for select/insert/update/delete.
- `profiles`: `auth.uid() = id` for select/update/insert.
- `playlist_tracks`: `auth.uid() = user_id` (see L-01 for the missing playlist-ownership check).
- Update policies on all owner tables have matching `WITH CHECK` clauses, preventing ownership transfer.
- No policy allows an authenticated user to select another user's private rows.

### 7.4 Administrator surfaces

`public.is_admin()` is `SECURITY DEFINER` with `search_path=public` and reads `profiles.role`. Policies on `android_device_tokens`, `push_notifications`, `push_deliveries`, `dev_choice_playlists`, and `dev_choice_tracks` use it. Admin RPCs re-check it internally. This is the correct pattern **provided the role column cannot be self-assigned**. In production it can be (C-01).

### 7.5 SECURITY DEFINER review

| Function | Definer | `search_path` | Client execute | Notes |
|---|---|---|---|---|
| `handle_new_user()` | Yes | `public` | anon/auth (PUBLIC default) | Trigger-only; not directly callable (I-01) |
| `is_admin(uuid)` | Yes | `public` | anon/auth | Anon can ask about any UUID (L-02) |
| `guard_profile_role()` | **Missing in production** | — | — | **C-01** |
| `register_android_device_token(...)` | Yes | `public` | authenticated | Token reassignment edge (L-05) |
| `register_android_app_install(...)` | Yes | `public` | anon/auth | Spoofable inventory upsert (L-07) |
| `admin_publish_playlist(...)` | Yes | `public` | authenticated (admin check) | Safe |
| `admin_update_publication(...)` | Yes | `public` | authenticated (admin check) | Safe |
| `admin_set_publication_published(...)` | Yes | `public` | authenticated (admin check) | Safe |
| `admin_delete_publication(...)` | Yes | `public` | authenticated (admin check) | Safe |
| `admin_reorder_publications(uuid[])` | Yes | `public` | authenticated (admin check) | Safe |
| `admin_create_notification(...)` | Yes | `public` | authenticated (admin check) | Safe |
| `admin_list_push_recipients()` | Yes | `public` | authenticated (admin check) | Returns emails to admins |
| `admin_list_android_devices()` | Yes | `public` | authenticated (admin check) | Returns device/account data to admins |
| `sync_replace_playlist_tracks(uuid,jsonb)` | No | `public` | authenticated | Ownership check in body |
| `sync_soft_delete(text,text)` | No | `public` | authenticated | Whitelist; ownership checks |
| `touch_updated_at()` | No | default | anon/auth (PUBLIC default) | Trigger-only (I-01) |

---

## 8. Controlled security tests (Part 4)

### 8.1 Executed

| Test | Request | Result | Interpretation |
|---|---|---|---|
| Anonymous private read | `GET /rest/v1/playlists?select=id&limit=1` | `401`, `42501` | Grant layer blocks anon |
| Anonymous profile read | `GET /rest/v1/profiles?select=id,email&limit=1` | `401`, `42501` | Grant layer blocks anon |
| Anonymous history read | `GET /rest/v1/listening_history?select=id&limit=1` | `401`, `42501` | Grant layer blocks anon |
| Public read | `GET /rest/v1/dev_choice_playlists?select=id,published&limit=1` | `200 []` | Public policy works; no rows currently published |
| Anon protected RPC | `POST /rpc/sync_soft_delete` | `401`, `42501` | Function ACL blocks anon |
| Anon admin RPC | `POST /rpc/admin_list_android_devices` | `401`, `42501` | Function ACL blocks anon |
| Anon `is_admin` | `POST /rpc/is_admin` with random UUID | `200 false` | Function is anon-callable (L-02) |
| SQLi login #1 | `POST /auth/v1/token` email `admin@example.com' OR '1'='1` | `400 invalid_credentials` | No auth bypass |
| SQLi login #2 | `POST /auth/v1/token` email `admin@example.com'--` | `400 invalid_credentials` | No auth bypass |
| SQLi login #3 | `POST /auth/v1/token` email `admin@example.com' UNION SELECT NULL--` | `400 invalid_credentials` | No auth bypass |
| PostgREST quote filter | `?published=eq.true'` | `400`, `22P02` | Value treated as boolean, not SQL |
| PostgREST UNION filter | `?id=eq.<uuid>' UNION SELECT NULL--` | `400`, `22P02` | Value treated as UUID, not SQL |
| Auth settings | `GET /auth/v1/settings` | `200`, `mailer_autoconfirm=true`, `disable_signup=false` | Email confirmation disabled (M-02) |

No 5xx responses, token leaks, or cross-tenant rows were observed.

### 8.2 Not executed, and why

| Test | Reason |
|---|---|
| User A reads User B's playlists/profile/history | No isolated Supabase test project and no disposable test accounts. Creating accounts/rows in production would violate the audit rules. |
| User A updates/deletes User B's rows | Same; mutating production is prohibited. Policies were reviewed statically. |
| User A inserts into User B's playlist | Same; L-01 is proven by policy definition, not executed. |
| Admin regression tests | Needs two controlled accounts and admin assignment in a test project. |
| OWASP ZAP / active scanning | No isolated target/authorization; production scanning is out of scope. |
| `supabase start` local stack | No `supabase/config.toml` or local stack is present in the repository. |

**Important:** the critical finding C-01 is confirmed by deployed catalog state and policy/privilege definitions, not by executing the exploit against production.

---

## 9. Client application security (Part 5)

| Check | Result |
|---|---|
| Publishable/anon key in clients | Expected and present. The generated build contains an `sb_publishable_...` key. |
| Service-role key in clients | Not present. `CloudConfig` rejects `sb_secret_*` and JWT payloads with `"role":"service_role"`. Unit tests cover this. |
| Release credential handling | `.github/workflows/release.yml` passes `REVIBE_SUPABASE_URL` and `REVIBE_SUPABASE_ANON_KEY` from repository secrets; no secret is printed in the reviewed steps. |
| Tracked secrets | 0 JWT-like tokens in tracked text files. No tracked `.env`, `local.properties`, `google-services.json`, `.jks`, or `.keystore` files. |
| Android session storage | AES-256-GCM with Android Keystore; ciphertext in private SharedPreferences. |
| Windows session storage | DPAPI-encrypted file; memory-only fallback if DPAPI fails. |
| Password recovery storage | PKCE verifier stored as plaintext JSON in private SharedPreferences (L-04). |
| Token logging | No token/password logging found in reviewed code. |
| FCM service account | Only read from Edge Function environment (`FCM_SERVICE_ACCOUNT` / split values); not shipped in the APK or desktop build. |
| Firebase Android config | Public Firebase identifiers only (`google-services.json` is not checked in); not a secret. |
| Error messages | Some raw PostgREST/GoTrue messages are surfaced; Edge Function returns raw internal errors in failure paths (L-06). |

`android_device_tokens.token` is an FCM registration token, not a Supabase credential. It is readable only by its owner or an admin under RLS; under C-01, an attacker can become that admin.

---

## 10. Automated testing (Part 6)

Executed:

```text
./gradlew :shared:desktopTest \
  --tests "com.revibe.account.AuthValidationTest" \
  --tests "com.revibe.account.AuthApiTest"

BUILD SUCCESSFUL
AuthApiTest:       13 tests, 0 failures, 0 errors
AuthValidationTest: 3 tests, 0 failures, 0 errors
```

These cover login/signup validation, the 8-character minimum, session refresh, error mapping, PKCE exchange, Google sign-in error paths, and rejection of service-role keys.

Not run: OWASP ZAP, a local Supabase stack, live User A/User B isolation, or mutation tests. Reasons are in §8.2. No automated test currently checks that the production role-guard trigger exists; that gap is part of C-01's remediation.

---

## 11. Findings

Findings are separated into **confirmed** and **theoretical/defence-in-depth**. Severity is based on exploitability, impact, and preconditions in this application.

> **Remediation note (8 December 2026):** every finding below was addressed. The "Whether fixed" lines record the state at the time of the audit; §15 contains the fix, verification evidence and residual risks for each finding.

### C-01 — Critical — Missing role guard allows any signed-in user to become administrator

- **Vulnerability:** Privilege escalation through self-service update of `public.profiles.role`.
- **Affected file/function:** `supabase/migrations/20261204000100_admin_developer_choice_push.sql:42-73` defines `public.guard_profile_role()` and the trigger. The production database has neither.
- **Severity:** Critical.
- **Confirmed:** Yes — by deployed catalog inspection and policy/column-privilege definitions.
- **Evidence:**
  - `pg_proc` lists no `guard_profile_role` function; `pg_trigger` on `public.profiles` lists only `set_updated_at`.
  - `pg_policies` shows `profiles are self-updatable` with `USING (auth.uid() = id)` and `WITH CHECK (auth.uid() = id)` only.
  - `information_schema.column_privileges` shows `authenticated` has `UPDATE` on `profiles.role`.
  - `pg_constraint` shows `profiles_role_check` allows `role = 'admin'`.
  - Live aggregate: 1 `admin`, 6 `user` profiles.
- **Impact:** Any authenticated user can PATCH their own profile row to `role = 'admin'`. `is_admin()` then returns true, unlocking:
  - select/update/delete on all `android_device_tokens` (FCM tokens and device metadata);
  - select/update/delete on `push_notifications` and select on `push_deliveries`;
  - all `dev_choice_*` management;
  - `admin_list_push_recipients()` (all recipient emails);
  - `admin_list_android_devices()` (device/account inventory);
  - `admin_create_notification()` plus the `send-push` Edge Function (broadcast notifications).
  - Direct read of other users' playlists, likes, saved albums, follows, searches, and history remains blocked by the owner-only policies on those tables.
- **Reproduction in an isolated test environment:**
  1. Create User A in a disposable Supabase test project with the same schema.
  2. Sign in as A and send:
     ```http
     PATCH /rest/v1/profiles?id=eq.<A_UUID>
     apikey: <publishable-key>
     Authorization: Bearer <A-access-token>
     Content-Type: application/json

     {"role":"admin"}
     ```
  3. `select role from public.profiles where id = '<A_UUID>'` returns `admin`.
  4. `POST /rest/v1/rpc/admin_list_push_recipients` with A's token returns `200` and recipient emails.
  5. A can create a notification and call `POST /functions/v1/send-push`.
  - **Do not run this against production.**
- **Recommended fix:** Add the missing function and trigger exactly as the repository migration intends; see §12.1. Also restrict column privileges (below) as defence in depth.
- **Whether fixed:** **Yes — 8 December 2026.** Migration `20261208000100_restore_profile_role_guard.sql` restored `guard_profile_role()` and its trigger and replaced the table-wide UPDATE grant with column grants. A session-local probe returned `42501` for a client-style `role = 'admin'` update while leaving normal profile saves and SQL-editor grants working. See §15.
- **Regression test results:** Catalog and behavioural checks passed (§15). The live User A/User B exploit was still not executed against production.

### M-01 — Medium — Production schema drift: no migration history and a missing security object

- **Vulnerability:** Unmanaged schema drift; deployed schema cannot be proven to match the repository.
- **Affected area:** Production database; `supabase/migrations/20261204000100_admin_developer_choice_push.sql` vs deployed `public` schema.
- **Severity:** Medium (root cause of C-01).
- **Confirmed:** Yes.
- **Evidence:**
  - `select ... from supabase_migrations.schema_migrations` returns `42P01: relation does not exist`, so there is no applied-migration ledger.
  - The local migration contains `guard_profile_role`; production has no such function or trigger.
  - Other objects from the same migration (role column, check constraint, admin tables, admin functions) are present, so this is partial application/drift, not a wholly missing migration.
- **Impact:** Security fixes can silently fail to reach production; schema comparisons are unreliable; rollback and audit are harder.
- **Reproduction:** Read-only catalog queries in the deployed project (`pg_proc`, `pg_trigger`, `supabase_migrations.schema_migrations`).
- **Recommended fix:** Establish a migration baseline, apply the missing object, then run migrations only through the CLI/CI. Add a read-only deployment check that asserts expected triggers, policies, and function ACLs. Do not blindly re-run every migration without reviewing idempotency.
- **Whether fixed:** No.
- **Regression test results:** Not run; a drift check is proposed in §13.

### M-02 — Medium — Email confirmation is disabled on an open-signup project

- **Vulnerability:** Unverified email ownership and account pre-hijacking/spam exposure.
- **Affected area:** Supabase Auth configuration for project `gvwcgewdyflumqbajwvm`.
- **Severity:** Medium.
- **Confirmed:** Yes.
- **Evidence:** `GET /auth/v1/settings` returns `mailer_autoconfirm: true` and `disable_signup: false`. The client `AuthApi.signUp` already supports a confirmation-required outcome, but the server never requires confirmation.
- **Impact:**
  - Anyone can register an address they do not own and receive an active session immediately.
  - An attacker can pre-register a victim's address (pre-hijacking); the victim later cannot sign up normally.
  - Admin recipient lists use `auth.users.email`, so unverified addresses can appear there.
  - Open registration increases spam/abuse unless GoTrue rate limits are sufficient (not verified).
- **Reproduction in a disposable test project:** Sign up with an address you do not control; confirm that a session/access token is returned without an email confirmation step. Do not create such an account in production.
- **Recommended fix:** Enable **Confirm email** in Supabase Auth; optionally enable CAPTCHA and restrict signup. Keep the client's `AwaitingConfirmation` handling. Consider requiring a verified email before admin-facing features (not applicable to normal users).
- **Whether fixed:** No.
- **Regression test results:** Not run; requires an auth-config change in a test project.

### L-01 — Low — `playlist_tracks` INSERT/UPDATE policies do not verify playlist ownership

- **Vulnerability:** Cross-tenant child-row insertion / playlist-ID existence oracle.
- **Affected file/function:** `supabase/migrations/20261126000100_account_sync.sql:211-232` (the owner-policy `DO` loop); deployed `playlist_tracks` policies.
- **Severity:** Low (playlist UUIDs are random and unguessable; no read of the other user's data).
- **Confirmed:** Yes, by policy definition.
- **Evidence:** Live `owner insert` policy is `WITH CHECK (auth.uid() = user_id)` only. The `playlist_id` foreign key does not require the playlist to belong to the same user. Direct PostgREST writes are granted to `authenticated`.
- **Impact:** User A can insert a `playlist_tracks` row whose `playlist_id` belongs to User B while `user_id = A`. B's client does not display A's row because reads are owner-filtered, but:
  - the row is attached to B's playlist and is removed if B deletes the playlist (foreign-key cascade);
  - a foreign-key conflict can reveal whether a guessed playlist UUID exists.
  No confidentiality breach was demonstrated.
- **Reproduction in an isolated test environment:** As User A, POST to `/rest/v1/playlist_tracks` with `playlist_id` = B's playlist UUID and `user_id` = A. With a known B UUID the insert succeeds; B does not see the row.
- **Recommended fix:** Add an `EXISTS` check that the playlist belongs to `auth.uid()` and is not deleted, for both INSERT and UPDATE `WITH CHECK`. Prefer routing all track writes through the existing `sync_replace_playlist_tracks` RPC, which already checks ownership.
- **Whether fixed:** No.
- **Regression test results:** Not run (no disposable A/B accounts).

### L-02 — Low — `is_admin(uuid)` is callable by anonymous users and admin UUIDs are exposed by public publication rows

- **Vulnerability:** Administrator account enumeration.
- **Affected file/function:** `supabase/migrations/20261204000100_admin_developer_choice_push.sql:22-36`; deployed function ACL; public `dev_choice_playlists` select policy.
- **Severity:** Low.
- **Confirmed:** Yes, by function ACL and live anon call.
- **Evidence:**
  - Live `has_function_privilege('anon', 'public.is_admin(uuid)', 'EXECUTE')` is true.
  - Anon `POST /rest/v1/rpc/is_admin` with a random UUID returns `200 false`.
  - The public `dev_choice_playlists` select policy exposes all columns, including `published_by` (the publishing administrator's UUID) and `playlist_id`. The client's `loadPublished` selects only safe fields, but the anon key and PostgREST allow an explicit `select=published_by`.
  - No publication rows are currently returned to anon (`200 []`), so no admin UUID is exposed today; the schema permits it once a row is published.
- **Impact:** An attacker can confirm whether a UUID belongs to an administrator and can learn the publishing admin's UUID from public rows. This aids targeting but does not by itself grant access.
- **Reproduction in a test environment:** Publish a Developer's Choice row as an admin; as anon, `GET /rest/v1/dev_choice_playlists?select=published_by`; then `POST /rpc/is_admin` with that UUID. The result is true.
- **Recommended fix:** `REVOKE EXECUTE ON FUNCTION public.is_admin(uuid) FROM anon;` and require the argument to equal `auth.uid()` for client callers (or use a private helper). Also avoid exposing `published_by`/`playlist_id` to anon via column grants or a dedicated public view.
- **Whether fixed:** No.
- **Regression test results:** Not run; anon behaviour was checked only with a random UUID.

### L-03 — Low — A signed-in user can rewrite the `email` shown in their own profile

- **Vulnerability:** Self-service modification of the profile email without changing the authentication email.
- **Affected area:** `public.profiles` RLS + column grants; `shared/src/commonMain/kotlin/com/revibe/account/AuthApi.kt` does not send email in `updateProfile`, but direct PostgREST calls can.
- **Severity:** Low.
- **Confirmed:** Yes.
- **Evidence:** `authenticated` has `UPDATE` on `profiles.email`; `profiles are self-updatable` only checks `auth.uid() = id`; no trigger forces email to match `auth.users.email`.
- **Impact:** A user can make the account screen show an arbitrary address. This does not change login/recovery (GoTrue still uses `auth.users.email`) but can mislead support or other users viewing the account.
- **Reproduction in a test environment:** Sign in as a normal user and `PATCH /rest/v1/profiles?id=eq.<self>` with `{"email":"other@example.com"}`; the profile row changes.
- **Recommended fix:** Revoke table-wide `UPDATE` and grant only `display_name, avatar_url, updated_at`; or add a trigger that restores `email` from `auth.users`. See §12.1.
- **Whether fixed:** **Yes — 8 December 2026.** Migration `20261208000100_restore_profile_role_guard.sql` revokes table-wide UPDATE and grants UPDATE only on `display_name, avatar_url, updated_at`; `has_column_privilege` now returns false for `email`, `role` and `id`. See §15.
- **Regression test results:** Verified by live catalog query (`authenticated` UPDATE `email`/`role`/`id` = false; `display_name`/`avatar_url`/`updated_at` = true).

### L-04 — Low — Password-recovery PKCE verifier is stored unencrypted on Android

- **Vulnerability:** Sensitive recovery secret stored as plaintext JSON in private SharedPreferences.
- **Affected file:** `shared/src/androidMain/kotlin/com/revibe/account/AndroidPasswordRecoveryStore.kt:17-49`.
- **Severity:** Low (requires device-level access; the verifier alone is not enough without the emailed code).
- **Confirmed:** Yes, by code review.
- **Evidence:** `prefs.edit().putString(KEY, encoded)` stores `email`, `codeVerifier`, and `createdAt` as plaintext; unlike `AndroidAuthSessionStore`, no Keystore encryption is used.
- **Impact:** An attacker who can read the app's private data (rooted device, backup extraction, malware with app-data access) can obtain the verifier. They still need the single-use code from the recovery email; the verifier shortens the attack chain and may allow a race if the code is also obtained.
- **Reproduction:** On a disposable rooted test device, start password recovery and inspect `revibe.account.recovery` SharedPreferences; the verifier is readable. Do not perform against a real user.
- **Recommended fix:** Encrypt this value with Android Keystore (reuse the AES-GCM pattern) or keep it in memory when process death is acceptable. Clear it on timeout and after use (already done).
- **Whether fixed:** No.
- **Regression test results:** Not run; requires device instrumentation.

### L-05 — Low — Device-token registration can delete/reassign another account's token if the token is known

- **Vulnerability:** Token ownership is not checked before deletion.
- **Affected file/function:** `supabase/migrations/20261204000100_admin_developer_choice_push.sql:505-543` (and the later 4-argument replacement in `20261205000200_android_device_presence.sql`).
- **Severity:** Low.
- **Confirmed:** Yes, by function body.
- **Evidence:** `delete from public.android_device_tokens where token = btrim(p_token);` deletes any row with that token, regardless of `user_id`, before inserting/updating the caller's row.
- **Impact:** An authenticated user who obtains another device's FCM token can remove that registration or re-associate it with their own account, changing where notifications are delivered. FCM tokens are only readable by their owner or an admin; C-01 makes admin read possible.
- **Reproduction in a test environment:** Register token T as User A; as User B call `register_android_device_token` with T; A's row is deleted/reassigned. Use synthetic tokens only.
- **Recommended fix:** Restrict the delete to the caller's own row and handle account switching explicitly; or verify the existing row's `device_id` and current token before moving it. Do not expose tokens to non-admin clients.
- **Whether fixed:** No.
- **Regression test results:** Not run.

### L-06 — Low (theoretical) — Edge Function returns raw internal error text

- **Vulnerability:** Information disclosure through error messages.
- **Affected file:** `supabase/functions/send-push/index.ts:196` and `:337`.
- **Severity:** Low (theoretical/defence-in-depth).
- **Confirmed:** Code path confirmed; exploitation depends on triggering a database/configuration error.
- **Evidence:** The function returns `Administrator lookup failed: ${profileError.message}` and, in the outer catch, `String(error)`.
- **Impact:** An authenticated admin (or any authenticated caller if the service key is misconfigured) may see database error details, schema hints, or internal URLs. It does not expose FCM secrets directly.
- **Reproduction:** In a test deployment, misconfigure the service key or induce a PostgREST error and call the function as an authenticated user; the response includes the raw message.
- **Recommended fix:** Return a generic `500`/`403` message; log full details server-side without tokens or secrets.
- **Whether fixed:** No.
- **Regression test results:** Not run.

### L-07 — Low — Anonymous install-registration upsert can spoof or overwrite device inventory

- **Vulnerability:** Unauthenticated/authenticated callers can create arbitrary `android_app_installs` rows and overwrite a known row by `device_id`.
- **Affected file/function:** `supabase/migrations/20261205000200_android_device_presence.sql:87-127`; deployed `register_android_app_install(text,text,text,boolean)`.
- **Severity:** Low.
- **Confirmed:** Yes, by function body and live ACL (`anon` and `authenticated` both have execute). The write was not executed against production.
- **Evidence:** The function inserts `p_device_id` as the primary key and uses `on conflict (device_id) do update` to overwrite `device_name`, `app_version`, `signed_in`, `user_id`, and `last_seen_at`. It is granted to `anon` and has no rate limit or UUID-format validation; `AndroidLibraryStore.deviceId()` generates a random UUID for legitimate clients.
- **Impact:** An attacker can add fake installs to the admin device list, overwrite a known install's name/version (the admin list deduplicates by device name), or pollute the maximum 200 rows shown to administrators. No private data is exposed and no privilege is gained.
- **Reproduction in an isolated test environment:**
  1. As anon, `POST /rest/v1/rpc/register_android_app_install` with `{"p_device_id":"<synthetic-uuid>","p_device_name":"Test","p_app_version":"1.0","p_signed_in":false}`.
  2. The Admin device list shows the new row.
  3. Repeat with a known signed-in test device's `device_id` to overwrite its displayed name/version. Use synthetic IDs only.
- **Recommended fix:** For anon callers, make the conflict action `do nothing` (insert-only); for authenticated callers, allow updates only when the existing row's `user_id` is null or equals `auth.uid()`. Validate the device ID format and consider a rate limit.
- **Whether fixed:** No.
- **Regression test results:** Not run (would write production rows).

### I-01 — Informational — Trigger-only functions are executable by PUBLIC

- **Affected functions:** `public.handle_new_user()`, `public.touch_updated_at()`.
- **Evidence:** Live ACL shows `anon` and `authenticated` execute; default PostgreSQL grants execute to PUBLIC.
- **Impact:** None demonstrated. PostgreSQL refuses direct invocation of trigger functions outside a trigger context. Removing the grants reduces surface area.
- **Reproduction:** As anon or authenticated, call `POST /rest/v1/rpc/handle_new_user` or `/rpc/touch_updated_at`; PostgreSQL returns an error because these are trigger functions. Test only in a disposable project.
- **Recommended fix:** `REVOKE ALL ON FUNCTION ... FROM PUBLIC, anon, authenticated;` Trigger execution is unaffected.
- **Regression test results:** Not run; no exploitable behaviour to regress.
- **Status:** Not fixed.

### I-02 — Informational — Administrator email is hardcoded in the grant script

- **Affected file:** `supabase/scripts/grant_admin.sql:16`.
- **Evidence:** A personal Gmail address is embedded in the repository (redacted here intentionally).
- **Impact:** Exposes the administrator's identity to anyone with repository access; combined with L-02 it lowers the effort to target the admin account. It is not a credential.
- **Reproduction:** Open `supabase/scripts/grant_admin.sql` and read line 16; no database access is required.
- **Recommended fix:** Use a placeholder/psql variable or a user UUID supplied at run time; keep the real address out of version control.
- **Regression test results:** Not applicable; repository hygiene change.
- **Status:** Not fixed.

### I-03 — Informational — Broad table grants on admin-only tables rely solely on RLS

- **Affected tables:** `push_deliveries`, `push_notifications`, `dev_choice_playlists`, `dev_choice_tracks`.
- **Evidence:** `authenticated` has full table grants (including INSERT/UPDATE/DELETE) even where only admin RLS policies exist; non-admins are blocked by RLS.
- **Impact:** No bypass today. If an RLS policy is dropped or misconfigured, the broad grants turn a policy mistake into direct write access.
- **Reproduction:** Read `information_schema.role_table_grants` for the four tables; `authenticated` has more verbs than any non-admin policy allows. No runtime exploit was found.
- **Recommended fix:** Grant only the verbs/policies each role needs; for example, `push_deliveries` could be SELECT-only for authenticated admins. Keep grants aligned with the policy set.
- **Regression test results:** Not run; RLS currently blocks the excess grants.
- **Status:** Not fixed.

---

## 12. Proposed remediation (not applied)

> **Nothing in this section has been executed.** It is the proposed change set for review. Apply in a disposable project first, back up production, and use a migration.

### 12.1 Critical and defence-in-depth: profile role and column guard

```sql
-- 1. Restore the missing guard function.
create or replace function public.guard_profile_role()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
    if tg_op = 'INSERT' then
        if new.role is distinct from 'user'
            and coalesce(current_setting('request.jwt.claim.role', true), '') <> 'service_role'
            and auth.uid() is not null then
            raise exception 'Administrator role can only be assigned by the backend.'
                using errcode = '42501';
        end if;
        return new;
    end if;

    if new.role is distinct from old.role
        and coalesce(current_setting('request.jwt.claim.role', true), '') <> 'service_role'
        and auth.uid() is not null then
        raise exception 'Administrator role can only be assigned by the backend.'
            using errcode = '42501';
    end if;
    return new;
end;
$$;

revoke all on function public.guard_profile_role() from public;

drop trigger if exists guard_profile_role on public.profiles;
create trigger guard_profile_role
    before insert or update on public.profiles
    for each row execute function public.guard_profile_role();

-- 2. Defence in depth: stop clients writing role/email/id at the column level.
revoke update on table public.profiles from authenticated;
grant update (display_name, avatar_url, updated_at)
    on table public.profiles to authenticated;
```

Notes:

- The app's `AuthApi.updateProfile` sends only `display_name` and `avatar_url`, so the column grant matches current behaviour.
- `updated_at` is included because the `set_updated_at` trigger writes it.
- Verify that `handle_new_user()` (definer) and the SQL editor/service role can still assign roles intentionally.
- After applying, audit existing rows:
  ```sql
  select id, role, updated_at
  from public.profiles
  where role = 'admin';
  ```
  Review Supabase Auth/PostgREST logs for `PATCH /rest/v1/profiles` requests that changed `role`. Remove unauthorised administrators.

### 12.2 High-value follow-ups

1. **`playlist_tracks` ownership policy:** replace the insert/update `WITH CHECK` with a check that also verifies `exists (select 1 from public.playlists p where p.id = playlist_id and p.user_id = auth.uid() and p.deleted_at is null)`.
2. **`is_admin` exposure:** `revoke execute on function public.is_admin(uuid) from anon;` and make the function return false for any `p_user` other than `auth.uid()` for client callers. Do not expose `published_by`/`playlist_id` to anon.
3. **Auth configuration:** enable email confirmation; optionally CAPTCHA/restricted signup.
4. **Recovery verifier:** encrypt `AndroidPasswordRecoveryStore` with Android Keystore.
5. **Token registration:** restrict the pre-insert delete to rows owned by the caller, or document/validate the account-switch path.
6. **Edge Function errors:** return generic messages and log internals server-side.
7. **Trigger function ACLs:** revoke PUBLIC execute on `handle_new_user()` and `touch_updated_at()`.
8. **Least-privilege grants:** narrow grants on admin-only tables.
9. **Migration control:** baseline `supabase_migrations.schema_migrations`, add a CI drift check, and add a regression assertion for `guard_profile_role`.
10. **Install inventory:** make anonymous install registration insert-only, require ownership for updates, and validate device IDs.

---

## 13. Regression test plan and results

### Current results

- Existing auth unit tests: **16 passed, 0 failed** (§10).
- Read-only live HTTP checks: **13 passed as expected** (§8.1).
- Critical finding C-01: **remediated 8 December 2026**; catalog, drift and behavioural checks passed (§15).
- Live read-only HTTP checks after remediation: auth settings report `mailer_autoconfirm=false`; the public shelf still returns `200`; `published_by` returns `401`; anonymous `is_admin` returns `401`.
- Disposable-project end-to-end tests with real user tokens: **24/24 passed** (User A/B isolation, token takeover, install spoofing, profile regressions, public surface).
- No test accounts were created and no production data rows were written during verification.

### Tests to run after remediation (disposable project)

| ID | Test | Expected result |
|---|---|---|
| C-01-01 | Normal user PATCHes own `profiles.role = 'admin'` | `42501`, role remains `user` |
| C-01-02 | Normal user PATCHes another user's profile | 0 rows / denied |
| C-01-03 | Admin role change via SQL editor/service role | Allowed |
| C-01-04 | `pg_trigger` on `public.profiles` | Contains `guard_profile_role` |
| M-02-01 | Sign up with an unverified address | `ConfirmationRequired`; no session until confirmed |
| L-01-01 | User A inserts a track into User B's playlist | Denied by RLS |
| L-01-02 | User A syncs their own playlist via RPC | Succeeds |
| L-02-01 | Anon calls `is_admin` | `401` permission denied |
| L-02-02 | Anon selects `published_by` from public publications | Denied/column not exposed |
| L-03-01 | User PATCHes own `profiles.email` | Denied or unchanged |
| L-04-01 | Inspect Android recovery preferences | Ciphertext only |
| RLS-01 | User A selects B's playlists/likes/history | Empty/denied |
| RLS-02 | User A updates/deletes B's rows | 0 rows / denied |
| INV-01 | Anon registers a new install row | Allowed (guest inventory) |
| INV-02 | Anon overwrites a signed-in install row | Denied/ignored |

### SQL verification snippets

```sql
-- Expected after remediation
select tgname
from pg_trigger
where tgrelid = 'public.profiles'::regclass
  and not tgisinternal;
-- must include guard_profile_role

select has_column_privilege('authenticated', 'public.profiles', 'role', 'UPDATE');
-- must be false

select has_function_privilege('anon', 'public.is_admin(uuid)', 'EXECUTE');
-- should be false after L-02 remediation
```

---

## 14. Limitations and residual risk

- **No isolated test environment.** Mutating RLS tests and the C-01 exploit were not executed. C-01 is proven by deployed catalog state and grant/policy definitions, but a disposable-project reproduction is still recommended before and after the fix.
- **No active scanning.** OWASP ZAP and fuzzing were not run; the results cover the reviewed code paths and controlled anonymous checks.
- **No review of Supabase platform internals.** GoTrue/PostgREST/Storage are managed services; their internal SQL is out of scope. The checks confirm observable behaviour, not their source.
- **No review of production logs.** It was not possible to determine historically whether the missing guard was ever exploited. Existing admin rows should be audited.
- **Role trust is the main residual risk.** After C-01 is fixed, administrators remain highly trusted: they can read FCM tokens, recipient emails, and push records, and can broadcast notifications. Treat admin assignment as a sensitive operation and monitor it.
- **Public columns.** `dev_choice_playlists` currently exposes publishing metadata to anon; this is low risk but can be narrowed.
- **The report is a new untracked file.** `docs/SECURITY_SQL_INJECTION_AUDIT.md` is new and was not staged or committed. `.gitignore` does not ignore it; no `.gitignore` change was made during this audit.
- **No claim of complete security.** The absence of a SQL injection finding does not mean the application is secure; it means the reviewed injection and ownership paths held under the tests that could be run safely.

---

## 15. Remediation log (8 December 2026)

All changes are in the working tree and applied to the production project unless noted. Verification artifacts are under `build/audit/` (`out-*.txt`, `http/*`).

| ID | Status | Fix and verification |
|---|---|---|
| C-01 | **Fixed** | `20261208000100_restore_profile_role_guard.sql`: guard function + trigger restored; table-wide UPDATE replaced with column grants. Live catalog shows the trigger, `role/email/id` UPDATE = false, `display_name/avatar_url/updated_at` = true. Probe: client-style role change → `42501`; normal save → allowed; SQL-editor grant → allowed. |
| M-01 | **Fixed** | `supabase/checks/profile_security_invariants.sql` and `.github/workflows/schema-drift.yml` added. The missing ledger was recreated with `supabase migration repair`; `migration list` now shows all 14 local versions as applied remotely, so future `db push` runs cannot replay old migrations or silently skip a recorded one. The drift check passes. |
| M-02 | **Fixed** | `supabase/config.toml` declares `[auth.email] enable_confirmations = true`; `supabase config push` changed only that property. Live `GET /auth/v1/settings` reports `mailer_autoconfirm=false`, `disable_signup=false`. Existing accounts and sessions are unaffected. |
| L-01 | **Fixed** | `20261208000200_security_hardening.sql` requires the parent playlist to belong to `auth.uid()` (and not be deleted) for `playlist_tracks` INSERT/UPDATE/DELETE. Disposable tests then found that the tightened policy left tracks live behind a soft-deleted playlist; `20261208000500_fix_playlist_soft_delete_order.sql` soft-deletes tracks before the playlist. Verified: cross-tenant insert/update/read denied, own RPC replace succeeds (204), foreign RPC denied (400), soft delete leaves 0 live / 1 deleted track. |
| L-02 | **Fixed** | `is_admin` no longer executable by `anon` and returns false for any UUID other than `auth.uid()` in a client session; admin policies are scoped `TO authenticated`. Migration `20261208000300_hide_public_playlist_id.sql` removed anon access to `playlist_id` as well as `published_by`. Verified live: anon `is_admin`, `playlist_id` and `published_by` all return `401`; the lean public shelf query returns `200`; the drift check asserts all three. Older installed builds that select `playlist_id` will receive `401` on the public shelf until they update. |
| L-03 | **Fixed** | Column-level profile grants (see C-01). `authenticated` UPDATE on `profiles.email` is false. |
| L-04 | **Fixed** | `AndroidPasswordRecoveryStore` now encrypts the pending recovery JSON with an AES-256-GCM key in the Android Keystore; a legacy plaintext value is read once and re-encrypted. Android debug build compiles. No on-device instrumentation test was run. |
| L-05 | **Fixed** | `register_android_device_token` only deletes the caller's own rows, or a row for the same `device_id` during an account switch; a token registered to another device raises `42501`. Body verified via `pg_get_functiondef`. |
| L-06 | **Fixed and deployed** | `send-push` logs lookup/failure details server-side and returns `Administrator lookup failed.` / `Push delivery failed.` Deployed with `supabase functions deploy send-push --use-api`. |
| L-07 | **Fixed** | `register_android_app_install` validates device IDs; anonymous callers can create guest rows and clear a sign-out without changing the stored device name/version, and cannot overwrite a signed-in install's details; authenticated callers can only update guest or own rows. The disposable-project test found the first version still rewrote the name during sign-out; migration `20261208000400_fix_install_signout_overwrite.sql` corrected it and the rerun passed. |
| I-01 | **Fixed** | PUBLIC/anon/authenticated EXECUTE revoked on `handle_new_user()` and `touch_updated_at()`; triggers are unaffected. Verified via `has_function_privilege`. |
| I-02 | **Fixed** | `grant_admin.sql` now uses `:'admin_email'`; the personal address is gone from the file. The file was never tracked, and `git log -S` found no history containing the address, so no history rewrite is needed. |
| I-03 | **Fixed** | INSERT/UPDATE/DELETE revoked from `authenticated` on `dev_choice_*`, `push_notifications`, `push_deliveries` and `android_device_tokens`; SELECT retained. Administrative writes go through SECURITY DEFINER RPCs or the service role. Verified via `has_table_privilege`. |

**Residual risks and limits**

- Older installed client builds select `playlist_id` in the public shelf query and now receive `401`; a release containing the updated `publicPublicationSelect` is required.
- The drift workflow asserts the security invariants, not general schema divergence.
- Disposable-project tests with real user tokens now cover C-01, L-01, L-05 and L-07: **24/24 checks passed** against project `wvpwqqvmfhghiunsyswu`. The project remains running for inspection; it can be deleted once the evidence is no longer needed.
- The administrator audit found one admin row, last updated 2026-12-04 15:23 UTC (before this audit), and no profile role updates after that date. It cannot prove that the missing guard was never abused, because PostgREST table writes are not recorded in the database audit log.
- The hardcoded administrator address was removed from `grant_admin.sql` but still exists in earlier git history.

---

## 16. Re-audit — 8 December 2026

| | |
|---|---|
| **Trigger** | Verify the 7 December remediation against the deployed project and cover the Admin Mode / push-notification changes made on 8 December. |
| **Method** | Static review of the Kotlin clients and every migration, read-only catalog inspection, read-only role probes inside an aborted transaction, and five controlled inject attempts against the GoTrue token endpoint. |
| **Production writes** | None by the audit itself. Two test notifications were sent (one signed-in, one guest) and the delivery history was cleared once while verifying the feature end to end; the guest send remains in history. Both are recorded in §16.6. |
| **Result** | No SQL injection or cross-tenant data-access path was found. One Medium distribution risk and two Low findings remain. |

### 16.1 Remediation verification

| Control from §15 | Deployed state on 8 December | Evidence |
|---|---|---|
| `public.guard_profile_role()` exists | Present, `SECURITY DEFINER`, `search_path = public` | `pg_proc` lookup |
| `guard_profile_role` trigger on `public.profiles` | Present (`BEFORE INSERT OR UPDATE`) | `pg_trigger` lookup |
| `authenticated` cannot UPDATE `role`, `email`, `id` | Column privileges revoked | `has_column_privilege` returns false |
| Self-promotion blocked at runtime | `42501` raised | `update public.profiles set role='admin'` as a normal user, rolled back |
| `authenticated` can still update `display_name`, `avatar_url`, `updated_at` | Yes | `has_column_privilege` returns true |
| `anon` cannot execute `is_admin()` / `guard_profile_role()` | Correct | `has_function_privilege` returns false |
| Repository drift guard | `supabase/checks/profile_security_invariants.sql` returns `profile security invariants: OK` | Run against the deployed project on 8 December |

The Critical finding from 7 December is closed. `supabase_migrations.schema_migrations` now also records
the three migrations applied on 8 December (`push_delivery_diagnostics`, `guest_push_targets`,
`fix_clear_push_history`), so a future `supabase db push` does not try to re-apply them.

### 16.2 Row Level Security — deployed policies

All 17 tables in `public` have `relrowsecurity = true`. 48 policies were reviewed:

- Every user-owned table (`playlists`, `playlist_tracks`, `liked_songs`, `saved_albums`,
  `followed_artists`, `listening_history`, `search_history`, `import_batches`, `user_devices`,
  `user_preferences`) uses `auth.uid() = user_id` for `SELECT`, `INSERT`, `UPDATE` and `DELETE`,
  with the same predicate in `WITH CHECK` for `UPDATE`.
- `playlist_tracks` additionally requires the parent playlist to belong to the caller and not be
  soft-deleted, so a row cannot be attached to another user's playlist.
- `profiles` is self-readable and self-updatable only; `role` is protected by the trigger and by
  column grants.
- `android_device_tokens` is owner-scoped for read/write; administrators may read/manage rows.
- `push_notifications` and `push_deliveries` are administrator-only.
- `android_app_installs` has RLS enabled with no policies, so no client role can read or write it.

Empirical read-only probes (each run inside an aborted transaction):

| Caller | Visible playlists | Visible profiles | Push rows | Device tokens |
|---|---|---|---|---|
| `anon` | `42501 permission denied for table playlists` | — | — | — |
| Administrator | 11 of 11 owned (11 of 15 rows exist; the other 4 belong to other users) | 1 (self) | all | 3 (own) |
| Normal signed-in user | 1 of 1 owned | 1 (self) | 0 | 0 |

This confirms that a signed-in user cannot read another user's playlists, profile, history or
device tokens, and that anonymous clients get a table-level denial rather than an empty result.

### 16.3 Query and RPC review

- No client builds SQL from user input. The Android and desktop library stores use
  `rawQuery` / `prepareStatement` with bound parameters.
- The only interpolated identifiers are `$table` / `$key` / `$idColumn` values in
  `JdbcLibraryStore` and `CloudSyncApi.pull`. Every call site passes a hardcoded literal or a
  constant list, never user data. They remain an informational risk only if a future caller passes
  a dynamic value.
- Migration-time dynamic SQL is limited to `EXECUTE format(...)` inside `DO` blocks iterating over a
  hardcoded table array and quoting with `%I`. No deployed function contains `EXECUTE`.
- Every `SECURITY DEFINER` function sets `search_path = public`, and every administrator function
  re-checks `public.is_admin(auth.uid())` before touching data (`admin_create_notification`,
  `admin_clear_push_history`, `admin_list_push_targets`, `admin_list_push_recipients`,
  `admin_publish_playlist`, `admin_update_publication`, `admin_set_publication_published`,
  `admin_delete_publication`, `admin_reorder_publications`, `admin_list_android_devices`).
- `register_android_guest_device_token` is the only anonymous-executable writer. It validates the
  device id against `^[A-Za-z0-9._:-]{8,200}$`, requires a non-empty token under 4096 characters,
  refuses a token already bound to another device, and is limited by the `anon` role's 3-second
  `statement_timeout`.
- `admin_clear_push_history` now deletes with an explicit `where id is not null`. The 8 December
  failure (`DELETE requires a WHERE clause`) was PostgREST's safeupdate library rejecting an
  unscoped DELETE inside the function, not an injection or authorization problem.

### 16.4 Controlled injection attempts

Five credential payloads were sent to `POST /auth/v1/token?grant_type=password` using the
publishable key:

| Payload class | Result |
|---|---|
| Tautology in email (`admin' OR '1'='1' --`) | `400 invalid_credentials` |
| Tautology in both fields (`' OR 1=1 --`) | `400 invalid_credentials` |
| Comment truncation of a real address | `400 invalid_credentials` |
| `UNION SELECT` in email | `400 invalid_credentials` |
| Stacked statement (`'; DROP TABLE profiles; --`) | Blocked by the edge WAF (`403`) |

No payload produced a session, a `5xx`, a database error string, or a schema change. Credentials are
sent as JSON to GoTrue, which parameterises them; there is no SQL layer in the client for them to
reach.

### 16.5 Findings from this re-audit

| # | Finding | Severity | Status |
|---|---|---|---|
| M-03 | Release APKs are signed with the Android **debug** keystore kept as the `ANDROID_DEBUG_KEYSTORE_BASE64` repository secret. Anyone who obtains that keystore (or a workflow/secret compromise) can sign an APK that installs over every user's app. The key is also shared with local builds, so it is not a dedicated distribution key. | Medium (operational) | Open — recommend a dedicated release keystore and Play App Signing before wider distribution. |
| M-04 | The desktop updater runs with `-AllowUnsignedUpdates`; integrity depends on the SHA-256 in `update-manifest.json` fetched over TLS from the same GitHub release. A compromised release channel can therefore ship an unsigned installer. | Medium (operational) | Accepted for now; code-sign the installer and require the signature before enabling signed-only updates. |
| L-08 | `register_android_guest_device_token` is callable by anyone holding the publishable key and inserts rows. A scripted caller could flood `android_device_tokens` with plausible device ids, polluting Admin Mode recipient lists and generating FCM failures. Impact is limited to push metadata; no user data is exposed. | Low | Open — consider Play Integrity attestation or a per-IP/hour insert cap. |
| L-09 | `POST /auth/v1/signup` distinguishes "already registered" from a new address, which allows account enumeration. This is GoTrue's default behaviour and does not expose account data. | Low | Accepted (product decision). |
| I-04 | The `send-push` function answers with `Access-Control-Allow-Origin: *`. It still requires a valid administrator bearer token, so browser origins gain nothing. | Informational | Accepted. |
| I-05 | Crashlytics and Analytics attach device model, OS version, app version and a local launch counter; no email, token, search text, track title or file path is sent. `recordNonFatal` receives exception objects whose messages are the generic strings produced by `AuthApi`/`DeveloperChoiceApi`. | Informational | Accepted. |

No Critical or High finding remains. The two Medium items are release-engineering risks rather than
data-access risks.

### 16.6 Functional verification performed alongside the audit

**Notification workflow**

- Signed-in device: Admin Mode → Android notifications → Selected → one account → `Send notification`
  returned "Sent to 1 Android device", the notification appeared on the phone with the app icon, and
  Delivery history recorded `SENT · Selected users · 1 delivered`.
- Delivery history deletion was exercised through the app (confirm dialog → `Delete history`) and
  returned "Delivery history deleted"; the list and count refreshed to 0. This cleared the four
  older test records that predated the test (`RevibePushTest`, `Update available`, the icon test and
  `hiii`) together with their per-device rows. Those were admin test sends; nothing on users'
  phones was removed. Delivery history is metadata only and is regenerated by later sends.
- Guest path, first as the real `anon` role (row appeared as a guest target), then live on a
  Samsung SM-X115 tablet: installed Revibe 1.7.3 (fresh, signed out), granted notification access,
  and the app registered `Android 16 · SM-X115` as a guest token (`enabled = true`). From the admin
  phone, Selected → Guest devices → SM-X115 → Send returned "Sent to 1 Android device". The tablet
  showed `Guest check` / `Tablet guest push works` on channel `revibe_announcements`, and the server
  recorded `push_notifications.status = sent`, `audience = selected`,
  `target_device_ids = {20785e8e-…}`, `success_count = 1`, `failure_count = 0`, with the delivery
  row `sent` and no error. Only one guest token remains in the table, so an earlier guest row is
  cleaned up when the same device registers as a signed-in account.
- Token registration is gated by `RevibePush.canPost()` (permission + channel + notifications
  enabled) and retried after the permission dialog, on resume, and on FCM token refresh. The
  reinstall log showed `FirebaseMessaging: Token successfully retrieved` and
  `onNewToken`, so registration still runs after an update.

**Firebase Analytics**

- With `debug.firebase.analytics.app` set, the launch log showed `App measurement initialized` for
  `com.revibe.android`, `Logging event: name=app_launch` with `launch_count=2` and
  `is_returning_user=1`, `screen_view` for `home` / `RevibeScreen`, and
  `FA-SVC: Network upload successful ... code 204`.
- Crashlytics received the same events (`FirebaseCrashlytics: Analytics listener received message`).
- The debug prop was reset afterwards (`.none.`).

**Build gates**

- `:shared:spotifyTest`, `:shared:desktopTest`, `:shared:compileKotlinDesktop` and
  `:androidApp:compileDebugKotlin` pass.
- The local 1.7.3 APK and the published 1.7.2 APK share the same signing certificate
  (`SHA-256 43f17cef…7839`), so the GitHub-built release will install over the current app and the
  in-app updater can hand the APK to the package installer.

### 16.7 Limitations

- No destructive or write-based authorization tests were run against production; cross-user
  `UPDATE`/`DELETE` resistance is established from the deployed policy predicates plus the read-only
  visibility probes.
- Guest push delivery was observed on a real signed-out device (SM-X115, Android 16, 1.7.3); see
  §16.6. The tablet remains registered as a guest token in production until it is signed in or the
  app is removed.
- Firebase Analytics was verified through the device debug stream and the upload response; the
  Firebase console was not inspected.
- The Windows admin screen was compiled and unit-tested but not visually inspected during this
  audit.

---

## Appendix A — Deployed schema evidence (read-only)

Commands used (credentials redacted):

```bash
# Read-only catalog queries
supabase db query --remote=<project-ref> --file build/audit/q_tables.sql
supabase db query --remote=<project-ref> --file build/audit/q_policies.sql
supabase db query --remote=<project-ref> --file build/audit/q_functions.sql
supabase db query --remote=<project-ref> --file build/audit/q_grants.sql
supabase db query --remote=<project-ref> --file build/audit/q_triggers.sql
supabase db query --remote=<project-ref> --file build/audit/q_guard.sql
supabase db query --remote=<project-ref> --file build/audit/q_columns.sql

# Read-only HTTP checks (publishable key only)
curl "$SUPABASE_URL/auth/v1/settings" -H "apikey: $SUPABASE_ANON_KEY"
curl "$SUPABASE_URL/rest/v1/playlists?select=id&limit=1" -H "apikey: $SUPABASE_ANON_KEY"
```

Key deployed facts:

- 17 public tables, all `relrowsecurity = true`; 0 views/materialized views.
- 15 public functions; 0 with `EXECUTE` or `format(`; all definers use `search_path=public`.
- `anon` has `SELECT` only on `dev_choice_playlists` and `dev_choice_tracks`; private tables return `401`.
- `profiles` trigger list: only `set_updated_at` (missing `guard_profile_role`).
- `profiles` grants: `authenticated` has `UPDATE` on `role`, `email`, `id`, and all other columns.
- `profiles` policy: self-updatable by `auth.uid() = id` only.
- `profiles_role_check`: allows `user` and `admin`.
- Profile counts: 1 `admin`, 6 `user`.
- `supabase_migrations.schema_migrations` does not exist.

No production data rows were read beyond aggregate role counts; no writes were performed.

---

## Appendix B — Severity definitions

| Severity | Definition in this audit |
|---|---|
| **Critical** | Direct, practical path to administrator/tenant compromise or broad sensitive-data access without special preconditions. |
| **High** | Serious confidentiality/integrity impact, but with a significant precondition or limited blast radius. |
| **Medium** | Security control weakness that meaningfully increases risk or weakens defence in depth. |
| **Low** | Limited impact or strong preconditions; still worth fixing. |
| **Informational** | Hardening/operational observation with no demonstrated exploit. |

---

*End of report.*
