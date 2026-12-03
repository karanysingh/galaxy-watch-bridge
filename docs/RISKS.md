# Risks and Open Questions

## Blockers

| # | Risk | Impact | What to do |
|---|---|---|---|
| B1 | No Android phone for the first setup | Can't get past watch setup or install the watch app | Borrow one for about 30 minutes, or buy a cheap used one (Android 6+) |

## Technical risks

| # | Risk | Likelihood | What to do |
|---|---|---|---|
| R1 | Samsung's software kills the watch app's background service | Medium | Always-on background service, battery-optimization exemption, a watchdog alarm |
| R2 | Watch battery drain from a connection that never closes | Medium | Longer connection intervals, measure in Phase 7 |
| R3 | Reconnects fail because the iPhone's Bluetooth address changes | Medium | Rely on the bond, fall back to a filtered scan; test early in Phase 2 |
| R4 | iOS doesn't wake the app for the custom service | Medium | Notifications and media don't depend on it; health data is queued until the app is reachable |
| R5 | The watch still tries to reach its old paired Android phone and interferes | Low | Check in Phase 2; turn off the old pairing in watch settings if needed |
| R6 | Health Services doesn't expose SpO2, stress or sleep | High | Accept as out of scope (see FEATURES.md) |
| R7 | Free Apple ID signing expires every 7 days | Certain | Re-run from Xcode weekly, or get a paid Developer account |
| R8 | Watch software updates can't be installed without the Galaxy Wearable app | High | Accept; the watch stays on its current version |
| R9 | Wear OS 5 (Android 14) requires background services to declare a type and get extra permissions (`connectedDevice`, `health`) | Certain | Declare service types and request permissions from the start in Phase 2 |

## Open questions

- [ ] Health data: Apple Health only, or also the Life Dashboard backend?
- [ ] Free Apple ID or paid Developer account?
- [ ] Use a Google account on the watch (Play Store) or sideload only?
- [ ] Which apps should be muted on the watch by default?

## Lessons

- **Removing the watch in the iPhone's Bluetooth settings breaks the pairing on the iPhone side**, and the watch then waits forever. Fix: Forget iPhone in the watch app (which also removes the watch's own pairing), then Connect, then Pair on the iPhone.
- Wireless debugging on the watch drops often when the screen sleeps. Keep the watch on its charger and set Wi-Fi to Always on while developing.
