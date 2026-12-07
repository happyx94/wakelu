package com.lulabs.wakelu.test.quickadd

import com.lulabs.wakelu.engine.Days
import com.lulabs.wakelu.quickadd.FailReason.*

/* Repeat patterns the model can't hold must fail visibly (never a silent one-off); holiday words that aren't the weekend. */
fun casesMore(t: T) {
    t.b("every 2 days 7am", fail(BAD_REPEAT, 0)); t.b("every other day at 7am", fail(BAD_REPEAT, 0))
    t.b("7am every other week", fail(BAD_REPEAT, 4)); t.b("every two weeks 7am", fail(BAD_REPEAT, 0))
    t.b("monthly 9am", fail(BAD_REPEAT, 0)); t.b("every month 9am", fail(BAD_REPEAT, 0)); t.b("biweekly 9am", fail(BAD_REPEAT, 0))
    t.b("每隔一天 早上7點", fail(BAD_REPEAT, 0)); t.b("每兩週 早上7點", fail(BAD_REPEAT, 0)); t.b("每三天 早上7點", fail(BAD_REPEAT, 0))
    t.b("早上7點 每個月", fail(BAD_REPEAT, 5)); t.b("每年 早上7點", fail(BAD_REPEAT, 0)); t.b("每隔2天 早上7點", fail(BAD_REPEAT, 0))
    t.b("国定假日 早上7点", ok(7, 0, label = "国定假日")); t.b("節假日 早上7點", ok(7, 0, label = "節假日"))
    t.b("假日 早上9點", ok(9, 0, Days.WEEKEND)); t.b("每個假日 早上9點", ok(9, 0, Days.WEEKEND))
    t.b("每天 早上7點", ok(7, 0, Days.EVERY_DAY)); t.b("每日 早上7點", ok(7, 0, Days.EVERY_DAY)); t.b("每週一 早上7點", ok(7, 0, Days.MON))
    t.b("每3小時 晚上10點到早上7點", ok(22, 0, series = hourly(180, 3))); t.b("every other hour from 10pm to 6am", ok(22, 0, series = hourly(120, 4)))
    t.b("every day 7am", ok(7, 0, Days.EVERY_DAY)); t.b("each day 7am", ok(7, 0, Days.EVERY_DAY))
}
