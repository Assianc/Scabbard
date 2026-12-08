package com.assiance.convert.cron

import java.util.Calendar
import java.util.Locale

/**
 * 收藏表达式的解析与详情计算。
 *
 * 收藏里可能混有晨昏三种方言生成的表达式，所以按段数自动识别：
 * - 5 段 → crontab（分 时 日 月 周，秒固定 0）
 * - 6 段 → Spring（秒 分 时 日 月 周）
 * - 7 段 → Quartz（秒 分 时 日 月 周 年）
 *
 * 这个解析器只服务于「详情」展示，不参与生成逻辑；与 alm 侧的 `CronSchedule`
 * 是两份独立实现（模块边界）。
 */
enum class CronPresetDialect(
    val label: String,
    val fieldNames: List<String>,
) {
    CRONTAB("crontab", listOf("分", "时", "日", "月", "周")),
    SPRING("Spring", listOf("秒", "分", "时", "日", "月", "周")),
    QUARTZ("Quartz", listOf("秒", "分", "时", "日", "月", "周", "年")),
}

/** 详情页要展示的内容：原始字段 + 接下来几次触发时间。 */
data class CronPresetDetail(
    val dialect: CronPresetDialect,
    val fields: List<String>,
    val nextRuns: List<Long>,
)

object CronPresetParser {

    private val MONTH_NAMES = mapOf(
        "JAN" to 1, "FEB" to 2, "MAR" to 3, "APR" to 4, "MAY" to 5, "JUN" to 6,
        "JUL" to 7, "AUG" to 8, "SEP" to 9, "OCT" to 10, "NOV" to 11, "DEC" to 12,
    )

    /**
     * 解析并算出接下来 [count] 次触发时间；无法解析时返回 null。
     */
    fun describe(expression: String, count: Int = 3): CronPresetDetail? {
        val parts = expression.trim().split(Regex("\\s+"))
        val dialect = when (parts.size) {
            5 -> CronPresetDialect.CRONTAB
            6 -> CronPresetDialect.SPRING
            7 -> CronPresetDialect.QUARTZ
            else -> return null
        }
        val parsed = parseFields(parts, dialect) ?: return null
        return CronPresetDetail(
            dialect = dialect,
            fields = parts,
            nextRuns = nextRuns(parsed, count),
        )
    }

    private class Parsed(
        val seconds: BooleanArray,
        val minutes: BooleanArray,
        val hours: BooleanArray,
        val daysOfMonth: BooleanArray,
        val months: BooleanArray,
        val daysOfWeek: BooleanArray,
        val years: Set<Int>?,
        val dayUnrestricted: Boolean,
        val weekUnrestricted: Boolean,
    )

    private fun parseFields(parts: List<String>, dialect: CronPresetDialect): Parsed? {
        // crontab 没有秒字段；其余两种都是「秒」开头
        val offset = if (dialect == CronPresetDialect.CRONTAB) 0 else 1
        if (parts.size < offset + 5) return null

        val seconds = if (dialect == CronPresetDialect.CRONTAB) {
            BooleanArray(60) { it == 0 }
        } else {
            parseField(parts[0], 0, 59, null) ?: return null
        }
        val minutes = parseField(parts[offset], 0, 59, null) ?: return null
        val hours = parseField(parts[offset + 1], 0, 23, null) ?: return null
        val daysOfMonth = parseField(parts[offset + 2], 1, 31, null) ?: return null
        val months = parseField(parts[offset + 3], 1, 12, MONTH_NAMES) ?: return null

        val weekText = parts[offset + 4]
        val weekRange = when (dialect) {
            CronPresetDialect.CRONTAB -> 0 to 6
            CronPresetDialect.SPRING -> 0 to 7
            CronPresetDialect.QUARTZ -> 1 to 7
        }
        val weekNames = when (dialect) {
            CronPresetDialect.QUARTZ -> mapOf(
                "SUN" to 1, "MON" to 2, "TUE" to 3, "WED" to 4,
                "THU" to 5, "FRI" to 6, "SAT" to 7,
            )

            else -> mapOf(
                "SUN" to 0, "MON" to 1, "TUE" to 2, "WED" to 3,
                "THU" to 4, "FRI" to 5, "SAT" to 6,
            )
        }
        val rawWeek = parseField(weekText, weekRange.first, weekRange.second, weekNames)
            ?: return null
        val daysOfWeek = BooleanArray(7)
        when (dialect) {
            CronPresetDialect.CRONTAB -> for (v in 0..6) daysOfWeek[v] = rawWeek[v]
            CronPresetDialect.SPRING -> {
                for (v in 0..6) daysOfWeek[v] = rawWeek[v]
                if (rawWeek[7]) daysOfWeek[0] = true
            }

            CronPresetDialect.QUARTZ -> for (v in 1..7) {
                daysOfWeek[(v - 1) % 7] = rawWeek[v]
            }
        }

        val years = if (dialect == CronPresetDialect.QUARTZ) {
            parseYears(parts.getOrNull(6)) ?: return null
        } else {
            null
        }

        return Parsed(
            seconds = seconds,
            minutes = minutes,
            hours = hours,
            daysOfMonth = daysOfMonth,
            months = months,
            daysOfWeek = daysOfWeek,
            years = years,
            dayUnrestricted = parts[offset + 2] == "*" || parts[offset + 2] == "?",
            weekUnrestricted = weekText == "*" || weekText == "?",
        )
    }

    private fun nextRuns(parsed: Parsed, count: Int): List<Long> {
        val result = mutableListOf<Long>()
        var cursor = System.currentTimeMillis()
        while (result.size < count) {
            val next = nextAfter(parsed, cursor) ?: break
            result.add(next)
            cursor = next
        }
        return result
    }

    private fun nextAfter(parsed: Parsed, afterMillis: Long): Long? {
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

    private fun dateMatches(parsed: Parsed, calendar: Calendar): Boolean {
        val year = calendar.get(Calendar.YEAR)
        if (parsed.years != null && year !in parsed.years) return false

        val month = calendar.get(Calendar.MONTH) + 1
        if (!parsed.months[month]) return false

        val dayOfMonth = calendar.get(Calendar.DAY_OF_MONTH)
        val dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK) - 1 // 1=周日 -> 0
        val monthDayMatches = parsed.daysOfMonth[dayOfMonth]
        val weekDayMatches = parsed.daysOfWeek[dayOfWeek]

        return when {
            parsed.dayUnrestricted && parsed.weekUnrestricted -> true
            parsed.dayUnrestricted -> weekDayMatches
            parsed.weekUnrestricted -> monthDayMatches
            else -> monthDayMatches && weekDayMatches
        }
    }

    private fun findTimeInDay(parsed: Parsed, calendar: Calendar, afterMillis: Long): Long? {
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
    ): BooleanArray? {
        if (text == "?" || text == "*") {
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
                base == "*" || base == "?" -> {
                    start = min
                    end = max
                }

                base.contains("-") -> {
                    start = parseValue(base.substringBefore("-"), names) ?: return null
                    end = parseValue(base.substringAfter("-"), names) ?: return null
                }

                else -> {
                    start = parseValue(base, names) ?: return null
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

    /** Quartz 的年字段；`*` 或缺失表示任意年。解析失败返回空集合（即永不触发）。 */
    private fun parseYears(text: String?): Set<Int>? {
        if (text == null || text == "*") return null

        val years = mutableSetOf<Int>()
        for (part in text.split(",")) {
            if (part.isBlank()) return emptySet()
            val stepParts = part.split("/")
            val step = if (stepParts.size == 2) {
                stepParts[1].toIntOrNull() ?: return emptySet()
            } else {
                1
            }
            if (step <= 0) return emptySet()

            val base = stepParts[0]
            val start: Int
            val end: Int
            when {
                base == "*" || base == "?" -> {
                    start = 1970
                    end = 2200
                }

                base.contains("-") -> {
                    start = base.substringBefore("-").toIntOrNull() ?: return emptySet()
                    end = base.substringAfter("-").toIntOrNull() ?: return emptySet()
                }

                else -> {
                    start = base.toIntOrNull() ?: return emptySet()
                    end = if (stepParts.size == 2) 2200 else start
                }
            }
            if (start > end) return emptySet()
            var year = start
            while (year <= end) {
                years.add(year)
                year += step
            }
        }
        return years
    }
}
