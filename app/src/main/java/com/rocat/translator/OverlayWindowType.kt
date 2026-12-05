package com.rocat.translator

import android.os.Build
import android.view.WindowManager

/** TYPE_APPLICATION_OVERLAY is only supported on Android 8.0 and later. */
@Suppress("DEPRECATION")
internal fun overlayWindowType(sdkInt: Int = Build.VERSION.SDK_INT): Int =
    if (sdkInt >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        WindowManager.LayoutParams.TYPE_PHONE
    }
