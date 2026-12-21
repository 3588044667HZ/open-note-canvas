package com.opennote.canvas.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.ViewParent
import android.view.Window
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

// ---------- system bars / fullscreen window helpers (shared by PDF Reader and previews) ----------

internal fun Context.findActivity(): Activity? {
    var current: Context? = this
    var guard = 0
    while (current is ContextWrapper && guard < 32) {
        if (current is Activity) return current
        current = current.baseContext
        guard++
    }
    return current as? Activity
}

/** Compose Dialog hosts its content in a DialogLayout implementing DialogWindowProvider. */
internal fun findDialogWindow(view: View): Window? {
    var parent: ViewParent? = view.parent
    var guard = 0
    while (parent != null && guard < 64) {
        if (parent is DialogWindowProvider) return parent.window
        parent = parent.parent
        guard++
    }
    return null
}

/**
 * Fullscreen overlays live in a Compose Dialog window (the focused window while shown), so
 * immersive mode is applied to that window first and also to the Activity window so bars are
 * reliably restored once the Dialog is dismissed.
 */
internal fun collectSystemBarControllers(
    view: View,
    activity: Activity?,
): List<WindowInsetsControllerCompat> {
    val controllers = ArrayList<WindowInsetsControllerCompat>(2)
    val dialogWindow = findDialogWindow(view)
    if (dialogWindow != null) {
        controllers += WindowCompat.getInsetsController(dialogWindow, dialogWindow.decorView)
    } else {
        viewWindowInsetsController(view)?.let { controllers += it }
    }
    activity?.window?.let { window ->
        controllers += WindowCompat.getInsetsController(window, window.decorView)
    }
    return controllers
}

@Suppress("DEPRECATION")
private fun viewWindowInsetsController(view: View): WindowInsetsControllerCompat? =
    ViewCompat.getWindowInsetsController(view)

internal fun applySystemBars(
    controllers: List<WindowInsetsControllerCompat>,
    fullscreen: Boolean,
) {
    for (controller in controllers) {
        runCatching {
            if (fullscreen) {
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

internal fun restoreSystemBars(controllers: List<WindowInsetsControllerCompat>) {
    for (controller in controllers) {
        runCatching { controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

internal fun restoreActivitySystemBars(activity: Activity?) {
    val window = activity?.window ?: return
    runCatching {
        WindowCompat.getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
    }
}
