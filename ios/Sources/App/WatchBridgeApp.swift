import SwiftUI

@main
struct WatchBridgeApp: App {
    // Created at launch so iOS can restore the Bluetooth service when it relaunches
    // the app in the background.
    @StateObject private var health: HealthWriter
    @StateObject private var calendar: CalendarFeed
    @StateObject private var bridge: BridgePeripheral

    init() {
        let health = HealthWriter()
        _health = StateObject(wrappedValue: health)
        let calendar = CalendarFeed()
        _calendar = StateObject(wrappedValue: calendar)
        _bridge = StateObject(wrappedValue: BridgePeripheral(health: health, calendar: calendar))
        LocalNotifications.shared.requestAuthorization()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(bridge)
                .environmentObject(health)
                .environmentObject(calendar)
        }
    }
}
