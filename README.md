# Galaxy Watch Bridge

![Galaxy Watch, meet iPhone.](docs/banner.png)

Use a **Samsung Galaxy Watch 5** (Wear OS 4 or 5, depending on updates) with an **iPhone**, which Samsung does not officially support.

The bridge is two small apps that talk directly over Bluetooth Low Energy (BLE). There's no cloud and no Samsung phone software:

| Part | Language | Runs on | Job |
|---|---|---|---|
| `watch/` | Kotlin | Galaxy Watch 5 | Connects to the iPhone; shows notifications, media controls, health, tiles |
| `ios/` | Swift / SwiftUI | iPhone | Hosts a custom Bluetooth service for health → Apple Health, find my phone, battery, calendar |

## Run

```bash
scripts/watch-run.sh                     # build, install and launch on the watch (IP in scripts/local.env)
scripts/ios-run.sh                        # build, install and launch on the iPhone
```

First time on a new machine, create the two personal settings files (both ignored by git):
- `scripts/local.env` from `scripts/local.env.example`: the watch's IP
- `ios/Config/Local.xcconfig` from `ios/Config/Local.xcconfig.example`: your Apple Developer team ID

- Bluetooth IDs: [spec/BLE_SPEC.md](spec/BLE_SPEC.md) (mirrored in `BleSpec.kt` / `BleSpec.swift`)
- Watch app: Kotlin + Compose for Wear OS, minimum SDK 33, built with JDK 21 / Gradle 8.11.1 / AGP 8.7.3
- iOS app: SwiftUI, iOS 17+, generated with XcodeGen (`ios/project.yml`)

## Docs

- [docs/FEATURES.md](docs/FEATURES.md): every feature Android gives the watch, and what's possible on iPhone
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): how the two apps connect and what each one does
- [docs/PLAN.md](docs/PLAN.md): step-by-step build plan with a check for each phase
- [docs/RISKS.md](docs/RISKS.md): known risks and open questions

## Device

| | |
|---|---|
| Model | Galaxy Watch5 44mm (`SM-R910`, codename `heartblue`) |
| OS | Wear OS 4 / One UI Watch 5 (Android 13, API 33) |
| Bluetooth name | Galaxy Watch5 (plus a 4-character suffix) |
| ADB | Already paired with this Mac. `scripts/watch-run.sh` uses fixed port 5555. After a watch reboot, run `scripts/watch-fixed-port.sh <watch-ip>:<port>` once, with the port from Settings → Developer options → Wireless debugging |

## Status

- [x] Phase 0: one-time watch setup (ADB over Wi-Fi working)
- [x] Phase 1: tools and empty apps (running on both the watch and the iPhone)
- [ ] Phase 2: Bluetooth connection and pairing (working; out-of-range and reboot tests left)
- [ ] Phase 3: iPhone notifications on the watch (working with test notifications; real apps, calls and actions left to test)
- [x] Phase 4: media controls (bezel volume still to try by hand)
- [x] Phase 5: iOS app's own Bluetooth service (find phone/watch, battery, clock check)
- [ ] Phase 6: health sync to Apple Health (working; 12-hour disconnect test left)
- [ ] Phase 7: calendar and quality of life (calendar, weather and settings done; battery measurement left)
- [ ] Phase 8: packaging
