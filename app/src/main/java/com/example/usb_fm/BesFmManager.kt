package com.example.usb_fm

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import com.example.usb_fm.BesFmConstants.BesCmd
import com.example.usb_fm.BesFmConstants.INTERFACE_INDEX
import com.example.usb_fm.BesFmConstants.PRODUCT_IDS
import com.example.usb_fm.BesFmConstants.REQ_GET
import com.example.usb_fm.BesFmConstants.REQ_QUERY
import com.example.usb_fm.BesFmConstants.REQ_SET
import com.example.usb_fm.BesFmConstants.REQ_TYPE_READ
import com.example.usb_fm.BesFmConstants.VENDOR_ID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class BesFmManager(private val context: Context) {
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager
    private var connection: UsbDeviceConnection? = null
    private var usbDevice: UsbDevice? = null
    private val usbMutex = Mutex()

    companion object {
        const val ACTION_USB_PERMISSION = "com.example.usb_fm.USB_PERMISSION"
        private const val TIMEOUT = 1000
    }

    fun findDevice(): UsbDevice? {
        return usbManager.deviceList.values.find { device ->
            device.vendorId == VENDOR_ID && PRODUCT_IDS.contains(device.productId)
        }.also { usbDevice = it }
    }

    fun hasPermission(device: UsbDevice): Boolean = usbManager.hasPermission(device)

    fun requestPermission(device: UsbDevice) {
        val intent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(context.packageName)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val permissionIntent = PendingIntent.getBroadcast(context, 0, intent, flags)
        usbManager.requestPermission(device, permissionIntent)
    }

    suspend fun openDevice(device: UsbDevice): Boolean = usbMutex.withLock {
        withContext(Dispatchers.IO) {
            closeDeviceInternal()
            if (device.interfaceCount <= INTERFACE_INDEX) return@withContext false
            val iface = device.getInterface(INTERFACE_INDEX)
            val conn = usbManager.openDevice(device) ?: return@withContext false

            if (conn.claimInterface(iface, true)) {
                connection = conn
                usbDevice = device
                true
            } else {
                conn.close()
                false
            }
        }
    }

    suspend fun closeDevice() = usbMutex.withLock {
        withContext(Dispatchers.IO) {
            closeDeviceInternal()
        }
    }

    private fun closeDeviceInternal() {
        connection?.let { conn ->
            runCatching {
                val iface = usbDevice
                    ?.takeIf { it.interfaceCount > INTERFACE_INDEX }
                    ?.getInterface(INTERFACE_INDEX)
                if (iface != null) conn.releaseInterface(iface)
                conn.close()
            }
        }
        connection = null
        usbDevice = null
    }

    suspend fun set(cmd: Int, value: Int): Boolean = usbMutex.withLock {
        withContext(Dispatchers.IO) {
            val conn = connection ?: return@withContext false
            val buf = ByteArray(1)
            val transferred = conn.controlTransfer(
                REQ_TYPE_READ,
                REQ_SET,
                cmd,
                value,
                buf,
                1,
                TIMEOUT
            )
            transferred == 1 && (buf[0].toInt() and 0xFF) == 0
        }
    }

    suspend fun get(cmd: Int): Int? = usbMutex.withLock {
        withContext(Dispatchers.IO) {
            val conn = connection ?: return@withContext null
            val buf = ByteArray(2)
            val transferred = conn.controlTransfer(
                REQ_TYPE_READ,
                REQ_GET,
                cmd,
                0,
                buf,
                2,
                TIMEOUT
            )
            if (transferred == 2) {
                ((buf[1].toInt() and 0xFF) shl 8) or (buf[0].toInt() and 0xFF)
            } else {
                null
            }
        }
    }

    suspend fun query(): ByteArray? = usbMutex.withLock {
        withContext(Dispatchers.IO) {
            val conn = connection ?: return@withContext null
            val buf = ByteArray(12)
            val transferred = conn.controlTransfer(
                REQ_TYPE_READ,
                REQ_QUERY,
                0,
                0,
                buf,
                12,
                TIMEOUT
            )
            if (transferred == 12) buf else null
        }
    }

    suspend fun setChannel(freqMHz: Double): Boolean {
        val freqValue = Math.round(freqMHz * 100.0).toInt()
        return set(BesCmd.SET_CHANNEL, freqValue)
    }

    suspend fun setChannelSpacing(spacingMhz: Double): Boolean {
        val code = when {
            spacingMhz <= 0.05 -> BesFmConstants.VAL_SPACING_50
            spacingMhz <= 0.1 -> BesFmConstants.VAL_SPACING_100
            else -> BesFmConstants.VAL_SPACING_200
        }
        return set(BesCmd.SET_CHAN_SPACING, code)
    }

    suspend fun getRssi(): Int? = get(BesCmd.GET_CURRENT_RSSI)

    suspend fun setRecordingMode(on: Boolean): Boolean =
        set(BesCmd.SET_RECORDING_MODE, if (on) 1 else 0)

    suspend fun isRecordingMode(): Boolean =
        get(BesCmd.GET_FM_RECORDING_MODE_STATUS) == 1

    suspend fun getCurrentChannel(): Double? =
        get(BesCmd.GET_CURRENT_CHANNEL)?.let { it / 100.0 }

    suspend fun isPowerOn(): Boolean =
        get(BesCmd.GET_FM_IC_POWER_ON_STATE) == 1 ||
            get(BesCmd.GET_FM_RECORDING_MODE_STATUS) == 1

    /** 일반 이어폰 직결 모드 -> USB PCM(스피커/녹음) 모드 전환 */
    suspend fun switchToUsbPcmMode(freqMhz: Double, volume: Int, muted: Boolean): Boolean {
        val spacing = get(BesCmd.GET_CURRENT_SPACING) ?: BesFmConstants.VAL_SPACING_100
        set(BesCmd.SET_VOLUME, 0)
        set(BesCmd.SET_MUTE, 1)
        set(BesCmd.SET_POWER_STATE, 0)
        delay(50)
        set(BesCmd.SET_RECORDING_MODE, 0)
        delay(50)

        if (!set(BesCmd.SET_RECORDING_MODE, 1)) {
            if (!isRecordingMode()) return false
        }
        delay(50)
        if (!isRecordingMode()) return false

        reapplyTunerConfig(freqMhz, volume, spacing, muted)
        return true
    }

    /** USB PCM 모드 -> 일반 이어폰 직결 모드 복귀 */
    suspend fun switchToNormalMode(freqMhz: Double, volume: Int, muted: Boolean): Boolean {
        val spacing = get(BesCmd.GET_CURRENT_SPACING) ?: BesFmConstants.VAL_SPACING_100
        set(BesCmd.SET_MUTE, 1)
        set(BesCmd.SET_RECORDING_MODE, 0)
        delay(50)

        if (!set(BesCmd.SET_POWER_STATE, 1)) {
            if (get(BesCmd.GET_FM_IC_POWER_ON_STATE) != 1) return false
        }
        delay(50)

        reapplyTunerConfig(freqMhz, volume, spacing, muted)
        return true
    }

    /** 일반/녹음 모드 모두 확실히 전원 차단 */
    suspend fun powerOffAll() {
        set(BesCmd.SET_MUTE, 1)
        set(BesCmd.SET_POWER_STATE, 0)
        delay(50)
        set(BesCmd.SET_RECORDING_MODE, 0)
        delay(50)
    }

    private suspend fun reapplyTunerConfig(
        freqMhz: Double,
        volume: Int,
        spacingCode: Int,
        muted: Boolean
    ) {
        set(BesCmd.SET_FM_BAND, BesFmConstants.VAL_BAND_87_108)
        delay(15)
        set(BesCmd.SET_CHAN_SPACING, spacingCode)
        delay(15)
        set(BesCmd.SET_MUTE, 1)
        delay(15)
        setChannel(freqMhz)
        delay(200)
        set(BesCmd.SET_VOLUME, volume)
        delay(15)
        set(BesCmd.SET_MUTE, if (muted) 1 else 0)
    }
}
