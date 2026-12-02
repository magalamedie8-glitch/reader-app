package com.reader.reader

import android.content.Context
import android.provider.Settings

/** Is Reader switched on in Android's Accessibility settings? */
object Access {
    fun enabled(ctx: Context): Boolean {
        if (ReaderAccessibilityService.instance != null) return true
        val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val full = "${ctx.packageName}/${ReaderAccessibilityService::class.java.name}"
        val short = "${ctx.packageName}/.ReaderAccessibilityService"
        return list.split(':').any { it.equals(full, true) || it.equals(short, true) }
    }
}
