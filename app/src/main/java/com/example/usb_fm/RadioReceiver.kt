package com.example.usb_fm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class RadioReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context ?: return
        val act = intent?.action ?: return
        if (act == "ACTION_PLAY" || act == "ACTION_PAUSE" || act == "ACTION_CLOSE") {
            val serviceIntent = Intent(ctx, RadioService::class.java).apply {
                putExtra("ACTION", act)
            }
            ContextCompat.startForegroundService(ctx, serviceIntent)
        }
    }
}