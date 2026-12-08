package com.assiance.alm

/** 提醒的两种形态：旧版 cron 表达式，新版时间段 + 间隔。 */
enum class ReminderKind { CRON, INTERVAL }

/**
 * 响铃方式。
 *
 * - [ALARM]：原来的行为，循环响铃 + 悬浮窗，需要点「停止」；
 * - [NOTIFY]：只「滴滴」两声 + 一条静音通知，不弹悬浮窗、不需要回应。
 *
 * 旧数据没有这个字段，读取时按 [ALARM] 处理，保证已有提醒行为不变。
 */
enum class ReminderMode { ALARM, NOTIFY }

/**
 * 一条定时提醒。
 *
 * 2026-12 起新建的提醒使用「时间段 + 间隔」；此前按 cron 表达式创建的旧提醒继续保留，
 * 读取时按字段自动识别，不需要迁移数据。
 */
data class ReminderData(
    val id: Int,
    val title: String,
    val kind: ReminderKind,
    /** [ReminderKind.CRON] 使用。 */
    val cronExpression: String = "",
    /** [ReminderKind.INTERVAL] 使用：开始日期时间（毫秒）。 */
    val startTimeMillis: Long = 0L,
    /** [ReminderKind.INTERVAL] 使用：结束日期时间（毫秒），允许跨天。 */
    val endTimeMillis: Long = 0L,
    /** [ReminderKind.INTERVAL] 使用：间隔分钟数。 */
    val intervalMinutes: Int = 10,
    val isEnabled: Boolean = true,
    val ringtoneUri: String? = null,
    /** 响铃方式；旧数据缺省按闹铃模式。 */
    val ringMode: ReminderMode = ReminderMode.ALARM,
)
