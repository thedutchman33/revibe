# Realme device verification (2026-11-28)

Background-playback follow-up (2026-11-30): see
[ANDROID_BACKGROUND_PLAYBACK.md](ANDROID_BACKGROUND_PLAYBACK.md) for the
foreground-service root cause, the 32-minute locked run, the real-call focus
test, and the Sony WH-CH520 Bluetooth-disconnect and controlled network-loss
recovery tests.

## Device

| Field | Value |
| --- | --- |
| Manufacturer | realme |
| Model | RMX3660 |
| Build | RMX3660_15.0.0.1620(EX01) |
| Android | 15 (API 35) |
| Display | 1080 × 2400 @ 480 dpi |
| ABI | arm64-v8a |
| Connection | Wireless debugging (`adb-…_adb-tls-connect._tcp`); USB ADB for the controlled network-recovery test |

APK: `androidApp/build/outputs/apk/debug/androidApp-debug.apk` (27.6 MiB),
`com.revibe.android.debug`, debug-signed, Supabase publishable credentials baked in from
`REVIBE_SUPABASE_URL` / `REVIBE_SUPABASE_ANON_KEY`.

## Results

| Area | Check | Result |
| --- | --- | --- |
| Auth | Register with email/password | Pass — session created, profile/preferences rows written |
| Auth | Logout | Pass — local library retained, form returns |
| Auth | Email/password login again | Pass |
| Auth | Session restore after `adb install -r` and force-stop | Pass — Keystore session, no re-login |
| Auth | Google sign-in launch | Pass up to Google's account chooser; not completed (no account selected) |
| Auth | Google cancel | Pass — "Google sign-in was cancelled.", form usable immediately |
| Auth | Password-recovery deep link failure | Pass — visible toast, deep link registered |
| Auth | Password-recovery email delivery | Not tested — needs an inbox and SMTP delivery |
| Music | InnerTubeX search | Pass — songs/albums/artists/playlists, live results |
| Music | Online playback | Pass — multiple tracks, itag 251 Opus, 48 kHz |
| Music | Album / artist / playlist pages | Pass |
| Music | Artwork | Pass — YouTube, MusicBrainz/Deezer fallbacks |
| Music | Lyrics | Pass — timed lines with highlighting; empty state for obscure tracks |
| Music | Local files | Pass — 9 MediaStore tracks indexed, one loaded |
| Playback | Play/pause, next, previous, seek | Pass — seek to 2:51, system next changed track |
| Playback | Shuffle / repeat | Pass — both toggled on, changed queue order |
| Playback | Queue | Pass — list, current highlight, remove, autoplay toggle |
| Playback | Autoplay | Pass — toggled; refill logic shared with desktop |
| Playback | Buffering / long playback | Pass — buffered seeks; played across several tracks |
| Integration | Background playback, screen off | Pass — 32 min locked across track changes, service foreground in 64/64 samples; [root cause and evidence](ANDROID_BACKGROUND_PLAYBACK.md) |
| Integration | Lock-screen controls | Pass — artwork, title, prev/pause/next after 32 min; [screenshot](evidence/realme/17-background-32min-lock.png) |
| Integration | Notification controls | Pass — media card with prev/pause/next |
| Integration | Media-button path (headset/Bluetooth) | Pass via `cmd media_session dispatch next` |
| Integration | Bluetooth routing / disconnection | Pass — Sony WH-CH520 A2DP; Bluetooth off at 13:54:17 paused playback with no speaker fallback and abandoned focus; reconnect stayed paused, play resumed on the headset; [log](evidence/realme/bluetooth-headset-disconnect.log) |
| Integration | Network interruption / recovery | Pass — controlled Wi-Fi + mobile-data cuts with screen off (15 s) and screen on (43 s); IO error at the stall position, automatic resume on the same track after restore; [screen-off log](evidence/realme/network-loss-recovery-run2.log) |
| Integration | Audio focus interruption | Pass — real incoming call paused at 13:27:24 and resumed at 13:27:55; [details](ANDROID_BACKGROUND_PLAYBACK.md) |
| Integration | Swipe away from Recents while playing | Fail on this ROM — Realme Athena kills the process despite audio/FGS; documented limitation |
| Integration | Headphone unplug | Not tested — no wired headset; the Bluetooth/A2DP disconnect above is covered |
| Integration | Battery optimisation | Not whitelisted; no system setting changed. Revibe relies on the foreground service |
| Sync | Like on Android → Postgres | Pass — row verified through PostgREST |
| Sync | Playlist/like/history from desktop stack → Android | Pass — appeared after `Sync now` |
| Sync | Desktop-created track in Home "Recently played" | Pass |
| Sync | Device row | Pass — `realme RMX3660 · Android`, `Android 15 · RMX3660` |
| Sync | Offline queue then reconnect | Covered by automated two-device tests; not re-run on the phone |
| UI | Spotify patterns (chips, shortcut grid, library rows, mini-player) | Pass |
| UI | Landscape rotation | Pass — layout reflows; the account screen is vertically cramped but scrolls |
| UI | Full-player overlay input leak | Found and fixed |
| UI | Auth form stuck after browser cancel | Found and fixed |
| Perf | Cold start (`am start -W`) | 2.4 s warm, 3.0 s first launch after install |
| Perf | PSS after browsing + playback | 233 MB after the artwork pass (earlier pass ~214 MB) |
| Stability | Crashes / ANRs | None in logcat |

## Second UI pass (verified on device)

| Change | Result |
| --- | --- |
| Playlist rows show each song's artwork (previously only a track number) | Pass |
| Mini-player and full-player artwork changes with every track; artwork-less tracks get a distinct per-song letter tile | Pass |
| Playlist covers in Your Library come from the first track with artwork | Pass |
| Your Library gains a flat, recency-sorted **All** tab (default); type labels replace section headings | Pass |
| Create (+) offers both desktop options: new playlist and TuneMyMusic import | Pass |
| TuneMyMusic import screen explains the export flow and opens TuneMyMusic in the browser | Pass |
| Home genre chips (Bollywood, Indie, …) show that category's shelves instead of leaving Home unchanged | Pass (Bollywood, Indie) |
| Playlist detail: pinned Find-in-playlist search, sort menu, per-song menu | Pass |
| Full player: large square artwork, blurred backdrop, live lyrics preview card | Pass |
| Settings → Check updates | Pass — reports "latest release (v1.3.2) has no Android APK yet" |
| APK download and package-installer handoff | Not exercised — no Android APK is published on the channel yet |

## Artwork pass (2026-11-28)

One shared Coil loader now serves cards, player, lyrics, blur, offline fallback
and the Media3 notification. Implementation and the Metrolist comparison:
[`ANDROID_ARTWORK_ARCHITECTURE.md`](ANDROID_ARTWORK_ARCHITECTURE.md).

| Area | Check | Result |
| --- | --- | --- |
| Artwork | Song search covers | Pass — every visible row loaded |
| Artwork | Artist images | Pass — every visible row loaded |
| Artwork | Album cover card + detail | Pass |
| Artwork | Playlist cover rows + detail | Pass — first-track art, no letter tiles |
| Player | Large cover, palette, blur | Pass — expanded player, mini-player, lyrics |
| Player | Track transition | Pass — new cover/palette at 150 ms, no previous-track cover |
| Cache | Rotated/signed artwork URL | Pass — canonical key still resolved the cover |
| Cache | Offline library/player | Pass — retained/disk covers rendered; fresh search failed cleanly |
| Library | Searched playlist saved via heart | Pass — copied as a real 24-song playlist, opens as **Playlist**, and no liked-album row is created |
| Library | Legacy playlist-as-album cleanup | Pass — only `The Arijit Singh Collection` remains in `liked_albums`; `Parinda…` now appears as a Playlist |
| Detail | Catalog playlist header | Pass — top bar reads **Playlist**, not Album |
| Errors | 404 cover | Pass — placeholder row, HTTP 404 logged, no crash |
| Notification | Media artwork | Pass — 512 px decode, media card rendered |
| Memory | PSS after browsing | 233 MB PSS / 270 MB RSS; Coil disk cache 21.8 MiB, retained 944 KiB |
| Compatibility | Desktop artwork | Pass — provider/image tests, Skia loader untouched |
| Compatibility | API 29/30 software blur | Not tested — no pre-Android-12 device available |

## Screenshots

All captured with `adb exec-out screencap` from the phone.

| File | Shows |
| --- | --- |
| [01-home.png](evidence/realme/01-home.png) | Home, signed in, Spotify-style shelves |
| [02-album-playing-like.png](evidence/realme/02-album-playing-like.png) | Album playing, liked track, mini-player |
| [03-lock-screen-controls.png](evidence/realme/03-lock-screen-controls.png) | Lock-screen media card |
| [04-notification-controls.png](evidence/realme/04-notification-controls.png) | Notification shade media controls |
| [05-lyrics.png](evidence/realme/05-lyrics.png) | Timed lyrics with highlight |
| [06-library-cross-device.png](evidence/realme/06-library-cross-device.png) | Library containing the desktop-created "Desktop live …" playlist |
| [07-landscape.png](evidence/realme/07-landscape.png) | Landscape layout on the account screen |
| [08-library-all.png](evidence/realme/08-library-all.png) | Your Library with All tab, playlists and covers |
| [09-create-playlist-sheet.png](evidence/realme/09-create-playlist-sheet.png) | Create playlist / import choices |
| [10-playlist-detail.png](evidence/realme/10-playlist-detail.png) | Playlist detail with artwork rows, search and sort |
| [11-player-lyrics-preview.png](evidence/realme/11-player-lyrics-preview.png) | Full player with full-bleed art and lyrics preview |
| [12-tunemymusic-import.png](evidence/realme/12-tunemymusic-import.png) | TuneMyMusic import screen |
| [13-update-settings.png](evidence/realme/13-update-settings.png) | Update check in Settings |
| [14-home-category.png](evidence/realme/14-home-category.png) | Bollywood chip showing category shelves |
| [16-artwork-home.png](evidence/realme/16-artwork-home.png) | Home with cached/played covers and blurred mini-player |
| [17-artwork-player.png](evidence/realme/17-artwork-player.png) | Expanded player, large cover and artwork colours |
| [18-artwork-transition.png](evidence/realme/18-artwork-transition.png) | Next-track transition after 150 ms |
| [19-artwork-next.png](evidence/realme/19-artwork-next.png) | New track cover, background and palette |
| [20-artwork-lyrics.png](evidence/realme/20-artwork-lyrics.png) | Lyrics over blurred artwork |
| [21-artwork-library.png](evidence/realme/21-artwork-library.png) | Library covers after the Coil migration |
| [22-artwork-search.png](evidence/realme/22-artwork-search.png) | Real song covers in search |
| [23-artwork-artists.png](evidence/realme/23-artwork-artists.png) | Real artist images in search |
| [24-artwork-notification.png](evidence/realme/24-artwork-notification.png) | Media notification artwork |
| [25-artwork-offline-library.png](evidence/realme/25-artwork-offline-library.png) | Offline library covers (network blackholed) |
| [25-artwork-offline-search.png](evidence/realme/25-artwork-offline-search.png) | Fresh search fails cleanly while offline |
| [26-artwork-offline-player.png](evidence/realme/26-artwork-offline-player.png) | Offline player cover from cache |
| [27-artwork-url-change.png](evidence/realme/27-artwork-url-change.png) | Signed/rotated URL still resolves the cover |
| [28-artwork-failed-request.png](evidence/realme/28-artwork-failed-request.png) | 404 cover shows the letter placeholder |
| [29-artwork-restored.png](evidence/realme/29-artwork-restored.png) | Library after restoring the test URL |
| [30-artwork-final-library.png](evidence/realme/30-artwork-final-library.png) | Final All tab; stale playlist-as-album rows removed |
| [17-background-32min-lock.png](evidence/realme/17-background-32min-lock.png) | Revibe controls still on the lock screen after 32 minutes |
| [18-background-lock-controls.png](evidence/realme/18-background-lock-controls.png) | Lock-screen controls immediately after a track transition |
| [31-artwork-album-detail.png](evidence/realme/31-artwork-album-detail.png) | Album hero and song-row artwork |
| [32-artwork-playlist-detail.png](evidence/realme/32-artwork-playlist-detail.png) | Playlist hero and row artwork |
| [33-artwork-final-player.png](evidence/realme/33-artwork-final-player.png) | Final expanded player with dynamic Material roles |
| [34-artwork-library-saved-playlist.png](evidence/realme/34-artwork-library-saved-playlist.png) | All tab: searched playlist saved as Playlist, one real Album |
| [35-artwork-saved-playlist-detail.png](evidence/realme/35-artwork-saved-playlist-detail.png) | Saved catalog playlist as a local 24-song playlist |
| [36-artwork-catalog-playlist.png](evidence/realme/36-artwork-catalog-playlist.png) | Catalog playlist detail with corrected **Playlist** header |

## Reproduce

```bash
export REVIBE_SUPABASE_URL=...        # publishable project URL
export REVIBE_SUPABASE_ANON_KEY=...   # publishable/anon key
./gradlew :androidApp:assembleDebug \
  -PrevibeSupabaseUrl="$REVIBE_SUPABASE_URL" \
  -PrevibeSupabaseAnonKey="$REVIBE_SUPABASE_ANON_KEY"
"$ANDROID_HOME/platform-tools/adb" install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

Pass `-P` properties explicitly: a long-running Gradle daemon can keep a stale environment and
silently bake blank credentials into `RevibeBuildInfo`.
