# Pulsar Ride Connect — AI Context & Engineering Handover

> **Notice for Incoming AI Agent**: This document provides the complete technical architecture, domain context, protocol reverse-engineering specifics, and critical state-machine decisions for this repository. Read this thoroughly before making any code changes.

---

## 1. Project Overview & Identity

* **Project Name**: Pulsar Ride Connect (`com.bajaj.rideconnect.re`)
* **Purpose**: A lightweight, distraction-free, automotive-grade digital music cockpit and Bluetooth Low Energy (BLE) companion app for **Bajaj Pulsar NS400Z** (and other modern Pulsar / Dominar series) motorcycles.
* **Core Philosophy**:
  * **Zero Bloat / Zero Telephony Permissions**: Built specifically for riders using dedicated/secondary mounting phones (often SIM-less). No phone call listeners, no contacts access, no SMS permissions.
  * **Minimalist Automotive Ergonomics**: OLED Obsidian dark theme, auto-scrolling track title marquee, interactive seekbar, 30% dynamic landscape scaling (reserving 70% of the screen for Google Maps navigation), 1-tap exit.
  * **Event-Driven Native GATT**: Pure Kotlin implementation directly communicating with the motorcycle's instrument cluster over BLE GATT without relying on proprietary Bajaj cloud SDKs.

---

## 2. Repository Layout & Branching

The repository consists of two main layers:

```
/home/deepak/Documents/Bajaj-Ride/
├── README.md                   # Main project overview & pending task list
├── AGENTS.md                   # Agent engineering rules & coding standards
├── docs/                       # Reverse-engineered protocol specifications
│   ├── ble_protocol_spec.md    # Detailed byte maps for 0110, 0210, 0610, 0a10
│   ├── DEVELOPER_GUIDE.md      # Comprehensive architectural developer guide
│   └── HANDOFF.md              # Hardware details, verification logs & quick commands
├── scripts/                    # Helper scripts (e.g. ble_decoder.py packet decoder)
├── src/                        # Decompiled reference Java sources from official Bajaj app
└── StudioApp/                  # [ACTIVE CODEBASE] Modern Android Studio Gradle Project
    └── app/src/main/java/com/bajaj/rideconnect/re/
        ├── MainActivity.kt             # Minimal launcher (BT & overlay permissions, 1-tap Maps)
        ├── FloatingHudService.kt       # Single overlay service (portrait pill, landscape dock, notification EXIT)
        ├── PulsarBleManager.kt         # BLE GATT engine, auto-reconnect, write queue, CCCD listener
        ├── PulsarProtocol.kt           # Binary packet encoders (0210, 0610) & 0a10 parser
        ├── MediaStateListener.kt       # Active MediaSession controller & volume state machine
        ├── PulsarNotificationService.kt# Dual-layer listener verification & auto-rebind
        ├── PhoneStateMonitor.kt        # Battery, signal & volume ContentObserver
        ├── ui/cockpit/CockpitHud.kt    # Jetpack Compose automotive digital cockpit UI
        └── ui/theme/Color.kt           # OLED Obsidian & Cobalt automotive theme tokens
```

* **Active Development Directory**: `StudioApp/` is its own Git repository on branch `compose-app`. All Android app modifications must be made inside `StudioApp/`.
* **Root Repository**: Tracks reference decompiled sources, documentation, and specs on branch `main`.

---

## 3. Motorcycle BLE GATT Protocol (`OTCEngineering`)

The digital instrument cluster (manufactured by Pricol / Uno Minda / OTC Engineering) runs a custom GATT server:

* **Primary Service UUID**: `0010676e-6972-6565-6e69-676e4543544f`
* **Base UUID Suffix**: `-6972-6565-6e69-676e4543544f` (`OTCEngineering`)
* **Negotiated MTU**: 247 bytes (fallback 23 bytes)
* **Radio PHY**: Bluetooth LE 1M PHY

### Key Characteristics

| UUID Prefix | Name | Direction | Properties | Size | Purpose |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `0210` | **General Status** | App $\to$ Dash | Write | 55 B (Compact) | Battery gauge (0-4), Signal bars (0-4), Volume (0-10), Headset state, Sequence heartbeat |
| `0610` | **Media Info** | App $\to$ Dash | Write Without Resp | 105 B | UTF-8 Title, Artist, Album, track position (sec), duration (sec), playback state |
| `0a10` | **Handlebar Controls**| Dash $\to$ App | Notify (CCCD `0x2902`) | 20 B | Physical handlebar switch triggers & volume nibble |

---

## 4. Key Subsystems & State Machines

### 4.1 Handlebar Button Controls & Volume State Machine (`0a10`)

The physical handlebar switches on the motorcycle (Play/Pause, Next, Prev, Volume ▲, Volume ▼) communicate via characteristic `0a10`.

#### A. Event Counters vs Direct Nibble
* **Media Actions (Bytes 6–10)**: Cumulative event counters (`musicPlay`, `musicPause`, `musicNext`, `musicPrev`, `musicStop`). A button press is detected when `counter != lastCounter`.
* **Volume (Byte 0 & 0x0F)**: Direct volume nibble (`0` to `10`), representing the cluster's requested volume tenths.

#### B. The Release Pulse Problem & Debounce Filtering
* When a mechanical handlebar button is released, motorcycle cluster hardware/firmware emits a transient release pulse with `data[0] & 0x0F = 0` within 80–180ms.
* **Filter Conditions (`MediaStateListener.kt`)**:
  1. `isJumpFromHighVolume`: If `activeVolumeTenths > 1`, any sudden drop to `0` is ignored.
  2. `isReleaseAfterUp`: If the rider was pressing ▲ (`lastHandlebarDirectionUp == true`) within 1200ms, any `0` is treated as the release pulse of ▲ and ignored.
  3. `isImmediateRelease`: Any `0` arriving within **250ms** of the last volume action is treated as a mechanical button release and ignored.

#### C. Authoritative Volume Synchronization (`syncAuthoritativeVolume`)
* Whenever `MediaStateListener` rejects an idle release pulse or changes volume externally, it calls `PulsarProtocol.syncAuthoritativeVolume(activeVolumeTenths)`.
* This resets `PulsarProtocol.lastVolumeNibble` and sets `lastRawPacket = null`.
* **Why this is critical**: Without clearing `lastRawPacket` and resyncing `lastVolumeNibble`, an ignored release pulse leaves the protocol parser caching `0`. When the rider later deliberately presses ▼ to mute from 1 to 0, `parseHandlebarPacket` would drop the real mute event as a duplicate!

#### D. Pure Event-Driven CCCD Architecture & Serialized Connection Priming
* `PulsarBleManager.kt` enables CCCD notifications on `0a10`.
* **No periodic poller**: An earlier 350ms poller (`controlsPollRunnable`) was removed because reading idle `0x00` states while no button was held caused GATT bus contention and corrupted the volume edge-detection.
* On CCCD descriptor write completion, a **single baseline read** primes initial counter values. Subsequent button presses are 100% push-driven via `onCharacteristicChanged()` with ultra-low latency (<15ms).
* **Serialized Handshake**: Connection setup sequences CCCD registration -> initial baseline read -> primes counters -> invokes `onConnectedListener` to queue initial telemetry/media. This prevents simultaneous GATT operations on link establishment (GATT status 133).
* **Write Timeout Watchdog (1000ms)**: Recovers the write queue if an OEM stack drops `onCharacteristicWrite`.
* **Write Queue Coalescing**: Dropping obsolete pending packets targeting the same characteristic prevents GATT bus congestion.

---

### 4.2 Media Synchronization (`MediaStateListener.kt`)

* Automatically hooks into active Android `MediaSession` instances (Spotify, YouTube Music, Apple Music, Audible, etc.) via `PulsarNotificationService`.
* Features an internal **1-second ticker** that updates track position smoothly and streams updates to the cluster via `bleMediaSender`.
* Multi-byte safe UTF-8 truncation prevents boundary splits when converting song titles or artist names into the cluster's fixed-byte fields.

---

### 4.3 Automotive Digital Cockpit UI (`ui/cockpit/CockpitHud.kt`)

* **Orientation-Aware Single Overlay**: Managed exclusively by `FloatingHudService`.
  * **Portrait**: Collapsed 32dp edge pill. Tapping it shows a toast reminder to rotate to landscape.
  * **Landscape**: Expands into a compact 30% screen-width cockpit dock docked on the left, leaving 70% unobstructed screen real estate for Google Maps.
* **Marquee Track Title**: Uses `Modifier.basicMarquee()` for auto-scrolling long song names.
* **OLED Obsidian Palette**: Pure black background (`#090B10`) with Charcoal slate cards (`#131722`) and Cobalt Blue accents (`#3B82F6`) to eliminate road glare and battery drain.

---

## 5. Dual-Stack Android Compatibility (`minSdk 29` to `targetSdk 37`)

In `PulsarBleManager.kt`, there are localized `@Suppress("DEPRECATION")` annotations. This is **deliberate and required**:
* In **Android 13 (API 33, Tiramisu)**, Google overhauled the Bluetooth GATT API, deprecating `gatt.writeCharacteristic(char)`, `descriptor.setValue(...)`, and old callback overloads.
* However, on **Android 10–12 (API 29–32)**, the new API 33 methods **do not exist** and will crash with `NoSuchMethodError`. Furthermore, older OS Bluetooth stacks **only invoke the deprecated callbacks**.
* Since AndroidX does not offer a `BluetoothGattCompat` wrapper, we maintain clean dual-branching (`if (Build.VERSION.SDK_INT >= TIRAMISU)`). The deprecation suppression is strictly localized to legacy fallback paths to guarantee crash-free operation across Android 10 through Android 16.

---

## 6. Current Verification Status (Physical Bike Testing)

The following tests were performed directly on a physical Bajaj Pulsar NS400Z motorcycle:

| Test Case | Description | Status |
| :--- | :--- | :--- |
| **Test 1: Unmute ($0 \to 1$)** | At mute (0), press ▲ $\to$ Volume becomes 1, no rebound on button release | ✅ **PASSED** |
| **Test 2: Continuous UP ($1 \to 6$)** | Rapidly press ▲ 4–5 times $\to$ Volume steps up smoothly without drops | ✅ **PASSED** |
| **Test 3: Continuous DOWN ($6 \to 1$)**| Rapidly press ▼ $\to$ Volume steps down and halts at 1 (no accidental mute) | ✅ **PASSED** |
| **Test 4: Intentional Mute ($1 \to 0$)**| At volume 1, press ▼ $\to$ Volume cleanly mutes to 0 | ⏳ **Awaiting Next Field Test** (Fix implemented via `syncAuthoritativeVolume` & 250ms release filter) |

---

## 7. Engineering Standards & Strict Agent Guidelines

When working in this repository, you **MUST ALWAYS** follow these rules:

1. **Android Development Expert Standards**:
   * Write optimized, concise, production-ready Kotlin.
   * Minimal, meaningful comments (no filler, obvious, or conversational comments).
   * **DRY**: No duplicated code or redundant variables.
   * Avoid deprecated APIs unless strictly branching for `minSdk` compatibility.
2. **Git Commit Guidelines**:
   * Use Conventional Commits (`feat:`, `fix:`, `refactor:`, `docs:`).
   * **MANDATORY Sign-off**: Every git commit MUST include the user sign-off footer:
     ```
     Signed-off-by: Deepak5310 <37282143+Deepak5310@users.noreply.github.com>
     ```
3. **Documentation Synchronization**:
   * Whenever major changes or feature implementations occur, keep `README.md`, `docs/DEVELOPER_GUIDE.md`, and `docs/HANDOFF.md` synchronized.
4. **Build Verification**:
   * Always verify that `./gradlew assembleDebug` inside `StudioApp/` succeeds before finishing work.

