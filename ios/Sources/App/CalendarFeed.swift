import EventKit
import Foundation
import UIKit

/// Reads the iPhone's calendar and encodes the next 24 hours for the watch
/// (spec/BLE_SPEC.md "Calendar").
@MainActor
final class CalendarFeed: ObservableObject {
    @Published private(set) var isAuthorized = false
    @Published private(set) var lastSent: Date?
    @Published private(set) var lastEventCount = 0

    /// Called when the iPhone's calendar changes, so the feed can be re-sent.
    var onChange: (() -> Void)?

    private let store = EKEventStore()
    private static let maxEvents = 20
    private static let window: TimeInterval = 24 * 60 * 60

    init() {
        refreshAuthorization()
        NotificationCenter.default.addObserver(forName: .EKEventStoreChanged, object: store, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.onChange?() }
        }
    }

    func requestAccess() async {
        _ = try? await store.requestFullAccessToEvents()
        refreshAuthorization()
        if isAuthorized { onChange?() }
    }

    private func refreshAuthorization() {
        isAuthorized = EKEventStore.authorizationStatus(for: .event) == .fullAccess
    }

    /// The encoded feed, or nil without calendar access.
    func buildFeed(now: Date = Date()) -> Data? {
        refreshAuthorization()
        guard isAuthorized else { return nil }
        let predicate = store.predicateForEvents(withStart: now, end: now.addingTimeInterval(Self.window), calendars: nil)
        let events = store.events(matching: predicate)
            .filter { $0.status != .canceled && $0.endDate > now }
            .sorted { $0.startDate < $1.startDate }
            .prefix(Self.maxEvents)

        var data = Data([1])
        data.appendLE(UInt32(now.timeIntervalSince1970))
        data.append(UInt8(events.count))
        for event in events {
            data.appendLE(UInt32(max(0, event.startDate.timeIntervalSince1970)))
            data.appendLE(UInt32(max(0, event.endDate.timeIntervalSince1970)))
            data.append(event.isAllDay ? 1 : 0)
            data.append(contentsOf: Self.rgb(event.calendar?.cgColor))
            data.appendString(event.title ?? "", maxBytes: 64)
            data.appendString(event.location ?? "", maxBytes: 48)
        }
        lastSent = now
        lastEventCount = events.count
        return data
    }

    private static func rgb(_ color: CGColor?) -> [UInt8] {
        guard let color else { return [0x8A, 0xB4, 0xF8] }
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        guard UIColor(cgColor: color).getRed(&r, green: &g, blue: &b, alpha: &a) else { return [0x8A, 0xB4, 0xF8] }
        return [r, g, b].map { UInt8((min(max($0, 0), 1) * 255).rounded()) }
    }
}

private extension Data {
    mutating func appendLE(_ value: UInt32) {
        Swift.withUnsafeBytes(of: value.littleEndian) { append(contentsOf: $0) }
    }

    /// u8 length + UTF-8, cut on a character boundary to fit `maxBytes`.
    mutating func appendString(_ string: String, maxBytes: Int) {
        var bytes = 0
        var cut = string.startIndex
        for index in string.indices {
            let size = string[index].utf8.count
            if bytes + size > maxBytes { break }
            bytes += size
            cut = string.index(after: index)
        }
        let utf8 = Array(string[..<cut].utf8)
        append(UInt8(utf8.count))
        append(contentsOf: utf8)
    }
}
