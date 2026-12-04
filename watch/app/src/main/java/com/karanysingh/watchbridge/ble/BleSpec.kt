package com.karanysingh.watchbridge.ble

import java.util.UUID

/** Mirrors spec/BLE_SPEC.md. Change the spec first, then this file and ios/Sources/BLE/BleSpec.swift. */
object BleSpec {
    const val PROTOCOL_VERSION: Int = 1

    object Bridge {
        val SERVICE: UUID = UUID.fromString("B0AA6259-9F6D-40BC-A294-207643FA4310")
        val VERSION: UUID = UUID.fromString("2829D19F-580B-49E2-884F-068719DCDDD7")
        val COMMAND: UUID = UUID.fromString("A5FC6324-EECE-4D17-B131-AE7C366CC1CA")
        val HEALTH_UPLOAD: UUID = UUID.fromString("6EF2B502-99F3-45D8-9052-B98C6BA8C655")
        val HEALTH_ACK: UUID = UUID.fromString("D06682AA-7CE9-4C14-B5A2-0151E5669DE8")
        val PHONE_BATTERY: UUID = UUID.fromString("B706A6AD-C24E-4EB5-8B24-24995FE86836")
        val CALENDAR: UUID = UUID.fromString("3967B8B8-999B-433D-A9E0-1F898302592E")
        val MEDICATIONS: UUID = UUID.fromString("B671DEA3-C75A-49C7-99E7-14535654AA81")
    }

    object Opcode {
        const val PING: Byte = 0x01
        const val PONG: Byte = 0x02
        const val FIND_PHONE_START: Byte = 0x10
        const val FIND_PHONE_STOP: Byte = 0x11
        const val FIND_WATCH_START: Byte = 0x20
        const val FIND_WATCH_STOP: Byte = 0x21
        const val TEST_NOTIFICATION: Byte = 0x30
        const val CALENDAR_REQUEST: Byte = 0x40
        const val MEDS_REQUEST: Byte = 0x41
    }

    object Ancs {
        val SERVICE: UUID = UUID.fromString("7905F431-B5CE-4E99-A40F-4B1E122D00D0")
        val NOTIFICATION_SOURCE: UUID = UUID.fromString("9FBF120D-6301-42D9-8C58-25E699A21DBD")
        val CONTROL_POINT: UUID = UUID.fromString("69D1D8F3-45E1-49A8-9821-9BBDFDAAD9D9")
        val DATA_SOURCE: UUID = UUID.fromString("22EAC6E9-24D6-4BB5-BE44-B36ACE7C7BFB")
    }

    object Ams {
        val SERVICE: UUID = UUID.fromString("89D3502B-0F36-433A-8EF4-C502AD55F8DC")
        val REMOTE_COMMAND: UUID = UUID.fromString("9B3C81D8-57B1-4A8A-B8DF-0E56F7CA51C2")
        val ENTITY_UPDATE: UUID = UUID.fromString("2F7CABCE-808D-411F-9A0C-BB92BA96C102")
        val ENTITY_ATTRIBUTE: UUID = UUID.fromString("C6B2F38C-23AB-46D8-A6AB-A3A870BBD5D7")
    }

    object Cts {
        val SERVICE: UUID = UUID.fromString("00001805-0000-1000-8000-00805F9B34FB")
        val CURRENT_TIME: UUID = UUID.fromString("00002A2B-0000-1000-8000-00805F9B34FB")
    }

    /** Standard Client Characteristic Configuration Descriptor, used to subscribe to notifications. */
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
}
