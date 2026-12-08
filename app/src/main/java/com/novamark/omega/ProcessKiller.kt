package com.novamark.omega

import android.app.ActivityManager
import android.content.Context

object ProcessKiller {
    fun killBackgroundPackage(context: Context, packageName: String): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.killBackgroundProcesses(packageName)
            true
        } catch (_: Exception) {
            false
        }
    }
}
