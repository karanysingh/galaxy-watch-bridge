@preconcurrency import CoreBluetooth

/// Mirrors spec/BLE_SPEC.md. Change the spec first, then this file and the watch's BleSpec.kt.
enum BleSpec {
    static let protocolVersion: UInt8 = 1

    enum Bridge {
        static let service = CBUUID(string: "B0AA6259-9F6D-40BC-A294-207643FA4310")
        static let version = CBUUID(string: "2829D19F-580B-49E2-884F-068719DCDDD7")
        static let command = CBUUID(string: "A5FC6324-EECE-4D17-B131-AE7C366CC1CA")
        static let healthUpload = CBUUID(string: "6EF2B502-99F3-45D8-9052-B98C6BA8C655")
        static let healthAck = CBUUID(string: "D06682AA-7CE9-4C14-B5A2-0151E5669DE8")
        static let phoneBattery = CBUUID(string: "B706A6AD-C24E-4EB5-8B24-24995FE86836")
        static let calendar = CBUUID(string: "3967B8B8-999B-433D-A9E0-1F898302592E")
        static let medications = CBUUID(string: "B671DEA3-C75A-49C7-99E7-14535654AA81")
    }

    enum Opcode: UInt8 {
        case ping = 0x01
        case pong = 0x02
        case findPhoneStart = 0x10
        case findPhoneStop = 0x11
        case findWatchStart = 0x20
        case findWatchStop = 0x21
        case testNotification = 0x30
        case calendarRequest = 0x40
        case medsRequest = 0x41
    }
}
