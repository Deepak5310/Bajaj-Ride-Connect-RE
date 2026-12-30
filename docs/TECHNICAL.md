# Technical guide

[Back to the README](../README.md)

## Build and install

The app uses Kotlin, Jetpack Compose and Material 3. The minimum SDK is 29
(Android 10). See [app/build.gradle.kts](../app/build.gradle.kts) for the SDK
versions and [Android CI](../.github/workflows/build.yml) for the build environment.

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Use `.\gradlew.bat` on Windows. **My Pulsar Debug** (`com.bajaj.rideconnect.re.debug`)
installs alongside **My Pulsar** (`com.bajaj.rideconnect.re`). The debug icon has
a blue background. Each app has separate permissions, settings and saved bike data.
Exit one HUD before opening the other to avoid overlapping controls and competing
Bluetooth connections.

Launch the app manually. Android 12 and later
require Nearby devices access to scan and connect. On Android 10 and 11,
location access enables scanning. The floating dock needs **Display over other apps**.
Notification access lets the app follow active media sessions. On Android 13 and
later the app also requests permission to show the foreground service notification.

### Manual release APK

Open **Actions → Android Release → Run workflow**, select `main` and
start the run. Download the APK from **Artifacts** on the run summary.
The [release workflow](../.github/workflows/release.yml) runs both JVM suites,
release lint and the optimized APK checks. It skips the debug APK and emulator.
The run summary includes the downloadable APK's SHA-256 checksum.

With no signing secrets, the artifact is `app-release-unsigned.apk`. Sign it
before installing. For an installable `app-release.apk`, add these repository
secrets under **Settings → Secrets and variables → Actions**.

| Secret | Value |
| --- | --- |
| `RELEASE_KEYSTORE_BASE64` | Base64-encoded release keystore |
| `RELEASE_STORE_PASSWORD` | Keystore password |
| `RELEASE_KEY_ALIAS` | Signing key alias |
| `RELEASE_KEY_PASSWORD` | Key password, even if it matches the store password |

Partial configuration or failed signature verification stops the upload.
Keep the signing key backed up and use the same key for future updates.

## HUD and playback

- Google Maps handles navigation. If unavailable, the app tries a map intent.
  The landscape dock targets 30% of the available width with a 192 dp minimum.
  The draggable capsule is the default. Enable **Smart Edge** in Ride settings
  to use a compatible landscape cutout. The upper strip shows playback progress
  and the lower strip shows the track title and Bluetooth status. Volume changes
  replace the title for 1.5 seconds. Both tap targets extend to at least 48 dp.
  Portrait and displays without enough space use the draggable capsule.
  Its relative position, the pin and collapsed state survive restarts.
- The 12-second collapse timer stops during touch, seeking, bike selection, settings and diagnostics.
  **Keep HUD open** in Ride settings disables the timer. The capsule briefly
  shows track changes, link status and volume.
- Locking the screen pauses HUD rendering. During playback, the one-second
  ticker runs only for a visible timeline or a linked cluster. It estimates
  elapsed time from the latest player callback and catches up when the dock
  reopens. Seeking requires player support and a positive duration.
- The cluster reuses encoded track metadata between ticks. Each queued write
  has its own frame. Duplicate frames within one second share a write.
- The playing Android session takes priority, followed by the current session
  and then the first available session. On loss of an established link the app
  sends Pause immediately. Bluetooth can take time to detect the loss. Initial
  scans and retries leave playback alone.
- **Auto-resume** defaults to off. When enabled, reconnect can resume the same
  still-paused session if the app sent Pause. Switching sessions, changing title
  or artist, manual HUD playback controls, disabling the option or restarting
  the service cancels the pending resume.
- **Link vibration** defaults to on. Connection produces one 35 ms pulse and
  link loss produces two pulses separated by 90 ms.

## BLE compatibility and connection

Compatibility depends on the OTC GATT service and the control packet format.
Verify timing, control deltas and display rendering on each firmware version.
The app implements the compact 55-byte telemetry layout. The 89-byte variant
needs separate verification.

The service UUID is `0010676e-6972-6565-6e69-676e4543544f`. The characteristics
below share its suffix after the first four hex digits. All offsets are zero-based.

| ID | Direction | Bytes | Function |
| --- | --- | --- | --- |
| `0210` | App to cluster | 55 | Status and control receipts |
| `0610` | App to cluster | 105 | Now playing |
| `0a10` | Cluster to app | Typically 20 or 26 | Handlebar input |

Tap the bike row in the landscape dock to open **Bikes**. Android 12 and later
start discovery automatically when Bluetooth is on and there are no saved bikes.
On Android 10 and 11, only **Search nearby bikes** prompts for Location. A
transparent activity keeps the scan in the foreground for while-in-use access.
Saved and paired bikes connect directly even when Location is denied or off.
The list shows devices advertising the OTC service or a matching name, plus
matching Android pairings. Paired devices can be offline. The address suffix
helps distinguish similar names. Discovery keeps the current link active.

Selecting a different bike closes the old link and attempts the new handshake.
The app stores the name and address locally only after a successful baseline
read. A failed switch offers a retry and leaves the previous default intact.
Only the last verified address is eligible for automatic connections. Upgrades
retain the previous single address. Forgetting the default clears auto-connect
until another selection succeeds. Forgetting a bike leaves Android pairing intact.

When Android reports a disconnect on a verified link, the app retries the saved
address after 1 second. On Android 10 and 11, a timed-out operation can leave
the old link alive briefly, so the app waits 5 seconds in that case. Other
link failures use 3.5 seconds. Playback pauses as soon as the loss is detected.

The first recovery attempt allows 7 seconds to connect. If it fails, the app
waits 1 second before trying the saved address again with the normal 15-second
connection timeout. Each subsequent setup step has its own 5-second timeout.

After both recovery attempts fail or an initial connection fails, normal
backoff starts at 3.5 seconds and doubles up to 60 seconds. A successful link
or a manual retry resets the delay. Android 10 and 11 always retry directly,
even with Location access. Only manual discovery scans on these versions.
On Android 12 and later, backoff alternates address-filtered scans with direct
connections when scan access is available. Otherwise it uses direct connections.
Scans time out after 20 seconds and switch from balanced to low power at the cap.

The HUD and **Bikes** show the reason for a failure. A countdown appears only
for scheduled retries and uses the same uptime deadline as the Bluetooth handler.
An unsuccessful manual switch shows **Tap to retry** instead. The initial link
shows **Checking bike** while the app verifies the cluster. A timeout reports
**Bike not responding**. Only a successful MTU or service discovery response
that fails the compatibility checks reports **Incompatible cluster**.

1. Connect over BLE and request MTU 247. The media frame plus ATT header requires
   at least 108 bytes. One read-only setup negotiated 146.
2. Discover the service and all three characteristics. Telemetry and media must
   each support writes with or without a response. Controls must be readable.
   If they support notifications, enable them through the CCCD
   (`00002902-0000-1000-8000-00805f9b34fb`).
3. Read the baseline before marking the link ready. Ignore samples shorter than
   11 bytes. A failed baseline ends the attempt.
4. Poll read-only controls every 120 ms while the queue is free. Keep one overdue
   read and alternate with writes under load. Ignore identical polled samples.

The main looper serializes all GATT operations. Pending writes keep the latest
frame per characteristic. Media prefers writes without response. A failed write
gets one retry. Timeouts or repeated failures discard the session and its queue.
Stale callbacks cannot complete a new session.

## Frame layout

### Status and receipts · `0210`

While connected, the app sends a heartbeat every four seconds. Link, battery
bar and volume changes or a control receipt can trigger an earlier update.

| Offset | Value |
| --- | --- |
| 0 | `0xC0` plus headset flag in bit 4 and volume (0–10) in the low nibble |
| 1 | Battery bars shifted left three bits. Each 20% adds a bar up to four |
| 2 | Fixed four-bar signal indicator, independent of actual cellular coverage |
| 4 | Idle flag set to 1 |
| 7, 8, 11 | Play, Pause and Stop receipt counters |
| 9, 10 | Echo of Next and Previous counters |
| 53, 54 | Same sequence byte |

Receipts indicate that the decoder accepted an input. Verify the media session
separately. **Monitor only** leaves the receipt counters unchanged.

### Now playing · `0610`

Byte 0 is 1. Title, artist and album start with length bytes at offsets 1, 34
and 67. Each field holds up to 32 UTF-8 bytes without splitting a character.
Elapsed and total seconds start at offsets 100 and 102 as unsigned big-endian
values capped at 65,535. Byte 104 carries playback state (0 inactive, 1 paused,
2 playing).

### Handlebar input · `0a10`

| Offset | Input | Action |
| --- | --- | --- |
| 0 | Low nibble | Absolute volume from 0 to 10 |
| 2 | Dismiss counter | Collapse the dock if isolated. Physical mapping unverified |
| 6, 7 | Play, Pause | SET in music mode |
| 8, 9 | Next, Previous | Up hold, Down hold |
| 10 | Stop | Stop playback |

The decoder accepts only single counter increments, including 255 to 0.
Jumps and conflicting actions reset the baseline without dispatch. If both
skip counters advance together, Next wins, except during initialization when
the trailing markers first change to `FF`.

A 26-byte switch packet with `FF` at offsets 17–19 identifies this
profile. When these three markers change from zero to `FF` together, the
packet establishes a new baseline. This prevents a restored Next bit from
skipping a track on reconnect. Bytes 6–9 toggle between 0 and 1. Both edges count. Simultaneous
skip changes are ignored. Volume returns to zero on release, so zero is idle
even at the last bar. Use Android's volume control to mute on this profile.

#### Volume

Both notifications and polling require a change in the cluster's volume nibble.
A repeated level cannot undo a phone volume change, even when a media counter advances.
Android supplies the actual stream range. The app rounds between
that range and the cluster's ten steps. Fast taps can coalesce between reads.
In three recorded bursts all 12 nonzero levels matched Android volume writes.
For example, the cluster reported 7, 6, 4, 3, 2 and Android applied 11, 9, 6,
5, 3 on a 15-step stream. The trace cannot distinguish a level skipped by
the cluster from one that changed between polls. The app applies the latest
absolute level once. A release at 1/10 left the stream at 2/15.
Other profiles can mute from level 1 after a downward step. The app waits
500 ms for Android volume feedback and filters zero for 1.2 seconds after a rise.

#### Track changes

Handlebar skips require 2.8 seconds between commands in the
same direction and 500 ms when changing direction. For a seekable track at
0:05 or later, Down seeks to zero. Another Down in the opening five seconds
selects Previous after a 500 ms duplicate guard. During the 2.8-second guard,
a position last updated at or before the preceding skip or restart can still
belong to the old playback state. Down then requests Previous. A fresh seek
still uses the five-second rule. Changing players or links resets the guard.
Players without seeking support receive Previous directly. HUD taps bypass
these guards. HUD Previous always requests Previous. For YouTube Music at
0:03 or later, the app seeks to zero before sending Previous.

In a recorded session, four SET taps produced Pause, Play, Pause, Play. A Down
hold at 1:43 restarted the current item at 0:00. Down holds in the opening
seconds moved back through two queue items and an Up hold advanced one item.

## Handlebar diagnostics (debug builds only)

While parked, open **Ride settings** with the gear and select **Handlebar diagnostics**.
Enable **Monitor only** before connecting. The header confirms the setting, which survives
a restart. Bike control packets still update the decoder. Actions from the handlebars,
including volume and HUD dismissal, are blocked. Touch controls, battery sync and media updates still work.

- **Record** starts a fresh capture. Press one switch at a time. Note which button you pressed,
  its duration and the cluster screen. **Save** keeps the capture privately on
  the device. With no new valid packets, the previous recording stays intact.
  Recording stops at 256 frames.
- **Replay** steps through the saved bytes using an independent decoder. With no recording,
  **Demo** shows synthetic packets. Neither sends commands. Real bike presses still work
  during replay unless Monitor only is enabled.
- **Clear recording** removes the saved trace. For offline analysis, copy the debug preferences
  with `adb shell run-as com.bajaj.rideconnect.re.debug cat shared_prefs/handlebar.xml`.
  The capture contains elapsed milliseconds, B (baseline) or N (update) and hex bytes
  from `0a10`. The recorder omits notification text and Bluetooth addresses.

### Parked bike verification

1. Note the cluster model and firmware if available. With **Monitor only** on, connect
   and record one button at a time. Include releases, repeated taps and a reconnect.
   Check the counters against the table and confirm reconnect starts with a fresh baseline.
2. Turn **Monitor only** off. Verify play, pause and skip. With playback
   paused, start at 8/10, tap down five times quickly and check for 3/10. Repeat from
   6/10 and check for 1/10. Watch for a zero release pulse that could mute playback
   at 1/10. On the 26-byte switch profile, use Android to mute. Hold Down at 1:00 and confirm the
   same track restarts. Hold again before 0:05 and confirm the queue moves back once.
3. Change volume on the device and check the cluster gauge. Compare battery bars to
   the Android battery reading. Check track text and timer updates across a reconnect.
4. Check the cluster display and receipt behavior with the compact 55-byte frame.
   Record any mismatch and the firmware version before changing offsets for V2.
5. Enable **Link vibration** and play music with **Auto-resume** off. Disconnect the bike and check for two
   short vibrations and a pause when the HUD reports link loss. Reconnect and
   check for one vibration with music still paused. Enable **Auto-resume**,
   play again and repeat. Check that the same track resumes once. Repeat with
   music already paused before disconnect and confirm it stays paused.

## Testing without a motorcycle

Every push to `main` triggers [Android CI](../.github/workflows/build.yml).
It runs JVM tests and lint for both variants, builds both APKs and checks ZIP
integrity, alignment, debuggability, debug signing and the release R8 mapping.
CI installs missing emulator packages and starts a fresh Android 11 emulator
while Gradle builds the APKs. Tests wait for Android and its package manager.
CI signs a copy of the optimized release APK with a temporary test key and
deletes the key after signing. It installs both APKs side by side and tests each HUD separately.
The test waits for the landscape HUD to
collapse, taps the default capsule and times the next collapse. It allows
11.5–15 seconds for the 12-second timer, including input and polling delays.
Real BLE timing still needs a physical cluster.

The run summary shows SDK setup time, Gradle duration and task counts, APK sizes,
remaining boot wait, HUD timings, test counts and lint findings. Lint warnings fail the check.
Download `android-reports` for details or `app-debug` for the debug APK.
If a check fails after emulator launch, `hud-failure` retains the emulator log for three days.
HUD failures also include the screenshot, recent Logcat output and window state
when ADB is available.
Release APK downloads remain manual. To reproduce the Gradle checks locally,
use the wrapper below or `.\gradlew.bat` on Windows.

```bash
./gradlew -Pandroid.onlyEnableUnitTestForTheTestedBuildType=false \
  :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease \
  :app:assembleDebug :app:assembleRelease
```

- `GattSessionTest` drives the production connection sequence with fake GATT callbacks. It simulates missing and out-of-order callbacks, failed subscriptions, malformed baseline reads, write failures and late completions. It closes 1,000 links during reads and writes and checks that late callbacks leave the next link untouched. A separate loop simulates eight hours of 120 ms polling with 240,000 reads and 2,400 interleaved writes.
- `ControlReplayTest` checks seven recorded control frames in polling and notification modes for both variants. `ControlCaptureTest` checks the debug recorder using the same anonymous fixture.
- `RidePlaybackTest` checks immediate pause, duplicate link events, optional resume and cancellation.
- `PulsarProtocolTest` checks frame layout, UTF-8 truncation across 2,000 seeded media frames, counter baselines and volume resynchronization.
- `BatteryReadingTest` checks missing and invalid battery readings. `ReconnectPolicyTest` checks direct retries, scan fallback, the retry cap and reset.
- `BikeListTest` checks migration, duplicate names, selection, failed switches, discovery and forgetting the default.
- `MediaSyncTest` checks ticker scheduling, seek availability, queued media frames, duplicate suppression, timed volume changes, release pulses and invalid playback timestamps. LCD time fields saturate at 65,535 seconds.

### Android checks

Run the first two checks at both 1x and 0x animator duration scale. Restore the
original scale after testing.

1. With the cluster disconnected, play a song. Check that the bars keep moving
   for at least five seconds in both the dock and the capsule. Pause and resume
   playback to verify that the bars disappear and return. Reopen the dock and
   check that the timeline catches up immediately.
2. With a saved cluster out of range, turn Bluetooth off. Tap **Connect bike**
   then **Turn on Bluetooth** and accept the prompt. Check that the saved row
   shows retries. On Android 10 and 11 verify direct retries with Location both
   granted and denied. Tap **Search nearby bikes**, stop the scan and scan again.
   Other paired bikes should require selection. Close the panel to resume retries.
3. Play a track for at least five seconds and tap Previous once. Check that
   the player handles one command. Some players restart the current track.
   Revoke notification access and check that the HUD clears the track.
   Grant it again and verify that the current track returns.
4. Start with **Smart Edge** off and note the capsule position. Turn it on,
   collapse the dock and check both landscape rotations on a compatible display.
   Reopen the app to verify the choice persists. Portrait should still show the
   capsule. Turn Smart Edge off and check that the capsule returns to its saved position.

### BLE bench test

Use a second BLE peripheral advertising the OTC service. Support an MTU of at
least 108 and expose writable `0210`, write-without-response `0610` and readable,
notifiable `0a10` with a CCCD.

1. Start with a 20-byte zero baseline. Increment byte 8 once and repeat the
   packet. Expect one Next command.
2. Remove the CCCD and reconnect. The HUD should never show Connected.
   Restore the CCCD and verify recovery. Then expose controls as read-only
   and verify that polling starts after the baseline.
3. Start at 3/10. Send byte 0 values 2, 1 and 0 at 100 ms intervals, then 1 and
   a quick 0. Expect mute followed by a rise to 1 with the release pulse
   ignored. Change Android volume within 500 ms of a cluster change and check
   the next telemetry update after settling.

Check timing, release pulses and LCD rendering on each additional cluster firmware.
