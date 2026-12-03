import CoreBluetooth
import SwiftUI

struct ContentView: View {
    @EnvironmentObject private var bridge: BridgePeripheral
    @EnvironmentObject private var health: HealthWriter
    @EnvironmentObject private var calendar: CalendarFeed

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack(spacing: 12) {
                        Image(systemName: bridge.isWatchConnected ? "applewatch.radiowaves.left.and.right" : "applewatch.slash")
                            .font(.title2)
                            .foregroundStyle(bridge.isWatchConnected ? .green : .secondary)
                            .frame(width: 32)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Galaxy Watch")
                                .font(.headline)
                            Text(bridge.isWatchConnected ? "Connected" : "Not connected")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.vertical, 4)

                    if let lastSeen = bridge.lastSeen {
                        LabeledContent("Last seen") {
                            Text(lastSeen, style: .relative) + Text(" ago")
                        }
                    }
                    if let rtt = bridge.lastPingRTT {
                        LabeledContent("Last ping", value: "\(Int(rtt * 1000)) ms")
                    }
                    Button("Ping watch") { bridge.pingWatch() }
                        .disabled(!bridge.isWatchConnected)
                }

                if bridge.isRingingForWatch {
                    Section {
                        Label("Your watch is looking for this iPhone", systemImage: "speaker.wave.3.fill")
                            .foregroundStyle(.orange)
                        Button("Stop sound", role: .destructive) { bridge.stopRingingForWatch() }
                    }
                }

                Section("Find") {
                    Button {
                        bridge.setFindingWatch(!bridge.isFindingWatch)
                    } label: {
                        Label(
                            bridge.isFindingWatch ? "Stop ringing watch" : "Find my watch",
                            systemImage: bridge.isFindingWatch ? "stop.circle" : "applewatch.radiowaves.left.and.right"
                        )
                    }
                    .disabled(!bridge.isWatchConnected && !bridge.isFindingWatch)
                }

                Section("Apple Health") {
                    if health.isAuthorized {
                        LabeledContent("Saved from watch", value: "\(health.savedCount)")
                        if let last = health.lastSaved {
                            LabeledContent("Last saved") {
                                Text(last, style: .relative) + Text(" ago")
                            }
                        }
                    } else {
                        Button {
                            Task { await health.requestAuthorization() }
                        } label: {
                            Label("Allow Apple Health", systemImage: "heart.text.square")
                        }
                    }
                    if let error = health.lastError {
                        Text(error).font(.footnote).foregroundStyle(.red)
                    }
                }

                Section("Calendar") {
                    if calendar.isAuthorized {
                        if let sent = calendar.lastSent {
                            LabeledContent("Sent to watch") {
                                Text("\(calendar.lastEventCount) events, ") + Text(sent, style: .relative) + Text(" ago")
                            }
                        } else {
                            Text("Sent when the watch connects").foregroundStyle(.secondary)
                        }
                    } else {
                        Button {
                            Task { await calendar.requestAccess() }
                        } label: {
                            Label("Share calendar with watch", systemImage: "calendar")
                        }
                    }
                }

                Section("iPhone") {
                    LabeledContent("Bluetooth", value: bridge.bluetoothState.label)
                    LabeledContent("Visible to watch", value: bridge.isAdvertising ? "Yes" : "No")
                    LabeledContent("Protocol", value: "v\(BleSpec.protocolVersion)")
                }

                if !bridge.isWatchConnected {
                    Section("How to pair") {
                        Text("1. Keep this app open.")
                        Text("2. On the watch, open Watch Bridge and tap Connect.")
                        Text("3. Tap Pair when iOS asks.")
                    }
                    .foregroundStyle(.secondary)
                }

                Section("Log") {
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
            }
            .navigationTitle("Watch Bridge")
        }
    }
}

#Preview {
    ContentView()
        .environmentObject(BridgePeripheral(health: HealthWriter(), calendar: CalendarFeed()))
        .environmentObject(CalendarFeed())
        .environmentObject(HealthWriter())
}
