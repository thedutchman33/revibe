# Android artwork architecture

Revibe's Android artwork pipeline now matches Metrolist's model: one Coil
`ImageLoader` owns memory and disk caching, network policy and fallbacks; the
existing Revibe providers still decide which URL is the cover. This document
records the implementation, the comparison with Metrolist and the on-device
results.

The comparison was written after reading Metrolist's
[`docs/rendering.md`](https://github.com/MetrolistGroup/Metrolist/blob/main/docs/rendering.md),
`AppImageLoader.kt`, `DownloadedArtwork.kt`, `MediaArtworkProvider.kt`,
`LibraryCovers.kt`, `ArtworkUrl.kt`, `ArtworkSizingInterceptor.kt`,
`ArtworkColorRequest.kt` and `LegacyArtworkBlur.kt`. Revibe's code is an
independent implementation; no Metrolist source was copied.

> The request referenced `DownloadUtil.kt`. Metrolist's current `main` no longer
> has that path; the equivalent responsibilities now live in
> `androidApp/src/main/kotlin/com/metrolist/android/playback/DownloadedArtwork.kt`
> and `SongDownloadManager.kt`. Those are the files compared below.

## Revibe files

| File | Responsibility |
| --- | --- |
| `shared/src/androidMain/kotlin/com/revibe/image/RevibeImageLoader.kt` | The process-wide Coil loader: 25% memory cache, 256 MiB disk cache, HTTPS-only HTTP policy, 12 MiB response cap, transient retry, response validation, retained-cover fallback and `DeDupeConcurrentRequestStrategy`. |
| `shared/src/androidMain/kotlin/com/revibe/image/RetainedArtworkStore.kt` | Persistent WEBP covers in `filesDir/artwork-retained`, keyed by the stable identity, capped at 240 files / 64 MiB. |
| `shared/src/androidMain/kotlin/com/revibe/image/AndroidArtworkLoader.kt` | Revibe's `ArtworkLoader` implementation on top of the same Coil loader: palette extraction, size-aware decode, rendition fallbacks, in-flight de-duplication and retained-file last resort. |
| `shared/src/commonMain/kotlin/com/revibe/image/ArtworkIdentity.kt` | `canonicalArtworkKey` (stable identity) and `fallbackArtworkKey` (separate cache entry for a lower rendition). |
| `shared/src/commonMain/kotlin/com/revibe/image/ArtworkMaterialColors.kt` | Material 3 colour roles from the artwork seed for player surfaces. |
| `androidApp/src/main/kotlin/com/revibe/android/ui/Artwork.kt` | Coil `AsyncImage` card/song/artist/playlist requests plus the blurred background. |
| `androidApp/src/main/kotlin/com/revibe/android/ui/ArtworkBlur.kt` | API 31+ detection and the cached 96 px software blur used before Android 12. |
| `androidApp/src/main/kotlin/com/revibe/android/playback/CoilBitmapLoader.kt` | Media3 notification/lock-screen artwork at 512 px through the same cache. |
| `shared/src/androidMain/kotlin/com/revibe/AndroidGraph.kt` | Creates the single loader and passes it to the artwork loader and Media3. |
| `androidApp/src/main/kotlin/com/revibe/android/RevibeApplication.kt` | Installs that loader as Coil's singleton before the UI starts. |
| `shared/src/commonTest/kotlin/com/revibe/image/ArtworkIdentityTest.kt` | Identity coverage for Google sizes, video renditions, signed queries and local URIs. |

The provider chain is unchanged: `ArtworkResolver` still prefers catalogue
artwork, then MusicBrainz/Cover Art Archive, then Deezer. Only the transport,
cache and rendering layers changed. Desktop still uses
`SkiaArtworkLoader` and the shared `Artwork` composable.

## Request, identity and cache flow

1. The UI passes the catalogue URL to `artworkImageRequest`.
2. `highResolutionArtworkUrl` promotes it to a large rendition.
3. `canonicalArtworkKey` removes signatures, size suffixes, size query
   parameters and video renditions. The disk key is stable; the memory key adds
   the target size so a 48 dp row never receives a 1200 px bitmap.
4. Coil serves memory, then disk, then the network.
5. A network failure tries the existing `artworkLoadCandidates` (maxres → hq →
   mq), then the retained WEBP. A successful decode is written to the retained
   store asynchronously.
6. The UI receives a 180 ms fade-in. The composable is keyed by URL, so changing
   tracks removes the previous cover before the next one loads.

Sizes are explicit where they matter: player cover 1200 px, blurred background
512 px on API 31+ and 192 px for the software path, notification 512 px. Cards
leave sizing to Coil's measured constraints.

Limits and validation:

- HTTPS only, no user-info, maximum 12 MiB.
- 408/429/5xx retried twice with a short backoff.
- Images smaller than 48 px are rejected everywhere; requests of 256 px or more
  reject images smaller than 160 px so a thumbnail cannot fill the player.
- Invalid/truncated images become a Coil error and fall through to the retained
  cover or the gradient/letter placeholder.
- One in-flight entry per stable key + size in `AndroidArtworkLoader`, and Coil's
  network de-duplication for identical simultaneous requests.

## Metrolist comparison

| Concern | Metrolist | Revibe Android |
| --- | --- | --- |
| Loader | One Coil `ImageLoader` in `AppImageLoader.kt`; 25% memory cache, resizable disk cache, OkHttp network fetcher. | One Coil loader in `RevibeImageLoader.kt`; 25% memory cache, 256 MiB disk cache, OkHttp fetcher. Installed as the Coil singleton in `RevibeApplication`. |
| Stable identity | `ArtworkUrl.kt` builds retained/display identities, ignores revisions, query strings, sizes and video renditions; legacy keys remain readable. | `ArtworkIdentity.kt` builds one canonical identity and uses it for disk and retained files. The primary rendition always keeps that key; fallback renditions use a separate key so a small image cannot poison the full-resolution entry. |
| Size strategy | Size-bucketed display URLs (256/544/1200/2400) plus `ArtworkSizingInterceptor` verified-source and undersized-cache repair. | High-resolution source URL; per-target memory keys and exact Coil sizing; <160 px rejected for large requests. Revibe does not maintain multiple display URL buckets or a verified-source marker. |
| De-duplication | `DeDupeConcurrentRequestStrategy` for identical network fetches. | Same strategy plus `CompletableDeferred` de-duplication in `AndroidArtworkLoader` for palette/card requests. |
| Failures | Retained-cover fallback interceptor, network checks, size repair, response limits. | Rendition fallback → retained WEBP → placeholder; HTTPS-only, 12 MiB cap, two transient retries, 404/decoder failures logged and surfaced as the placeholder. |
| Offline/download covers | `DownloadedArtwork.kt` retains a 544 px PNG for downloaded songs; `MediaArtworkProvider` exposes cached/retained covers to notifications and Android Auto. | Revibe has no music-download feature. `RetainedArtworkStore` keeps every successfully loaded cover (240 files / 64 MiB) and is the offline fallback for library, player and notification surfaces. Local files keep their `content://` album art. |
| Notification | Media3 + `MediaArtworkProvider` + `CoilBitmapLoader`; 512 px requests and cache-key reuse. | Media3 `CoilBitmapLoader` at 512 px through the same shared loader; no content provider is needed because Revibe does not expose artwork to other apps. |
| Collection covers | `LibraryCovers.kt`: built-in drawable covers, user overrides ahead of resources, shared across widgets/Auto. | Revibe has no built-in collection-cover resources. Playlist covers resolve from the first track with artwork (or the tinted letter tile); user-selected covers are not a feature. The shared `MediaItem.imageUrl` provider path is preserved. |
| Player transitions | Keeps the current track/cover until the next cover or mini-player preview is ready; crossfades metadata. | Clears the old cover immediately when the track URL changes (keyed composition) and fades in the new one. `currentArtworkTrackId` prevents a provider-resolved cover from the previous track being painted. |
| Dynamic colour | Full MaterialKolor scheme from the artwork seed in `PlayerColorExtractor`/theme. | `ArtworkMaterialColors` derives primary/container/secondary roles from the current cover for the player play button, lyrics card and tinted scrims. Revibe deliberately keeps its fixed lime visual language outside those artwork-led surfaces instead of replacing the whole app theme.
 |
| Blur | Native RenderEffect on API 31+; `LegacyArtworkBlur.kt` uses a 128 px bitmap, pixel blur on `Dispatchers.Default`, 4-entry cache. | Native `Modifier.blur` on API 31+; below API 31 `ArtworkBlur.kt` reduces to 96 px, runs a separable box blur on `Dispatchers.Default`, caches 6 results and never blurs in a draw callback. Expanded player, mini-player and lyrics all use it. |
| Desktop | KMP artwork/theme abstractions. | `SkiaArtworkLoader` and the shared desktop `Artwork` composable are unchanged. |

## Realme test results

Device: Realme RMX3660, Android 15 (API 35), 1080 × 2400, package
`com.revibe.android.debug`. Evidence is in
`docs/evidence/realme/` and is listed in
[`ANDROID_DEVICE_VERIFICATION.md`](ANDROID_DEVICE_VERIFICATION.md).

| Check | Result |
| --- | --- |
| Real song covers | Pass — every visible search result for "Arijit Singh" rendered a real cover after the retry/referer hardening (`22-artwork-search.png`). |
| Real artist images | Pass — every visible artist result rendered a photo (`23-artwork-artists.png`). |
| Album artwork | Pass — `The Arijit Singh Collection` card and detail hero rendered (`30`, `31`). |
| Playlist covers | Pass — `Windows commute` library rows and detail hero rendered from the first track (`27`, `32`). The previous letter-tile cache bug is gone. |
| Player artwork and transitions | Pass — large square cover, per-track palette, no stale cover after Next; screenshots `17`, `18`, `19`, `33`. |
| Lyrics and mini-player blur | Pass — native blurred artwork behind both (`20`, `26`, `33`). |
| Notification artwork | Pass — media card rendered the cover; Media3 requested a 90 × 90 notification bitmap after the 512 px decode (`24`). |
| Offline fallback | Pass — with app HTTP blackholed to `127.0.0.1:9`, the Library and player still rendered cached and retained covers; a fresh search had no results (`25`, `26`). |
| URL change | Pass — the saved Windows commute URL was replaced by a signed variant with expiry/signature query parameters; the cover still resolved from the canonical entry (`27`). |
| Failed request | Pass — a nonexistent video cover returned HTTP 404, produced the letter placeholder and no crash (`28`); logs identify the 404. |
| Playlist save | Pass — saving a searched playlist via the heart created a real 24-song playlist; `liked_albums` still contains only the one real album (`34`–`36`). |
| Cache pressure | 21.8 MiB Coil disk cache and 944 KiB retained covers after the browsing session. |
| Memory | 233,273 kB PSS / 270,176 kB RSS after search, library and player browsing; Graphics 53,608 kB. |
| Tests | `ArtworkIdentityTest` (7 cases), provider/artwork desktop tests and `assembleDebug` pass. |

### Limitations

- The software-blur path was not exercised on a physical API 29/30 device; only
  Android 15 hardware was available. It is compiled and code-reviewed, but the
  fallback should be checked on an older phone.
- Revibe has no offline download feature, so retained covers back cached/local
  playback rather than a per-download artwork bundle.
- Revibe does not yet do Metrolist's verified-source upgrade of an undersized
  cached rendition; it rejects undersized large-request images instead.
- Global MaterialKolor theming was intentionally not adopted because Revibe's
  fixed lime/black identity is a product constraint; dynamic Material roles are
  scoped to artwork-led player surfaces.
