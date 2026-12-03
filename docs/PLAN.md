# Build Plan

Each phase ends with a **check**: something you can see working on the real watch or iPhone. Phases 2–3 carry the real risk. Once notifications reliably reach the watch, the rest is plain feature work.

---

## Phase 0: One-time watch setup *(you; about 30–45 min; needs a borrowed Android phone)*

- [ ] Factory reset the watch: Settings → General → Reset
- [ ] Install **Galaxy Wearable** on the Android phone, pair the watch, finish setup (signing into Google is optional but unlocks the Play Store)
- [ ] Connect the watch to home Wi-Fi: Settings → Connections → Wi-Fi
- [ ] Turn on developer mode: Settings → About watch → Software → tap **Software version** 5×
- [ ] Turn on **ADB debugging** and **Wireless debugging** in Developer options
- [ ] Note the One UI Watch / Wear OS version: Settings → About watch → Software information (update to the latest while the phone is still connected, since updates need it)
- [ ] Turn off Bluetooth on the Android phone and return it

**Check:** `adb connect <watch-ip>:5555` from the Mac lists the watch.

---

## Phase 1: Tools and empty apps

- [ ] Install via Homebrew: Android command-line tools, a Java JDK (17), Gradle, `adb`
- [ ] Create the `watch/` Kotlin Wear OS project (minimum Wear OS 4 / Android 13; check the watch's version in Phase 0)
- [ ] Create the `ios/` SwiftUI project with XcodeGen (iOS 17+)
- [ ] Generate the bridge's Bluetooth IDs (UUIDs) and put them in a shared spec file
- [ ] Write install/run scripts for each app

**Check:** a "Hello" app runs on both the watch and the iPhone.

---

## Phase 2: Bluetooth connection and pairing

- [x] iOS: broadcast the bridge's unique Bluetooth ID while in pairing mode
- [x] Watch: `BridgeService` always-on background service with Bluetooth permissions
- [x] Watch: scan → connect → read an encrypted value → iOS shows the Pair popup
- [x] Watch: save the bond; reconnect automatically with backoff
- [x] Status screens on both apps (connected / disconnected / last seen)

**Results (2026-12-04):** paired ✅ · reconnect after the watch app restarts ✅ (~1 s, no scan) · iOS app killed and relaunched ✅ (link stays up, ping 154 ms) · walking out of range and a full watch reboot: not tested yet.

**Check:** pairs once, then reconnects after leaving range, after a watch reboot, and after force-quitting the iOS app.

---

## Phase 3: iPhone notifications on the watch *(core feature)*

- [x] `AncsClient`: subscribe to the iPhone's notification feed
- [x] Parse new / changed / removed events and the notification's category and flags
- [x] Fetch details: app ID, title, subtitle, message, date, action labels
- [x] Look up app display names (cached)
- [x] `NotificationMirror`: post native Wear OS notifications with vibration
- [x] Map action buttons to ANCS (accept/decline a call, dismiss)
- [x] Remove the watch notification when it's dismissed on the iPhone
- [x] Per-app mute setting

**Results (2026-12-04):** ANCS subscribed ✅ · iPhone test notification shown on the watch as a native notification ✅ (2.8 s from tapping the watch, including the iPhone posting it) · not tested yet: real app messages, calls (accept/decline), removing a notification on the iPhone, muting.

**Check:** a WhatsApp message, a call and a calendar alert reach the watch in ≤2 seconds, and declining a call from the watch works.

---

## Phase 4: Media controls

- [x] `AmsClient`: subscribe to now-playing info (title, artist, playback state, volume)
- [x] Send commands: play/pause, next, previous, volume up/down
- [x] Media screen and media tile on the watch

**Results (2026-12-04):** now playing from YouTube Music on the watch ✅ · pause/play ✅ · next track ✅ · volume buttons ✅ (27% → 39% on the iPhone) · the watch shows a system media session with a controller attached ✅ · not verified: bezel volume (can't simulate over adb). Hardware media keys don't reach our session, because Android only routes them to sessions that play audio locally; the on-screen controls aren't affected. The "media tile" is replaced for now by an in-app Media screen plus a system media session and notification.

**Check:** Spotify or Apple Music on the iPhone can be controlled from the watch.

---

## Phase 5: iOS app's own Bluetooth service

- [x] iOS: host the custom Bluetooth service, set up so iOS can relaunch the app in the background
- [x] Message format for commands (opcode + payload) and splitting large payloads
- [x] Find my phone: watch button → loud alert on the iPhone
- [x] Find my watch: iOS button → watch vibrates and rings
- [x] Phone battery → watch, shown in a tile or complication
- [x] Time and timezone sync on connect via CTS

**Results (2026-12-04):** iPhone battery on the watch ✅ (80% ⚡, live updates) · clock compared with the iPhone's Current Time Service ✅ ("Clock matches iPhone") · find my watch ✅ (the watch rang with a "Found it" notification and stopped) · find my iPhone with the iOS app in the background ✅ (after the fix below).

Notes:
- Find my iPhone first only beeped with the iOS app open: iOS only lets an app *start* audio in the background if it mixes with other audio. It now uses `.mixWithOthers` + `.duckOthers`, and the notification plays a 30 s beep (from Library/Sounds) as a fallback. The watch ignores that notification when it comes back over ANCS.
- Find my iPhone needs the iOS app running (in the background is fine; swiped away is not).
- Apps can't set the watch's clock (it syncs itself over Wi-Fi), so "time sync" means checking the watch's clock against the iPhone's and showing any difference.
- Bug found and fixed: iOS kept the old service alive across app updates (state restoration), so the iPhone served two copies and the watch used the stale one. The iOS app now clears all its services before publishing, and the watch refreshes Android's cache of the iPhone's services before each discovery.

**Check:** each feature works with the iOS app in the background.

---

## Phase 6: Health sync to Apple Health

- [x] Watch: background collection of heart rate, steps, calories, distance and floors via Health Services (`PassiveHealth`, a `PassiveListenerService` Wear OS wakes with batched readings)
- [ ] Watch: workout mode (start/stop, live heart rate, summary): moved to Phase 6b
- [x] Watch: local database queue with an ID on each reading (`HealthStore`, SQLite)
- [x] Upload in batches on connect; delete only after the iPhone confirms receipt (`HealthSync`: 15 readings per write, HealthAck carries the last saved ID)
- [x] iOS: ask for Apple Health permission; `HealthWriter` with duplicate removal (sync identifier `watch-<type>-<start>`)
- [ ] Optional: daily summary → Life Dashboard backend

**Results (2026-12-04):** the watch collects all five types passively (Wear OS delivers them every minute or so while moving) ✅ · first syncs: 96 + 159 readings uploaded and acked by the iPhone after the Apple Health save ✅ · the iOS app signs with the HealthKit entitlement ✅ · samples show in the Health app from Galaxy Watch5 with no duplicates ✅ · still to check: a 12-hour disconnect.

Notes:
- Apple Health can't be written while the iPhone is locked. The iPhone then doesn't ack, the watch keeps the batch and retries on the next connect or new data.
- If the user declines some types in Apple Health, those readings are dropped (and acked) so they don't block the queue.

**Check:** today's steps and heart rate appear in the Health app with the watch as the source; nothing is duplicated or lost after a 12-hour disconnect.

---

## Phase 7: Calendar and quality of life

- [x] iOS: read the calendar and send the next 24 hours of events to the watch (`CalendarFeed`; sent on connect, on calendar changes, every 15 min, and on request)
- [x] Watch: calendar tile and complication (`CalendarTileService`, `NextEventComplicationService`, plus an agenda screen in the app)
- [x] Watch: weather tile (fetched over Wi-Fi from Open-Meteo; `WeatherRepository`, `WeatherWorker` every 30 min, `WeatherTileService`)
- [ ] Battery tuning: measure daily drain, adjust scanning and connection settings (changes made; a full day's measurement is still to do)

**Battery baseline (2026-12-04, 7.5 h off the charger, a heavy development day: 1 h 25 min of screen, many installs over Wi-Fi adb):** 315 of 398 mAh used, about 42 mAh/h (≈10%/h, ≈9.5 h to empty). By part: Bluetooth radio 10.6 mAh/h (the biggest; only 13 of its 80 mAh is charged to any app), idle 7.4, CPU 6.3, screen 3.4, wakelocks 2.6. Watch Bridge itself: 7 mAh, almost all screen time while testing.

Changes:
- The Bluetooth link to the iPhone now drops to Android's LOW_POWER connection setting (radio events every ≈100–125 ms instead of ≈30–50 ms) once setup is done. It goes back to BALANCED only while health batches are uploading.
- Health readings upload at most every 5 minutes after new data (was 30 s), so the radio wakes once for a bigger batch.
- Weather refreshes hourly (was every 30 minutes).
- Fixed a GATT queue bug: a queued step that queued more work started two Bluetooth operations at once, and Android refused one (first seen as "Health upload failed (-1)").

Other drains found, not changed:
- The watch is still paired to the Android phone used for setup (its "companion"). Google Play services keeps trying to reach it (7.8 mAh in 7.5 h).
- Wi-Fi adb (Wireless debugging) keeps Wi-Fi busier; turn it off when not developing.
- [x] Settings on both apps, plus a re-pair / reset option
  - Watch (Settings at the bottom of the home screen): notifications on/off, per-app mutes, health sync on/off + Sync now, weather on/off + units, power-saving link, Re-pair iPhone, Forget iPhone (tap twice), Debug (ping, test notification, log), version.
  - iPhone (gear, top right): share calendar on/off and which calendars, Find my iPhone ring time, Apple Health access, pairing help, Restart Bluetooth service, log, version.

**Results (2026-12-04), calendar:** an event added on the iPhone reached the watch within seconds of saving ✅ · agenda screen shows it with time and calendar colour ✅ · the events are saved on the watch, so they show while the iPhone is away ✅ · the tile shows the next events (checked on the watch) ✅ · the complication still has to be added to a watch face by hand.

**Results (2026-12-04), weather:** the watch finds its place from Wi-Fi location (Bengaluru), fetches Open-Meteo and shows the tile: now, high/low, rain chance and the next hours ✅ · tapping the tile refreshes it ✅ · refreshes every 30 min in the background with WorkManager.

Notes:
- Only the location, rounded to about 1 km, is sent to Open-Meteo (free, no account or key). The iPhone isn't involved, so weather needs the watch's Wi-Fi.
- A fresh location in the background needs "Allow all the time"; without it the watch reuses the last place found while the app was open.

**Check:** the watch lasts a full day with everything on.

---

## Phase 8: Packaging

- [ ] Signed release build of the watch app and a one-command install script
- [ ] Install the iOS app on the iPhone (a free Apple ID re-signs every 7 days; a paid Developer account lasts a year)
- [ ] README: setup, re-pairing, troubleshooting

**Check:** the setup can be redone from the README alone.
