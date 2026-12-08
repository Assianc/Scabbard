package com.assiance.alm.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.navigation.NavController
import com.assiance.alm.AlmContract
import com.assiance.alm.AlmRepository
import com.assiance.alm.ReminderData
import com.assiance.alm.ReminderKind
import com.assiance.alm.ReminderMode
import com.assiance.alm.nextIntervalTriggers
import com.assiance.alm.ui.ds.AlmTimeWheel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private val INTERVAL_PRESETS = listOf(5, 10, 15, 30, 60)

private enum class TimeTarget { START, END }

/**
 * 「时间段 + 间隔」提醒的新建 / 编辑页。
 *
 * 与旧版 cron 设置页并存：旧 cron 提醒仍从列表进入 [CronReminderSettingScreen]，
 * 新建入口统一走这里。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun IntervalReminderSettingScreen(
    navController: NavController,
    reminderId: Int,
    initialTitle: String,
    initialStartMillis: Long,
    initialEndMillis: Long,
    initialIntervalMinutes: Int,
    initialRingMode: ReminderMode = ReminderMode.NOTIFY,
) {
    val context = LocalContext.current
    val isEditing = reminderId != -1

    val defaults = remember {
        val start = Calendar.getInstance().apply {
            add(Calendar.HOUR_OF_DAY, 1)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val end = Calendar.getInstance().apply {
            timeInMillis = start.timeInMillis
            add(Calendar.HOUR_OF_DAY, 1)
        }
        start.timeInMillis to end.timeInMillis
    }
    val initialStart = if (initialStartMillis > 0L) initialStartMillis else defaults.first
    val initialEnd = if (initialEndMillis > 0L) initialEndMillis else defaults.second
    val startCalendar = remember { Calendar.getInstance().apply { timeInMillis = initialStart } }
    val endCalendar = remember { Calendar.getInstance().apply { timeInMillis = initialEnd } }

    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var startDateMillis by rememberSaveable { mutableStateOf(startCalendar.dayStartMillis()) }
    var startHour by rememberSaveable { mutableStateOf(startCalendar.get(Calendar.HOUR_OF_DAY)) }
    var startMinute by rememberSaveable { mutableStateOf(startCalendar.get(Calendar.MINUTE)) }
    var endDateMillis by rememberSaveable { mutableStateOf(endCalendar.dayStartMillis()) }
    var endHour by rememberSaveable { mutableStateOf(endCalendar.get(Calendar.HOUR_OF_DAY)) }
    var endMinute by rememberSaveable { mutableStateOf(endCalendar.get(Calendar.MINUTE)) }
    var intervalText by rememberSaveable {
        mutableStateOf(initialIntervalMinutes.coerceAtLeast(1).toString())
    }
    var ringMode by rememberSaveable { mutableStateOf(initialRingMode) }
    var error by remember { mutableStateOf<String?>(null) }

    var showStartDatePicker by remember { mutableStateOf(false) }
    var showEndDatePicker by remember { mutableStateOf(false) }
    var timePickerTarget by remember { mutableStateOf<TimeTarget?>(null) }

    val startMillis = combineDateTime(startDateMillis, startHour, startMinute)
    val endMillis = combineDateTime(endDateMillis, endHour, endMinute)
    val intervalMinutes = intervalText.toIntOrNull()

    val preview = remember(startMillis, endMillis, intervalMinutes) {
        val minutes = intervalMinutes ?: return@remember emptyList()
        if (minutes <= 0 || endMillis < startMillis) return@remember emptyList()
        nextIntervalTriggers(
            ReminderData(
                id = 0,
                title = "",
                kind = ReminderKind.INTERVAL,
                startTimeMillis = startMillis,
                endTimeMillis = endMillis,
                intervalMinutes = minutes,
            ),
            count = 3,
        )
    }
    val previewFormatter = remember {
        SimpleDateFormat("MM-dd HH:mm EEEE", Locale.getDefault())
    }
    val dateFormatter = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text(if (isEditing) "编辑提醒" else "新建提醒") },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("提醒内容") },
                placeholder = { Text("例如：喝水") },
            )

            Text(
                text = "开始",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SettingRow(
                label = "开始日期",
                value = dateFormatter.format(startDateMillis),
                onClick = { showStartDatePicker = true },
            )
            SettingRow(
                label = "开始时刻",
                value = String.format(Locale.ROOT, "%02d:%02d", startHour, startMinute),
                onClick = { timePickerTarget = TimeTarget.START },
            )

            Text(
                text = "结束（可跨天）",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SettingRow(
                label = "结束日期",
                value = dateFormatter.format(endDateMillis),
                onClick = { showEndDatePicker = true },
            )
            SettingRow(
                label = "结束时刻",
                value = String.format(Locale.ROOT, "%02d:%02d", endHour, endMinute),
                onClick = { timePickerTarget = TimeTarget.END },
            )

            Text(
                text = "间隔",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                INTERVAL_PRESETS.forEach { preset ->
                    FilterChip(
                        selected = intervalMinutes == preset,
                        onClick = { intervalText = preset.toString() },
                        label = { Text("$preset 分钟") },
                    )
                }
            }
            OutlinedTextField(
                value = intervalText,
                onValueChange = {
                    intervalText = it
                    error = null
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("自定义间隔（分钟）") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )

            Text(
                text = "响铃方式",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = ringMode == ReminderMode.ALARM,
                    onClick = { ringMode = ReminderMode.ALARM },
                    label = { Text("闹铃模式") },
                )
                FilterChip(
                    selected = ringMode == ReminderMode.NOTIFY,
                    onClick = { ringMode = ReminderMode.NOTIFY },
                    label = { Text("提醒模式") },
                )
            }
            Text(
                text = if (ringMode == ReminderMode.ALARM) {
                    "循环响铃并弹出悬浮窗，需要点「停止」结束"
                } else {
                    "只滴滴响两声并发送一条静音通知，不需要回应"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = "接下来 3 次",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (preview.isEmpty()) {
                // 选择结束日期/时刻后立刻给出具体原因，不用等到点保存才提示。
                val endsBeforeStart = endMillis < startMillis
                Text(
                    text = if (endsBeforeStart) {
                        "结束时间不能早于开始时间"
                    } else {
                        "当前设置不会触发，请检查开始/结束时间与间隔"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (endsBeforeStart) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            } else {
                preview.forEach { millis ->
                    Text(
                        text = previewFormatter.format(millis),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = {
                    val minutes = intervalText.toIntOrNull()
                    if (minutes == null || minutes !in 1..1440) {
                        error = "间隔应为 1–1440 分钟"
                        return@Button
                    }
                    if (endMillis < startMillis) {
                        error = "结束时间不能早于开始时间"
                        return@Button
                    }
                    if (endMillis <= System.currentTimeMillis()) {
                        error = "结束时间已过，提醒不会触发"
                        return@Button
                    }


                    val id = if (isEditing) reminderId else System.currentTimeMillis().toInt()
                    val existingRingtone = if (isEditing) {
                        AlmRepository.loadReminders(context)
                            .firstOrNull { it.id == reminderId }
                            ?.ringtoneUri
                    } else {
                        null
                    }
                    val reminder = ReminderData(
                        id = id,
                        title = title.trim(),
                        kind = ReminderKind.INTERVAL,
                        startTimeMillis = startMillis,
                        endTimeMillis = endMillis,
                        intervalMinutes = minutes,
                        isEnabled = true,
                        ringtoneUri = existingRingtone,
                        ringMode = ringMode,
                    )

                    AlmRepository.upsertReminder(context, reminder, isEditing)
                    AlmRepository.setReminder(context, reminder)
                    context.sendBroadcast(
                        Intent(AlmContract.ALARM_STATUS_CHANGED_ACTION),
                    )
                    Toast.makeText(context, "已设置提醒", Toast.LENGTH_SHORT).show()
                    navController.popBackStack()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (isEditing) "保存" else "添加提醒")
            }
        }
    }

    if (showStartDatePicker) {
        DateWheelDialog(
            initialDateMillis = startDateMillis,
            onDismiss = { showStartDatePicker = false },
            onConfirm = { millis ->
                startDateMillis = millis
                showStartDatePicker = false
            },
        )
    }

    if (showEndDatePicker) {
        DateWheelDialog(
            initialDateMillis = endDateMillis,
            onDismiss = { showEndDatePicker = false },
            onConfirm = { millis ->
                endDateMillis = millis
                showEndDatePicker = false
            },
        )
    }

    timePickerTarget?.let { target ->
        TimePickerDialog(
            initialHour = if (target == TimeTarget.START) startHour else endHour,
            initialMinute = if (target == TimeTarget.START) startMinute else endMinute,
            onDismiss = { timePickerTarget = null },
            onConfirm = { hour, minute ->
                if (target == TimeTarget.START) {
                    startHour = hour
                    startMinute = minute
                } else {
                    endHour = hour
                    endMinute = minute
                }
                timePickerTarget = null
            },
        )
    }
}

@Composable
private fun SettingRow(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 日期选择弹窗：复用待办设置页同一个 [WheelDatePicker]（年/月/日三列滚轮）。
 *
 * 不用 M3 的日历选择器：它跟随系统语言，英文设备上会整块显示英文；
 * 滚轮是本项目自己的文案，与页面其余中文一致。
 */
@Composable
private fun DateWheelDialog(
    initialDateMillis: Long,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit,
) {
    val calendar = remember { Calendar.getInstance().apply { timeInMillis = initialDateMillis } }
    var year by remember { mutableIntStateOf(calendar.get(Calendar.YEAR)) }
    var month by remember { mutableIntStateOf(calendar.get(Calendar.MONTH) + 1) }
    var day by remember { mutableIntStateOf(calendar.get(Calendar.DAY_OF_MONTH)) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "选择日期",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(16.dp))
                WheelDatePicker(
                    year = year,
                    month = month,
                    day = day,
                    onDateChange = { y, m, d ->
                        year = y
                        month = m
                        day = d
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    TextButton(onClick = { onConfirm(localDayStartMillis(year, month, day)) }) {
                        Text("确定")
                    }
                }
            }
        }
    }
}

/**
 * 时刻选择弹窗。
 *
 * 与 alm 的闹钟/待办设置页一致，用 LoveScore 移植过来的 [AlmTimeWheel] 滚轮，
 * 不再使用 M3 的钟面表盘。
 */
@Composable
private fun TimePickerDialog(
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
) {
    var hour by remember { mutableIntStateOf(initialHour) }
    var minute by remember { mutableIntStateOf(initialMinute) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "选择时刻",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(16.dp))
                AlmTimeWheel(
                    hour = hour,
                    minute = minute,
                    onHourChange = { hour = it },
                    onMinuteChange = { minute = it },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    TextButton(onClick = { onConfirm(hour, minute) }) {
                        Text("确定")
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------- 日期工具

/** 取某一天的本地零点。 */
private fun Calendar.dayStartMillis(): Long =
    Calendar.getInstance().apply {
        timeInMillis = this@dayStartMillis.timeInMillis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

private fun combineDateTime(dateMillis: Long, hour: Int, minute: Int): Long =
    Calendar.getInstance().apply {
        timeInMillis = dateMillis
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

/** 本地某一天零点的毫秒。 */
private fun localDayStartMillis(year: Int, month: Int, day: Int): Long =
    Calendar.getInstance().apply {
        clear()
        set(year, month - 1, day)
    }.timeInMillis
