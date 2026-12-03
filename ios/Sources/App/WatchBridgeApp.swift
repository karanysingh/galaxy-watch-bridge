import SwiftUI

@main
struct WatchBridgeApp: App {
    // Created at launch so iOS can restore the Bluetooth service when it relaunches
    // the app in the background.
    @StateObject private var health: HealthWriter
    @StateObject private var bridge: BridgePeripheral

    init() {
        let health = HealthWriter()
        _health = StateObject(wrappedValue: health)
        _bridge = StateObject(wrappedValue: BridgePeripheral(health: health))
        LocalNotifications.shared.requestAuthorization()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(bridge)
                .environmentObject(health)
        }
    }
}
