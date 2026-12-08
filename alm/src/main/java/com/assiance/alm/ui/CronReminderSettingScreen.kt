package com.assiance.alm.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.assiance.alm.AlmContract
import com.assiance.alm.AlmRepository
import com.assiance.alm.CronPresetStore
import com.assiance.alm.CronSchedule
import com.assiance.alm.ReminderData
import com.assiance.alm.ReminderKind
import com.assiance.alm.ReminderMode
import java.text.SimpleDateFormat
import java.util.Locale

/** 新建一条提醒时的默认表达式：每天 09:00:00。 */
private const val DEFAULT_CRON = "0 0 9 * * ?"

/**
 * 定时提醒的新建 / 编辑页。
 *
 * 用户只填两项：提醒内容与 6 段 Spring cron 表达式。表达式在输入时实时校验，
 * 并预览接下来 3 次触发时间 —— cron 写法不直观，没有预览很难确认是否写对。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CronReminderSettingScreen(
    navController: NavController,
    reminderId: Int,
    initialTitle: String,
    initialCron: String,
    initialRingMode: ReminderMode = ReminderMode.ALARM,
) {
    val context = LocalContext.current
    val isEditing = reminderId != -1

    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var cronText by rememberSaveable {
        mutableStateOf(initialCron.ifBlank { DEFAULT_CRON })
    }
    var ringMode by rememberSaveable { mutableStateOf(initialRingMode) }
    var error by remember { mutableStateOf<String?>(null) }

    // 从晨昏保存的表达式里挑一条应用；点击后先确认，再填入输入框。
    var presets by remember { mutableStateOf<List<String>>(emptyList()) }
    var showPresetPicker by remember { mutableStateOf(false) }
    var pendingPreset by remember { mutableStateOf<String?>(null) }

    val nextRuns = remember(cronText) {
        CronSchedule.nextRuns(cronText.trim(), 3)
    }
    val previewFormatter = remember {
        SimpleDateFormat("MM-dd HH:mm:ss EEEE", Locale.getDefault())
    }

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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("提醒内容") },
                placeholder = { Text("例如：喝水") },
            )

            OutlinedTextField(
                value = cronText,
                onValueChange = {
                    cronText = it
                    error = null
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Cron 表达式（6 段）") },
                isError = error != null,
                supportingText = {
                    Text("秒 分 时 日 月 周，例如 0 0 9 * * ? 表示每天 9:00")
                },
            )

            TextButton(onClick = {
                presets = CronPresetStore.load(context)
                showPresetPicker = true
            }) {
                Text("从晨昏列表选择")
            }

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

            error?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Text(
                text = "接下来 3 次",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (nextRuns.isEmpty()) {
                Text(
                    text = if (cronText.isBlank()) "输入表达式后显示" else "表达式无效或没有未来触发时间",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                nextRuns.forEach { millis ->
                    Text(
                        text = previewFormatter.format(millis),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = {
                    val expression = cronText.trim()
                    val parsed = CronSchedule.parse(expression)
                    if (parsed == null) {
                        error = "格式不正确：应为 6 段「秒 分 时 日 月 周」"
                        return@Button
                    }
                    if (CronSchedule.nextAfter(parsed) == null) {
                        error = "这个表达式没有可触发的未来时间"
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
                        kind = ReminderKind.CRON,
                        cronExpression = expression,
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

    if (showPresetPicker) {
        AlertDialog(
            onDismissRequest = { showPresetPicker = false },
            title = { Text("晨昏表达式收藏") },
            text = {
                if (presets.isEmpty()) {
                    Text("还没有保存的表达式，去「晨昏 → Cron 表达式」里保存一条")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(presets) { preset ->
                            Text(
                                text = preset,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.small)
                                    .clickable {
                                        showPresetPicker = false
                                        pendingPreset = preset
                                    }
                                    .padding(horizontal = 4.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPresetPicker = false }) { Text("取消") }
            },
        )
    }

    pendingPreset?.let { preset ->
        AlertDialog(
            onDismissRequest = { pendingPreset = null },
            title = { Text("应用表达式") },
            text = { Text("是否把下面这条表达式填入提醒？\n\n$preset") },
            confirmButton = {
                TextButton(onClick = {
                    cronText = preset
                    error = null
                    pendingPreset = null
                }) { Text("应用") }
            },
            dismissButton = {
                TextButton(onClick = { pendingPreset = null }) { Text("取消") }
            },
        )
    }
}
