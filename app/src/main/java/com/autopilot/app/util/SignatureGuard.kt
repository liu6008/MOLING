package com.autopilot.app.util

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.autopilot.app.BuildConfig
import java.security.MessageDigest

object SignatureGuard {
    private const val EXPECTED_SHA256 =
        "029dfa9c0ae4eee698618ea86fe64a00bd9ad0cefd7600a590844ec50ec71ca6"

    fun isTrusted(ctx: Context): Boolean {
        if (BuildConfig.DEBUG) return true
        try {
            if ((ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) return false
            val pm = ctx.packageManager
            val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                info.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures
            }
            if (signers.isNullOrEmpty()) return false
            val md = MessageDigest.getInstance("SHA-256")
            return signers.any { sig ->
                md.reset()
                val hex = md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
                hex.equals(EXPECTED_SHA256, ignoreCase = true)
            }
        } catch (_: Throwable) {
            return false
        }
    }
}
