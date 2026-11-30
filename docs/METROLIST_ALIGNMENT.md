# Metrolist vs Revibe Android — Architecture Comparison

Metrolist source inspected: `MetrolistGroup/Metrolist` at commit
`dd8d66ae9f426c00296b90c7413fb2a6e51b8fb2` (2026-11-28), a Kotlin Multiplatform
project with `shared`, `androidApp`, `desktopApp` and `iosApp` modules.

Revibe inspected at the same time: `shared/src/commonMain`, `shared/src/androidMain`,
`shared/src/desktopMain` and `androidApp`.

Both apps stream YouTube Music through InnerTubeX and decode with Media3, so the
comparison is about *how* those pieces are structured, not which libraries are on the
classpath.

> **Licensing.** Metrolist is GPL-3.0. This document records behaviour and structure
> observed in its source. No Metrolist source file was copied, adapted or ported into
> Revibe. The changes described under "Corrected in this pass" are independent
> implementations written against public Android/Media3 APIs.

## Comparison

| Component | Metrolist implementation | Current Revibe implementation | Required action |
| --- | --- | --- | --- |
| Module structure | KMP: `shared` holds models, DB, repositories, view-models, settings and playback policy; `androidApp` is a thin UI/service shell; `desktopApp` and `iosApp` reuse `shared` | Same shape: `shared` holds catalog, repositories, `PlayerController`, sync and auth; `androidApp` holds Compose screens and the media service; `desktopApp` reuses `shared` | None; already aligned |
| Application startup | `App.kt` + `AppStartup.kt` + `StartupRecovery.kt`; Koin modules started by the Application class | `RevibeApplication` builds one process-wide `AndroidRevibe` graph (manual constructor injection) before the Activity | Equivalent lifecycle; DI differs by design |
| Dependency injection | Koin 4 (`androidApp/di/AppModule.kt`, `ViewModelsModule.kt`), `single {}` for DB, cache, repositories, service | Manual composition roots: `AndroidGraph.kt`, `DesktopGraph.kt`, one `AppGraph`; no container, no reflection | Accepted difference; a DI container would not change behaviour and would add a dependency |
| Navigation | `androidx.navigation` with `MetrolistApp.kt`, retained root nav display, sheet/back handlers | Sealed `Route` + back stack in `AppViewModel`, rendered with `Crossfade`; `BackHandler` for overlays | Accepted difference; route state is testable and survived the device run |
| Compose architecture | Material3 Compose, feature screens per folder, shared UI in `shared/ui` | Material3 Compose, screens in `androidApp/ui`, design tokens in `shared/ui/theme` | Aligned |
| ViewModels | 24 per-screen view models in `shared/viewmodels`, platform-agnostic | One `AppViewModel` exposing observable Compose state for every screen | Accepted difference; single state holder keeps queue/account/playback consistent |
| State management | `StateFlow` + Compose `collectAsState`, some global singletons (`GlobalYouTube`, `Settings.shared`) | `StateFlow` in repositories/controller; `AppViewModel` mirrors into `mutableStateOf` for direct Compose reads | Aligned in effect; no global mutable singletons |
| Repository pattern | Repositories in `shared/repository`, `shared/db`, `shared/youtube` | `CatalogRepository`, `LibraryRepository`, `LyricsRepository`, `ImportRepository`, `SyncEngine`, `CloudSyncApi` | Aligned |
| Data models | `SongItem`, `AlbumItem`, `ArtistItem`, `Playlist` in `shared/model` | `Track`, `Album`, `Artist`, `Playlist`, `PlaylistTrackEntry` in `shared/model` | Aligned conceptually |
| Coroutines / Flow | Coroutine scopes from Koin; `StateFlow`/`SharedFlow` throughout | App scope + IO dispatcher per store; `StateFlow` for state, `SharedFlow` for sync events | Aligned |
| Lifecycle | `ProcessLifecycleOwner` observed by the player for foreground reporting | Activity-scoped UI, process-scoped player graph, MediaSessionService for background | Aligned for playback; Revibe does not observe process lifecycle |
| InnerTubeX usage | `shared/youtube` clients, SABR + progressive paths, own logging/benchmarks | `YouTubeMusicSource` with the InnerTubeX client, progressive audio only | Both use InnerTubeX; Revibe intentionally does not implement SABR |
| Search pipeline | `SearchViewModel` + `shared/youtube` search, paged suggestions | `AppViewModel.search()` → `CatalogRepository` → `YouTubeMusicSource.search`, suggestions + history | Aligned |
| Home pipeline | `HomeViewModel`, `HomeChipFeed`, moods fallback, server shelf parsing | `Homepage`/`HomepageSectionManager` personalisation over InnerTubeX home shelves, category chips | Aligned; recommendation sourcing differs |
| Album / artist retrieval | `AlbumViewModel`, `ArtistViewModel`, `ArtistTracksLoader` | `CatalogRepository.album/artist` + `AppViewModel` detail state | Aligned |
| Playlist retrieval | Room-backed playlists + YouTube playlist import | SQLite playlists, InnerTubeX playlist parsing, file/Spotify import | Aligned |
| Metadata matching | `shared/youtube/.../matching` helpers, `SongMetadataState` | `TrackMatcher` + artwork resolvers (MusicBrainz, Deezer, YouTube thumbnails) | Aligned |
| Stream resolution | `DefaultStreamResolver` with audio quality profiles, itag choice, SABR, fresh-URL recovery | `YouTubeMusicSource` free-account itags 251 → 140 → 250 → 249 → 139, one forced re-resolve on expiry | Revibe keeps the free-only order; **no** Premium or SABR path |
| Free-stream selection | Quality profiles including higher-tier streams | `FREE_AUDIO_ITAGS` hard-coded in priority order; incompatible MIME/itag pairs are skipped | Keep as-is (requirement) |
| Error handling | Failure classifier, network recovery, progress watchdog, stuck-player detection | Error surfaced in UI, one forced re-resolve on stream expiry, autoplay failure state | Partial: Revibe has no watchdog/classifier; acceptable for v1, documented |
| Retry behaviour | `PlaybackNetworkRecovery`, `CacheRetryPolicy`, prepare timeouts | HTTP timeouts in Ktor clients; stream re-resolve once; sync retries with backoff | Partial |
| Caching | `AudioCacheManager`: DB-indexed file cache with `KIND_CACHE`/`KIND_DOWNLOAD`, LRU by last access, span indexing | Media3 `SimpleCache` (256 MiB LRU) + `CacheDataSource`, key = `trackId|itag` | **Corrected**: real on-disk cache added; verified 6 MB written on device |
| Downloads | `DownloadService`, `SongDownloadManager`, offline availability, export to M4A/WebM | Not implemented on Android | Not in scope for this pass |
| ExoPlayer configuration | `ExoPlaybackPlayer.createPlayer`: custom `PlaybackLoadControl`, audio attributes, `WAKE_MODE_NETWORK`, becoming-noisy, audio session, renderers | `AndroidPlaybackEngine`: `DefaultLoadControl` (15 s / 45 s, 2 s start, 4 MiB, 30 s back-buffer), audio attributes, `WAKE_MODE_NETWORK`, becoming-noisy, seek increments | **Corrected**: load control, wake mode and back-buffer aligned |
| Playback engine initialisation | Lazy single player + secondary preload player, crossfade/replacement machinery, ~4 300 lines | Single ExoPlayer created with the graph, all commands posted to the main looper | Simpler by design; no second-player preloading |
| MediaSessionService | `MusicService : MediaLibraryService(), KoinComponent`, promoted notification provider, custom layout | `RevibePlaybackService : MediaSessionService`, default Media3 notification, `addSession()` | Aligned at the service level; Revibe uses the default notification layout |
| Queue architecture | `MusicQueue` in shared with snapshots, shuffle order, queue enqueue policies | `QueuePolicy` + `QueueEntry` in shared, origin-tagged rows, controller-owned index | Aligned principle (queue outside the player) |
| Autoplay | `RadioQueueBootstrap`, queue continuation, next-track preload | `AutoplayService` with InnerTubeX native queue continuation, appended after user rows | Aligned |
| Next / previous | Repeat-all wrap, 5 s restart threshold, queue-item skip | 3 s restart threshold, repeat-all wrap, auto skip recording | Minor constant difference; behaviour equivalent |
| Shuffle / repeat | Shuffle order in `MusicQueue`, repeat off/all/one | Controller shuffle keeps current row first, repeat off/all/one | Aligned |
| Seeking | `SeekableMediaSource`, position catch-up, warm replacement retargeting | ExoPlayer seek + 10 s/30 s increments, slider scrubbing | Aligned for progressive audio |
| Buffering | Custom load control with audio burst refill and 2 MiB budget | Load control above; default Media3 buffering otherwise | **Corrected** (see load control) |
| Audio focus | `AudioAttributes` + `appMayTakeAudioFocus()` app-op check + focus recovery | Media3 `handleAudioFocus = true`, becoming-noisy enabled | Partial: Revibe lacks the app-op fallback and screen-off focus recovery |
| Playback state sync | Position polling policy, `PlaybackProgressPolicy`, controller clock for casting | 500 ms progress ticks from the engine; controller owns position | Aligned for local playback |
| Background playback | Foreground `MediaLibraryService`, wake lock, task-removal policy | Foreground `MediaSessionService`, `WAKE_MODE_NETWORK`, keeps playing on task removal | Aligned; verified on device with screen off |
| Notification controls | Custom `PromotedMediaNotificationProvider` + action layout | Default Media3 media notification with prev/pause/next | Works; custom layout not required |
| Lock-screen controls | MediaSession + artwork provider | MediaSession + `CoilBitmapLoader`, verified on realme lock screen | Aligned |
| Bluetooth controls | `BluetoothA2dpMonitor`, audio-output recovery | Media3 media buttons via MediaSession; no A2DP monitor | Partial: buttons work through MediaSession, no route-recovery logic |
| Audio interruptions | Focus loss + screen-off recovery | Media3 focus handling; observed stop on focus loss | Aligned basic behaviour |
| Room / SQLite | Room 3 KMP, `@Database(exportSchema = true)`, versioned `DatabaseMigrations` | Android `SQLiteOpenHelper` (and JDBC on desktop) with the same logical schema; fresh-install DDL, no Android migration ladder | Accepted difference: Revibe's Android schema is new, so migrations start at v1 |
| DAO architecture | Room DAOs per aggregate (`DatabaseDao`) | Hand-written queries per aggregate inside `AndroidLibraryStore` | Accepted difference |
| Listening history | `HistoryStore`, stats, deletion helpers, scrobble integrations | `library`/`history` tables + `SyncEngine` push/pull, skip/completion recording | Aligned for local + sync |
| Playlists | Room + YouTube playlist import + auto playlists | SQLite + InnerTubeX import + Spotify/file import | Aligned |
| Liked songs | Room favourites + sync | `liked_songs` table + cloud sync | Aligned |
| Local files | MediaStore scan, local audio source, offline playback | `AndroidLocalLibrary` MediaStore scan, indexed 9 files on device | Aligned; verified on device |
| Artwork | Coil + custom `MediaArtworkProvider`, canvas cache | One shared Coil `ImageLoader` over the existing YouTube/MusicBrainz/Deezer resolvers; 25% memory cache, 256 MiB disk cache, retained covers, dynamic player colours and native/software blur | Aligned; device-verified (see `ANDROID_ARTWORK_ARCHITECTURE.md`) |
| Lyrics | `LyricsRepository`, provider search, editor autosave | `LyricsRepository` (LrcLib, LrcRed, Unison), TTML parser, timed highlighting | Aligned; verified on device |
| Playlist imports | `spotifyimport`, `playlistimport`, Tidal/Deezer/Amazon importers | Spotify archive parser, CSV/TXT/M3U/XSPF parser, Tidal/Deezer/Amazon not implemented | Partial by scope |
| Settings | `multiplatform-settings` + `Settings.shared` | SQLite-backed `SettingsRepository` with `StateFlow`; synced preferences | Aligned in effect |
| Authentication | Metrolist's own account/backup flows | Supabase GoTrue: email/password, Google PKCE, Keystore session, password recovery | Different systems by design (Revibe must match Windows) |
| User preferences | Settings + account backup | `user_preferences` table synced both ways; market, autoplay, search-history opt-in | Aligned for the required fields |
| Android permissions | Audio/notification/storage handled per feature | `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE(_MEDIA_PLAYBACK)`, `POST_NOTIFICATIONS`, `WAKE_LOCK`, `READ_MEDIA_AUDIO` (+ legacy storage) | Aligned |
| Error reporting | Crash activity, crash logs, `shared/crash` | None; failures surface as UI messages and logcat | Gap; deferred (no crash backend configured) |
| Performance | Baseline profile, `StartupPresentation`, caching, paged UI | Compose first-frame 2.4 s cold start, 214 MB PSS on the realme, 256 MiB media cache | Measured; no baseline profile yet |
| Equalizer / normalisation | `EqualizerAudioProcessor`, `NormalizationAudioProcessor`, silence skipping | None | Out of scope for this pass |
| Sleep timer / widgets / Android Auto / casting | Full implementations | None | Out of scope |
| Tests | Shared and Android tests across playback, queue, DB | 4 Robolectric Android tests, shared desktop suite, plus two-device sync tests | Aligned in approach; coverage is smaller |

## Corrected in this pass

These were changed in Revibe after the comparison, without copying Metrolist code:

1. **Media cache** — `SimpleCache` + `CacheDataSource` in `AndroidPlaybackEngine`, keyed
   by `trackId|itag` so expiring CDN URLs still hit. 256 MiB LRU in `cacheDir`.
2. **Audio-grade load control** — 15 s minimum / 45 s maximum buffer, 2 s start,
   4 MiB byte budget, 30 s retained back-buffer, time-over-size prioritisation.
3. **Network wake lock** — `setWakeMode(C.WAKE_MODE_NETWORK)` so Wi-Fi stays up with the
   screen off, which the foreground service now relies on.
4. **Seek increments** — 10 s back / 30 s forward, so system media buttons expose
   meaningful seek actions.
5. **Full-screen overlay input blocking** — taps that miss a control in the player,
   queue or lyrics no longer reach the navigation bar underneath (found on device).
6. **Player artwork/caching identity** — the same `trackId|itag` key is logged with each
   load, making the selected free format observable during device QA.

## Deliberately not aligned

- **Koin, Room, per-screen ViewModels, Navigation-Compose** — these are structural
  choices, not behaviour. Replacing working code would risk the Windows app and the
  existing tests for no user-visible gain.
- **SABR / Premium stream paths** — excluded by the free-account requirement.
- **Second-player preloading, crossfade, audio offload, equalizer, normalisation,
  silence skipping, sleep timer, downloads** — each is a substantial subsystem. They
  are recorded here as future work rather than half-implemented.
- **Crash reporting** — would need a backend decision.

## Verification

- `:androidApp:testDebugUnitTest` — 4 Robolectric tests pass.
- `:shared:desktopTest` — full desktop suite passes.
- Realme RMX3660 (Android 15, API 35): playback, background screen-off, lock screen,
  notification, queue, lyrics, local files, search, cache writes and cross-device sync.
