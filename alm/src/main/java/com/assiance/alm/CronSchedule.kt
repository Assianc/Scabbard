package com.assiance.alm

import java.util.Calendar
import java.util.Locale

/**
 * 6 段 Spring cron 表达式的解析与「下一次触发时间」计算。
 *
 * 段顺序：秒 分 时 日 月 周。支持 `*`、`?`（仅日/周字段）、数字、`,`、`-`、`/`
 * 以及月份/星期的英文缩写（JAN-DEC、SUN-SAT）。周字段 0 与 7 都表示周日。
 *
 * 与「晨昏」里的 cron 生成器是**两份独立实现**：依赖方向只允许 app → 辅助模块，
 * alm 看不到 convert 的符号，也不能为此新增共享模块。这里只实现本功能需要的最小子集。
 *
 * 日与周字段的语义按 Spring：`?` 表示不限制；两者都不是 `?` 时取交集。
 */
internal object CronSchedule {

    private val MONTH_NAMES = mapOf(
        "JAN" to 1, "FEB" to 2, "MAR" to 3, "APR" to 4, "MAY" to 5, "JUN" to 6,
        "JUL" to 7, "AUG" to 8, "SEP" to 9, "OCT" to 10, "NOV" to 11, "DEC" to 12,
    )

    /** 内部统一 0=周日 … 6=周六；表达式里的 7 也映射到 0。 */
    private val WEEK_NAMES = mapOf(
        "SUN" to 0, "MON" to 1, "TUE" to 2, "WED" to 3,
        "THU" to 4, "FRI" to 5, "SAT" to 6,
    )

    class Parsed(
        val seconds: BooleanArray,
        val minutes: BooleanArray,
        val hours: BooleanArray,
        val daysOfMonth: BooleanArray,
        val months: BooleanArray,
        val daysOfWeek: BooleanArray,
        val dayWildcard: Boolean,
        val weekWildcard: Boolean,
    )

    /** 解析表达式；格式不合法时返回 null（由界面提示）。 */
    fun parse(expression: String): Parsed? {
        val parts = expression.trim().split(Regex("\\s+"))
        if (parts.size != 6) return null

        val seconds = parseField(parts[0], 0, 59, null, allowQuestion = false) ?: return null
        val minutes = parseField(parts[1], 0, 59, null, allowQuestion = false) ?: return null
        val hours = parseField(parts[2], 0, 23, null, allowQuestion = false) ?: return null
        val dayWildcard = parts[3] == "?"
        val daysOfMonth = parseField(parts[3], 1, 31, null, allowQuestion = true) ?: return null
        val months = parseField(parts[4], 1, 12, MONTH_NAMES, allowQuestion = false) ?: return null
        val weekWildcard = parts[5] == "?"
        val rawWeek = parseField(parts[5], 0, 7, WEEK_NAMES, allowQuestion = true) ?: return null

        val daysOfWeek = BooleanArray(7) { rawWeek[it] }
        if (rawWeek[7]) daysOfWeek[0] = true

        return Parsed(
            seconds = seconds,
            minutes = minutes,
            hours = hours,
            daysOfMonth = daysOfMonth,
            months = months,
            daysOfWeek = daysOfWeek,
            dayWildcard = dayWildcard,
            weekWildcard = weekWildcard,
        )
    }

    /**
     * 严格晚于 [afterMillis] 的下一次触发时间。
     *
     * 按天推进、每天再按「时 → 分 → 秒」找第一个匹配组合；最多看 10 年，
     * 覆盖 2 月 29 日这类低频组合。
     */
    fun nextAfter(parsed: Parsed, afterMillis: Long = System.currentTimeMillis()): Long? {
        val calendar = Calendar.getInstance().apply {
            timeInMillis = afterMillis
            set(Calendar.MILLISECOND, 0)
            add(Calendar.SECOND, 1)
        }

        repeat(366 * 10) {
            if (dateMatches(parsed, calendar)) {
                findTimeInDay(parsed, calendar, afterMillis)?.let { return it }
            }
            calendar.add(Calendar.DAY_OF_MONTH, 1)
            calendar.set(Calendar.HOUR_OF_DAY, 0)
            calendar.set(Calendar.MINUTE, 0)
            calendar.set(Calendar.SECOND, 0)
        }
        return null
    }

    /** 连续计算 [count] 次触发时间，用于设置页的预览。 */
    fun nextRuns(
        expression: String,
        count: Int,
        fromMillis: Long = System.currentTimeMillis(),
    ): List<Long> {
        val parsed = parse(expression) ?: return emptyList()
        val result = mutableListOf<Long>()
        var cursor = fromMillis
        while (result.size < count) {
            val next = nextAfter(parsed, cursor) ?: break
            result.add(next)
            cursor = next
        }
        return result
    }

    private fun dateMatches(parsed: Parsed, calendar: Calendar): Boolean {
        val month = calendar.get(Calendar.MONTH) + 1
        if (!parsed.months[month]) return false

        val dayOfMonth = calendar.get(Calendar.DAY_OF_MONTH)
        val dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK) - 1 // Calendar 1=周日 -> 内部 0
        val monthDayMatches = parsed.daysOfMonth[dayOfMonth]
        val weekDayMatches = parsed.daysOfWeek[dayOfWeek]

        return when {
            parsed.dayWildcard && parsed.weekWildcard -> true
            parsed.dayWildcard -> weekDayMatches
            parsed.weekWildcard -> monthDayMatches
            else -> monthDayMatches && weekDayMatches
        }
    }

    private fun findTimeInDay(
        parsed: Parsed,
        calendar: Calendar,
        afterMillis: Long,
    ): Long? {
        for (hour in 0..23) {
            if (!parsed.hours[hour]) continue
            for (minute in 0..59) {
                if (!parsed.minutes[minute]) continue
                for (second in 0..59) {
                    if (!parsed.seconds[second]) continue
                    calendar.set(Calendar.HOUR_OF_DAY, hour)
                    calendar.set(Calendar.MINUTE, minute)
                    calendar.set(Calendar.SECOND, second)
                    calendar.set(Calendar.MILLISECOND, 0)
                    if (calendar.timeInMillis > afterMillis) return calendar.timeInMillis
                }
            }
        }
        return null
    }

    private fun parseField(
        text: String,
        min: Int,
        max: Int,
        names: Map<String, Int>?,
        allowQuestion: Boolean,
    ): BooleanArray? {
        if (text == "?") {
            if (!allowQuestion) return null
            return BooleanArray(max + 1) { it in min..max }
        }
        if (text.isBlank()) return null

        val result = BooleanArray(max + 1)
        for (part in text.split(",")) {
            if (part.isBlank()) return null
            val stepParts = part.split("/")
            if (stepParts.size > 2) return null

            val base = stepParts[0]
            val step = if (stepParts.size == 2) {
                stepParts[1].toIntOrNull() ?: return null
            } else {
                1
            }
            if (step <= 0) return null

            val start: Int
            val end: Int
            when {
                base == "*" -> {
                    start = min
                    end = max
                }

                base.contains("-") -> {
                    start = parseValue(base.substringBefore("-"), names) ?: return null
                    end = parseValue(base.substringAfter("-"), names) ?: return null
                }

                else -> {
                    start = parseValue(base, names) ?: return null
                    // `a/n` 表示从 a 到最大值按 n 步进；`a` 只有它自己
                    end = if (stepParts.size == 2) max else start
                }
            }

            if (start < min || end > max || start > end) return null
            var value = start
            while (value <= end) {
                result[value] = true
                value += step
            }
        }

        return if (result.any { it }) result else null
    }

    private fun parseValue(text: String, names: Map<String, Int>?): Int? =
        text.toIntOrNull() ?: names?.get(text.uppercase(Locale.ROOT))
}
