# Bridge Bluetooth spec (v1)

This is the single source of truth for every Bluetooth ID the two apps use. Change this file first, then:
- `watch/app/src/main/java/com/karanysingh/watchbridge/ble/BleSpec.kt`
- `ios/Sources/BLE/BleSpec.swift`

## Bridge service (hosted by the iOS app, used by the watch)

| Name | UUID | Properties | Direction | Payload |
|---|---|---|---|---|
| **Service** | `B0AA6259-9F6D-40BC-A294-207643FA4310` | — | — | Advertised by the iOS app while in pairing mode |
| `Version` | `2829D19F-580B-49E2-884F-068719DCDDD7` | read | phone → watch | `u8 protocolVersion` (= 1) |
| `Command` | `A5FC6324-EECE-4D17-B131-AE7C366CC1CA` | write, notify | both | `u8 opcode` + payload (see below) |
| `HealthUpload` | `6EF2B502-99F3-45D8-9052-B98C6BA8C655` | write (encrypted) | watch → phone | one batch, see below |
| `HealthAck` | `D06682AA-7CE9-4C14-B5A2-0151E5669DE8` | notify | phone → watch | `u32 lastSavedId` (LE), sent after Apple Health saved the batch |
| `PhoneBattery` | `B706A6AD-C24E-4EB5-8B24-24995FE86836` | read, notify | phone → watch | `u8 percent` (255 = unknown), `u8 flags` (bit 0 = charging) |
| `Calendar` | `3967B8B8-999B-433D-A9E0-1F898302592E` | notify | phone → watch | upcoming events, split into numbered pieces, see below |
| `Medications` | `B671DEA3-C75A-49C7-99E7-14535654AA81` | notify | phone → watch | today's medications from Apple Health, same pieces as Calendar, see below |

All values that need security require an encrypted (paired) connection. Reading `Version` from the watch is enough to trigger the iOS Pair popup.

### Health upload (v1)

One write = one batch: `u8 count`, then `count` records of 16 bytes, all little-endian:

| Bytes | Field | Notes |
|---|---|---|
| 0–3 | `u32 id` | Increasing; the watch's local database row ID |
| 4 | `u8 type` | 1 heart rate (bpm) · 2 steps · 3 active energy (kcal) · 4 distance (m) · 5 floors |
| 5–8 | `u32 start` | Unix seconds |
| 9–10 | `u16 duration` | Seconds; 0 for a single reading (heart rate) |
| 11–14 | `f32 value` | |
| 15 | reserved | 0 |

At most 15 records per batch (1 + 15 × 16 = 241 bytes, fits MTU 247). The watch sends one batch, waits for `HealthAck`, deletes every record with `id ≤ lastSavedId`, then sends the next. Nothing is deleted unless Apple Health saved it. The iPhone writes each sample with a sync identifier (`watch-<type>-<start>`), so a batch that is re-sent after a lost ack doesn't create duplicates.

### Calendar (v1)

The iPhone sends the events of the next 24 hours (plus any still in progress) as one **feed**, split into numbered notifications on `Calendar`. It sends the feed when the watch subscribes, when the iPhone's calendar changes, every 15 minutes while connected, and when the watch sends `CALENDAR_REQUEST`.

Each notification is one piece: `u8 feedId`, `u8 index` (0-based), `u8 count`, then up to `maximumUpdateValueLength − 3` bytes of the feed. The watch joins pieces `0…count−1` of the same `feedId` and drops an unfinished feed when a new `feedId` starts. The newest complete feed replaces the old list entirely.

Feed (little-endian):

| Field | Notes |
|---|---|
| `u8 version` | 1 |
| `u32 generatedAt` | Unix seconds |
| `u8 count` | at most 20 events, sorted by start |
| events × count | below |

Event:

| Field | Notes |
|---|---|
| `u32 start`, `u32 end` | Unix seconds |
| `u8 flags` | bit 0 = all day |
| `u8 r, g, b` | calendar colour |
| `u8 titleLength` + UTF-8 title | at most 64 bytes, cut on a character boundary |
| `u8 locationLength` + UTF-8 location | at most 48 bytes; 0 if none |

### Medications (v1)

The iPhone reads the person's medications and today's logged doses from Apple Health (HealthKit Medications, iOS 26+; read-only, there is no API to log a dose). It sends one **feed** when the watch subscribes, when Apple Health's dose log changes, every 15 minutes while connected, and on `MEDS_REQUEST`. Framing is the same as Calendar: `u8 feedId`, `u8 index`, `u8 count`, then part of the feed.

HealthKit doesn't expose reminder times. For scheduled medications the iPhone infers them: every time of day that appears as a dose event's `scheduledDate` on at least 2 of the last 14 days. A time today with no dose logged yet is sent as status 0 (due).

Feed (little-endian):

| Field | Notes |
|---|---|
| `u8 version` | 1 |
| `u32 generatedAt` | Unix seconds |
| `u8 flags` | bit 0 = the iOS app has no Medications access (the list is empty) |
| `u8 count` | at most 20 medications |
| medications × count | below |

Medication:

| Field | Notes |
|---|---|
| `u8 flags` | bit 0 = has a schedule |
| `u8 nameLength` + UTF-8 name | nickname if set, else the Health app's name; at most 48 bytes |
| `u8 formLength` + UTF-8 form | e.g. "tablet"; at most 16 bytes; 0 if unknown |
| `u8 doseCount` | today's doses, oldest first, at most 12 |
| doses × doseCount | `u32 time` (scheduled time, or log time for as-needed doses), `u8 status`, `u8 flags` (bit 0 = as needed) |

Dose status: `0` due (inferred, not logged yet) · `1` not logged (reminder ignored) · `2` reminder not delivered · `3` snoozed · `4` taken · `5` skipped · `6` log undone. Values 1–6 are HealthKit's `HKMedicationDoseEvent.LogStatus`.

### Command opcodes

| Opcode | Name | Sender | Payload |
|---|---|---|---|
| `0x01` | `PING` | either | none |
| `0x02` | `PONG` | either | none |
| `0x10` | `FIND_PHONE_START` | watch | none |
| `0x11` | `FIND_PHONE_STOP` | either | none. The iPhone sends it when the sound is stopped on the iPhone |
| `0x20` | `FIND_WATCH_START` | phone | none |
| `0x21` | `FIND_WATCH_STOP` | either | none. The watch sends it when "Found it" is tapped |
| `0x30` | `TEST_NOTIFICATION` | watch | none. Debug: the iOS app posts a local notification, which comes back to the watch over ANCS |
| `0x40` | `CALENDAR_REQUEST` | watch | none. Asks the iPhone to send the calendar feed now |
| `0x41` | `MEDS_REQUEST` | watch | none. Asks the iPhone to send the medications feed now |

## Apple services (built into iOS, used by the watch)

| Service | UUID |
|---|---|
| ANCS service | `7905F431-B5CE-4E99-A40F-4B1E122D00D0` |
| ANCS Notification Source | `9FBF120D-6301-42D9-8C58-25E699A21DBD` |
| ANCS Control Point | `69D1D8F3-45E1-49A8-9821-9BBDFDAAD9D9` |
| ANCS Data Source | `22EAC6E9-24D6-4BB5-BE44-B36ACE7C7BFB` |
| AMS service | `89D3502B-0F36-433A-8EF4-C502AD55F8DC` |
| AMS Remote Command | `9B3C81D8-57B1-4A8A-B8DF-0E56F7CA51C2` |
| AMS Entity Update | `2F7CABCE-808D-411F-9A0C-BB92BA96C102` |
| AMS Entity Attribute | `C6B2F38C-23AB-46D8-A6AB-A3A870BBD5D7` |
| Current Time Service | `0x1805` (Current Time value `0x2A2B`) |
