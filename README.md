# Pulsar Ride Connect RE

[![Android](https://img.shields.io/badge/Android-11%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Compose-Material3-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![APK Size](https://img.shields.io/badge/APK_Size-1.8_MB-success?style=flat-square)](app/build.gradle.kts)
[![Tested Bike](https://img.shields.io/badge/Tested_Bike-Pulsar_NS400Z_UG-E53935?style=flat-square)](docs/HANDOFF.md)
[![License](https://img.shields.io/badge/License-MIT-blue?style=flat-square)](LICENSE)

A lightweight, distraction-free native Android companion app and floating Cockpit HUD for **Bajaj Pulsar & Dominar series** motorcycles. Reverse-engineered from official Bajaj Ride Connect BLE GATT protocol to deliver instant handlebar switchgear control, live Google Maps side-docking, and zero telemetry bloat.

---

## Official App vs. Pulsar Ride Connect RE

| Metric / Feature | Official Bajaj Ride Connect | Pulsar Ride Connect RE |
|---|:---:|:---:|
| **APK Footprint** | ~75 MB+ (React Native / Bloatware) | **~1.8 MB** (Pure Native Kotlin + Compose) |
| **Privacy & Telemetry** | Background analytics, Firebase, Zersys | **100% Offline** — Zero analytics, zero permissions bloat |
| **Battery Consumption** | Heavy (Continuous GPS & Wi-Fi pollers) | Low-power scans at the retry cap and linked-only phone telemetry |
| **Navigation Mode** | Proprietary Mappls locked inside app | **Live Google Maps** + 30% Dynamic Floating Dock HUD |
| **Switchgear Response** | Prone to lag and missed button triggers | **Instant response** (Tested on physical bike) |
| **Volume Control** | Coarse steps, feedback loop stutters | Absolute volume sync with release-pulse filtering on the NS400Z |
| **LCD Track Timer** | Elapsed playback timer frequently freezes | **Continuous 1-second progress ticker** |
| **Connection Recovery** | Requires manual app foregrounding | **Automatic retry** with a 3.5 to 60 second backoff |

---

## Compatibility

* **Tested Motorcycle**: **Bajaj Pulsar NS400Z UG (2025)**
* **Tested Android OS**: **Android 11 & Android 16**
* **Compatible Bikes**: All ICE/Petrol Bajaj motorcycles with Uno Minda / Pricol / OTC Bluetooth LCD clusters (Pulsar & Dominar series).

---

## Handlebar Switchgear Mapping

Left switch block controls (based on Pulsar NS400Z):

```text
              ┌──────────────┐
              │      ▲       │  Volume Up (Tap) / Next Track (Hold)
       ┌──────┴──────────────┴──────┐
       │     ⊃              SET     │  Exit / Dismiss (⊃) / Play-Pause (SET)
  Exit └──────┬──────────────┬──────┘
              │      ▼       │  Volume Down (Tap) / Prev Track (Hold)
              └──────────────┘
```

| Switch | Gesture | Action | BLE `0a10` Byte |
|:---:|:---:|---|:---:|
| `SET` | Single-press | **Play / Pause Toggle** | `Byte 6` (Play) / `Byte 7` (Pause) |
| `▲` | Tap / Long-press | **Volume Up** (Tap) / **Next Track** (Hold $\ge 1$s) | `Byte 0` (Vol nibble) / `Byte 8` (Next counter) |
| `▼` | Tap / Long-press | **Volume Down** (Tap) / **Restart / Previous** (Hold) | `Byte 0` (Vol nibble) / `Byte 9` (Prev counter) |
| `⊃` | Single-press | **Collapse HUD** (pending physical verification) | Byte 2 |

Confirm the control bytes on your cluster with **Monitor only** before using live controls.

On the NS400Z PULSAR6741 and Mi A3, four consecutive SET taps produced
pause, play, pause, play in the Android media session. A Down hold around 1:43
restarted YouTube Music queue item 28 at 0:00. Down holds during the opening
seconds moved back to items 27 and 26. An Up hold advanced from item 29 to 30.
Five volume decreases from 9/10 produced Android speaker steps 14, 12, 11,
9, 8 and 6 out of 15. At 1/10 the release pulse left the phone at 2/15.
The cluster sends absolute levels, so very fast presses can appear as one
larger change between reads.

---

## Verified Capabilities (Tested on Physical Bike)

### Media & Switchgear
- [x] **Play / Pause**: Single-press `SET` toggles playback reliably.
- [x] **Track controls** use an Up hold for Next and a Down hold for restart at 0:05 or later. Hold Down again before 0:05 for Previous.
- [x] **Volume Control**: Tap `▲`/`▼` adjusts volume smoothly with half-step rounding calculation.
- [x] **Idle release filter** ignores zero after a volume tap on the 26-byte NS400Z profile. Use the phone for full mute on this profile.
- [x] **Bidirectional Volume Sync**: Phone volume rocker updates HUD and cluster gauge synchronously.
- [x] **LCD Track Metadata**: Streams Title, Artist, and Album with UTF-8 multi-byte safe truncation ($\le 32$ B).
- [x] **Continuous Playback Ticker**: 1-second progress ticker streams elapsed time (`00:01`, `00:02`, ...).

### Telemetry & BLE Link
- [x] **Phone Battery Gauge**: Maps phone battery percentage to 0–4 bars (20% steps) in `0210`.
- [x] **Persistent Auto-Reconnect**: Automatically caches paired cluster MAC address in `SharedPreferences`.
- [x] **GATT Write Queue Protection**: Stale packet drop and auto-recovery on disconnects (`status=8`/`19`).
- [x] **Floating Cockpit HUD**: The dark landscape dock uses 30% of the screen alongside Google Maps, with a minimum width of 192 dp for the playback controls.

---

## Dedicated bike phone

Google Maps handles navigation on the phone alongside the floating music controls.
The dock collapses after 12 seconds without a touch. Holding or dragging the seek bar
suspends the timer, as does opening ride settings or diagnostics. Tap the clock to keep the dock open
or the anchor to restore auto-collapse. Tap the pill in landscape to reopen the dock.
Drag it vertically along the edge. Its relative position, pin setting and collapsed
state survive restarts. Portrait temporarily forces the pill.

The equalizer animates briefly and then settles. While music plays, the one-second
clock runs only when the timeline is visible or the cluster is connected. Opening
the dock refreshes the elapsed time from the player. The cluster still receives
progress while the pill is collapsed. Repeated identical media frames within
one second share a single write.

The pill briefly shows music volume on a ten-step scale, track changes, changes in
bike connectivity and a low battery warning at 15% while unplugged.

Launch My Pulsar manually. When Android reports that an established bike link
has dropped, My Pulsar immediately sends Pause to the playing session. Bluetooth
can take time to detect a lost link. Initial scans and retries leave playback alone.

Tap the gear in the dock to open **Ride settings**.

- **Auto-resume** defaults to off. When enabled, reconnecting can resume the same
  paused session if My Pulsar sent the pause. Switching players, changing the
  track title or artist, using HUD playback controls, turning the option off
  or restarting the service cancels the pending resume.
- **Link vibration** defaults to on. One short pulse signals connection and
  two signal a lost link.
- **Last player** defaults to on. If all available sessions are idle, the dock
  prefers the last app that played. It saves the app's package name locally
  and clears it when disabled. A playing session always takes priority.

Notification access lets My Pulsar follow Android media sessions. The app uses
media metadata for the HUD and the cluster.

The cluster gets live phone battery, headset status, music volume and playback data.
Battery bars follow the phone's charge in 20% steps, with four bars from 80% to 100%.
The signal gauge stays at four bars for compatibility with a SIM-less phone.
It gives no information about actual network coverage.

## Protocol Layout (OTC GATT Service)

```text
Service UUID: 0010676e-6972-6565-6e69-676e4543544f
├── Char 0210 (Telemetry, 55 B): Byte 0: Headset & Volume | Byte 1: Battery (0-4) | Byte 2: Fixed 4 bars
├── Char 0610 (Media, 105 B):    Bytes 1-33: Title | Bytes 34-66: Artist | Bytes 67-99: Album | Bytes 100-104: Time & State
└── Char 0a10 (Controls, 20/26 B):  Byte 0: Vol nibble | Byte 6/7: Play/Pause | Byte 8: Next | Byte 9: Prev | Byte 10: Stop | Byte 2: Collapse HUD
```

---

### Control receipts and timing

A baseline read primes each connection. A readable, notifying control channel uses
the CCCD. On the tested PULSAR6741 the negotiated MTU was 146, the control value
was 26 bytes and the channel was read-only. For this profile the app checks for
changes every 120 ms while the GATT queue is free. A busy link retains a single
pending read. Overdue reads alternate with queued writes, and identical samples
are ignored. At the 60-second reconnect backoff cap, scans use low power until
a successful connection or a manual retry resets the backoff.
The initial simultaneous skip counter changes with the firmware initialization
pattern are ignored too.

PULSAR6741 returns 26 bytes with FF at offsets 17 through 19. On this profile,
media bytes 6 through 9 toggle between 0 and 1 on successive presses. Both edges
count. A simultaneous change to both skip bits is ignored. Volume returns to zero
after release, even at the last bar. Zero is therefore treated as idle here.
For other profiles, a zero can still mute from level 1 after a downward step.

For cumulative counters, only a single step (including 255 to 0) counts as a press.
Jumps or conflicting actions reset the baseline without triggering commands. If both
skip counters advance together, Next wins. Handlebar skips require 2.8 seconds between
commands in the same direction and 4 seconds when switching direction. HUD taps bypass
this guard.

For a seekable song at 0:05 or later, holding Down sends only a seek to 0:00.
A second Down hold in the first five seconds goes to the previous track, with
a shorter 500 ms duplicate filter after a restart. Players without seek support
receive Previous directly. The HUD Previous button always requests the previous
track. When Previous is requested in YouTube Music at 0:03 or later, the app
seeks to zero first so the player will change tracks.

The compact 55-byte `0210` frame echoes Next/Previous counters at bytes 9 and 10.
Play, Pause and Stop increment bytes 7, 8 and 11 respectively. Receipts confirm
that the app decoded the command. Check the actual player state separately.
Monitor only consumes input without advancing these counters. Byte 4 stays at 1.
The 89-byte V2 layout needs separate firmware verification.

## Handlebar diagnostics (debug builds only)

While parked, open **Ride settings** with the gear and scroll to **Handlebar diagnostics**.
Enable **Monitor only** before connecting. The header confirms the setting, which survives
a restart. Bike control packets still update the decoder. Phone actions from the handlebars,
including volume and HUD dismissal, are blocked. Touch controls, battery sync and media updates still work.

- **Record** starts a fresh capture. Press one switch at a time. Note which button you pressed,
  its duration and the cluster screen. **Save** keeps the latest nonempty capture privately
  on the phone. Recording stops at 256 frames. Saving replaces the previous capture.
- **Replay** steps through the saved bytes using an independent decoder. With no recording,
  **Demo** shows synthetic packets. Neither sends commands. Real bike presses still work
  during replay unless Monitor only is enabled.
- **Clear recording** removes the saved trace. For offline analysis, copy the debug preferences
  with `adb shell run-as com.bajaj.rideconnect.re cat shared_prefs/handlebar.xml`.
  The capture contains elapsed milliseconds, B (baseline) or N (notification) and hex bytes
  from `0a10`. No phone numbers, notification text or Bluetooth addresses are added.

### Parked bike verification

1. Note the cluster model and firmware if available. With **Monitor only** on, connect
   and record one button at a time. Include releases, repeated taps and a reconnect.
   Check the counters against the table and confirm reconnect starts with a fresh baseline.
2. Turn **Monitor only** off. Verify play, pause, skip and HUD collapse. With playback
   paused, start at 8/10, tap down five times quickly and check for 3/10. Repeat from
   6/10 and check for 1/10. Watch for a zero release pulse that could mute the phone
   at 1/10. On PULSAR6741, use the phone to mute. Hold Down at 1:00 and confirm the
   same track restarts. Hold again before 0:05 and confirm the queue moves back once.
3. Change volume on the phone and check the cluster gauge. Compare battery bars to
   the phone percentage. Check track text and timer updates across a reconnect.
4. Check the cluster display and receipt behavior with the compact 55-byte frame.
   Record any mismatch and the firmware version before changing offsets for V2.
5. Play music with **Auto-resume** off. Disconnect the bike and check for two
   short vibrations and a pause when the HUD reports link loss. Reconnect and
   check for one vibration with music still paused. Enable **Auto-resume**,
   play again and repeat. Check that the same track resumes once. Repeat with
   music already paused before disconnect and confirm it stays paused.

## Testing without a motorcycle

Run the same checks as CI with the Gradle wrapper. On Windows use `./gradlew.bat`.

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

- `GattSessionTest` drives the production connection sequence with fake GATT callbacks. It simulates missing and out-of-order callbacks, failed subscriptions, malformed baseline reads, write failures and late completions. A separate loop simulates eight hours of 120 ms polling with 240,000 reads and 2,400 interleaved writes.
- `ControlCaptureTest` replays seven NS400Z frames recorded on the Mi A3 and checks both Pause edges and the Next-to-Previous interval. The fixture contains only relative timestamps and control bytes.
- `RidePlaybackTest` checks immediate pause, duplicate link events, optional resume, cancellation and player selection.
- `PulsarProtocolTest` checks frame layout, UTF-8 truncation, counter baselines and volume resynchronization.
- `BatteryReadingTest` checks missing and invalid battery readings. `ReconnectDelayTest` checks the retry cap and manual reset.
- `MediaSyncTest` checks duplicate media suppression, timed volume changes, release pulses and invalid playback timestamps. LCD time fields saturate at 65,535 seconds.
- With the bike disconnected, play a song and collapse the dock. After the equalizer and any scrolling text settle, compare two `adb shell dumpsys gfxinfo com.bajaj.rideconnect.re` samples five seconds apart. The frame count should stay steady until a visible change. Reopen the dock and check that the timeline catches up immediately.
- On a phone, toggle Bluetooth off and on with no bike nearby. The HUD should stay unlinked and allow another connection attempt.
- Play a track for at least five seconds and tap Previous once. Check the player handles one command. Some players restart the current track. Revoke notification access and check the HUD clears the track. Grant it again and verify the current track returns.

For a bench test, use a second BLE peripheral that advertises the OTC service above. Expose writable `0210`, write-without-response `0610` and readable, notifiable `0a10` with a CCCD. Support an MTU of at least 108. Start with a 20-byte zero baseline and increment byte 8 once, then repeat the packet. Expect one Next command. Remove the CCCD and reconnect. The HUD should never show LINKED. Restore the CCCD and verify recovery. Then advertise the controls as read-only and verify that polling starts after the baseline. For volume, start the phone at 3/10. Send byte 0 values 2, 1 and 0 at 100 ms intervals, then 1 and a quick 0. Expect mute followed by a rise to 1 with the release pulse ignored. Change phone volume within 500 ms of a cluster change and check the next telemetry frame reflects it.

Check timing, release pulses and LCD rendering on each additional cluster firmware.

---

## Build & Install

```bash
# 1. Build optimized debug APK
./gradlew :app:assembleDebug

# 2. Install directly over ADB
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 3. Setup & Pair
# Open app -> Grant Bluetooth & Notification access -> Turn on motorcycle ignition
```

---

## Disclaimer

Independent reverse engineering and interoperability research project for personal use. Not affiliated with or endorsed by Bajaj Auto Ltd. Does not alter engine or safety-critical ECU parameters.
