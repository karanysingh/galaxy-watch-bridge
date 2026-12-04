import EventKit
import SwiftUI

struct SettingsView: View {
    @EnvironmentObject private var bridge: BridgePeripheral
    @EnvironmentObject private var health: HealthWriter
    @EnvironmentObject private var calendar: CalendarFeed
    @EnvironmentObject private var medications: MedicationFeed
    @ObservedObject private var settings = AppSettings.shared
    @Environment(\.openURL) private var openURL

    var body: some View {
        Form {
            Section {
                Toggle("Share calendar with watch", isOn: $settings.shareCalendar)
                    .onChange(of: settings.shareCalendar) { calendar.settingsChanged() }
                if settings.shareCalendar {
                    if calendar.isAuthorized {
                        NavigationLink {
                            CalendarPickerView()
                        } label: {
                            LabeledContent("Calendars", value: settings.calendarIDs.isEmpty ? "All" : "\(settings.calendarIDs.count) selected")
                        }
                        Button("Send to watch now") { calendar.settingsChanged() }
                            .disabled(!bridge.isWatchConnected)
                    } else {
                        Button("Allow calendar access") { Task { await calendar.requestAccess() } }
                    }
                }
            } header: {
                Text("Calendar")
            } footer: {
                Text("The watch shows the next 24 hours of events, also when the iPhone is away.")
            }

            Section {
                if !MedicationFeed.isSupported {
                    Text("Needs iOS 26 or later").foregroundStyle(.secondary)
                } else {
                    if medications.hasAsked {
                        LabeledContent("Shared", value: "\(medications.medications.count)")
                    }
                    Button(medications.hasAsked ? "Choose medications" : "Allow Medications access") {
                        Task { await medications.requestAccess() }
                    }
                    if let error = medications.lastError {
                        Text(error).font(.footnote).foregroundStyle(.red)
                    }
                }
            } header: {
                Text("Medications")
            } footer: {
                Text("The watch shows today's doses from the Health app. Reminders come from the Health app's own notifications; mark doses taken there.")
            }
            .task { await medications.refresh() }

            Section("Find my iPhone") {
                Picker("Ring for", selection: $settings.ringSeconds) {
                    ForEach(AppSettings.ringChoices, id: \.self) { seconds in
                        Text(seconds < 60 ? "\(seconds) seconds" : "\(seconds / 60) min").tag(seconds)
                    }
                }
            }

            Section {
                LabeledContent("Access", value: health.isAuthorized ? "Allowed" : "Not allowed")
                if !health.isAuthorized {
                    Button("Allow Apple Health") { Task { await health.requestAuthorization() } }
                }
                Button("Open the Health app") {
                    if let url = URL(string: "x-apple-health://") { openURL(url) }
                }
            } header: {
                Text("Apple Health")
            } footer: {
                Text("Turn health sync on or off on the watch: Watch Bridge → Settings. Choose which kinds of data are saved in the Health app → Sharing → Apps → Watch Bridge.")
            }

            Section {
                NavigationLink("Pairing help") { PairingHelpView() }
                Button("Restart Bluetooth service") { bridge.restartService() }
            } header: {
                Text("Watch connection")
            } footer: {
                Text("Restarting makes the watch reconnect and set everything up again. Try it if something stops updating.")
            }

            Section("About") {
                LabeledContent("Version", value: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "?")
                LabeledContent("Protocol", value: "v\(BleSpec.protocolVersion)")
                NavigationLink("Log") { LogView() }
            }
        }
        .navigationTitle("Settings")
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct CalendarPickerView: View {
    @EnvironmentObject private var calendar: CalendarFeed
    @ObservedObject private var settings = AppSettings.shared

    var body: some View {
        List {
            Section {
                row(title: "All calendars", color: nil, selected: settings.calendarIDs.isEmpty) {
                    settings.calendarIDs = []
                    calendar.settingsChanged()
                }
            }
            ForEach(calendar.calendarsBySource(), id: \.source) { group in
                Section(group.source) {
                    ForEach(group.calendars, id: \.calendarIdentifier) { cal in
                        row(title: cal.title, color: Color(cgColor: cal.cgColor), selected: settings.calendarIDs.contains(cal.calendarIdentifier)) {
                            if settings.calendarIDs.contains(cal.calendarIdentifier) {
                                settings.calendarIDs.remove(cal.calendarIdentifier)
                            } else {
                                settings.calendarIDs.insert(cal.calendarIdentifier)
                            }
                            calendar.settingsChanged()
                        }
                    }
                }
            }
        }
        .navigationTitle("Calendars")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func row(title: String, color: Color?, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                if let color {
                    Circle().fill(color).frame(width: 10, height: 10)
                }
                Text(title).foregroundStyle(.primary)
                Spacer()
                if selected {
                    Image(systemName: "checkmark").foregroundStyle(.tint)
                }
            }
        }
    }
}

private struct PairingHelpView: View {
    var body: some View {
        List {
            Section("First time") {
                Text("1. Keep Watch Bridge open on this iPhone.")
                Text("2. On the watch, open Watch Bridge and tap Connect.")
                Text("3. Tap Pair when iOS asks.")
            }
            Section {
                Text("1. On this iPhone: Settings → Bluetooth → ⓘ next to the watch → Forget This Device.")
                Text("2. On the watch: Watch Bridge → Settings → Re-pair iPhone.")
                Text("3. Keep this app open and tap Pair when iOS asks.")
            } header: {
                Text("Pair again")
            } footer: {
                Text("Both sides must forget each other. If only one side does, the watch keeps trying an old pairing and never connects.")
            }
            Section("Not connecting?") {
                Text("Check Bluetooth is on, keep the watch close, and open this app once. Then try Restart Bluetooth service in Settings.")
            }
        }
        .navigationTitle("Pairing help")
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct LogView: View {
    @EnvironmentObject private var bridge: BridgePeripheral

    var body: some View {
        List {
            if bridge.log.isEmpty {
                Text("Nothing yet").foregroundStyle(.secondary)
            }
            ForEach(bridge.log) { line in
                HStack(alignment: .firstTextBaseline) {
                    Text(line.date, format: .dateTime.hour().minute().second())
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                    Text(line.text)
                        .font(.callout)
                }
            }
        }
        .navigationTitle("Log")
        .navigationBarTitleDisplayMode(.inline)
    }
}
