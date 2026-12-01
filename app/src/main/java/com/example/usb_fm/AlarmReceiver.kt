package com.example.usb_fm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.content.ContextCompat

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.getStringExtra("ACTION") ?: "START"

        if (action == "STOP") {
            val stopIntent = Intent(context, RadioService::class.java).apply {
                putExtra("ACTION", "STOP")
            }
            ContextCompat.startForegroundService(context, stopIntent)
            return
        }

        val frequency = intent.getDoubleExtra("frequency", 89.1)
        val volume = intent.getIntExtra("volume", 10)

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "USB_FM:AlarmWakeLock")
        wakeLock.acquire(10 * 60 * 1000L)

        val serviceIntent = Intent(context, RadioService::class.java).apply {
            putExtra("ACTION", "ALARM")
            putExtra("FREQUENCY", frequency)
            putExtra("VOLUME", volume)
        }
        ContextCompat.startForegroundService(context, serviceIntent)
    }
}