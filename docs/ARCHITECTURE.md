# Architecture

```
 ┌──────────────────────────┐           BLE            ┌──────────────────────────┐
 │   Galaxy Watch 5         │  (watch connects to the  │   iPhone                 │
 │   Wear OS app (Kotlin)   │   iPhone, as the client) │                          │
 │                          │ ───────────────────────▶ │  Built into iOS:         │
 │  BridgeService           │                          │   • ANCS (notifications) │
 │   ├─ AncsClient          │ ◀──── notifications ──── │   • AMS  (media)         │
 │   ├─ AmsClient           │ ◀──── now playing ────── │   • CTS  (time)          │
 │   ├─ CtsClient           │                          │                          │
 │   └─ BridgeClient        │ ◀──── custom service ──▶ │  iOS app (Swift)         │
 │  HealthCollector         │                          │   └─ BridgeService       │
 │  Local database          │                          │       → Apple Health     │
 │  Tiles / UI              │                          │       → alerts, battery, │
 └──────────────────────────┘                          │         calendar         │
                                                       └──────────────────────────┘
```

## 1. Why the watch connects to the iPhone

- ANCS, AMS and CTS live on the iPhone and are only offered to a paired device that connects to it.
- With the watch connecting, notifications and media keep working **even when the iOS app is closed or killed**.
- The watch app runs as an always-on background service, without iOS's background limits.

## 2. Pairing

1. The iOS app briefly broadcasts the bridge's unique Bluetooth ID so the watch can find the iPhone.
2. The watch scans for that ID and connects.
3. The watch reads an encrypted ANCS value. This triggers the iOS **Pair** popup, and the user taps Pair.
4. Both devices store the bond. The iPhone's Bluetooth address changes over time, but the bond lets the watch keep recognizing it.
5. The watch reconnects automatically. After this, the iOS app doesn't need to broadcast.

What we saw on the real devices:
- iOS starts its own MTU exchange (185), then the watch asks for 247. Service discovery runs only once per link.
- The watch stores the bond under the iPhone's random address, linked to its permanent identity address, so `connectGatt(autoConnect = true)` to the saved address works.
- Killing the iOS app does **not** drop the Bluetooth link (iOS keeps it). The watch listens for `onServiceChanged` and re-discovers when the iOS app's service comes or goes.
- iOS only tells our app a watch is connected while it's subscribed to `Command`, so that subscription is the iOS app's "connected" signal.

## 3. Watch app (`watch/`)

| Component | Job |
|---|---|
| `BridgeService` | Always-on background service; owns the Bluetooth connection and reconnects with backoff |
| `AncsClient` | Receives notification added/changed/removed events, fetches each one's details, and sends actions back |
| `NotificationMirror` | Shows iPhone notifications as native Wear OS notifications with action buttons |
| `AmsClient` | Gets now-playing info; sends play, pause, skip and volume commands |
| `CtsClient` | Reads the iPhone's time on connect |
| `BridgeClient` | Talks to the iOS app's custom service |
| `HealthCollector` | Collects background health data and runs workout sessions |
| Local database | Stores health readings until the iPhone confirms receipt |
| Tiles / UI | Status, media, calendar, find my phone, settings |

Tech: Kotlin, Jetpack Compose for Wear OS, Android Bluetooth APIs, Health Services API, Room database, Tiles API.

## 4. iOS app (`ios/`)

| Component | Job |
|---|---|
| `BridgeService` | Hosts the custom Bluetooth service; set up so iOS can relaunch it in the background |
| `HealthWriter` | Writes received samples to Apple Health and drops duplicates |
| `FindPhone` | Plays a loud alert (critical alert if allowed) |
| `CalendarFeed` | Reads the calendar and sends the next 24 hours of events |
| UI | Pairing, connection status, last sync, permissions, find my watch |

Tech: Swift, SwiftUI, CoreBluetooth, HealthKit, EventKit, UserNotifications, XcodeGen.

Background modes: `bluetooth-peripheral`, `bluetooth-central`.

## 5. The bridge's custom Bluetooth service (draft)

Service UUID: generated in Phase 1.

| Value | Direction | Format | Purpose |
|---|---|---|---|
| `HealthUpload` | watch → phone | batched readings, each with an ID | Health samples |
| `HealthAck` | phone → watch | last ID received | Tells the watch it can delete the uploaded data |
| `Command` | both ways | opcode + payload | find phone, find watch, ping, settings |
| `PhoneBattery` | phone → watch | 1 byte, percent | Phone battery |
| `Calendar` | phone → watch | compressed list of events | Upcoming events |
| `Version` | read | protocol version | Compatibility check |

Bluetooth limits how much can be sent at once, so large payloads are split into numbered pieces and reassembled.

## 6. Data flows

**Notification:**
iPhone gets a notification → iOS tells the watch → watch asks for the details → iOS sends them → watch shows a native notification → user taps an action → watch sends it back to the iPhone.

**Health:**
Health Services → local database → on connect, upload in batches → iPhone confirms receipt → iOS writes to Apple Health → watch deletes the confirmed data.

## 7. Development setup

- Watch: Android command-line tools, a Java JDK, Gradle, and `adb` over Wi-Fi (`adb connect <watch-ip>:5555`).
- iPhone: Xcode, XcodeGen, a real iPhone (the Simulator has no Bluetooth).
- All Bluetooth testing is done on the real watch and iPhone.
