package com.pocketpilot.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.pocketpilot.app.core.Engine

// Home screen button: tap to start recording a note, tap again to save it.
class RecordWidget : AppWidgetProvider() {
    companion object {
        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, RecordWidget::class.java))
            if (ids.isNotEmpty()) mgr.updateAppWidget(ids, views(ctx))
        }

        private fun views(ctx: Context): RemoteViews {
            val rec = Engine.peek()?.phoneRecorder
            val on = rec?.recording == true
            val v = RemoteViews(ctx.packageName, R.layout.widget_record)
            v.setInt(R.id.widget_root, "setBackgroundResource", if (on) R.drawable.widget_bg_recording else R.drawable.widget_bg)
            v.setImageViewResource(R.id.widget_icon, if (on) R.drawable.ic_stop else R.drawable.ic_mic)
            v.setTextViewText(R.id.widget_label, if (on) "Tap to save" else "Record")
            if (on) {
                v.setChronometer(R.id.widget_time, SystemClock.elapsedRealtime() - (System.currentTimeMillis() - rec!!.startedAt), null, true)
                v.setViewVisibility(R.id.widget_time, View.VISIBLE)
            } else {
                v.setChronometer(R.id.widget_time, SystemClock.elapsedRealtime(), null, false)
                v.setViewVisibility(R.id.widget_time, View.GONE)
            }
            val tap = PendingIntent.getActivity(
                ctx, 0,
                Intent(ctx, RecordActivity::class.java).setAction("com.pocketpilot.app.TOGGLE_RECORDING")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            v.setOnClickPendingIntent(R.id.widget_root, tap)
            return v
        }
    }

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        mgr.updateAppWidget(ids, views(ctx))
    }
}
