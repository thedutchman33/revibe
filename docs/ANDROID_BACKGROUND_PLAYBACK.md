# Android background playback: root cause and device evidence

Device: Realme RMX3660 (Realme UI, Android 15), debug build
`com.revibe.android.debug`; ADB over Wi-Fi for the 32-minute run and USB for
the controlled network cut.

## Symptom

Playback paused after roughly one to two minutes with the screen locked. The
media notification and lock-screen controls also disappeared. Unlocking and
returning to Revibe restored playback, but only after the session had been
recreated.

## Actual root cause

This was a foreground-service lifecycle failure at the queue-row boundary, not
a missing wake lock and not (on this device) an OEM audio-focus loss.

`PlayerController.loadCurrent()` called `engine.stop()` whenever the queue row
changed. `AndroidPlaybackEngine.stop()` calls `ExoPlayer.stop()` and clears the
media item, which leaves ExoPlayer in `STATE_IDLE` with `playWhenReady=false`.
Media3 considers a session "user engaged" only while `playWhenReady` is true and
the player is `READY` or `BUFFERING`. At that point it demotes the
`MediaSessionService` from the foreground. The next row then tries to promote
the service again, but the app is already in the background.

The device log shows exactly that sequence at the transition:

```text
12:40:36.559  abandonAudioFocus ... (engine.stop set playWhenReady=false)
12:40:36.779  Background started FGS: Disallowed ... uidState: SVC ... code:DENIED
12:40:36.779  startForegroundService() not allowed due to mAllowStartForeground false
12:40:36.810  Service.startForeground() not allowed ... mAllowStartForeground false
12:41:36.631  Stopping service due to app idle ... RevibePlaybackService
12:41:36.643  MediaSessionStack: removeSession
```

Once the service was stopped, the notification and lock-screen controls were
removed with the session. Keeping the idle notification
(`SHOW_NOTIFICATION_FOR_IDLE_PLAYER_ALWAYS`) did not help because the state was
`IDLE`/paused and Media3 still handed foreground management back to the OS.

The lock-screen screenshot taken after the failure showed no media controls.
The screenshot after the fix is
[`17-background-32min-lock.png`](evidence/realme/17-background-32min-lock.png).

## Audio focus investigation

The captured 12:40 failure is fully explained by the foreground-service
demotion: the service stop happens even when focus is still granted. Revibe's
custom focus logs did not record a screen-off focus pause during the 32-minute
run. That makes the focus pause from Metrolist issue #4488 a real risk on this
ROM family, but not the observed cause of this failure.

That issue (and Metrolist's current `ExoPlaybackPlayer`) still matters because
Oppo/Realme/Xiaomi ROMs can revoke focus around screen-off and send focus back
on wake. Revibe now owns audio focus instead of using Media3's default
`handleAudioFocus=true`:

- A transient/duckable loss only ducks; it does not pause.
- A transient loss while `PowerManager.isInteractive` is false and
  `AudioManager.mode` is normal is treated as the OEM screen-off event and
  ignored; focus is requested again and playback continues.
- A transient/permanent loss in `MODE_IN_CALL`, `MODE_IN_COMMUNICATION` or
  `MODE_RINGTONE` still pauses immediately.
- A transient loss while the screen is interactive waits 800 ms, so a loss sent
  just before `ACTION_SCREEN_OFF` can be cancelled by the screen-off broadcast.
- Permanent loss still pauses and does not resume on a later focus gain. When the screen is off, there is no call mode and no other app is audible, a screen-off recovery retries the focus request after 800 ms, like Metrolist's `ExoPlaybackPlayer`.
- A user pause abandons the focus request, including after a transient loss
  where `hasAudioFocus` was already false.
- `setHandleAudioBecomingNoisy(true)` remains in place for headphone/Bluetooth
  removal.

The engine logs every focus request/change/abandon with the audio mode,
screen-interactive state, playback state and position, plus player state,
service lifecycle and player errors.

## Changes

- `shared/src/commonMain/kotlin/com/revibe/playback/PlaybackEngine.kt`:
  `keepPlayingAcrossLoads` defaults to `false`, so Windows playback is unchanged.
- `shared/src/commonMain/kotlin/com/revibe/playback/PlayerController.kt`: skip
  `engine.stop()` on row changes only when the engine supports continuous loads.
- `shared/src/androidMain/kotlin/com/revibe/playback/AndroidPlaybackEngine.kt`:
  reports `keepPlayingAcrossLoads=true`; owns the audio-focus request and screen
  receiver; keeps `WAKE_MODE_NETWORK` because remote tracks are streamed.
- `androidApp/src/main/kotlin/com/revibe/android/playback/RevibePlaybackService.kt`:
  forces foreground notification updates while `playWhenReady` is true, retries
  promotion while playing, and logs service/player lifecycle.
- `androidApp/src/main/kotlin/com/revibe/android/MainActivity.kt`: starts the
  service on every `onStart`, not only cold start.

Wake mode comparison:

- **BitChord** uses `WAKE_MODE_LOCAL` because it feeds direct/USB output from its
  own process; its normal output gets a wake lock from the audio server.
- **Metrolist** uses `WAKE_MODE_NETWORK` for streamed remote audio.
- **Revibe** streams every remote track, so `WAKE_MODE_NETWORK` is the applicable
  mode. Local mode was deliberately not copied.

## Physical tests

### 32 minutes locked (pass)

The phone stayed locked from 12:56:25 to 13:29:28 with 64 samples in
[`background-32min-samples.log`](evidence/realme/background-32min-samples.log):

- `isForeground=true` in all 64 samples; `isForeground=false` in none.
- 62 `PLAYING` samples; 1 `STOPPED` sample at 13:11:39 during a queue-row
  transition (the new row was playing again by the next sample); 1 `PAUSED`
  sample during the real incoming call below.
- Playback crossed multiple tracks and continued after the 32-minute window.
- Lock screen showed the Revibe card with previous/play/next controls; see
  [`17-background-32min-lock.png`](evidence/realme/17-background-32min-lock.png).

### Real incoming call (pass)

A real call arrived at 13:27. Telecom requested ringtone focus at 13:27:09, the
media session reported `PAUSED` at 13:27:24 while staying foreground, and
returned to `PLAYING` at 13:27:55 after the missed call. This is the requested
call/focus test using the actual phone call path, not a synthetic broadcast.

### Screen off/on (pass)

Repeated `ACTION_SCREEN_OFF`/`ACTION_SCREEN_ON` transitions during the run kept
the service foreground and the session alive. The cycle did not produce a
transient focus loss on this ROM in the captured trace.

### Swipe away from Recents (OEM limitation)

A swipe-up clear on the Revibe card removed the task and **Realme's Athena task
killer killed the process at 13:35:07 despite active audio and an FGS**:

```text
Athena SwipeUpClearAction: audio is playing: packageName:com.revibe.android.debug
OplusClearSystemService: K [... com.revibe.android.debug ...] with swipe up
Process com.revibe.android.debug (pid 9343) has died: prcp FGS
```

The old process therefore never ran `onTaskRemoved()`. Android restarted the
service (`START_STICKY`), but it came up paused/without the old player state and
the new service stopped itself. This is an OEM task-cleaner behavior, not the
track-boundary FGS bug fixed above; a separate playback process or locking the
app in Recents would be required to survive that kill. It is documented here as
an unresolved limitation rather than claimed as passing.

### Headphone/Bluetooth removal (pass)

Sony WH-CH520 over A2DP, screen locked and playing. Turning Bluetooth off (the
adapter-level command is the only disconnect this ROM exposes to the shell) at
13:54:17 made ExoPlayer pause immediately:

```text
13:54:17.228 isPlaying=false pwr=false focus=true focusPaused=false pos=148022
13:54:17.237 focus abandon (player paused)=GRANTED mode=NORMAL
```

The audio route moved back to speaker/earpiece, but `pwr=false` kept the song
from leaking out of the phone speaker. Re-enabling Bluetooth reconnected the
headset and the session stayed `PAUSED`; pressing play at 13:56:04 resumed on
`bt_a2dp` at the same position. Evidence:
[`bluetooth-headset-disconnect.log`](evidence/realme/bluetooth-headset-disconnect.log).

### Network interruption/recovery (pass)

Run over USB ADB so the test transport survives the cut. With the headset
connected and the screen locked, Wi-Fi and mobile data were both disabled
(`wifi_on=0`, `mobile_data=0`) during playback. The buffered audio drained,
then the engine reported:

```text
14:14:03.109 player error ERROR_CODE_IO_NETWORK_CONNECTION_FAILED: Source error
14:14:03.109 source error ERROR_CODE_IO_NETWORK_CONNECTION_FAILED; recovery 1/20
14:14:03.126 state=IDLE pwr=true focus=true interactive=false pos=13473
```

It kept the focus request and the service's play intent (`pwr=true`) and waited
for connectivity. After Wi-Fi returned at 14:14:12, it retried at 14:14:14.600
and resumed the same track at the failure position:

```text
14:14:14.609 state=BUFFERING pwr=true focus=true interactive=false pos=13473
14:14:16.859 state=READY pwr=true focus=true interactive=false pos=13474
14:14:16.897 isPlaying=true pwr=true focus=true focusPaused=false pos=13474
```

A second run with the screen on passed the same way
([run 1](evidence/realme/network-loss-recovery-run1.log)); the screen-off run is
[`network-loss-recovery-run2.log`](evidence/realme/network-loss-recovery-run2.log).

One earlier wireless-only cut stayed offline past the engine's 5-minute
recovery window because its scheduled Wi-Fi restore died with the wireless ADB
transport. The session then surfaced `Source error` and did not auto-resume;
pressing play recovered it. That is the designed cap, not a successful
recovery, and it is why the controlled runs above used USB.
