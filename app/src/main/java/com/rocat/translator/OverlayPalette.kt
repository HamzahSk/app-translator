package com.rocat.translator

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import androidx.appcompat.app.AppCompatDelegate

internal fun overlayDark(context: Context): Boolean = when (ConfigManager(context).appTheme) {
    AppCompatDelegate.MODE_NIGHT_YES -> true
    AppCompatDelegate.MODE_NIGHT_NO -> false
    else -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
}

internal fun overlaySurface(context: Context): Int = Color.parseColor(if (overlayDark(context)) "#162233" else "#F4F8F4")
internal fun overlayInk(context: Context): Int = Color.parseColor(if (overlayDark(context)) "#E6EEF8" else "#1B2B20")
internal fun overlayAccent(context: Context): Int = Color.parseColor(if (overlayDark(context)) "#64B5F6" else "#4A7C59")
