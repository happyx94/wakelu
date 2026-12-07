package com.lulabs.wakelu.test.clocks.phrase

/* Must be null (not a timer phrase -> the 0.2 alarm parser handles it): alarm phrases, timer words next to a clock time,
 * date, relative-alarm or alarm word, no timer word at all, blank, > 120 chars. */
fun casesNull(t: Tb) {
    // Brief (task.md) examples.
    t.nul("nap 20", "in 20 min", "7am timer?", "20分鐘後", "小睡20", "明天7點")
    // A timer word + a clock time / day / date -> it's an alarm.
    t.nul(
        "timer 7am", "7 pm timer", "timer 6:30 pm", "timer 6:45 p.m.", "timer at 7", "timer at 7:30", "timer noon",
        "midnight timer", "timer 7 o'clock", "timer tomorrow 10 min", "timer today", "countdown to friday",
        "countdown to dec 25", "countdown 11/26", "timer weekdays 6:45", "timer every 10 min", "timer daily 10 min",
    )
    // A timer word + a relative-alarm form or an alarm word.
    t.nul(
        "timer in 20 min", "timer in an hour", "timer in half an hour", "timer 10 min from now", "timer 10 min later",
        "alarm timer 10 min", "nap timer 20 min", "snooze timer 5 min", "wake me up timer 30 min",
    )
    t.nul(
        "明天計時 10 分鐘", "計時 20分鐘後", "早上7點計時", "下午3點 計時", "每天計時 10 分鐘", "鬧鐘 計時 5 分鐘",
        "小睡計時 20 分鐘", "週一計時", "計時到 7點", "計時 3點半", "倒數到 12月25日", "計時 10分鐘之後", "午睡 倒數 30 分鐘",
        "晚上 9 計時", "計時 7時30分", "起床計時 10 分鐘", "倒數第二個鬧鐘", "計時賽 明天", "每3分鐘計時", "计时 10分钟后",
        "倒數到 26號",
    )
    // 0.2 alarm grammar (RulesC: T_AMPM / T_DIG / T_COLON "." / T_PAST / T_FROM / P_ONLY, RulesA repeat words) + a timer word.
    t.nul(
        "timer seven am", "timer 730pm", "timer 7.30pm", "timer 1230am", "timer half past six", "quarter to seven countdown",
        "timer 10 past 7", "twenty-five to seven timer", "countdown to 7", "countdown until 7:30", "timer till seven",
        "timer 7 in the morning", "timer 8 at night", "countdown this evening", "timer 6 evening", "timer morning 7",
        "weekly timer 10 min", "hourly timer", "timer @7", "計時 晚間 9", "深夜 2 計時",
    )
    // No timer word.
    t.nul(
        "10 min", "20 minutes", "6:45 weekdays", "gym 6:30 mon wed fri", "stopwatch", "stopwatch 10 min", "碼錶", "10分鐘",
        "timeline 10 min", "setimer 10 min", "時間 10 分鐘", "小時", "1h30",
    )
    // Blank / too long.
    t.c("", null, name = "empty")
    t.c("   ", null, name = "blank3")
    t.c("　", null, name = "ideographic space")
    t.c("timer 10 min " + "a".repeat(108), null, name = "121 chars")
}
