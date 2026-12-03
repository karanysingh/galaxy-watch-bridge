# Features: Android vs. iPhone

What the Galaxy Watch 5 does when paired with an Android phone, and how much of each feature an iPhone can get through this bridge.

Legend: ✅ possible · ⚠️ partial or limited · ❌ not possible

**Apple services used below:**
- **ANCS** (Apple Notification Center Service): iOS sends notifications to paired Bluetooth devices.
- **AMS** (Apple Media Service): iOS shares now-playing info and accepts media commands.
- **CTS** (Current Time Service): iOS shares the current time.

## Notifications and calls

| Android feature | iPhone | How / why |
|---|---|---|
| Show notifications | ✅ | ANCS |
| Dismiss notifications (synced both ways) | ✅ | ANCS |
| Notification action buttons (e.g. accept/decline) | ✅ | ANCS |
| Reply to notifications (quick replies, voice, keyboard) | ❌ | ANCS has no reply option; Apple keeps that for Apple Watch |
| Incoming call alert, accept/reject | ✅ | ANCS |
| Talk on the watch during calls | ❌ | iOS won't send call audio to the watch |
| Read/send SMS, call logs, contacts | ❌ | iOS doesn't let other devices access these |

## Media and phone control

| Android feature | iPhone | How / why |
|---|---|---|
| Media controls and now playing | ✅ | AMS |
| Phone volume | ✅ | AMS |
| Find my phone | ⚠️ | Needs the iOS app running (iOS background limits) |
| Find my watch | ✅ | From the iOS app |
| Phone battery on the watch | ⚠️ | Sent by the iOS app |
| Camera controller | ❌ | Samsung phones only |
| Phone unlock (Smart Lock) | ❌ | Android only |
| Do Not Disturb / bedtime sync | ❌ | iOS doesn't share Focus mode with other devices |

## Time, calendar, weather

| Android feature | iPhone | How / why |
|---|---|---|
| Time and timezone sync | ✅ | CTS, or Wi-Fi on the watch |
| Calendar and reminders | ⚠️ | iOS app reads the calendar and sends it to the watch; best-effort |
| Alarms sync | ❌ | iOS doesn't let apps read alarms |
| Weather | ✅ | Watch fetches it over Wi-Fi |

## Health (Samsung Health)

| Android feature | iPhone | How / why |
|---|---|---|
| Heart rate, steps, calories, distance, floors | ⚠️ | Wear OS Health Services → bridge → Apple Health; syncs in batches |
| Workouts (manual) | ✅ | Watch app workout mode → Apple Health |
| Automatic workout detection | ⚠️ | Health Services can detect some exercise; not as good as Samsung's |
| Sleep tracking | ⚠️ | Samsung keeps its sleep data inside Samsung Health; only a rough version can be rebuilt from raw sensors |
| SpO2, stress, body composition | ⚠️ | Needs Samsung's restricted partner SDK; probably not possible |
| Skin temperature (Watch 5 sensor) | ❌ | Samsung doesn't expose it to other apps; used only inside Samsung Health |
| ECG, blood pressure | ❌ | Samsung Health Monitor requires a Samsung phone |
| Fall detection, SOS | ❌ | Needs the phone side to call or text |

## Apps, system, other

| Android feature | iPhone | How / why |
|---|---|---|
| Install watch faces and apps | ⚠️ | Install from your Mac over Wi-Fi (`adb`); Play Store only if a Google account was added during setup |
| Firmware (OTA) updates | ❌ | Delivered through Samsung's Galaxy Wearable app on Android |
| Watch settings from the phone | ⚠️ | Rebuild the settings we need in our own apps |
| Backup / restore | ❌ | Samsung software only |
| Samsung Pay / Google Wallet | ❌ | Needs an Android phone to set up |
| Bixby / Google Assistant | ⚠️ | Needs Wi-Fi; some setup needs the phone |
| Galaxy Buds auto-switch | ❌ | Samsung software only |
| Internet through the phone | ❌ | Watch uses Wi-Fi directly instead |

## What's realistic

**Works:** notifications and actions, call alerts, media controls, time, find my phone/watch, phone battery, calendar, weather, basic health and workouts → Apple Health.

**Lost:** replies, call audio, SMS, ECG/BP, payments, firmware updates, fall detection/SOS.
