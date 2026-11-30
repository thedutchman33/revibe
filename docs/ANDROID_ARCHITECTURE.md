# Revibe Android Architecture

Revibe Android is a native Android application that shares Revibe's business logic with the
Windows desktop build. It is not a wrapper, a WebView or a resized desktop window. The desktop
application keeps its existing Compose layout and FFmpeg playback engine; Android adds a target to
the same Kotlin Multiplatform module and its own Media3 playback/UI layer.

```
settings.gradle.kts
├── shared/            Kotlin Multiplatform: commonMain + desktopMain + androidMain
├── desktopApp/        Windows Compose Desktop launcher (unchanged UI)
└── androidApp/        Native Android application, Compose UI, MediaSessionService
```

## Architecture comparison

| Concern | Revibe before this milestone | Metrolist (reference) | Decision |
| --- | --- | --- | --- |
| Catalog / search | `YouTubeMusicSource` over InnerTubeX, `CatalogRepository`, `MusicSourceManager` in `commonMain` | InnerTubeX inside a shared KMP module | Reused unchanged; same provider and parsers |
| Stream resolution | `YouTubeMusicSource.resolveStream`, itag priority 251/140/250/249/139 | InnerTubeX extraction + custom cache | Reused unchanged; Android never re-implements extraction |
| Audio output | `PlaybackEngine` implemented by FFmpeg + Java Sound (`desktopMain`) | Media3 `ExoPlayer` inside a foreground service | New `AndroidPlaybackEngine`; the shared `PlayerController` is unchanged |
| Queue / autoplay | `PlayerController`, `QueuePolicy`, `AutoplayService` in `commonMain` | Queue coordinator + radio bootstrap | Reused unchanged |
| Persistence | `LibraryStore`/`SyncStore`/`ImportStore` contracts; JDBC SQLite on desktop | Room + SQLDelight | New `AndroidLibraryStore` with the same tables and semantics |
| Account | `AuthManager`, `AuthApi`, `CloudSyncApi`, `SyncEngine` | Supabase auth + sync | Reused; only secure storage and the OAuth redirect are Android-specific |
| UI state | `AppViewModel` in `commonMain` | ViewModels per screen | Reused `AppViewModel`; new Android Compose screens |
| UI | Desktop sidebars, rails and player bar | Compose for Android | New native Compose screens following the Spotify Android references |
| Lyrics / artwork | `LyricsRepository`, `ArtworkResolver` | Coil + shared providers | Reused repositories; one shared Coil loader with disk/retained caches, colours and blur |
| Background playback | Java media keys hook | `MediaSessionService` | New `RevibePlaybackService` + Media3 `MediaSession` |

Only the bold platform pieces are new. No catalogue, search, recommendation, queue, sync,
lyrics or playlist logic is duplicated.

## Module responsibilities

### `shared` (Kotlin Multiplatform)

Targets: `jvm("desktop")` and Android (Android KMP library plugin).

- `commonMain` contains every repository, controller, model, the Made for You pipeline and the
  existing desktop Compose UI. It compiles unchanged for Android.
- `desktopMain` keeps JDBC SQLite, FFmpeg audio, DPAPI storage, the Windows updater and desktop
  file dialogs.
- `androidMain` adds only platform implementations:
  - `AndroidLibraryStore` — native SQLite (`SQLiteOpenHelper`) for `LibraryStore`, `SyncStore`
    and `ImportStore`.
  - `AndroidPlaybackEngine` — Media3 `ExoPlayer` behind the shared `PlaybackEngine` interface.
  - `AndroidArtworkLoader` — Coil-backed platform loader + palette sampling.
  - `AndroidAuthSessionStore` — AES-256-GCM with an Android Keystore key.
  - `AndroidOAuthLauncher` + `OAuthCallbackBus` — Supabase PKCE through a `revibe://` deep link.
  - `AndroidLocalLibrary` — MediaStore index for on-device audio.
  - `AndroidFolderPicker`, `AndroidImportFilePicker`, `AndroidDocumentPicker` — Storage Access
    Framework pickers.
  - `AndroidGraph.kt` — wires the shared graph; MySQL/FFmpeg/DPAPI never reach Android.

### `androidApp`

- `RevibeApplication` — owns the single graph, `AppViewModel` and Media3 player for the process.
- `MainActivity` — edge-to-edge Compose host, runtime permissions, SAF launchers, OAuth deep link.
- `playback/RevibePlaybackService` — foreground `MediaSessionService`, notification, lock screen,
  Bluetooth/system media buttons, and noisy-headphone handling; audio focus is owned by the engine
  behind it. The built session is
  registered with `addSession()`, which is what lets Media3 post the notification and promote the
  service to the foreground.
- `ui/` — native screens: Home, Search, Library, Liked, Local, Album, Artist, Playlist,
  full-screen player, queue, lyrics, Settings, Account/auth and both import flows.

## Playback pipeline

```
UI / notification
      │ play, next, previous, seek, shuffle, repeat
      ▼
PlayerController (shared, commonMain)          ← single source of truth for queue decisions
      │ engine.load(resolvedUri)
      ▼
AndroidPlaybackEngine (media3 ExoPlayer)
      ▲
      │ signed URL from InnerTubeX
YouTubeMusicSource.resolveStream → itag 251 → 140 → 250 → 249 → 139
```

- Streams are resolved immediately before playback. The free-account priority order is the existing
  shared implementation; no Premium-only path exists.
- `PlayerController` records plays, skips, completions and refills autoplay; Android only supplies
  audio output, so history and recommendations behave exactly as on desktop.
- `MediaSessionService` routes media-button next/previous/play/pause back through the same
  controller. It wraps the player with a `ForwardingPlayer` so the notification can never disagree
  with the queue.
- `ExoPlayer` handles buffering/seeking, becoming-noisy headphone disconnects and wake mode. Audio
  focus is owned by `AndroidPlaybackEngine` through a custom `AudioFocusRequest` rather than Media3's
  default, so screen-off OEM focus revocations and call/ringtone interruptions follow the rules in
  `ANDROID_BACKGROUND_PLAYBACK.md`. The player belongs to the Application, so playback survives the
  Activity and the service keeps the process foreground while playing.
- The player is tuned for audio rather than video: a 15 s/45 s load-control window with a 4 MiB
  budget and a 30 s retained back-buffer, `WAKE_MODE_NETWORK` for screen-off Wi-Fi, and 10 s/30 s
  seek increments for system media buttons.
- Every stream is read through a 256 MiB `SimpleCache` in `cacheDir` with `CacheDataSource` and
  `FLAG_IGNORE_CACHE_ON_ERROR`. The key is `trackId|itag`, not the signed URL, because YouTube
  signatures rotate; this is what makes a replay or rewind work offline. Cache writes are logged
  and were verified on device (6 MB after one track).
- Each load logs `RevibePlayback: load id=… itag=… cacheKey=…`, so the selected free format is
  observable in logcat during QA.
- Media metadata (title, artist, album, artwork URI) is attached to the `MediaItem` before
  `prepare()`, which feeds the notification and lock screen. `CoilBitmapLoader` loads remote
  artwork at 512 px through the shared Coil cache.

## Persistence

`AndroidLibraryStore` implements the same three contracts as `JdbcLibraryStore`, with the schema
documented in [DATABASE_SCHEMA.md](DATABASE_SCHEMA.md), created fresh at v5-equivalent shape:

- `tracks`, `liked_tracks`, `liked_albums`, `followed_artists`
- `playlists`, `playlist_tracks` (UUID `entry_id`), `playlist_plays`
- `history` (`sync_id`, provenance), `lyrics_cache`, `search_history`
- `settings`, `scan_folders`, `local_files`
- `recommendation_cache` (`id = 1`, `refreshed_at`, `payload`) — the six-hour Made for You cache
- `sync_outbox`, `sync_tombstones`, `sync_state`, `sync_cursors`
- `import_batches`, `import_records`

All access is serialised on a mutex and executed on `Dispatchers.IO`. Local writes enqueue sync
outbox rows; remote `applyRemote*` writes clear them instead, preventing echo loops. Android
installs start on the current schema, so the desktop migration ladder is not needed.

## Authentication and synchronization

The same Supabase project as desktop is used through the shared `AuthManager`, `AuthApi`,
`CloudSyncApi` and `SyncEngine`.

- Email/password sign-in, registration and password reset work with the publishable URL/anon key.
- Sessions are encrypted with an Android Keystore AES-256-GCM key and stored in private
  SharedPreferences. No token is written in plaintext. A reinstall restored the session and library
  without re-authentication.
- Google uses Supabase PKCE. The consent page opens in the system browser and returns via
  `revibe://auth-callback`, handled by `MainActivity`; only one round trip can be in flight, and the
  deep link is de-duplicated by code. Add that redirect URL to Supabase → Authentication → URL
  Configuration before using Google sign-in.
- Password reset is completed **inside the app**: `/recover` is called with a PKCE challenge and
  `redirect_to=revibe://auth-callback?flow=recovery`, the verifier is kept in
  `AndroidPasswordRecoveryStore` across process death, and the returned code is exchanged before
  `SetNewPasswordDialog` calls `PUT /auth/v1/user`. Desktop does the same over its loopback listener.
- Service-role/secret keys are rejected by the shared `CloudConfig` validator and must never be
  packaged.
- `AuthApi`/`CloudSyncApi` send `X-Client-Info: revibe-android`, so `user_devices` distinguishes the
  phone from the desktop.
- Local writes are additive and sync independently; the app remains usable signed out or offline.

## UI and navigation

The Android UI follows the supplied Spotify Android references: black layered surfaces, rounded
cards, a two-column shortcut grid, horizontal shelves, chips, a persistent mini-player above a
four-tab bottom bar, and an expandable full-screen player with queue and lyrics views. Revibe's own
palette (lime accent, Inter) is used, not Spotify branding.

`AppViewModel.Route` drives navigation. Back is handled by `BackHandler` for overlays and the shared
back stack. Screens read the same shared state as desktop (`shelves`, `personalShelves`,
`albumDetail`, `artistDetail`, `playlistDetail`, `playerState`, `lyrics`, account and sync state).

Screens: Home, Search (songs/albums/artists/playlists), Album, Artist, Playlist, full player, queue,
lyrics, Your Library (Playlists/Albums/Artists tabs), Liked Songs, Local files, Settings, Account and
auth, playlist-file import, Spotify archive import.

## Configuration

`gradle.properties` (or environment) supplies publishable cloud credentials for packaged builds:

```
revibeSupabaseUrl=https://your-project.supabase.co
revibeSupabaseAnonKey=<publishable anon key>
```

Environment variables `REVIBE_SUPABASE_URL` / `REVIBE_SUPABASE_ANON_KEY` override them at build
time. They are embedded through the generated `RevibeBuildInfo`, exactly like desktop.

Android build settings live in `androidApp/build.gradle.kts` and
`gradle/libs.versions.toml`: AGP 9.5.3, compileSdk/targetSdk 37 (required by the InnerTubeX Android
artifacts and Compose 1.12), minSdk 26, Kotlin 2.4.21, Media3 1.11.1.

## Build, install and test

```bash
# Debug APK
./gradlew :androidApp:assembleDebug
# → androidApp/build/outputs/apk/debug/androidApp-debug.apk

# Install on a connected phone (USB debugging enabled)
"$ANDROID_HOME/platform-tools/adb" install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk

# Android host tests (Robolectric): SQLite contract + real Application startup
./gradlew :androidApp:testDebugUnitTest

# Desktop regression suite
./gradlew :shared:desktopTest -PrevibeLiveTests=false

# Release APK (debug-signed until a Play signing key exists)
./gradlew :androidApp:assembleRelease
```

Grant notification and audio permissions on first launch. Local files come from Android MediaStore;
playlist/Spotify imports use the system document picker and never require storage permission.

## Verification performed

Debug APK on a physical **realme RMX3660**, Android 15 (API 35), 1080×2400 @480 dpi, arm64-v8a:

- Registration with email/password created a real Supabase session; the same account then signed in
  through the desktop sync stack and through REST.
- Session restoration after `adb install -r` (Keystore read) and after force-stop.
- Online playback of multiple InnerTubeX tracks; `itag=251` selected first and decoded by
  `c2.android.opus.decoder` at 48 kHz.
- Screen-off playback: position advanced 0:40 → 2:13 across a 25 s lock, with the lock-screen card
  showing artwork, title and prev/pause/next.
- Notification shade media card with prev/pause/next; `cmd media_session dispatch next` changed the
  track, which is the same path headset/Bluetooth buttons use.
- Seek to 2:51, shuffle and repeat-all toggles, queue inspection and removal, autoplay toggle.
- Search returned live songs/albums/artists/playlists; lyrics showed timed, highlighted lines.
- Local files indexed 9 MediaStore tracks and loaded one into the player.
- Cross-device: a like made on the phone appeared in Postgres; a playlist/like/history created by the
  desktop sync stack appeared on the phone after `Sync now`; the phone's Home “Recently played”
  included the desktop-created track.
- Cold start 2.4 s (`am start -W`), 214 MB PSS after browsing and playback, no FATAL/ANR in logcat.
- Android host tests and the full desktop test suite pass.

## Test coverage added

- `AndroidLibraryStoreTest` — playlist identity and reordering, likes, history/skips/completions,
  search deduplication, settings, the recommendation cache, sync outbox/account binding and local
  file state, all against real Android SQLite under Robolectric.
- `RevibeApplicationTest` — boots the production `RevibeApplication` graph: SQLite, Ktor clients,
  InnerTubeX source, Media3 engine, shared controllers and `AppViewModel`.
- Existing shared tests continue to cover the selector, recommendation service, queue, sync and
  InnerTubeX live transport.

## Known limitations

- Bluetooth audio routing and a real A2DP disconnect were verified with a Sony WH-CH520; a real
  incoming call and a controlled network cut also passed (see `ANDROID_BACKGROUND_PLAYBACK.md`).
- A focus takeover by another media app (YouTube) was observed once but not re-run; call/ringtone
  interruption is covered by the real-call test, while notification ducking was not separately
  measured.
- Google sign-in still needs a human at the consent screen; the provider, PKCE challenge and
  `revibe://auth-callback` redirect reach Google (HTTP 302) but no Google account was used.
- Realme's battery manager can freeze background apps; Revibe was not whitelisted automatically and
  no system setting was changed.
- `minSdk` is 26, compile/target 37; the device runs API 35, so API 26–34 behaviour is untested.
- Old legacy note kept for history: the first milestone was verified only through the emulator's
  MediaSession/AudioTrack
  state, not on the user's handset.
- Supabase credentials were not supplied to the debug build, so registration, email/password login,
  Google PKCE and cross-device sync were not exercised end to end. The shared auth/sync code is
  wired and the build accepts `-PrevibeSupabaseUrl` / `-PrevibeSupabaseAnonKey`.
- Some YouTube videos currently return HTTP 302 while InnerTubeX reads their watch page. The
  resolver reports these as a normal playback error (and Android now toasts it) instead of stalling;
  the same extraction failure is reproducible in the desktop live test and is upstream, not
  Android-specific.
- Timed lyrics are unavailable for many autoplay/obscure tracks; the lyrics screen then shows its
  empty state with Retry.
- Playlist-file and Spotify import screens are implemented and compile, but full imports were not
  run because no fixture archive was supplied.
- Google sign-in requires the `revibe://auth-callback` redirect to be allow-listed in Supabase.
- Android has no automatic upgrader; the shared desktop `UpdateService` is present but disabled, and
  distribution is through an APK/AAB.
- The Android module is not yet part of the Windows release workflow. Building it on CI requires
  Android SDK platform 37; the desktop release path itself is unchanged.
