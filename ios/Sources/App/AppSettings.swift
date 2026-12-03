import Foundation

/// User settings on the iPhone, saved in UserDefaults.
@MainActor
final class AppSettings: ObservableObject {
    static let shared = AppSettings()

    private let defaults = UserDefaults.standard

    /// Send the next 24 hours of events to the watch. Off sends an empty calendar, so the watch clears it.
    @Published var shareCalendar: Bool {
        didSet { defaults.set(shareCalendar, forKey: "shareCalendar") }
    }

    /// Calendars to include; empty means all of them.
    @Published var calendarIDs: Set<String> {
        didSet { defaults.set(Array(calendarIDs), forKey: "calendarIDs") }
    }

    /// How long "Find my iPhone" rings before stopping by itself.
    @Published var ringSeconds: Int {
        didSet { defaults.set(ringSeconds, forKey: "ringSeconds") }
    }

    static let ringChoices = [30, 60, 120, 300]

    private init() {
        shareCalendar = defaults.object(forKey: "shareCalendar") as? Bool ?? true
        calendarIDs = Set(defaults.stringArray(forKey: "calendarIDs") ?? [])
        ringSeconds = defaults.object(forKey: "ringSeconds") as? Int ?? 60
    }
}
