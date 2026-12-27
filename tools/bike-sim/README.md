# My Pulsar handlebar simulator

Double-click **Start.cmd** on 64-bit Windows 10 or 11. It compiles the desktop
app into `build/bike-sim` using the Windows .NET Framework compiler. No Android
app rebuild is required.

| Switch | Mouse or keyboard | Command |
| --- | --- | --- |
| SET | Click or Space | Play / pause |
| Back | Click the left arrow, Esc or Backspace | Open or close the meter menu |
| Up / Down | Tap ▲ / ▼ or ↑ / ↓ | Volume up / down |
| Up hold | Hold ▲ or ↑ for 550 ms, or press → | Next |
| Down hold | Hold ▼ or ↓ for 550 ms, or press ← | Previous |

Keyboard shortcuts work while the simulator has focus. A hold sends one command
and suppresses the volume tap on release.

The left-hand switch has four active keys. Use Up and Down in the meter menu
to select Music or Phone, then SET to open it. The Phone page shows battery
bars and volume. SET returns to Music. Back only affects the simulator.

The clock uses PC time. The blue LCD shows the track and elapsed time reported
by the player. The link icon lights up for either transport. Speed, gear, fuel,
odometer, ride modes, signal and warning lamps illustrate a parked bike.
The lower indicator and horn switches are decorative.

### USB

Install Android SDK Platform-Tools and put the directory containing
`adb.exe` on PATH. Connect one unlocked phone, enable USB debugging and authorize this PC.
Check that `adb devices` lists one USB phone as `device`. Start a song and click
**Start USB**. The panel reads Android media session, music volume and battery
information locally. If the phone disconnects, the simulator clears queued
presses and retries the same phone every three seconds. To switch phones,
click **Stop USB**, connect the new phone, then click **Start USB**.

USB sends Android media keys directly. The player decides how Previous behaves.
This checks the player and HUD response, but skips the bike decoder, link events
and button acknowledgements. The volume number uses Android's stream range.

### BLE (experimental)

Windows advertising has been tested. An end-to-end Android BLE connection
has yet to be verified. Use USB for repeatable media control tests.

Use a Bluetooth adapter with peripheral support. Turn on both radios, stop USB,
click **Start BLE (experimental)**, then tap the bike row in My Pulsar.
Choose **Connect new bike** if needed and select the simulator. Keep the phone
unlocked for scanning. On Android 10 and 11 enable Location and grant the app
location permission. If scanning still yields no results, use USB.

This mode hosts the OTC GATT service. Once the phone subscribes and sends status,
switches generate 26-byte packets. Down hold uses the app's restart/previous
logic. The ten-step volume bottoms out at one because zero signals release.
Receipt counters show what the app decoded. Check the track and volume to see
the player's response.

Use one phone at a time. The test peripheral advertises locally without pairing.
Stop BLE or close the simulator to end advertising. A successful connection
can make the app remember the PC as its last cluster. Stop the simulator before
reconnecting to a physical bike.

### Local checks

Run `.\tools\bike-sim\build.ps1 -Test` from the repository root in PowerShell.
The checks run without a phone and cover the dashboard, taps, holds, cancelled
presses, protocol frames, Android media status formats and USB recovery.
Close the simulator and run **Start.cmd** again to load source changes.
