import SwiftUI

@main
struct WatchBridgeApp: App {
    // Created at launch so iOS can restore the Bluetooth service when it relaunches
    // the app in the background.
    @StateObject private var bridge = BridgePeripheral()

    init() {
        LocalNotifications.shared.requestAuthorization()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(bridge)
        }
    }
}
