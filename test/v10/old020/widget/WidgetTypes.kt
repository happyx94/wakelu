// Wakelu 1.0 lane U: lines 10-20 (WidgetKind + WidgetOptions) VERBATIM from old020 app/src/main/java/com/lulabs/wakelu/widget/Widgets.kt (sha256 9009b1334579c1f7); the Android-only objects below them (WidgetUpdater / WidgetRenderer / WidgetPin) are left out. Test-only.
package com.lulabs.wakelu.v10.old020.widget

enum class WidgetKind { ALARMS, NEXT, CLOCK }

data class WidgetOptions(
    /** Background transparency 0..100 (0 = opaque card, 100 = no card, text gets a soft shadow). */
    val transparency: Int = 0,
    /** 0 = auto (follows dark mode), 1 = light, 2 = dark, 3 = wallpaper colors (dynamic system_accent*). */
    val colorMode: Int = 0,
    /** Alarms widget: list every alarm, off ones dimmed below the ones that are on (true, default since W2 / R2-M2),
     *  or only those that are on (false; an alarm switched off from the widget still keeps its row until midnight). */
    val showAll: Boolean = true,
)
