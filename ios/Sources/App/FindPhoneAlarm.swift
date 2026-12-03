import AVFoundation
import Foundation
import UserNotifications

/// "Find my phone": a loud repeating beep that plays even with the silent switch on,
/// plus a notification in case audio can't start (e.g. iOS refuses it in the background).
@MainActor
final class FindPhoneAlarm {
    private var player: AVAudioPlayer?
    private var autoStop: Task<Void, Never>?
    private(set) var isRinging = false

    private static let notificationId = "find-phone"
    private static let maxDuration: Duration = .seconds(60)

    func start() {
        guard !isRinging else { return }
        isRinging = true

        do {
            let session = AVAudioSession.sharedInstance()
            // .playback ignores the silent switch. iOS only lets an app *start* audio from the
            // background if it mixes with other audio, so mix (and duck whatever is playing).
            try session.setCategory(.playback, mode: .default, options: [.mixWithOthers, .duckOthers])
            try session.setActive(true)
            let player = try AVAudioPlayer(data: Self.beepWav(seconds: 1))
            player.numberOfLoops = -1
            player.volume = 1.0
            player.play()
            self.player = player
        } catch {
            NSLog("FindPhoneAlarm: audio failed: \(error)")
        }

        let content = UNMutableNotificationContent()
        content.title = "Your watch is looking for this iPhone"
        content.body = "Open Watch Bridge to stop the sound."
        // Fallback if audio can't start: a 30 s beep as the notification sound
        // (notification sounds follow the silent switch).
        content.sound = Self.notificationSound()
        UNUserNotificationCenter.current().add(
            UNNotificationRequest(identifier: Self.notificationId, content: content, trigger: nil)
        )

        autoStop = Task { [weak self] in
            try? await Task.sleep(for: Self.maxDuration)
            guard !Task.isCancelled else { return }
            self?.stop()
        }
    }

    func stop() {
        guard isRinging else { return }
        isRinging = false
        autoStop?.cancel()
        autoStop = nil
        player?.stop()
        player = nil
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.notificationId])
    }

    /// Writes the beep to Library/Sounds once (where iOS looks for custom notification sounds).
    private static func notificationSound() -> UNNotificationSound {
        let name = "find-phone.wav"
        let fm = FileManager.default
        if let library = fm.urls(for: .libraryDirectory, in: .userDomainMask).first {
            let dir = library.appendingPathComponent("Sounds", isDirectory: true)
            let file = dir.appendingPathComponent(name)
            if !fm.fileExists(atPath: file.path) {
                try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
                try? beepWav(seconds: 29).write(to: file)
            }
            if fm.fileExists(atPath: file.path) {
                return UNNotificationSound(named: UNNotificationSoundName(name))
            }
        }
        return .default
    }

    /// [seconds] of audio; each second has three short 2.2 kHz beeps. 16-bit mono WAV, built in memory.
    private static func beepWav(seconds: Int) -> Data {
        let sampleRate = 22_050
        let samples = sampleRate * seconds
        var pcm = [Int16](repeating: 0, count: samples)
        for beep in 0..<(3 * seconds) {
            let start = (beep / 3) * sampleRate + (beep % 3) * sampleRate / 6
            let length = sampleRate / 10
            for i in 0..<length {
                let t = Double(i) / Double(sampleRate)
                let envelope = min(1.0, Double(i) / 200.0, Double(length - i) / 200.0)
                pcm[start + i] = Int16(sin(2 * .pi * 2_200 * t) * envelope * Double(Int16.max) * 0.9)
            }
        }

        var data = Data()
        func append<T: FixedWidthInteger>(_ value: T) { withUnsafeBytes(of: value.littleEndian) { data.append(contentsOf: $0) } }
        let byteCount = samples * 2
        data.append(contentsOf: Array("RIFF".utf8)); append(UInt32(36 + byteCount))
        data.append(contentsOf: Array("WAVE".utf8))
        data.append(contentsOf: Array("fmt ".utf8)); append(UInt32(16)); append(UInt16(1)); append(UInt16(1))
        append(UInt32(sampleRate)); append(UInt32(sampleRate * 2)); append(UInt16(2)); append(UInt16(16))
        data.append(contentsOf: Array("data".utf8)); append(UInt32(byteCount))
        pcm.forEach { append($0) }
        return data
    }
}
