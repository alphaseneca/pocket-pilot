// The app's settings store (AI keys, Notion connection, paired stick...).
package com.pocketpilot.app.core

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private const val NAME = "pocket_pilot"

    // Name used before the app was renamed; its settings are moved over once.
    private const val LEGACY_NAME = "idea_stick"

    @Synchronized
    fun open(ctx: Context): SharedPreferences {
        val prefs = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        val old = ctx.getSharedPreferences(LEGACY_NAME, Context.MODE_PRIVATE)
        if (old.all.isNotEmpty() && prefs.all.isEmpty()) {
            val e = prefs.edit()
            for ((k, v) in old.all) {
                when (v) {
                    is String -> e.putString(k, v)
                    is Boolean -> e.putBoolean(k, v)
                    is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v)
                    is Float -> e.putFloat(k, v)
                    is Set<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
                }
            }
            if (e.commit()) ctx.deleteSharedPreferences(LEGACY_NAME)
        }
        return prefs
    }
}
