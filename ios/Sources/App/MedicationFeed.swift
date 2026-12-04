import Foundation
import HealthKit

/// Reads the person's medications and today's doses from Apple Health and encodes them for the
/// watch (spec/BLE_SPEC.md "Medications"). HealthKit's Medications API (iOS 26+) is read-only and
/// doesn't expose reminder times, so scheduled times are inferred from recent dose events.
@MainActor
final class MedicationFeed: ObservableObject {
    struct Dose {
        let time: Date
        let status: UInt8 // 0 = due (inferred); 1…6 = HKMedicationDoseEvent.LogStatus
        let asNeeded: Bool
    }

    struct Medication {
        let name: String
        let form: String
        let hasSchedule: Bool
        let doses: [Dose]
    }

    @Published private(set) var medications: [Medication] = []
    @Published private(set) var lastError: String?
    /// Access was asked for once; HealthKit never says whether reading was allowed.
    @Published private(set) var hasAsked = UserDefaults.standard.bool(forKey: "medicationsAsked")

    /// Called when Apple Health's dose log changes, so the feed can be re-sent.
    var onChange: (() -> Void)?

    private let store = HKHealthStore()
    private var observer: HKObserverQuery?
    private static let maxMedications = 20
    private static let maxDoses = 12
    private static let historyDays = 14

    static var isSupported: Bool {
        if #available(iOS 26.0, *) { return HKHealthStore.isHealthDataAvailable() }
        return false
    }

    init() {
        if hasAsked { startObserving() }
    }

    func requestAccess() async {
        guard #available(iOS 26.0, *), Self.isSupported else { return }
        do {
            // Medications are chosen one by one in the Health sheet, and dose events follow that
            // choice. Asking for dose events with requestAuthorization throws (it crashed the app).
            try await store.requestPerObjectReadAuthorization(for: HKObjectType.userAnnotatedMedicationType(), predicate: nil)
            lastError = nil
        } catch {
            lastError = error.localizedDescription
        }
        hasAsked = true
        UserDefaults.standard.set(true, forKey: "medicationsAsked")
        startObserving()
        await refresh()
        onChange?()
    }

    /// Re-reads Apple Health. Call before building the feed.
    func refresh() async {
        guard #available(iOS 26.0, *), Self.isSupported, hasAsked else {
            medications = []
            return
        }
        do {
            medications = try await load()
            lastError = nil
        } catch {
            lastError = error.localizedDescription
        }
    }

    /// The encoded feed (always available; empty with flag bit 0 when there's no access).
    func buildFeed(now: Date = Date()) -> Data {
        var data = Data([1])
        data.appendLE(UInt32(now.timeIntervalSince1970))
        data.append(hasAsked && Self.isSupported ? 0 : 1)
        let meds = medications.prefix(Self.maxMedications)
        data.append(UInt8(meds.count))
        for med in meds {
            data.append(med.hasSchedule ? 1 : 0)
            data.appendString(med.name, maxBytes: 48)
            data.appendString(med.form, maxBytes: 16)
            let doses = med.doses.suffix(Self.maxDoses)
            data.append(UInt8(doses.count))
            for dose in doses {
                data.appendLE(UInt32(max(0, dose.time.timeIntervalSince1970)))
                data.append(dose.status)
                data.append(dose.asNeeded ? 1 : 0)
            }
        }
        return data
    }

    // MARK: - HealthKit

    private func startObserving() {
        guard #available(iOS 26.0, *), Self.isSupported, observer == nil else { return }
        let query = HKObserverQuery(sampleType: HKObjectType.medicationDoseEventType(), predicate: nil) { [weak self] _, completion, _ in
            completion()
            Task { @MainActor in self?.onChange?() }
        }
        observer = query
        store.execute(query)
    }

    @available(iOS 26.0, *)
    private func load() async throws -> [Medication] {
        let annotated = try await fetchMedications()
        let events = try await fetchDoseEvents()
        let calendar = Calendar.current
        let startOfToday = calendar.startOfDay(for: Date())

        return annotated
            .filter { !$0.isArchived }
            .map { med -> Medication in
                let mine = events.filter { $0.medicationConceptIdentifier == med.medication.identifier }
                let today = mine.filter { ($0.scheduledDate ?? $0.startDate) >= startOfToday }
                var doses = today.map {
                    Dose(time: $0.scheduledDate ?? $0.startDate, status: UInt8(clamping: $0.logStatus.rawValue), asNeeded: $0.scheduleType == .asNeeded)
                }
                if med.hasSchedule {
                    // Add today's usual times that have nothing logged yet.
                    let logged = Set(doses.map { calendar.dateComponents([.hour, .minute], from: $0.time) })
                    for time in Self.usualTimes(mine, calendar: calendar) where !logged.contains(time) {
                        if let date = calendar.date(bySettingHour: time.hour ?? 0, minute: time.minute ?? 0, second: 0, of: startOfToday) {
                            doses.append(Dose(time: date, status: 0, asNeeded: false))
                        }
                    }
                }
                return Medication(
                    name: med.nickname?.isEmpty == false ? med.nickname! : med.medication.displayText,
                    form: med.medication.generalForm.rawValue,
                    hasSchedule: med.hasSchedule,
                    doses: doses.sorted { $0.time < $1.time }
                )
            }
            .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    /// Times of day that were scheduled on at least 2 of the last days.
    @available(iOS 26.0, *)
    private static func usualTimes(_ events: [HKMedicationDoseEvent], calendar: Calendar) -> [DateComponents] {
        var days: [DateComponents: Set<Date>] = [:]
        for event in events where event.scheduleType == .schedule {
            guard let scheduled = event.scheduledDate else { continue }
            let time = calendar.dateComponents([.hour, .minute], from: scheduled)
            days[time, default: []].insert(calendar.startOfDay(for: scheduled))
        }
        return days.filter { $0.value.count >= 2 }.map(\.key)
    }

    @available(iOS 26.0, *)
    private func fetchMedications() async throws -> [HKUserAnnotatedMedication] {
        try await withCheckedThrowingContinuation { continuation in
            nonisolated(unsafe) var results: [HKUserAnnotatedMedication] = []
            let query = HKUserAnnotatedMedicationQuery(predicate: nil, limit: HKObjectQueryNoLimit) { _, medication, done, error in
                if let medication { results.append(medication) }
                if let error {
                    continuation.resume(throwing: error)
                } else if done {
                    continuation.resume(returning: results)
                }
            }
            store.execute(query)
        }
    }

    @available(iOS 26.0, *)
    private func fetchDoseEvents() async throws -> [HKMedicationDoseEvent] {
        let start = Calendar.current.date(byAdding: .day, value: -Self.historyDays, to: Calendar.current.startOfDay(for: Date()))
        let predicate = HKQuery.predicateForSamples(withStart: start, end: nil)
        return try await withCheckedThrowingContinuation { continuation in
            let query = HKSampleQuery(
                sampleType: HKObjectType.medicationDoseEventType(),
                predicate: predicate,
                limit: HKObjectQueryNoLimit,
                sortDescriptors: [NSSortDescriptor(key: HKSampleSortIdentifierStartDate, ascending: true)]
            ) { _, samples, error in
                if let error {
                    continuation.resume(throwing: error)
                } else {
                    continuation.resume(returning: (samples ?? []).compactMap { $0 as? HKMedicationDoseEvent })
                }
            }
            store.execute(query)
        }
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
