package com.pocketpilot.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.pocketpilot.app.core.Engine

// Keeps the microphone allowed while a phone recording runs (also with the
// screen off or the app closed), with Stop and Discard in its notification.
class RecordService : Service() {
    companion object {
        const val START = "start"
        const val STOP = "stop"
        const val DISCARD = "discard"
        const val TOGGLE = "toggle"

        fun hasMic(ctx: Context) = ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        fun send(ctx: Context, action: String) {
            val i = Intent(ctx, RecordService::class.java).setAction(action)
            if (Build.VERSION.SDK_INT >= 26 && (action == START || action == TOGGLE)) ctx.startForegroundService(i) else ctx.startService(i)
        }

        private fun pending(ctx: Context, action: String, code: Int) = PendingIntent.getService(
            ctx, code, Intent(ctx, RecordService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = Engine.get(this)
        var action = intent?.action ?: STOP
        if (action == TOGGLE) action = if (engine.phoneRecorder.recording) STOP else START
        when (action) {
            START -> {
                if (!foreground()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val err = engine.startPhoneRecording { send(this, STOP) }
                if (err != null) {
                    stopForegroundCompat()
                    stopSelf()
                }
            }
            else -> {
                engine.stopPhoneRecording(discard = action == DISCARD)
                stopForegroundCompat()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun foreground(): Boolean {
        if (!hasMic(this)) return false
        val channelId = "recording"
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(channelId, "Recording", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId) else @Suppress("DEPRECATION") Notification.Builder(this)
        val n = b.setContentTitle("Recording a note")
            .setSmallIcon(R.drawable.ic_mic)
            .setContentIntent(open)
            .setOngoing(true)
            .setUsesChronometer(true)
            .setWhen(System.currentTimeMillis())
            .addAction(Notification.Action.Builder(null, "Save", pending(this, STOP, 1)).build())
            .addAction(Notification.Action.Builder(null, "Discard", pending(this, DISCARD, 2)).build())
            .build()
        return try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(2, n)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
    }
}
