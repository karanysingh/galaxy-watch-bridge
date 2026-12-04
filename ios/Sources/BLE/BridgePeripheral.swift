@preconcurrency import CoreBluetooth
import Foundation
import UIKit

/// Hosts the bridge's Bluetooth service on the iPhone (spec/BLE_SPEC.md).
///
/// The watch connects to this iPhone. Reading `Version` requires an encrypted link,
/// so the watch's first read triggers the iOS "Pair" popup. iOS gives the peripheral
/// side no connect/disconnect callbacks, so "connected" means "the watch is
/// subscribed to Command notifications"; iOS unsubscribes it when the link drops.
@MainActor
final class BridgePeripheral: NSObject, ObservableObject {
    struct LogLine: Identifiable {
        let id = UUID()
        let date: Date
        let text: String
    }

    @Published private(set) var bluetoothState: CBManagerState = .unknown
    @Published private(set) var isAdvertising = false
    @Published private(set) var isWatchConnected = false
    @Published private(set) var lastSeen: Date?
    @Published private(set) var lastPingRTT: TimeInterval?
    @Published private(set) var log: [LogLine] = []
    /// The watch asked this iPhone to ring.
    @Published private(set) var isRingingForWatch = false
    /// This iPhone asked the watch to ring.
    @Published private(set) var isFindingWatch = false

    private var manager: CBPeripheralManager!
    private var commandCharacteristic: CBMutableCharacteristic?
    private var batteryCharacteristic: CBMutableCharacteristic?
    private var healthAckCharacteristic: CBMutableCharacteristic?
    let health: HealthWriter
    let calendar: CalendarFeed
    private var calendarCharacteristic: CBMutableCharacteristic?
    private var calendarSubscribers: [CBCentral] = []
    private var calendarFeedId: UInt8 = 0
    private var calendarTimer: Timer?
    let medications: MedicationFeed
    private var medicationsCharacteristic: CBMutableCharacteristic?
    private var medicationsSubscribers: [CBCentral] = []
    private var medicationsFeedId: UInt8 = 0
    /// Uploads are saved one at a time, in the order they arrive.
    private var healthTask: Task<Void, Never>?
    private let alarm = FindPhoneAlarm()
    private var subscribers: [CBCentral] = []
    private var serviceAdded = false
    private var pendingNotifications: [(Data, CBMutableCharacteristic)] = []
    private var pingSentAt: Date?

    private static let restoreIdentifier = "com.karanysingh.watchbridge.peripheral"

    init(health: HealthWriter, calendar: CalendarFeed, medications: MedicationFeed) {
        self.health = health
        self.calendar = calendar
        self.medications = medications
        super.init()
        calendar.onChange = { [weak self] in self?.sendCalendar(reason: "calendar changed") }
        medications.onChange = { [weak self] in self?.sendMedications(reason: "Apple Health changed") }
        manager = CBPeripheralManager(
            delegate: self,
            queue: nil, // main queue, matching @MainActor
            options: [CBPeripheralManagerOptionRestoreIdentifierKey: Self.restoreIdentifier]
        )
        UIDevice.current.isBatteryMonitoringEnabled = true
        for name in [UIDevice.batteryLevelDidChangeNotification, UIDevice.batteryStateDidChangeNotification] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.pushBattery() }
            }
        }
    }

    // MARK: - Public actions

    func pingWatch() {
        guard isWatchConnected else {
            append("Ping skipped: watch not connected")
            return
        }
        pingSentAt = Date()
        send(command: .ping)
        append("→ PING")
    }

    /// Find my watch: make the watch vibrate and ring (or stop it).
    func setFindingWatch(_ on: Bool) {
        guard isWatchConnected || !on else {
            append("Find watch skipped: watch not connected")
            return
        }
        isFindingWatch = on
        send(command: on ? .findWatchStart : .findWatchStop)
        append(on ? "→ ring the watch" : "→ stop ringing the watch")
    }

    /// The user stopped the find-my-phone sound on the iPhone.
    func stopRingingForWatch() {
        alarm.stop()
        isRingingForWatch = false
        send(command: .findPhoneStop)
        append("Stopped find-my-phone sound")
    }

    /// Settings → Restart Bluetooth service: publish the service again. The watch sees
    /// "services changed", rediscovers and resubscribes.
    func restartService() {
        append("Restarting Bluetooth service")
        manager.stopAdvertising()
        isAdvertising = false
        serviceAdded = false
        addServiceIfNeeded()
    }

    // MARK: - Battery

    /// [percent 0–100, flags (bit 0 = charging)]; percent 255 = unknown (Simulator).
    private func batteryValue() -> Data {
        let device = UIDevice.current
        let percent: UInt8 = device.batteryLevel < 0 ? 255 : UInt8((device.batteryLevel * 100).rounded())
        let charging: UInt8 = (device.batteryState == .charging || device.batteryState == .full) ? 1 : 0
        return Data([percent, charging])
    }

    private func pushBattery() {
        guard let characteristic = batteryCharacteristic else { return }
        pendingNotifications.append((batteryValue(), characteristic))
        flushNotifications()
    }

    // MARK: - Service setup

    private func addServiceIfNeeded() {
        guard !serviceAdded, manager.state == .poweredOn else { return }
        // Drop anything left over from an earlier launch, or the watch may see duplicate services.
        manager.removeAllServices()
        subscribers.removeAll()
        calendarSubscribers.removeAll()
        medicationsSubscribers.removeAll()
        updateConnection()

        let version = CBMutableCharacteristic(
            type: BleSpec.Bridge.version,
            properties: [.read],
            value: nil, // answered in didReceiveRead so encryption is enforced
            permissions: [.readEncryptionRequired]
        )
        let command = CBMutableCharacteristic(
            type: BleSpec.Bridge.command,
            properties: [.write, .notify],
            value: nil,
            permissions: [.writeEncryptionRequired]
        )
        let battery = CBMutableCharacteristic(
            type: BleSpec.Bridge.phoneBattery,
            properties: [.read, .notify],
            value: nil,
            permissions: [.readEncryptionRequired]
        )
        let healthUpload = CBMutableCharacteristic(
            type: BleSpec.Bridge.healthUpload,
            properties: [.write],
            value: nil,
            permissions: [.writeEncryptionRequired]
        )
        let healthAck = CBMutableCharacteristic(
            type: BleSpec.Bridge.healthAck,
            properties: [.notify],
            value: nil,
            permissions: [.readEncryptionRequired]
        )
        let service = CBMutableService(type: BleSpec.Bridge.service, primary: true)
        let calendarFeed = CBMutableCharacteristic(
            type: BleSpec.Bridge.calendar,
            properties: [.notify],
            value: nil,
            permissions: [.readEncryptionRequired]
        )
        let medicationsFeed = CBMutableCharacteristic(
            type: BleSpec.Bridge.medications,
            properties: [.notify],
            value: nil,
            permissions: [.readEncryptionRequired]
        )
        service.characteristics = [version, command, battery, healthUpload, healthAck, calendarFeed, medicationsFeed]
        calendarCharacteristic = calendarFeed
        medicationsCharacteristic = medicationsFeed
        commandCharacteristic = command
        batteryCharacteristic = battery
        healthAckCharacteristic = healthAck
        manager.add(service)
        serviceAdded = true
    }

    private func startAdvertising() {
        guard manager.state == .poweredOn, !manager.isAdvertising else { return }
        manager.startAdvertising([
            CBAdvertisementDataServiceUUIDsKey: [BleSpec.Bridge.service],
            CBAdvertisementDataLocalNameKey: "WatchBridge",
        ])
    }

    // MARK: - Calendar

    /// Sends the calendar feed in numbered pieces (spec/BLE_SPEC.md "Calendar").
    private func sendCalendar(reason: String) {
        guard let characteristic = calendarCharacteristic, !calendarSubscribers.isEmpty else { return }
        guard let feed = calendar.buildFeed() else {
            append("Calendar not shared (allow access below)")
            return
        }
        calendarFeedId &+= 1
        sendPieces(feed, feedId: calendarFeedId, on: characteristic, to: calendarSubscribers)
        append("→ calendar: \(calendar.lastEventCount) events (\(reason))")
    }

    /// Splits a feed into numbered notifications: u8 feedId, u8 index, u8 count, then data.
    private func sendPieces(_ feed: Data, feedId: UInt8, on characteristic: CBMutableCharacteristic, to centrals: [CBCentral]) {
        let pieceSize = max(20, (centrals.map(\.maximumUpdateValueLength).min() ?? 20) - 3)
        let pieces = stride(from: 0, to: feed.count, by: pieceSize).map { feed.subdata(in: $0..<Swift.min($0 + pieceSize, feed.count)) }
        guard pieces.count <= 255 else { return }
        for (index, piece) in pieces.enumerated() {
            var data = Data([feedId, UInt8(index), UInt8(pieces.count)])
            data.append(piece)
            pendingNotifications.append((data, characteristic))
        }
        flushNotifications()
    }

    // MARK: - Medications

    /// Re-reads Apple Health, then sends the medications feed (spec/BLE_SPEC.md "Medications").
    func sendMedications(reason: String) {
        guard medicationsCharacteristic != nil, !medicationsSubscribers.isEmpty else { return }
        Task { [weak self] in
            guard let self else { return }
            await medications.refresh()
            guard let characteristic = medicationsCharacteristic, !medicationsSubscribers.isEmpty else { return }
            medicationsFeedId &+= 1
            sendPieces(medications.buildFeed(), feedId: medicationsFeedId, on: characteristic, to: medicationsSubscribers)
            append("→ medications: \(medications.medications.count) (\(reason))")
        }
    }

    private func startCalendarTimer() {
        calendarTimer?.invalidate()
        calendarTimer = Timer.scheduledTimer(withTimeInterval: 15 * 60, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated {
                self?.sendCalendar(reason: "every 15 min")
                self?.sendMedications(reason: "every 15 min")
            }
        }
    }

    // MARK: - Health

    private func receiveHealth(_ data: Data) {
        guard let records = HealthWriter.decode(data), let last = records.last else {
            append("← bad health upload (\(data.count) bytes)")
            return
        }
        let previous = healthTask
        healthTask = Task { [weak self] in
            await previous?.value
            guard let self else { return }
            do {
                try await health.save(records)
                append("← \(records.count) health readings saved")
                guard let ack = healthAckCharacteristic else { return }
                var id = last.id.littleEndian
                pendingNotifications.append((Data(bytes: &id, count: 4), ack))
                flushNotifications()
            } catch {
                // No ack: the watch keeps the readings and sends them again later.
                append("Health save failed: \(error.localizedDescription)")
            }
        }
    }

    // MARK: - Commands

    private func send(command: BleSpec.Opcode, payload: Data = Data()) {
        guard let characteristic = commandCharacteristic else { return }
        var data = Data([command.rawValue])
        data.append(payload)
        pendingNotifications.append((data, characteristic))
        flushNotifications()
    }

    private func flushNotifications() {
        guard !subscribers.isEmpty else {
            pendingNotifications.removeAll()
            return
        }
        while let (data, characteristic) = pendingNotifications.first {
            // nil = every central subscribed to this characteristic.
            // false = transmit queue full; retried in peripheralManagerIsReady.
            guard manager.updateValue(data, for: characteristic, onSubscribedCentrals: nil) else { return }
            pendingNotifications.removeFirst()
        }
    }

    private func handleCommand(_ data: Data) {
        guard let byte = data.first, let opcode = BleSpec.Opcode(rawValue: byte) else {
            append("← unknown command \(data.map { String(format: "%02x", $0) }.joined())")
            return
        }
        switch opcode {
        case .ping:
            append("← PING, replying PONG")
            send(command: .pong)
        case .pong:
            if let sent = pingSentAt {
                lastPingRTT = Date().timeIntervalSince(sent)
                pingSentAt = nil
                append("← PONG in \(Int((lastPingRTT ?? 0) * 1000)) ms")
            } else {
                append("← PONG")
            }
        case .findPhoneStart:
            append("← watch is looking for this iPhone")
            isRingingForWatch = true
            alarm.start()
        case .findPhoneStop:
            append("← watch stopped looking")
            alarm.stop()
            isRingingForWatch = false
        case .findWatchStop:
            append("← watch was found")
            isFindingWatch = false
        case .testNotification:
            append("← test notification requested")
            LocalNotifications.shared.postTest()
        case .calendarRequest:
            sendCalendar(reason: "watch asked")
        case .medsRequest:
            sendMedications(reason: "watch asked")
        default:
            append("← \(opcode) (not handled until later phases)")
        }
    }

    // MARK: - State helpers

    private func markSeen() {
        lastSeen = Date()
    }

    private func updateConnection() {
        let connected = !subscribers.isEmpty
        if connected != isWatchConnected {
            isWatchConnected = connected
            append(connected ? "Watch connected" : "Watch disconnected")
        }
    }

    private func append(_ text: String) {
        log.insert(LogLine(date: Date(), text: text), at: 0)
        if log.count > 100 { log.removeLast(log.count - 100) }
    }
}

// MARK: - CBPeripheralManagerDelegate

extension BridgePeripheral: CBPeripheralManagerDelegate {
    nonisolated func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        let state = peripheral.state
        MainActor.assumeIsolated {
            bluetoothState = state
            append("Bluetooth: \(state.label)")
            if state == .poweredOn {
                addServiceIfNeeded()
            } else {
                serviceAdded = false
                isAdvertising = false
                subscribers.removeAll()
                updateConnection()
            }
        }
    }

    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager, willRestoreState dict: [String: Any]) {
        // iOS relaunched us and kept our old service alive. We don't reuse it: when Bluetooth
        // reports poweredOn, addServiceIfNeeded() clears every service and publishes the current
        // one. The watch gets "services changed", rediscovers and resubscribes on its own.
        MainActor.assumeIsolated {
            append("Restored by iOS in the background")
        }
    }

    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        let message = error?.localizedDescription
        MainActor.assumeIsolated {
            if let message {
                serviceAdded = false
                append("Adding service failed: \(message)")
            } else {
                append("Bridge service ready")
                startAdvertising()
            }
        }
    }

    nonisolated func peripheralManagerDidStartAdvertising(_ peripheral: CBPeripheralManager, error: Error?) {
        let message = error?.localizedDescription
        MainActor.assumeIsolated {
            isAdvertising = message == nil
            append(message.map { "Advertising failed: \($0)" } ?? "Advertising (watch can find this iPhone)")
        }
    }

    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveRead request: CBATTRequest) {
        MainActor.assumeIsolated {
            markSeen()
            let value: Data
            switch request.characteristic.uuid {
            case BleSpec.Bridge.version: value = Data([BleSpec.protocolVersion])
            case BleSpec.Bridge.phoneBattery: value = batteryValue()
            default:
                peripheral.respond(to: request, withResult: .attributeNotFound)
                return
            }
            guard request.offset <= value.count else {
                peripheral.respond(to: request, withResult: .invalidOffset)
                return
            }
            request.value = value.subdata(in: request.offset..<value.count)
            peripheral.respond(to: request, withResult: .success)
            if request.characteristic.uuid == BleSpec.Bridge.version {
                append("Watch read Version (paired, encrypted)")
            }
        }
    }

    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        nonisolated(unsafe) let requests = requests
        MainActor.assumeIsolated {
            markSeen()
            guard let first = requests.first else { return }
            for request in requests where request.characteristic.uuid == BleSpec.Bridge.command {
                if let value = request.value { handleCommand(value) }
            }
            // A long write can arrive in pieces; join them by offset.
            let upload = requests
                .filter { $0.characteristic.uuid == BleSpec.Bridge.healthUpload }
                .sorted { $0.offset < $1.offset }
                .reduce(into: Data()) { data, request in data.append(request.value ?? Data()) }
            // Acknowledge receipt now; the HealthAck notification confirms the save later.
            peripheral.respond(to: first, withResult: .success)
            if !upload.isEmpty { receiveHealth(upload) }
        }
    }

    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral, didSubscribeTo characteristic: CBCharacteristic) {
        MainActor.assumeIsolated {
            markSeen()
            if !subscribers.contains(where: { $0.identifier == central.identifier }) {
                subscribers.append(central)
            }
            if characteristic.uuid == BleSpec.Bridge.calendar {
                calendarSubscribers.removeAll { $0.identifier == central.identifier }
                calendarSubscribers.append(central)
                startCalendarTimer()
                sendCalendar(reason: "watch connected")
            }
            if characteristic.uuid == BleSpec.Bridge.medications {
                medicationsSubscribers.removeAll { $0.identifier == central.identifier }
                medicationsSubscribers.append(central)
                startCalendarTimer()
                sendMedications(reason: "watch connected")
            }
            if characteristic.uuid == BleSpec.Bridge.command {
                append("Watch subscribed (max write \(central.maximumUpdateValueLength) bytes)")
            }
            updateConnection()
        }
    }

    nonisolated func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral, didUnsubscribeFrom characteristic: CBCharacteristic) {
        MainActor.assumeIsolated {
            if characteristic.uuid == BleSpec.Bridge.calendar {
                calendarSubscribers.removeAll { $0.identifier == central.identifier }
                if calendarSubscribers.isEmpty { calendarTimer?.invalidate() }
            }
            if characteristic.uuid == BleSpec.Bridge.medications {
                medicationsSubscribers.removeAll { $0.identifier == central.identifier }
            }
            if characteristic.uuid == BleSpec.Bridge.command {
                subscribers.removeAll { $0.identifier == central.identifier }
                isFindingWatch = false
            }
            updateConnection()
        }
    }

    nonisolated func peripheralManagerIsReady(toUpdateSubscribers peripheral: CBPeripheralManager) {
        MainActor.assumeIsolated {
            flushNotifications()
        }
    }
}

extension CBManagerState {
    var label: String {
        switch self {
        case .poweredOn: "On"
        case .poweredOff: "Off"
        case .unauthorized: "Not allowed"
        case .unsupported: "Unsupported"
        case .resetting: "Resetting"
        case .unknown: "Starting…"
        @unknown default: "Unknown"
        }
    }
}
