package com.quantisheet.quanticast.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.staticCompositionLocalOf

/** True on a wide landscape screen (a TV, a tablet or phone on its side): tabs go to the top and Record uses two columns. */
val LocalWide = staticCompositionLocalOf { false }

/** False on a TV or anything driven by a remote or mouse, where "tap" and "swipe" make no sense. */
val LocalTouch = staticCompositionLocalOf { true }

fun hasTouch(c: Context): Boolean {
    val tv = (c.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    return !tv && c.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
}
