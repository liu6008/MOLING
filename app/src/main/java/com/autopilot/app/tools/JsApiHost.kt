package com.autopilot.app.tools

interface JsApiHost {
    fun log(msg: String)
    fun shell(cmd: String): String
    fun httpGet(url: String): String
    fun toast(msg: String)
    fun sleep(ms: Double)
}
