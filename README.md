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
| **Battery Consumption** | Heavy (Continuous GPS & Wi-Fi pollers) | Balanced retry scans and linked-only phone telemetry |
| **Navigation Mode** | Proprietary Mappls locked inside app | **Live Google Maps** + 30% Dynamic Floating Dock HUD |
| **Switchgear Response** | Prone to lag and missed button triggers | **Instant response** (Tested on physical bike) |
| **Volume Control** | Coarse steps, feedback loop stutters | **Smooth down to full mute (0)** + real-time sync |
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
| `▼` | Tap / Long-press | **Volume Down** (Tap down to mute `0`) / **Prev Track** (Hold $\ge 1$s) | `Byte 0` (Vol nibble) / `Byte 9` (Prev counter) |
| `SET` | Incoming call, tap under 1 s | **Answer** | Byte 1 |
| `⊃` | Incoming call, tap under 1 s | **Decline** | Byte 2 |
| `⊃` | Active call, gesture unverified | **End** if explicitly enabled | Byte 2 expected |
| `⊃` | Single-press outside calls | **Collapse HUD** (pending physical verification) | Byte 2 |

The NS400Z owner's manual (printed page 22) describes the two incoming-call taps.
Confirm the counters on your cluster with **Monitor only** before using live controls.

---

## Verified Capabilities (Tested on Physical Bike)

### Media & Switchgear
- [x] **Play / Pause**: Single-press `SET` toggles playback reliably.
- [x] **Track Skip**: Long-press `▲` skips forward; long-press `▼` skips backward.
- [x] **Volume Control**: Tap `▲`/`▼` adjusts volume smoothly with half-step rounding calculation.
- [x] **Full Mute Step-Down**: Step down smoothly to complete silence/mute (`0`) matching `Controls.java`.
- [x] **Idle Release Filter**: Drops transient `volume=0` release pulses when `target > 1` or stepping up.
- [x] **Bidirectional Volume Sync**: Phone volume rocker updates HUD and cluster gauge synchronously.
- [x] **LCD Track Metadata**: Streams Title, Artist, and Album with UTF-8 multi-byte safe truncation ($\le 32$ B).
- [x] **Continuous Playback Ticker**: 1-second progress ticker streams elapsed time (`00:01`, `00:02`, ...).

### Telemetry & BLE Link
- [x] **Phone Battery Gauge**: Maps phone battery percentage to 0–4 bars (20% steps) in `0210`.
- [x] **Persistent Auto-Reconnect**: Automatically caches paired cluster MAC address in `SharedPreferences`.
- [x] **GATT Write Queue Protection**: Stale packet drop and auto-recovery on disconnects (`status=8`/`19`).
- [x] **Floating Cockpit HUD**: The dark landscape dock uses 30% of the screen alongside Google Maps, with a minimum width of 192 dp for the playback controls.

---

## Optional bike sharing

Open the gear in the landscape HUD while parked. Connect a paired bike, then enable the
features you want to share. Each switch defaults to off. The app saves the choices for
one paired Bluetooth address. Enabling a feature on a different bike replaces the old
selection. **Clear saved choices** works even when the bike is offline. Tap **X** to
return to the media controls.

| Switch | What the cluster receives | Limits |
|---|---|---|
| Maps turns | A 48-byte `0110` turn frame, including street, distances and ETA | Requires ongoing Google Maps navigation with a recognized English metric instruction, remaining distance and ETA. Missing or unsupported guidance clears the last arrow. |
| Caller ID and controls | Dialer notification title and call state in 0210 | Byte 1 answers and byte 2 declines a single incoming call. During a recognized active call, volume targets voice audio and bike playback commands are ignored. |
| Allow ending active calls | No extra data | Optional byte 2 hang-up. Appears under caller controls and resets to off when they are disabled. Requires a dialer call timer, an explicit end action and at least two seconds in the active state. |
| Missed calls | Active missed-call notification count plus a 74-byte `0310` banner for a new post | Uses the default dialer. Older Android versions rely on English missed-call text. |
| SMS and WhatsApp senders | Active message notification count plus a 40-byte `0410` banner with a sender name or notification title | Supports the default SMS app, WhatsApp and WhatsApp Business. Notification titles can include private information. Group summaries are excluded. |
| Cell signal | Android signal level from 0 to 4 in `0210` | Reports 0 if unavailable. Leaving it off retains the four-bar SIM-less setting. |

Call buttons use the default dialer in the current profile. Android 12+ can supply
structured notification actions in any language. The fallback matches exact English
action labels. A changed notification, multiple call notifications or an unsupported action
can block the command. The app never sends a rejection SMS. Voice volume respects
the phone's minimum step. Ending a call restores the media volume display.

All features except cell signal need Android notification access. The app reads notification
metadata locally and keeps no history. A notification count can differ from an unread message
count. Optional characteristics must be writable on the cluster. Firmware compatibility,
physical buttons, LCD formatting and live dialer behavior still need bike testing.

---

## Protocol Layout (OTC GATT Service)

```text
Service UUID: 0010676e-6972-6565-6e69-676e4543544f
├── Char 0210 (Telemetry, 55 B): Byte 0: Headset & Volume | Byte 1: Battery (0-4) | Byte 2: Signal | Bytes 13/15: Alert counts
├── Char 0610 (Media, 105 B):    Bytes 1-33: Title | Bytes 34-66: Artist | Bytes 67-99: Album | Bytes 100-104: Time & State
└── Char 0a10 (Controls, 20 B):  Byte 0: Vol nibble | Byte 6/7: Play/Pause | Byte 8: Next | Byte 9: Prev | Byte 1: Answer | Byte 2: Dismiss / reject / optional end
```

---

### Control receipts and timing

A baseline read primes each connection. For button counters, only a single step
(including 255 to 0) counts as a press. Jumps or conflicting actions reset the
baseline without triggering commands. If both skip counters advance together,
Next wins. Handlebar skips require 2.8 seconds between commands in the same
direction and 4 seconds when switching direction. HUD taps bypass this guard.

The compact 55-byte `0210` frame echoes the reject request at byte 5 and the
Next/Previous counters at bytes 9 and 10. Play, Pause and Stop increment bytes
7, 8 and 11 respectively. These indicate receipt, not successful phone execution.
Monitor only consumes input without advancing these counters. Byte 4 remains
the inverse active-call flag. The 89-byte V2 layout uses different offsets and
needs separate firmware verification.

## Handlebar diagnostics (debug builds only)

While parked, open the HUD gear and scroll down to **Handlebar diagnostics**.
Enable **Monitor only** before connecting. The header confirms the setting, which survives
a restart. Bike notifications still update the decoder. Phone actions from the handlebars,
including volume and HUD dismissal, are blocked. Touch controls and normal outbound ride
data still work. Disable sharing separately if you want to keep phone information private.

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
2. Enable **Caller ID and controls** for the paired bike. With a consenting test caller,
   record incoming taps on separate calls and check byte 2 during an active call.
   Use the phone to answer or end calls while monitoring.
3. After confirming the mapping, turn **Monitor only** off. Verify media, volume, incoming
   answer and decline. Check that active-call volume leaves media volume unchanged.
   Test the optional end switch last. Keep it off if the cluster uses another gesture or byte.
4. Check the cluster display and receipt behavior with the compact 55-byte frame.
   Record any mismatch and the firmware version before changing offsets for V2.

## Testing without a motorcycle

Run the same checks as CI with the Gradle wrapper. On Windows use `./gradlew.bat`.

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

- `GattSessionTest` drives the production connection sequence with fake GATT callbacks. It simulates missing and out-of-order callbacks, failed subscriptions, malformed baseline reads, write failures and late completions.
- `PulsarProtocolTest` checks frame layout, UTF-8 truncation, counter baselines and volume resynchronization.
- `RideFramesTest` checks synthetic Maps notifications, distance encoding, checksums, call fields and sender truncation. `CallControlsTest` checks stale calls, device selection and action matching without calling anyone.
- `BatteryReadingTest` checks missing and invalid battery readings. `ReconnectDelayTest` checks the retry cap and manual reset.
- `MediaSyncTest` simulates timed volume changes, release pulses and invalid playback timestamps. LCD time fields saturate at 65,535 seconds.
- On a phone, toggle Bluetooth off and on with no bike nearby. The HUD should stay unlinked and allow another connection attempt.
- Play a track for at least five seconds and tap Previous once. Check the player handles one command. Some players restart the current track. Revoke notification access and check the HUD clears the track. Grant it again and verify the current track returns.

For a bench test, use a second BLE peripheral that advertises the OTC service above. Expose writable `0210`, write-without-response `0610` and readable, notifiable `0a10` with a CCCD. Support an MTU of at least 108. Start with a 20-byte zero baseline and increment byte 8 once, then repeat the packet. Expect one Next command. Remove the CCCD and reconnect. The HUD should never show LINKED. Restore the CCCD and verify recovery. For volume, start the phone at 3/10. Send byte 0 values 2, 1 and 0 at 100 ms intervals, then 1 and a quick 0. Expect mute followed by a rise to 1 with the release pulse ignored. Change phone volume within 500 ms of a cluster change and check the next telemetry frame reflects it.

To exercise optional sharing, bond the test peripheral and add writable `0110`, `0310` and `0410` characteristics. Keep the switches off initially and check that no optional packets arrive. Enable each switch separately. Use a test account with synthetic contacts and navigation instructions. Verify that clearing the choices resets the call and message counts, clears active guidance and prevents further banners. Reconnect and verify the switches stay off.

A real cluster is still needed to confirm firmware timing, button release pulses and LCD rendering.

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