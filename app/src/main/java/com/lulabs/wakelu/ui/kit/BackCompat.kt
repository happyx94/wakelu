package com.lulabs.wakelu.ui.kit

import android.app.Activity
import android.os.Build
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

/*
 * Back handling that works with android:enableOnBackInvokedCallback="true" (set in the manifest): on API 33+
 * Activity.onBackPressed is NOT called, so a screen that wants to intercept Back (selection mode, unsaved changes)
 * must register an OnBackInvokedCallback; on API 31/32 onBackPressed is still the path.
 *
 * Usage:
 *   private val back = BackCompat(this) { exitSelection() }
 *   back.enabled = true / false            // while you want to intercept Back
 *   @Deprecated(...) override fun onBackPressed() { if (!back.handleLegacy()) super.onBackPressed() }
 */
class BackCompat(private val act: Activity, private val handler: () -> Unit) {
    private var cb: Any? = null

    var enabled: Boolean = false
        set(v) {
            if (field == v) return
            field = v
            if (Build.VERSION.SDK_INT >= 33) {
                if (v) {
                    val c = OnBackInvokedCallback { handler() }
                    act.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, c)
                    cb = c
                } else {
                    (cb as? OnBackInvokedCallback)?.let { act.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
                    cb = null
                }
            }
        }

    /** Call from onBackPressed (API 31/32 path). true = handled. */
    fun handleLegacy(): Boolean {
        if (enabled) { handler(); return true }
        return false
    }
}
