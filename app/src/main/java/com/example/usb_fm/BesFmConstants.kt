package com.example.usb_fm

object BesFmConstants {
    // USB 식별 정보
    const val VENDOR_ID = 0x04e8
    val PRODUCT_IDS = listOf(0xa054, 0xa059, 0xa05b)
    const val INTERFACE_INDEX = 4 // BES FM 제어 전용 인터페이스

    // USB bmRequestType
    const val REQ_TYPE_READ = 0xC0

    // USB bRequest
    const val REQ_SET = 0xA1   // 161
    const val REQ_GET = 0xA2   // 162
    const val REQ_QUERY = 0xA3 // 163

    object BesCmd {
        // SET Command (wValue)
        const val SET_POWER_STATE = 0
        const val SET_FM_BAND = 1
        const val SET_CHAN_SPACING = 3
        const val SET_MUTE = 4
        const val SET_VOLUME = 5
        const val SET_MONO_MODE = 6
        const val SET_SEEK_START = 7
        const val SET_SEEK_STOP = 8
        const val SET_CHANNEL = 9
        const val SET_RDS = 10
        const val SET_RECORDING_MODE = 14

        // GET Command (wValue)
        const val GET_FM_IC_POWER_ON_STATE = 2
        const val GET_CURRENT_FM_BAND = 3
        const val GET_CURRENT_RSSI = 4
        const val GET_CURRENT_SPACING = 5
        const val GET_MUTE_STATE = 6
        const val GET_FORCED_MONO_STATE = 7
        const val GET_CURRENT_VOLUME = 8
        const val GET_RDS_STATUS = 10
        const val GET_CURRENT_CHANNEL = 13
        const val GET_FM_RECORDING_MODE_STATUS = 17
    }

    // Settings Values (wIndex)
    const val VAL_POWER_OFF = 0
    const val VAL_POWER_ON = 1

    const val VAL_BAND_87_108 = 0
    const val VAL_BAND_76_107 = 1
    const val VAL_BAND_76_91 = 2
    const val VAL_BAND_64_76 = 3

    const val VAL_SPACING_200 = 0
    const val VAL_SPACING_100 = 1
    const val VAL_SPACING_50 = 2

    const val VAL_SEEK_UP = 1
    const val VAL_SEEK_DOWN = 2
}
