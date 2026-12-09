package com.ideastick.ideastick

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

// After a phone restart: start listening for the stick again.
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) KeepAliveService.start(context)
    }
}
