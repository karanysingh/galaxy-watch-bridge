import Foundation
import UserNotifications

/// Posts the debug "test notification" (opcode 0x30). iOS hands it to ANCS like any
/// other notification, so it travels back to the watch — an end-to-end check.
@MainActor
final class LocalNotifications: NSObject, UNUserNotificationCenterDelegate {
    static let shared = LocalNotifications()

    private var counter = 0

    func requestAuthorization() {
        let center = UNUserNotificationCenter.current()
        center.delegate = self
        center.requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in }
    }

    func postTest() {
        counter += 1
        let content = UNMutableNotificationContent()
        content.title = "Watch Bridge test #\(counter)"
        content.body = "Sent from your iPhone at \(Date().formatted(date: .omitted, time: .standard))."
        content.sound = .default
        let request = UNNotificationRequest(identifier: "test-\(UUID().uuidString)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request)
    }

    // Show it (and add it to Notification Center, which is what ANCS mirrors) even while the app is open.
    nonisolated func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification
    ) async -> UNNotificationPresentationOptions {
        [.banner, .list, .sound]
    }
}
