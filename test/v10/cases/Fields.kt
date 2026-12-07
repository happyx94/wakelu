package com.lulabs.wakelu.test.v10

import com.lulabs.wakelu.v10.old011.engine.Alarm as A11
import com.lulabs.wakelu.v10.old011.engine.AlarmGroup as G11
import com.lulabs.wakelu.v10.old011.engine.AlarmState as S11
import com.lulabs.wakelu.v10.old011.engine.Ring as R11
import com.lulabs.wakelu.v10.old011.data.ActiveRing as Act11
import com.lulabs.wakelu.v10.old011.data.AppSettings as Set11
import com.lulabs.wakelu.v10.old011.data.StoreData as D11
import com.lulabs.wakelu.v10.old020.engine.Alarm as A20
import com.lulabs.wakelu.v10.old020.engine.AlarmGroup as G20
import com.lulabs.wakelu.v10.old020.engine.AlarmState as S20
import com.lulabs.wakelu.v10.old020.engine.Ring as R20
import com.lulabs.wakelu.v10.old020.data.ActiveRing as Act20
import com.lulabs.wakelu.v10.old020.data.AppSettings as Set20
import com.lulabs.wakelu.v10.old020.data.StoreData as D20
import com.lulabs.wakelu.v10.old020.daysoff.DaysOffCalendar as Cal20
import com.lulabs.wakelu.engine.Alarm
import com.lulabs.wakelu.engine.AlarmGroup
import com.lulabs.wakelu.engine.AlarmState
import com.lulabs.wakelu.engine.Ring
import com.lulabs.wakelu.data.ActiveRing
import com.lulabs.wakelu.data.AppSettings
import com.lulabs.wakelu.data.StoreData
import com.lulabs.wakelu.daysoff.DaysOffCalendar

/* Wakelu 1.0 lane U: every persisted field by NAME, per version, as comparable values (dates as ISO text, series
 * as "interval/count[/style]", enums by name). A field added later is listed only by the versions that have it; the
 * upgrade checks compare the shared names and check the added ones against their documented migration values. */

typealias FL = List<Pair<String, Any?>>

fun FL.vs(other: FL): List<Triple<String, Any?, Any?>> {
    val m = other.toMap()
    return map { (k, v) -> Triple(k, v, m[k]) } + other.filter { (k, _) -> none { it.first == k } }.map { Triple(it.first, null, it.second) }
}

// ---------------------------------------------------------------- 0.1.1 fields (22 alarm, 5 group, 6 state)

fun f(a: A11): FL = listOf("id" to a.id, "hour" to a.hour, "minute" to a.minute, "days" to a.days, "date" to a.date?.toString(),
    "enabled" to a.enabled, "label" to a.label, "groupId" to a.groupId, "armedAt" to a.armedAt, "skipOccurrence" to a.skipOccurrence,
    "pausedUntil" to a.pausedUntil?.toString(), "series" to a.series?.let { "${it.intervalMin}/${it.count}" }, "sound" to a.sound,
    "volume" to a.volume, "vibrate" to a.vibrate, "vibrationPattern" to a.vibrationPattern, "snoozeMin" to a.snoozeMin,
    "snoozeMax" to a.snoozeMax, "gradualSec" to a.gradualSec, "order" to a.order, "createdAt" to a.createdAt, "isTest" to a.isTest)

fun f(g: G11): FL = listOf("id" to g.id, "name" to g.name, "enabled" to g.enabled, "collapsed" to g.collapsed, "order" to g.order)

fun f(s: S11): FL = listOf("alarmId" to s.alarmId, "watermark" to s.watermark, "snoozeUntil" to s.snoozeUntil,
    "snoozeCount" to s.snoozeCount, "snoozeOccurrence" to s.snoozeOccurrence, "seriesStopOccurrence" to s.seriesStopOccurrence)

fun f(r: R11?): Any? = r?.let { "${it.alarmId}@${it.at} occ=${it.occurrence} i=${it.index} ${it.kind.name}" }

fun f(x: Act11): FL = listOf("ring" to f(x.ring), "late" to x.late, "firedAt" to x.firedAt, "startedAt" to x.startedAt, "fallback" to x.fallback)

fun f(s: Set11): FL = listOf("themeMode" to s.themeMode, "upcomingLeadMin" to s.upcomingLeadMin, "volumeKeys" to s.volumeKeys,
    "ringMinutes" to s.ringMinutes, "defaultSnoozeMin" to s.defaultSnoozeMin, "defaultSnoozeMax" to s.defaultSnoozeMax,
    "defaultVolume" to s.defaultVolume, "defaultGradualSec" to s.defaultGradualSec, "defaultSound" to s.defaultSound,
    "defaultVibrate" to s.defaultVibrate, "sortMode" to s.sortMode, "healthAck" to s.healthAck.sorted())

fun top(d: D11): FL = listOf("nextId" to d.nextId, "test" to d.test?.let { "${it.alarmId}@${it.at} fired=${it.fired}" },
    "upcomingHidden" to d.upcomingHidden,
    "lastTest" to d.lastTest?.let { "${it.alarmId} ${it.scheduledAt} ${it.rangAt} ${it.outcome} ${it.resolvedAt} ${it.silent}" },
    "alarms.size" to d.alarms.size, "groups.size" to d.groups.size, "states.size" to d.states.size, "active.size" to d.active.size)

// ---------------------------------------------------------------- 0.2.0 fields (30 alarm, 6 group, 10 state)

fun f(a: A20): FL = listOf("id" to a.id, "hour" to a.hour, "minute" to a.minute, "days" to a.days, "date" to a.date?.toString(),
    "enabled" to a.enabled, "label" to a.label, "groupId" to a.groupId, "armedAt" to a.armedAt, "skipOccurrence" to a.skipOccurrence,
    "pausedUntil" to a.pausedUntil?.toString(), "series" to a.series?.let { "${it.intervalMin}/${it.count}/${it.style}" }, "sound" to a.sound,
    "volume" to a.volume, "vibrate" to a.vibrate, "vibrationPattern" to a.vibrationPattern, "snoozeMin" to a.snoozeMin,
    "snoozeMax" to a.snoozeMax, "gradualSec" to a.gradualSec, "order" to a.order, "createdAt" to a.createdAt, "isTest" to a.isTest,
    "skipDaysOff" to a.skipDaysOff, "skipRingAt" to a.skipRingAt, "wakeCheckMin" to a.wakeCheckMin, "sunriseMin" to a.sunriseMin,
    "uuid" to a.uuid, "createdBy" to a.createdBy, "updatedBy" to a.updatedBy, "updatedAt" to a.updatedAt)

fun f(g: G20): FL = listOf("id" to g.id, "name" to g.name, "enabled" to g.enabled, "collapsed" to g.collapsed, "order" to g.order, "uuid" to g.uuid)

fun f(s: S20): FL = listOf("alarmId" to s.alarmId, "watermark" to s.watermark, "snoozeUntil" to s.snoozeUntil,
    "snoozeCount" to s.snoozeCount, "snoozeOccurrence" to s.snoozeOccurrence, "seriesStopOccurrence" to s.seriesStopOccurrence,
    "wakePromptAt" to s.wakePromptAt, "wakeRingAt" to s.wakeRingAt, "wakeOccurrence" to s.wakeOccurrence, "wakeCount" to s.wakeCount)

fun f(r: R20?): Any? = r?.let { "${it.alarmId}@${it.at} occ=${it.occurrence} i=${it.index} ${it.kind.name}" }

fun f(x: Act20): FL = listOf("ring" to f(x.ring), "late" to x.late, "firedAt" to x.firedAt, "startedAt" to x.startedAt, "fallback" to x.fallback)

fun f(s: Set20): FL = listOf("themeMode" to s.themeMode, "upcomingLeadMin" to s.upcomingLeadMin, "volumeKeys" to s.volumeKeys,
    "ringMinutes" to s.ringMinutes, "defaultSnoozeMin" to s.defaultSnoozeMin, "defaultSnoozeMax" to s.defaultSnoozeMax,
    "defaultVolume" to s.defaultVolume, "defaultGradualSec" to s.defaultGradualSec, "defaultSound" to s.defaultSound,
    "defaultVibrate" to s.defaultVibrate, "sortMode" to s.sortMode, "healthAck" to s.healthAck.sorted())

fun f(c: Cal20): FL = listOf("usHolidays" to c.usHolidays, "holidays" to c.holidays.sorted(),
    "ranges" to c.ranges.map { "${it.start}..${it.end} ${it.note}" }, "workdays" to c.workdays.map { it.toString() }.sorted())

fun top(d: D20): FL = listOf("nextId" to d.nextId, "test" to d.test?.let { "${it.alarmId}@${it.at} fired=${it.fired}" },
    "upcomingHidden" to d.upcomingHidden,
    "lastTest" to d.lastTest?.let { "${it.alarmId} ${it.scheduledAt} ${it.rangAt} ${it.outcome} ${it.resolvedAt} ${it.silent}" },
    "alarms.size" to d.alarms.size, "groups.size" to d.groups.size, "states.size" to d.states.size, "active.size" to d.active.size,
    "installId" to d.installId, "lastZone" to d.lastZone)

// ---------------------------------------------------------------- current (base 0.4.0 vc23 = the 1.0 branch point)

fun f(a: Alarm): FL = listOf("id" to a.id, "hour" to a.hour, "minute" to a.minute, "days" to a.days, "date" to a.date?.toString(),
    "enabled" to a.enabled, "label" to a.label, "groupId" to a.groupId, "armedAt" to a.armedAt, "skipOccurrence" to a.skipOccurrence,
    "pausedUntil" to a.pausedUntil?.toString(), "series" to a.series?.let { "${it.intervalMin}/${it.count}/${it.style}" }, "sound" to a.sound,
    "volume" to a.volume, "vibrate" to a.vibrate, "vibrationPattern" to a.vibrationPattern, "snoozeMin" to a.snoozeMin,
    "snoozeMax" to a.snoozeMax, "gradualSec" to a.gradualSec, "order" to a.order, "createdAt" to a.createdAt, "isTest" to a.isTest,
    "skipDaysOff" to a.skipDaysOff, "skipRingAt" to a.skipRingAt, "wakeCheckMin" to a.wakeCheckMin, "sunriseMin" to a.sunriseMin,
    "uuid" to a.uuid, "createdBy" to a.createdBy, "updatedBy" to a.updatedBy, "updatedAt" to a.updatedAt)

fun f(g: AlarmGroup): FL = listOf("id" to g.id, "name" to g.name, "enabled" to g.enabled, "collapsed" to g.collapsed, "order" to g.order, "uuid" to g.uuid)

fun f(s: AlarmState): FL = listOf("alarmId" to s.alarmId, "watermark" to s.watermark, "snoozeUntil" to s.snoozeUntil,
    "snoozeCount" to s.snoozeCount, "snoozeOccurrence" to s.snoozeOccurrence, "seriesStopOccurrence" to s.seriesStopOccurrence,
    "wakePromptAt" to s.wakePromptAt, "wakeRingAt" to s.wakeRingAt, "wakeOccurrence" to s.wakeOccurrence, "wakeCount" to s.wakeCount)

fun f(r: Ring?): Any? = r?.let { "${it.alarmId}@${it.at} occ=${it.occurrence} i=${it.index} ${it.kind.name}" }

fun f(x: ActiveRing): FL = listOf("ring" to f(x.ring), "late" to x.late, "firedAt" to x.firedAt, "startedAt" to x.startedAt, "fallback" to x.fallback)

fun f(s: AppSettings): FL = listOf("themeMode" to s.themeMode, "upcomingLeadMin" to s.upcomingLeadMin, "volumeKeys" to s.volumeKeys,
    "ringMinutes" to s.ringMinutes, "defaultSnoozeMin" to s.defaultSnoozeMin, "defaultSnoozeMax" to s.defaultSnoozeMax,
    "defaultVolume" to s.defaultVolume, "defaultGradualSec" to s.defaultGradualSec, "defaultSound" to s.defaultSound,
    "defaultVibrate" to s.defaultVibrate, "sortMode" to s.sortMode, "healthAck" to s.healthAck.sorted())

fun f(c: DaysOffCalendar): FL = listOf("usHolidays" to c.usHolidays, "holidays" to c.holidays.sorted(),
    "ranges" to c.ranges.map { "${it.start}..${it.end} ${it.note}" }, "workdays" to c.workdays.map { it.toString() }.sorted())

fun top(d: StoreData): FL = listOf("nextId" to d.nextId, "test" to d.test?.let { "${it.alarmId}@${it.at} fired=${it.fired}" },
    "upcomingHidden" to d.upcomingHidden,
    "lastTest" to d.lastTest?.let { "${it.alarmId} ${it.scheduledAt} ${it.rangAt} ${it.outcome} ${it.resolvedAt} ${it.silent}" },
    "alarms.size" to d.alarms.size, "groups.size" to d.groups.size, "states.size" to d.states.size, "active.size" to d.active.size,
    "installId" to d.installId, "lastZone" to d.lastZone)

/** Shared names only (0.1.1 lists fewer). */
fun FL.only(names: Collection<String>): FL = filter { it.first in names }
fun FL.names(): List<String> = map { it.first }
