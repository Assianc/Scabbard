package com.assiance.alm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import android.app.Notification

class AlarmReceiver : BroadcastReceiver() {
    companion object {
        private var instance: AlarmReceiver? = null
        private var mediaPlayer: MediaPlayer? = null
        private var vibrator: Vibrator? = null
        private var alarmHandler: Handler? = null
        
        fun getInstance(): AlarmReceiver {
            if (instance == null) {
                instance = AlarmReceiver()
            }
            return instance!!
        }
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        
        when (intent.action) {
            AlmContract.ALARM_STOP_ACTION -> {
                stopAlarm()
                // 停止闹钟时撤销「闹钟时间到了」通知。
                // 原实现里这条通知从未弹出过（原因见下面 ALARM_ACTION 分支的注释），因此没有
                // 配套的撤销代码；接通通知后若不在停止路径撤销，用户停止闹钟后会留下一条僵尸
                // 通知。TodoReminderReceiver 的停止分支已有同样的做法。
                (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                    .cancel(AlmContract.NOTIFICATION_ID)
            }
            AlmContract.CRON_REMINDER_ACTION,
            AlmContract.INTERVAL_REMINDER_ACTION -> {
                val reminderId = intent.getIntExtra("reminder_id", -1)
                val fallbackTitle = intent.getStringExtra("reminder_title").orEmpty()
                val ringtoneUri = intent.getStringExtra("ringtone_uri")
                val reminder = if (reminderId != -1) {
                    AlmRepository.loadReminders(context).firstOrNull { it.id == reminderId }
                } else {
                    null
                }
                val title = reminder?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
                val triggerTime = intent.getLongExtra("trigger_time", System.currentTimeMillis())

                // 时间段提醒的最后一次：提醒模式也改用闹铃，让用户明确知道这个时段结束了。
                val isLastIntervalTrigger = reminder != null &&
                    reminder.kind == ReminderKind.INTERVAL &&
                    nextIntervalTrigger(reminder, triggerTime) == null
                val effectiveMode = if (
                    reminder?.ringMode == ReminderMode.NOTIFY && isLastIntervalTrigger
                ) {
                    ReminderMode.ALARM
                } else {
                    reminder?.ringMode ?: ReminderMode.ALARM
                }
                val floatingTitle = if (isLastIntervalTrigger) {
                    title.ifBlank { "定时提醒" } + "（最后一次）"
                } else {
                    title
                }

                when (effectiveMode) {
                    ReminderMode.ALARM -> {
                        // 原来的行为：循环响铃 + 悬浮窗，由用户点「停止」结束。
                        playAlarm(context, ringtoneUri)
                        context.startService(
                            Intent(context, AlarmFloatingService::class.java).apply {
                                putExtra(AlarmFloatingService.EXTRA_REMINDER_TITLE, floatingTitle)
                            },
                        )
                        AlmRepository.createCronReminderNotificationChannel(context)
                        AlmNotifications.showCronReminderTriggered(context, floatingTitle)
                    }

                    ReminderMode.NOTIFY -> {
                        // 只「滴滴」两声 + 一条静音通知：不弹悬浮窗、不需要用户回应。
                        playBeepTwice()
                        AlmRepository.createCronReminderNotificationChannel(context)
                        AlmNotifications.showCronReminderTriggered(
                            context,
                            title,
                            silent = true,
                        )
                    }
                }

                // AlarmManager 的 PendingIntent 触发后不会自动重复，两种模式都要重排。
                // 时间段提醒排到结束时间之后时 setReminder 返回 false，自动停用。
                if (reminder != null && reminder.isEnabled) {
                    if (!AlmRepository.setReminder(context, reminder)) {
                        AlmRepository.upsertReminder(
                            context,
                            reminder.copy(isEnabled = false),
                            isEditing = true,
                        )
                    }
                }

                // 通知首页刷新列表：触发后「下次」已经变成新时间，界面上的旧值
                // 如果不刷新会一直停在刚过去的那个时刻。
                context.sendBroadcast(Intent(AlmContract.ALARM_STATUS_CHANGED_ACTION))
            }

            AlmContract.ALARM_ACTION -> {
                val ringtoneUri = intent.getStringExtra("ringtone_uri")
                val isRepeating = intent.getBooleanExtra("is_repeating", true)
                
                playAlarm(context, ringtoneUri)
                context.startService(Intent(context, AlarmFloatingService::class.java))

                // 「闹钟时间到了！」通知。内容是 `AlmNotifications` 里原样搬运的
                // `MainActivityAlm.showNotification()`，一个字都没改；渠道 "AlarmChannel"
                // 由 `AlmRepository.createAlarmNotificationChannel()` 创建（首页组合时调用，
                // 能设闹钟就必然已经建过）。
                //
                // 原来这条通知挂在一个**从未 registerReceiver** 的内部 receiver 上，所以
                // 从来没弹出过 —— 这里把它接到真实的闹钟触发点，是本次接通通知的**唯一新增**。
                // 点击通知回到 alm 首页（路由 AlmRoutes.HOME，冷启动直接作为起始页）。
                AlmNotifications.showAlarmTriggered(context)
                
                // 如果是单次（非重复）闹钟，响铃后自动将状态更新为 false
                if (!isRepeating) {
                    // 从 Intent 传入 alarm_id
                    val alarmId = intent.getIntExtra("alarm_id", -1)
                    if (alarmId != -1) {
                        val prefs = context.getSharedPreferences(AlmContract.ALARM_PREFS, Context.MODE_PRIVATE)
                        val alarmsJson = prefs.getString(AlmContract.ALARM_LIST_KEY, "[]")
                        try {
                            val jsonArray = org.json.JSONArray(alarmsJson)
                            for (i in 0 until jsonArray.length()) {
                                val obj = jsonArray.getJSONObject(i)
                                if (obj.getInt("id") == alarmId) {
                                    // 将单次闹钟标记为禁用
                                    obj.put("isEnabled", false)
                                    break
                                }
                            }
                            prefs.edit()
                                .putString(AlmContract.ALARM_LIST_KEY, jsonArray.toString())
                                .apply()
                            // 发送广播通知界面更新状态
                            context.sendBroadcast(Intent(AlmContract.ALARM_STATUS_CHANGED_ACTION))
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                }
            }
        }
    }

    /**
     * 「提醒模式」的两声短提示音。
     *
     * 用 ToneGenerator 而不是 MediaPlayer：这里只要两声短促的「滴」，不需要加载铃声、
     * 不需要循环，也不参与闹钟的停止逻辑。
     */
    private fun playBeepTwice() {
        try {
            // 走闹钟流：独立音量，手机静音/勿扰下通常仍会响；提醒模式要求能听到。
            val tone = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 250)
            Log.d("CronReminder", "提醒模式：播放第一声")

            val handler = Handler(Looper.getMainLooper())
            handler.postDelayed({
                try {
                    tone.startTone(ToneGenerator.TONE_PROP_BEEP, 250)
                    Log.d("CronReminder", "提醒模式：播放第二声")
                } catch (_: Exception) {
                    // ignore
                }
            }, 400L)
            handler.postDelayed({
                try {
                    tone.release()
                } catch (_: Exception) {
                    // ignore
                }
            }, 1200L)
        } catch (e: Exception) {
            Log.e("CronReminder", "提醒模式提示音播放失败", e)
        }
    }

    private fun playAlarm(context: Context, ringtoneUri: String?) {
        // 确保先停止之前的闹钟
        stopAlarm()
        
        try {
            // 获取铃声URI
            val soundUri = if (ringtoneUri != null) {
                Uri.parse(ringtoneUri)
            } else {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            }

            // 创建并配置 MediaPlayer
            mediaPlayer = MediaPlayer().apply {
                setDataSource(context, soundUri)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                isLooping = true
                setOnPreparedListener { mp ->
                    mp.start()
                }
                prepareAsync()
            }

            // 设置振动
            vibrator = (context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrate(VibrationEffect.createWaveform(
                        longArrayOf(0, 1000, 1000),
                        0
                    ))
                } else {
                    @Suppress("DEPRECATION")
                    vibrate(longArrayOf(0, 1000, 1000), 0)
                }
            }

            // 设置超时自动停止（30分钟）
            alarmHandler = Handler(Looper.getMainLooper())
            alarmHandler?.postDelayed({
                stopAlarm()
            }, 30 * 60 * 1000L)

        } catch (e: Exception) {
            e.printStackTrace()
            // 如果播放失败，确保清理资源
            stopAlarm()
        }
    }

    private fun stopAlarm() {
        try {
            mediaPlayer?.apply {
                if (isPlaying) {
                    stop()
                }
                reset()
                release()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            mediaPlayer = null
        }

        vibrator?.cancel()
        vibrator = null

        alarmHandler?.removeCallbacksAndMessages(null)
        alarmHandler = null
    }
} 