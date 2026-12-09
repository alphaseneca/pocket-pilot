package com.ideastick.idea_stick

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

// After a phone restart: starting the app process runs IdeaStickApplication,
// which reconnects to the stick.
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            (context.applicationContext as IdeaStickApplication).startKeepAlive()
        }
    }
}
