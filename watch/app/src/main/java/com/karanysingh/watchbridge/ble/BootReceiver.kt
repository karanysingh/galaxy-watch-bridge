package com.karanysingh.watchbridge.ble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts the bridge after the watch reboots, if an iPhone was paired before. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val paired = context.getSharedPreferences("bridge", Context.MODE_PRIVATE).contains("iphone_address")
        if (paired) BridgeService.start(context)
    }
}
