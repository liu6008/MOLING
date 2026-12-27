package com.autopilot.app.core

import android.content.Context

object Disclaimer {
    private const val PREFS = "autopilot_store"
    // v3：2026-12-27 增加微软 Edge 语音合成特别声明，老用户需重新阅读并同意一次。
    private const val KEY = "disclaimer_agreed_v3"

    fun isAccepted(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun accept(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, true).apply()
    }
}
