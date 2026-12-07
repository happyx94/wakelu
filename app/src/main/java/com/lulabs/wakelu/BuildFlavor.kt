package com.lulabs.wakelu

import android.content.Context

/*
 * Wakelu 1.0 lane P: which flavor this APK is (tools/build_apk.sh, DB_FLAVOR=household|play).
 * A source constant, not a resource: a new resource type (e.g. bool) would renumber every resource id (raw 0x7f09 ->
 * 0x7f0a), and the backup alarm channel created by 0.x stores its sound as android.resource://<pkg>/<numeric raw id>
 * (alarm/Notifs.kt backupToneUri), which Android never lets the app change - an update would break that sound.
 * The household build keeps LINK = true. tools/play_flavor.py rewrites exactly the LINK line to false in the Play
 * stage, which also has no Link components, no network permission, no Link credentials and no Link network code.
 * 1.1 lane PL: BATTERY_REQUEST, the same kind of source constant. Household = true (the manifest declares
 * REQUEST_IGNORE_BATTERY_OPTIMIZATIONS); tools/play_flavor.py rewrites exactly that line to false in the Play stage,
 * whose manifest no longer declares the permission (Google Play restricts it to a few use cases; an alarm app uses
 * exact alarms instead).
 */
object BuildFlavor {
    private const val LINK = true
    private const val BATTERY_REQUEST = true

    /** true = Wakelu Link is part of this build (household); false = the Play build (Link UI and hooks stay off). */
    @Suppress("UNUSED_PARAMETER")
    fun link(ctx: Context): Boolean = LINK

    /** 1.1 lane PL: true = this build declares REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, so Alarm check may fire
     *  Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS (the one-tap system dialog; household). false = the Play
     *  build: no such permission, so that intent is never fired; Alarm check opens the permission-free
     *  battery-optimization list (Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) or the app's details page. */
    fun batteryRequest(): Boolean = BATTERY_REQUEST
}
