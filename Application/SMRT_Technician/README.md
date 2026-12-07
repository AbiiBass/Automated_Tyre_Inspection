# SMRT Technician - native Android app

A standalone Kotlin / Jetpack Compose app for the **technician** side of the SMRT Fleet
Inspection System. It does not use the Flask server at all: it talks straight to the same
Neon Postgres database and Neon Object Storage bucket, so the staff dashboard still sees
every inspection.

## Open and run
1. Android Studio Koala (2024.1) or newer, JDK 17. Open this folder and let Gradle sync
   (it downloads Gradle 8.7 on first sync).
2. Connection settings are in **smrt.properties** (already filled in from your .env.local).
   Keep this file private - it is git-ignored.
3. Run on a phone (portrait). Build APK: Build > Build Bundle(s) / APK(s) > Build APK(s).

## What matches the technician side of the web app
- Login (User ID + password, show/hide password). Staff accounts get:
  "This app is only for technicians."
- Home: ESP32 device selector (Device 1-3, remembered on the phone), Relative/Exact time toggle,
  Tutorial, user menu with Log Out, "Today\x27s Vehicle Inspections" (only yours, only today,
  newest first), plate thumbnail, three-dot Edit / Delete.
- Add / Edit wizard: vehicle type (Car 4, Bus 6, Double Decker 10 tyres), plate photo (gold
  4:1.6 frame), odometer photo (4:3 frame), Feeder/Trunk slider for buses, tyre diagram with
  gold highlight, tyre depth boxes, ESP32 listening / received status, read-only Last Edited.
- Same save rules: only your own inspections can be edited/deleted, staff-entered plate/odometer
  text is preserved, ESP32 readings are kept only while they still match the saved average,
  replaced photos are deleted from storage.

## ESP32 gauges over MQTT (Mosquitto)
The ESP32 publishes each measurement to your Mosquitto broker; the app (signed in, anywhere on the
internet) receives it instantly - no shared network needed.

    topic    smrt/ESP_00N/measurement     (N = 1, 2 or 3)
    payload  r1;r2;...;rN;avg             N can vary (2 to 30 values); the LAST value is always the average
                                          e.g.  1.10;1.15;1.12;1.11   or   1.10;1.15;1.12;1.08;1.11;1.11
    reply    smrt/ESP_00N/ack             small JSON from the app (success / error)

The tyre box shows only the last value (the average); every value is saved with the inspection, so SMRT Staff
still see every reading. A message is accepted only while a tyre box is tapped ("Listening...") and
the sender matches the device selected on the home screen.

1. Nothing to set up: the app and the simulator both use Eclipse's free public broker
   (test.mosquitto.org, port 1883, no login) with the private topic prefix `smrt-2d736b85`.
   These values are built in, so even a blank `smrt.properties` MQTT section works.
   (Public = anyone could read/publish; fine for testing. For real use run your own broker: see broker/SETUP.md
   and change the MQTT lines in smrt.properties.)
2. Test without hardware: **tools/esp32_simulator.py** (pretends to be a gauge; change
   `DEVICE_NUMBER = 2` at the top of the file to pick Device 1, 2 or 3).
3. Troubleshooting: **tools/listen_test.py** prints every reading that reaches the broker (run it in a second
   window); the home screen shows a green "Server is running" light, or a red "Server error" light if something is wrong (tap it to retry).
4. In the app choose the same device on the home screen, tap a tyre box ("Listening...") and run the script.

## Tutorial
Same 14 steps as the web app. Steps point at the real buttons with a gold spotlight and a pop-up that
moves next to each one (with an outlined pointer arrow). The pop-up always sits beside the highlighted item,
never on top of it; long text scrolls inside the pop-up. The device step has a hands-and-phone animation. The camera and ESP32 steps use small live demos, and the
Add Vehicle wizard opens behind the tour exactly as on the web.

## 16 KB compatibility
CameraX 1.4.0 and Compose 1.7 ship 16 KB-aligned native libraries, so Android 15/16 phones with 16 KB
memory pages no longer show the "This app isn't 16 KB compatible" warning.

## Security note
The database and storage keys are compiled into the app (needed because there is no server in
between). Anyone who extracts the APK can read them. Fine for an internal pilot; for wider
rollout put a small API in front of the database.
