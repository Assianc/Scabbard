package com.assiance.alm.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.assiance.alm.AlarmData
import com.assiance.alm.AlmContract
import com.assiance.alm.AlmReceivers
import com.assiance.alm.AlmRepository
import com.assiance.alm.ReminderData
import com.assiance.alm.ReminderKind
import com.assiance.alm.TodoData
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * alm 首页（原 `MainActivityAlm`）。
 *
 * 与原实现的对应关系：
 * - 顶部日期/时钟：原来是 `Handler.postDelayed` 每秒刷新，这里换成 `LaunchedEffect` + `delay(1000)`。
 * - 「闹钟 / 待办」两个标签：原来是两个 MaterialButton + 手写的指示器动画，这里换成 M3 的 [TabRow]。
 * - 两个列表：2026-09-23 从 XML 的 `AlarmAdapter` / `TodoAdapter` 重写成 Compose
 *   （见 [AlarmListView] / [TodoListView]），改动缘由是液态玻璃用不到 XML View 上。
 *   侧滑删除、长按、开关、已完成不能侧滑等行为逐条对齐，出处在 AlmListViews.kt 标注。
 * - 右下角的「新增」按钮：换成 [DraggableAddFab]（Compose 拖动），行为对齐见该文件注释。
 * - 生命周期：原来在 `onResume` 里 `loadAlarms()` + `loadTodos()`，这里用 `LifecycleEventEffect`。
 * - 广播注册与通知渠道：原来在 `onCreate` 里做一次，这里在首次组合时做一次，见 [AlmReceivers]。
 */
@Composable
internal fun AlmHomeScreen(navController: NavController) {
    val context = LocalContext.current

    var alarms by remember { mutableStateOf<List<AlarmData>>(emptyList()) }
    var todos by remember { mutableStateOf<List<TodoData>>(emptyList()) }
    var reminders by remember { mutableStateOf<List<ReminderData>>(emptyList()) }
    var currentTab by rememberSaveable { mutableStateOf(TAB_ALARM) }

    fun refresh() {
        alarms = AlmRepository.loadAlarms(context)
        todos = AlmRepository.loadTodos(context)
        reminders = AlmRepository.loadReminders(context)
    }

    // 通知渠道 + 动态注册广播（等价于原 Activity 的 onCreate）
    LaunchedEffect(Unit) {
        AlmRepository.createAlarmNotificationChannel(context)
        AlmReceivers.ensureRegistered(context)
        refresh()
    }

    // 等价于原 Activity 的 onResume
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        refresh()
    }

    // 定时提醒触发/停用后 Receiver 会广播这个 action：重新读一遍列表，
    // 让「下次」显示新时间，而不是停在刚刚过去的那一刻。
    var reminderRefreshNonce by remember { mutableStateOf(0) }
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                refresh()
                reminderRefreshNonce++
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(AlmContract.ALARM_STATUS_CHANGED_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }

    // 提醒 tab 可见时每 30 秒重算一次「下次」：不依赖广播是否按时到达，
    // 也保证用户停留在页面上时，时间过了之后显示会自己更新。
    LaunchedEffect(currentTab) {
        if (currentTab == TAB_REMINDER) {
            while (true) {
                reminderRefreshNonce++
                delay(30_000)
            }
        }
    }

    // ---------------------------------------------------------------- 待删除确认
    var pendingDeleteAlarm by remember { mutableStateOf<AlarmData?>(null) }
    var pendingDeleteTodo by remember { mutableStateOf<TodoData?>(null) }
    var pendingDeleteReminder by remember { mutableStateOf<ReminderData?>(null) }

    pendingDeleteAlarm?.let { alarm ->
        AlertDialog(
            onDismissRequest = { pendingDeleteAlarm = null },
            title = { Text("删除闹钟") },
            text = { Text("确定要删除这个闹钟吗？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteAlarm = null
                    AlmRepository.cancelAlarm(context, alarm)
                    alarms = alarms - alarm
                    AlmRepository.saveAlarms(context, alarms)
                    Toast.makeText(context, "闹钟已删除", Toast.LENGTH_SHORT).show()
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAlarm = null }) { Text("取消") }
            },
        )
    }

    pendingDeleteTodo?.let { todo ->
        AlertDialog(
            onDismissRequest = { pendingDeleteTodo = null },
            title = { Text("删除待办") },
            text = { Text("确定要删除这个待办事项吗？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteTodo = null
                    AlmRepository.cancelTodoReminder(context, todo.id)
                    todos = todos - todo
                    AlmRepository.saveTodos(context, todos)
                    Toast.makeText(context, "待办已删除", Toast.LENGTH_SHORT).show()
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteTodo = null }) { Text("取消") }
            },
        )
    }

    pendingDeleteReminder?.let { reminder ->
        AlertDialog(
            onDismissRequest = { pendingDeleteReminder = null },
            title = { Text("删除提醒") },
            text = { Text("确定要删除这条定时提醒吗？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteReminder = null
                    AlmRepository.deleteReminder(context, reminder.id)
                    reminders = reminders - reminder
                    Toast.makeText(context, "提醒已删除", Toast.LENGTH_SHORT).show()
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteReminder = null }) { Text("取消") }
            },
        )
    }

    // ---------------------------------------------------------------- 悬浮窗权限
    var showOverlayDialog by rememberSaveable { mutableStateOf(false) }
    var overlayAsked by rememberSaveable { mutableStateOf(false) }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !Settings.canDrawOverlays(context)
        ) {
            Toast.makeText(
                context,
                "需要悬浮窗权限来显示闹钟提醒，请在设置中开启",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    LaunchedEffect(Unit) {
        if (!overlayAsked &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            !Settings.canDrawOverlays(context)
        ) {
            overlayAsked = true
            showOverlayDialog = true
        }
    }

    if (showOverlayDialog) {
        AlertDialog(
            onDismissRequest = { showOverlayDialog = false },
            title = { Text("需要悬浮窗权限") },
            text = { Text("为了在闹钟响起时显示提醒窗口，需要您授予悬浮窗权限。") },
            confirmButton = {
                TextButton(onClick = {
                    showOverlayDialog = false
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}"),
                    )
                    overlayPermissionLauncher.launch(intent)
                }) { Text("去设置") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showOverlayDialog = false
                    Toast.makeText(
                        context,
                        "未授予悬浮窗权限，闹钟提醒可能无法正常显示",
                        Toast.LENGTH_LONG,
                    ).show()
                }) { Text("取消") }
            },
        )
    }

    // ---------------------------------------------------------------- 时钟
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000L)
        }
    }
    val dateFormatter = remember { SimpleDateFormat("yyyy年MM月dd日 EEEE", Locale.CHINESE) }
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.CHINESE) }
    val calendar = remember(now) { Calendar.getInstance().apply { timeInMillis = now } }

    // ---------------------------------------------------------------- 界面
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color.Transparent,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .onSizeChanged { containerSize = it },
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(top = 8.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = dateFormatter.format(calendar.time),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = timeFormatter.format(calendar.time),
                        style = MaterialTheme.typography.displayMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            // 原实现：点时间进历史记录；失败时 Toast 提示
                            try {
                                navController.navigate(AlmRoutes.CALENDAR)
                            } catch (e: Exception) {
                                Toast.makeText(
                                    context,
                                    "打开日历失败: ${e.message}",
                                    Toast.LENGTH_SHORT,
                                ).show()
                                e.printStackTrace()
                            }
                        },
                    )
                }

                // PrimaryTabRow 是 material3 1.4.0 里 TabRow 的替代：指示器由「通栏细下划线」
                // 变成「贴合文字宽度的圆角粗条」，这是本次升级引入的唯一视觉变化，属有意为之。
                //
                // containerColor 必须显式置透明：它的默认值是 TabRowDefaults.primaryContainerColor
                // （不透明的 surface），会在全 App 的渐变背景上留下一条实色横带。
                PrimaryTabRow(
                    selectedTabIndex = currentTab,
                    containerColor = Color.Transparent,
                ) {
                    Tab(
                        selected = currentTab == TAB_ALARM,
                        onClick = { currentTab = TAB_ALARM },
                        text = { Text("闹钟") },
                    )
                    Tab(
                        selected = currentTab == TAB_TODO,
                        onClick = { currentTab = TAB_TODO },
                        text = { Text("待办") },
                    )
                    Tab(
                        selected = currentTab == TAB_REMINDER,
                        onClick = { currentTab = TAB_REMINDER },
                        text = { Text("提醒") },
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    // 原实现是两个列表都装在 ViewFlipper 里同时保活、切标签只切显示，
                    // 所以各自的滚动位置都在。这里等价处理：两个列表都常驻组合树，只切可见性。
                    //
                    // 必须「常驻」的原因：列表一旦离开组合，它的滚动状态就没了。
                    // 走 AndroidView 桥接的（如历史列表）会被 compose-ui 的
                    // AndroidViewHolder.onDetach → removeAllViewsInLayout 把承载的
                    // RecyclerView 整个摘掉，LinearLayoutManager 的位置随之丢失；
                    // 这里的 LazyColumn 同理，rememberLazyListState 是跟着组合走的。
                    // 隐藏用 alpha 而不是 size(0)/GONE：alpha 只落在绘制层，完全不碰 View 的
                    // measure/layout，RecyclerView 不受任何打扰（且 alpha == 1f 时 Compose
                    // 直接返回原 Modifier，可见的那份连图层都不会多出来）。
                    // zIndex 让可见的那份压在上层：两层都会进命中路径，但上层转发给自己那个
                    // Android View 后会把指针事件整个消费掉，隐藏那份在 PointerInteropFilter
                    // 里检测到已消费就停止转发，所以不会出现「滑到看不见的列表上」。
                    KeepAlivePane(visible = currentTab == TAB_TODO) {
                        TodoListView(
                            todos = todos,
                            onDeleteClick = { pendingDeleteTodo = it },
                            onToggleClick = { todo, isCompleted ->
                                val index = todos.indexOf(todo)
                                if (index != -1) {
                                    val updated = todo.copy(
                                        isCompleted = isCompleted,
                                        completedTime = if (isCompleted) {
                                            System.currentTimeMillis()
                                        } else {
                                            null
                                        },
                                    )
                                    if (isCompleted) {
                                        AlmRepository.cancelTodoReminder(context, todo.id)
                                    }
                                    // 与原实现一致：按完成状态、截止时间重排后再落库
                                    todos = todos.toMutableList().also { list ->
                                        list[index] = updated
                                        list.sortWith(
                                            compareBy<TodoData> { it.isCompleted }
                                                .thenBy { it.dueTime ?: Long.MAX_VALUE }
                                        )
                                    }
                                    AlmRepository.saveTodos(context, todos)
                                }
                            },
                            onTodoClick = { todo ->
                                navController.navigate(
                                    AlmRoutes.todoSetting(
                                        todoId = todo.id,
                                        title = todo.title,
                                        description = todo.description,
                                        startTime = todo.startTime ?: -1L,
                                        dueTime = todo.dueTime ?: -1L,
                                        startRingtoneUri = todo.startRingtoneUri,
                                        dueRingtoneUri = todo.dueRingtoneUri,
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    KeepAlivePane(visible = currentTab == TAB_ALARM) {
                        AlarmListView(
                            alarms = alarms,
                            onDeleteClick = { pendingDeleteAlarm = it },
                            onToggleClick = { alarm, isEnabled ->
                                val index = alarms.indexOf(alarm)
                                if (index != -1) {
                                    val updated = alarm.copy(isEnabled = isEnabled)
                                    if (isEnabled) {
                                        AlmRepository.setAlarm(context, updated)
                                    } else {
                                        AlmRepository.cancelAlarm(context, updated)
                                    }
                                    alarms = alarms.toMutableList().also { it[index] = updated }
                                    AlmRepository.saveAlarms(context, alarms)
                                }
                            },
                            onAlarmClick = { alarm ->
                                navController.navigate(
                                    AlmRoutes.alarmSetting(
                                        alarmId = alarm.id,
                                        alarmTime = alarm.timeInMillis,
                                        ringtoneUri = alarm.ringtoneUri,
                                    )
                                )
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    KeepAlivePane(visible = currentTab == TAB_REMINDER) {
                        ReminderListView(
                            reminders = reminders,
                            onDeleteClick = { pendingDeleteReminder = it },
                            onToggleClick = { reminder, enabled ->
                                if (enabled) {
                                    val updated = reminder.copy(isEnabled = true)
                                    if (AlmRepository.setReminder(context, updated)) {
                                        reminders = reminders.map {
                                            if (it.id == reminder.id) updated else it
                                        }
                                        AlmRepository.saveReminders(context, reminders)
                                    } else {
                                        Toast.makeText(
                                            context,
                                            "该提醒没有可触发的未来时间，无法启用",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                } else {
                                    AlmRepository.cancelScheduledReminder(context, reminder.id)
                                    val updated = reminder.copy(isEnabled = false)
                                    reminders = reminders.map {
                                        if (it.id == reminder.id) updated else it
                                    }
                                    AlmRepository.saveReminders(context, reminders)
                                }
                            },
                            onReminderClick = { reminder ->
                                when (reminder.kind) {
                                    ReminderKind.CRON -> navController.navigate(
                                        AlmRoutes.cronReminderSetting(
                                            reminderId = reminder.id,
                                            title = reminder.title,
                                            cron = reminder.cronExpression,
                                            ringMode = reminder.ringMode.name,
                                        )
                                    )

                                    ReminderKind.INTERVAL -> navController.navigate(
                                        AlmRoutes.intervalReminderSetting(
                                            reminderId = reminder.id,
                                            title = reminder.title,
                                            startMillis = reminder.startTimeMillis,
                                            endMillis = reminder.endTimeMillis,
                                            intervalMinutes = reminder.intervalMinutes,
                                            ringMode = reminder.ringMode.name,
                                        )
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            refreshNonce = reminderRefreshNonce,
                        )
                    }
                }
            }

            DraggableAddFab(
                isAlarmTab = currentTab == TAB_ALARM,
                isReminderTab = currentTab == TAB_REMINDER,
                containerSize = containerSize,
                onClick = {
                    navController.navigate(
                        when (currentTab) {
                            TAB_ALARM -> AlmRoutes.alarmSetting()
                            TAB_TODO -> AlmRoutes.todoSetting()
                            // 新建统一走「时间段 + 间隔」；旧 cron 提醒仍可从列表点进去编辑
                            else -> AlmRoutes.intervalReminderSetting()
                        }
                    )
                },
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}

/**
 * 常驻组合树、只切可见性的容器 —— 对应原 `ViewFlipper` 的语义。
 *
 * 与 `when (tab) { ... }` 的区别：内容始终留在组合里，`AndroidView` 不会走到 onDetach，
 * 承载的 `RecyclerView` 因此不离开视图树，`layoutManager` 的滚动位置不会被重建丢掉。
 *
 * 隐藏用 `alpha` 而不是 `size(0.dp)`/`GONE`：后者会改变 View 的测量结果，RecyclerView 会被
 * 以 0 尺寸重新布局，滚动位置反而保不住。
 */
@Composable
private fun KeepAlivePane(
    visible: Boolean,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(if (visible) 1f else 0f)
            .alpha(if (visible) 1f else 0f),
    ) {
        content()
    }
}

private const val TAB_ALARM = 0
private const val TAB_TODO = 1
private const val TAB_REMINDER = 2
