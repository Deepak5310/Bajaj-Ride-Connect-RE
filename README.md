# My Pulsar

A floating music controller for Android. Keep your map in view, control playback from
the handlebars and see track information on a compatible Bluetooth instrument cluster.

## Get started

1. [Build and install the app](docs/TECHNICAL.md#build-and-install) on Android 10 or later.
2. Enable Bluetooth on both devices. Open My Pulsar and allow Bluetooth and **Display over other apps**.
3. Grant **Notification access** for media controls. Start music in your player and
   rotate to landscape. The HUD opens alongside Google Maps.
4. Tap **Connect bike** and select a saved or paired bike, or tap **Search nearby bikes**.
   On Android 10 and 11, only scanning needs Location access. The last connected
   bike reconnects automatically. Tap its name to switch, add or forget a bike.

Tap the capsule to expand it or drag it up and down. The dock collapses after
12 seconds of inactivity. To disable the timer, turn on **Ride settings → Keep HUD open**.

## Handlebar controls

| Gesture | Action |
| --- | --- |
| Tap SET | Play or pause |
| Tap Up / Down | Raise or lower volume |
| Hold Up | Next track |
| Hold Down | Restart at 0:05 or later, otherwise play the previous track |

Playback pauses when the app detects a disconnect. Open **Ride settings** to
enable auto-resume or turn off connection vibrations.

Cluster support depends on the Bluetooth profile and firmware. Verify controls
while parked. See the [technical guide](docs/TECHNICAL.md) for compatibility,
protocol details, diagnostics and testing.

Try the [Windows handlebar simulator](tools/bike-sim/) to test music controls without a bike.

Independent project, unaffiliated with Bajaj Auto.
