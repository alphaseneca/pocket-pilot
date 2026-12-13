package com.pocketpilot.app

import android.app.Activity
import android.os.Bundle

// Invisible: starts or stops a phone recording, then closes. Used by the home
// screen widget and the "Record note" app shortcut; other apps (button mappers,
// automation) can open it too: action com.pocketpilot.app.TOGGLE_RECORDING.
class RecordActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (RecordService.hasMic(this)) {
            RecordService.send(this, RecordService.TOGGLE)
            finish()
        } else {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (RecordService.hasMic(this)) RecordService.send(this, RecordService.START)
        finish()
    }
}
