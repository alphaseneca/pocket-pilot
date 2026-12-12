// The app's settings store (AI keys, Notion connection, paired stick...).
package com.pocketpilot.app.core

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    fun open(ctx: Context): SharedPreferences = ctx.getSharedPreferences("pocket_pilot", Context.MODE_PRIVATE)
}
