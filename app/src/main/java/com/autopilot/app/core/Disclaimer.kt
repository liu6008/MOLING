package com.autopilot.app.core

import android.content.Context

object Disclaimer {
    private const val PREFS = "autopilot_store"
    private const val KEY = "disclaimer_agreed_v1"

    fun isAccepted(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun accept(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, true).apply()
    }
}
