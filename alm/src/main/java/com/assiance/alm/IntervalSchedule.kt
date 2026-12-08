package com.assiance.alm

/**
 * 「时间段 + 间隔」提醒的下一次触发计算。
 *
 * 以开始时间为第 0 个点，按间隔向后推进；**含开始、含结束**：
 * 15:00–16:00 每 10 分钟 → 15:00、15:10 … 16:00。
 *
 * @return 严格晚于 [now] 且不晚于结束时间的最近一个间隔点；没有则返回 null
 */
internal fun nextIntervalTrigger(reminder: ReminderData, now: Long): Long? {
    if (!reminder.isEnabled) return null
    if (reminder.intervalMinutes <= 0) return null

    val start = reminder.startTimeMillis
    val end = reminder.endTimeMillis
    if (end < start || now > end) return null

    val intervalMillis = reminder.intervalMinutes * 60_000L
    if (now < start) return start

    val steps = (now - start) / intervalMillis + 1
    val next = start + steps * intervalMillis
    return if (next <= end) next else null
}

/** 预览用的连续计算；从 [now] 起最多找 [count] 次。 */
internal fun nextIntervalTriggers(
    reminder: ReminderData,
    count: Int,
    now: Long = System.currentTimeMillis(),
): List<Long> {
    val result = mutableListOf<Long>()
    var cursor = now
    while (result.size < count) {
        val next = nextIntervalTrigger(reminder, cursor) ?: break
        result.add(next)
        cursor = next
    }
    return result
}
