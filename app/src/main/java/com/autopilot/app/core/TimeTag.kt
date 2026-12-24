package com.autopilot.app.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TimeTag {
    fun full(ms: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(ms))

    fun clock(ms: Long): String =
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))
}
