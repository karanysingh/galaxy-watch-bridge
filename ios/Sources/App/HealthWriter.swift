import Foundation
import HealthKit

/// Writes the watch's health readings to Apple Health (spec/BLE_SPEC.md "Health upload").
///
/// Every sample carries a sync identifier built from its type and start time, so a batch the
/// watch sends twice (because an ack was lost) replaces itself instead of duplicating.
@MainActor
final class HealthWriter: ObservableObject {
    struct Record {
        let id: UInt32
        let type: UInt8
        let start: Date
        let duration: TimeInterval
        let value: Double
    }

    enum WriteError: LocalizedError {
        case unavailable
        case notAuthorized
        var errorDescription: String? {
            switch self {
            case .unavailable: "Apple Health isn't available on this device"
            case .notAuthorized: "Apple Health access not granted"
            }
        }
    }

    @Published private(set) var savedCount = 0
    @Published private(set) var lastSaved: Date?
    @Published private(set) var lastError: String?
    @Published private(set) var isAuthorized = false

    private let store = HKHealthStore()
    private let device = HKDevice(
        name: "Galaxy Watch5",
        manufacturer: "Samsung",
        model: "SM-R910",
        hardwareVersion: nil,
        firmwareVersion: nil,
        softwareVersion: "Wear OS 4",
        localIdentifier: nil,
        udiDeviceIdentifier: nil
    )

    /// Wire type code → (HealthKit type, unit).
    private static let kinds: [UInt8: (HKQuantityTypeIdentifier, HKUnit)] = [
        1: (.heartRate, HKUnit.count().unitDivided(by: .minute())),
        2: (.stepCount, .count()),
        3: (.activeEnergyBurned, .kilocalorie()),
        4: (.distanceWalkingRunning, .meter()),
        5: (.flightsClimbed, .count()),
    ]

    private var shareTypes: Set<HKSampleType> {
        Set(Self.kinds.values.map { HKQuantityType($0.0) })
    }

    init() {
        refreshAuthorization()
    }

    func requestAuthorization() async {
        guard HKHealthStore.isHealthDataAvailable() else {
            lastError = WriteError.unavailable.localizedDescription
            return
        }
        do {
            try await store.requestAuthorization(toShare: shareTypes, read: [])
            lastError = nil
        } catch {
            lastError = error.localizedDescription
        }
        refreshAuthorization()
    }

    private func refreshAuthorization() {
        isAuthorized = HKHealthStore.isHealthDataAvailable() &&
            shareTypes.contains { store.authorizationStatus(for: $0) == .sharingAuthorized }
    }

    /// Parses one HealthUpload write: u8 count, then 16-byte little-endian records.
    static func decode(_ data: Data) -> [Record]? {
        let bytes = [UInt8](data)
        guard let count = bytes.first.map(Int.init), bytes.count >= 1 + count * 16 else { return nil }
        func u32(_ i: Int) -> UInt32 {
            UInt32(bytes[i]) | UInt32(bytes[i + 1]) << 8 | UInt32(bytes[i + 2]) << 16 | UInt32(bytes[i + 3]) << 24
        }
        return (0..<count).map { n in
            let o = 1 + n * 16
            return Record(
                id: u32(o),
                type: bytes[o + 4],
                start: Date(timeIntervalSince1970: TimeInterval(u32(o + 5))),
                duration: TimeInterval(UInt16(bytes[o + 9]) | UInt16(bytes[o + 10]) << 8),
                value: Double(Float(bitPattern: u32(o + 11)))
            )
        }
    }

    /// Saves a batch. Throws (so the watch keeps the batch and retries) if nothing can be written,
    /// e.g. no permission yet or the iPhone is locked. Types the user declined are skipped.
    func save(_ records: [Record]) async throws {
        guard HKHealthStore.isHealthDataAvailable() else { throw WriteError.unavailable }
        refreshAuthorization()
        guard isAuthorized else { throw WriteError.notAuthorized }

        let samples: [HKQuantitySample] = records.compactMap { r in
            guard let (identifier, unit) = Self.kinds[r.type] else { return nil }
            let type = HKQuantityType(identifier)
            guard store.authorizationStatus(for: type) == .sharingAuthorized, r.value.isFinite, r.value > 0 else { return nil }
            return HKQuantitySample(
                type: type,
                quantity: HKQuantity(unit: unit, doubleValue: r.value),
                start: r.start,
                end: r.start.addingTimeInterval(r.duration),
                device: device,
                metadata: [
                    HKMetadataKeySyncIdentifier: "watch-\(r.type)-\(Int(r.start.timeIntervalSince1970))",
                    HKMetadataKeySyncVersion: 1,
                ]
            )
        }
        do {
            if !samples.isEmpty { try await store.save(samples) }
            savedCount += samples.count
            lastSaved = Date()
            lastError = nil
        } catch {
            lastError = error.localizedDescription
            throw error
        }
    }
}
