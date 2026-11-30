package com.local.tasknotescompanion.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.local.tasknotescompanion.MainActivity
import com.local.tasknotescompanion.R
import com.local.tasknotescompanion.RichReminderActivity
import com.local.tasknotescompanion.RichReminderAudioService
import com.local.tasknotescompanion.data.ScheduledNotificationDao
import com.local.tasknotescompanion.data.ScheduledNotificationEntity
import com.local.tasknotescompanion.data.TaskMappingStore
import com.local.tasknotescompanion.data.TaskDao
import com.local.tasknotescompanion.data.toRecord
import com.local.tasknotescompanion.domain.ResolvedReminder
import com.local.tasknotescompanion.domain.alarmAlert
import com.local.tasknotescompanion.domain.reminderDismissedThrough
import com.local.tasknotescompanion.domain.TaskRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.io.File

class ReminderScheduler(
    private val context: Context,
    private val scheduledDao: ScheduledNotificationDao,
    private val taskDao: TaskDao,
    private val mappingStore: TaskMappingStore,
    private val preferencesStore: NotificationPreferencesStore,
    private val resolver: ReminderResolver = ReminderResolver(),
) {
    private val schedulingMutex = Mutex()
    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    suspend fun rescheduleTask(task: TaskRecord) = withContext(Dispatchers.IO) {
        schedulingMutex.withLock { rescheduleTaskLocked(task) }
    }

    private suspend fun rescheduleTaskLocked(task: TaskRecord, arm: Boolean = true) {
        cancelTaskLocked(task.id, includeSnoozes = false)
        val rows = resolveRows(task)
        scheduledDao.insertAll(rows)
        if (arm) armNextAlarmLocked()
        Log.i(TAG, "Scheduled ${rows.size} reminders for ${task.id}")
    }

    private fun resolveRows(task: TaskRecord): List<ScheduledNotificationEntity> =
        resolver.resolveUpcoming(task, preferencesStore.load())
            .mapNotNull { it.nextRepeatOccurrenceIfNeeded(dismissedThrough = task.reminderDismissedThrough) }
            .filter { it.isSchedulable() && it.triggerAt.toMillis() > task.reminderDismissedThrough }
            .map { it.toEntity("task") }

    suspend fun cancelTask(taskId: String) = withContext(Dispatchers.IO) {
        schedulingMutex.withLock { cancelTaskLocked(taskId); armNextAlarmLocked() }
    }

    private suspend fun cancelTaskLocked(taskId: String, includeSnoozes: Boolean = true) {
        scheduledDao.byTask(taskId).filter { includeSnoozes || it.kind != "snooze" }.forEach {
            cancelRow(it)
        }
        if (includeSnoozes) scheduledDao.deleteByTask(taskId) else scheduledDao.deleteTaskReminders(taskId)
    }

    suspend fun rescheduleAll(tasks: List<TaskRecord>) = withContext(Dispatchers.IO) {
        schedulingMutex.withLock {
            // Keep snoozes when a vault scan rebuilds the ordinary task reminders.
            val supplied = tasks.associateBy { it.id }
            val current = taskDao.snapshot().map { row ->
                supplied[row.id]?.takeIf { it.modifiedAt == row.modifiedAt } ?: row.toRecord()
            }
            val rows = current.flatMap { resolveRows(it) }
            val openTaskIds = current.filterNot { it.isDone }.map { it.id }.toSet()
            scheduledDao.all().forEach {
                cancelRow(it)
                if (it.kind == "snooze" && it.taskId !in openTaskIds) scheduledDao.deleteById(it.id)
            }
            scheduledDao.replaceOrdinaryReminders(rows)
            armNextAlarmLocked()
            Log.i(TAG, "Rebuilt reminder queue: ${rows.size} reminders for ${current.size} tasks")
        }
    }

    suspend fun scheduleSnooze(task: TaskRecord, minutes: Long, label: String) = withContext(Dispatchers.IO) {
        val trigger = if (minutes == TOMORROW_MINUTES) {
            LocalDate.now().plusDays(1).atTime(LocalTime.of(9, 0))
        } else {
            LocalDateTime.now().plusMinutes(minutes)
        }
        val alert = task.alarmAlert(null)
        val row = ScheduledNotificationEntity(
            id = "queue:snooze:${task.id}:${System.currentTimeMillis()}",
            taskId = task.id,
            taskPath = task.path,
            taskTitle = task.title,
            reminderId = "snooze",
            triggerAtMillis = trigger.toMillis(),
            kind = "snooze",
            description = label,
            repeatEveryMillis = null,
            repeatUntilCompleted = false,
            repeatWindows = null,
            alertStyle = alert?.style,
            alertNote = alert?.note,
            alertImage = alert?.image,
            alertVideo = alert?.video,
            alertAudio = alert?.audio,
            alertAudioLoop = alert?.audioLoop ?: true,
            alertAudioUntil = alert?.audioUntil,
            alertAllowOverlay = alert?.allowOverlay ?: false,
        )
        schedulingMutex.withLock {
            scheduledDao.insertAll(listOf(row))
            armNextAlarmLocked()
        }
    }

    suspend fun showAlarmNotification(intent: Intent) = withContext(Dispatchers.IO) {
        schedulingMutex.withLock {
            val id = intent.getStringExtra(EXTRA_SCHEDULE_ID) ?: return@withLock
            val stored = scheduledDao.findById(id)
            if (stored == null || stored.triggerAtMillis != intent.getLongExtra(EXTRA_TRIGGER_AT_MILLIS, 0L)) {
                Log.i(TAG, "Ignored obsolete delivery $id")
                armNextAlarmLocked()
                return@withLock
            }
            // Drain simultaneous alarms in this wake-up; a second idle alarm can be throttled.
            var row: ScheduledNotificationEntity? = stored
            try {
                while (row != null) {
                    val delivered = row
                    Log.i(TAG, "Showing notification ${delivered.id} at ${System.currentTimeMillis()}")
                    runCatching {
                        showTaskNotification(delivered)
                        if (delivered.hasRichAlert()) showRichReminder(delivered)
                    }.onFailure { Log.e(TAG, "Could not display ${delivered.id}", it) }
                    advanceDeliveredLocked(Intent().putReminderExtras(delivered))
                    row = scheduledDao.next()?.takeIf { it.triggerAtMillis <= System.currentTimeMillis() }
                }
            } finally { armNextAlarmLocked() }
        }
    }

    private suspend fun scheduleNextRepeatIfNeeded(intent: Intent) = withContext(Dispatchers.IO) {
        val repeatEveryMillis = intent.getLongExtra(EXTRA_REPEAT_EVERY_MILLIS, 0L).takeIf { it > 0L } ?: return@withContext
        if (!intent.getBooleanExtra(EXTRA_REPEAT_UNTIL_COMPLETED, false)) return@withContext
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return@withContext
        val task = taskDao.findById(taskId)?.toRecord() ?: return@withContext
        if (task.isDone) {
            Log.i(TAG, "Not repeating ${intent.getStringExtra(EXTRA_SCHEDULE_ID)} because $taskId is complete")
            return@withContext
        }
        val deliveredAt = intent.getLongExtra(EXTRA_TRIGGER_AT_MILLIS, System.currentTimeMillis())
        val repeatWindows = intent.getStringExtra(EXTRA_REPEAT_WINDOWS)
        val nextAt = nextRepeatMillis(
            deliveredAt = deliveredAt,
            repeatEveryMillis = repeatEveryMillis,
            nowMillis = System.currentTimeMillis(),
            repeatWindows = repeatWindows,
        )
        val reminderId = intent.getStringExtra(EXTRA_REMINDER_ID) ?: "repeat"
        val nextRow = ScheduledNotificationEntity(
            id = "queue:${taskId.length}:$taskId:$reminderId:repeat:$nextAt",
            taskId = task.id,
            taskPath = task.path,
            taskTitle = task.title,
            reminderId = reminderId,
            triggerAtMillis = nextAt,
            kind = intent.getStringExtra(EXTRA_KIND) ?: "reminder",
            description = intent.getStringExtra(EXTRA_DESCRIPTION),
            repeatEveryMillis = repeatEveryMillis,
            repeatUntilCompleted = true,
            repeatWindows = repeatWindows,
            alertStyle = intent.getStringExtra(EXTRA_ALERT_STYLE),
            alertNote = intent.getStringExtra(EXTRA_ALERT_NOTE),
            alertImage = intent.getStringExtra(EXTRA_ALERT_IMAGE),
            alertVideo = intent.getStringExtra(EXTRA_ALERT_VIDEO),
            alertAudio = intent.getStringExtra(EXTRA_ALERT_AUDIO),
            alertAudioLoop = intent.getBooleanExtra(EXTRA_ALERT_AUDIO_LOOP, true),
            alertAudioUntil = intent.getStringExtra(EXTRA_ALERT_AUDIO_UNTIL),
            alertAllowOverlay = intent.getBooleanExtra(EXTRA_ALERT_ALLOW_OVERLAY, false),
        )
        scheduledDao.insertAll(listOf(nextRow))
        Log.i(TAG, "Scheduled repeat reminder ${nextRow.id} at $nextAt")
    }

    suspend fun onReminderDelivered(intent: Intent) = withContext(Dispatchers.IO) {
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return@withContext
        val scheduleId = intent.getStringExtra(EXTRA_SCHEDULE_ID) ?: return@withContext
        schedulingMutex.withLock {
            // The receiver and rich service can both acknowledge the same delivery.
            val stored = scheduledDao.findById(scheduleId) ?: return@withLock
            if (stored.triggerAtMillis != intent.getLongExtra(EXTRA_TRIGGER_AT_MILLIS, 0L)) return@withLock
            advanceDeliveredLocked(intent)
            armNextAlarmLocked()
        }
    }

    private suspend fun advanceDeliveredLocked(intent: Intent) {
        val scheduleId = intent.getStringExtra(EXTRA_SCHEDULE_ID) ?: return
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        scheduledDao.deleteById(scheduleId)
        val task = taskDao.findById(taskId)?.toRecord()
        if (task?.recurrence?.rrule != null && !task.isDone) {
            rescheduleTaskLocked(task, arm = false)
        } else {
            scheduleNextRepeatIfNeeded(intent)
        }
    }

    fun showDailySummary(today: Int, overdue: Int, upcoming: Int) {
        if (!canPostNotifications()) return
        val count = today + overdue
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Task summary")
            .setContentText("$today today, $overdue overdue, $upcoming upcoming")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$today tasks today\n$overdue overdue\n$upcoming upcoming"))
            .setNumber(count)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(DAILY_SUMMARY_ID, notification)
        } catch (denied: SecurityException) {
            Log.w(TAG, "Notification permission was revoked before posting", denied)
        }
    }

    private fun showTaskNotification(row: ScheduledNotificationEntity) {
        if (!canPostNotifications()) {
            Log.w(TAG, "Notifications are not enabled; skipping ${row.id}")
            return
        }
        val completeIntent = actionIntent(ACTION_COMPLETE, row, "complete-${row.taskId}".hashCode())
        val snooze10 = actionIntent(ACTION_SNOOZE_10, row, "snooze10-${row.id}".hashCode())
        val snooze30 = actionIntent(ACTION_SNOOZE_30, row, "snooze30-${row.id}".hashCode())
        val snooze1h = actionIntent(ACTION_SNOOZE_1H, row, "snooze1h-${row.id}".hashCode())
        val tomorrow = actionIntent(ACTION_SNOOZE_TOMORROW, row, "tomorrow-${row.id}".hashCode())
        val openTask = PendingIntent.getActivity(
            context,
            "open-${row.taskId}".hashCode(),
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_TASK)
                .putExtra(EXTRA_TASK_ID, row.taskId)
                .putExtra(EXTRA_TASK_PATH, row.taskPath)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hasRichAlert = row.hasRichAlert()
        val fullScreen = if (hasRichAlert) {
            PendingIntent.getActivity(
                context,
                "rich-${row.id}".hashCode(),
                Intent(context, RichReminderActivity::class.java)
                    .setAction(ACTION_RICH_REMINDER)
                    .putReminderExtras(row)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            null
        }
        val channelId = if (hasRichAlert) RICH_STATUS_CHANNEL_ID else CHANNEL_ID
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(row.taskTitle)
            .setContentText(row.description ?: row.kind.defaultNotificationText())
            .setPriority(if (hasRichAlert) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (hasRichAlert) NotificationCompat.CATEGORY_STATUS else NotificationCompat.CATEGORY_ALARM)
            .setDefaults(if (hasRichAlert) 0 else NotificationCompat.DEFAULT_ALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openTask)
            .setAutoCancel(true)
            .setOnlyAlertOnce(hasRichAlert)
            .setSilent(hasRichAlert)
            .addAction(R.drawable.ic_launcher_foreground, "Complete", completeIntent)
            .addAction(R.drawable.ic_launcher_foreground, "10m", snooze10)
            .addAction(R.drawable.ic_launcher_foreground, "30m", snooze30)
            .addAction(R.drawable.ic_launcher_foreground, "1h", snooze1h)
            .addAction(R.drawable.ic_launcher_foreground, "Tomorrow", tomorrow)
            .apply {
                if (hasRichAlert) {
                    setTimeoutAfter(RICH_STATUS_TIMEOUT_MS)
                } else if (fullScreen != null) {
                    setFullScreenIntent(fullScreen, true)
                }
            }
            .build()
        try {
            NotificationManagerCompat.from(context).notify(row.id.hashCode(), notification)
        } catch (denied: SecurityException) {
            Log.w(TAG, "Notification permission was revoked before posting", denied)
        }
    }

    private fun showRichReminder(row: ScheduledNotificationEntity) {
        ContextCompat.startForegroundService(
            context,
            Intent(context, RichReminderAudioService::class.java)
                .setAction(RichReminderAudioService.ACTION_SHOW_RICH_REMINDER)
                .putReminderExtras(row),
        )
    }

    private fun actionIntent(action: String, row: ScheduledNotificationEntity, requestCode: Int): PendingIntent {
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, ReminderReceiver::class.java)
                .setAction(action)
                .putExtra(EXTRA_TASK_ID, row.taskId)
                .putExtra(EXTRA_SCHEDULE_ID, row.id)
                .putExtra(EXTRA_TASK_PATH, row.taskPath),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun queueIntent() = Intent(context, ReminderReceiver::class.java)
        .setAction(ACTION_SHOW).setData(Uri.parse("tasknotes://reminders/next"))

    private suspend fun armNextAlarmLocked() {
        val row = scheduledDao.next()
        if (row == null) {
            PendingIntent.getBroadcast(context, NEXT_ALARM_REQUEST, queueIntent(),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let { alarmManager.cancel(it) }
            return
        }
        // One system alarm drives the durable queue, regardless of calendar size.
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            NEXT_ALARM_REQUEST,
            queueIntent()
                .putExtra(EXTRA_SCHEDULE_ID, row.id)
                .putExtra(EXTRA_TASK_ID, row.taskId)
                .putExtra(EXTRA_TASK_PATH, row.taskPath)
                .putExtra(EXTRA_TASK_TITLE, row.taskTitle)
                .putExtra(EXTRA_REMINDER_ID, row.reminderId)
                .putExtra(EXTRA_KIND, row.kind)
                .putExtra(EXTRA_DESCRIPTION, row.description)
                .putExtra(EXTRA_TRIGGER_AT_MILLIS, row.triggerAtMillis)
                .putExtra(EXTRA_REPEAT_EVERY_MILLIS, row.repeatEveryMillis ?: 0L)
                .putExtra(EXTRA_REPEAT_UNTIL_COMPLETED, row.repeatUntilCompleted)
                .putExtra(EXTRA_REPEAT_WINDOWS, row.repeatWindows)
                .putReminderExtras(row),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, row.triggerAtMillis, pendingIntent)
            Log.i(TAG, "Scheduled inexact reminder ${row.id} at ${row.triggerAtMillis}")
        } else if (row.hasRichAlert()) {
            val showTask = PendingIntent.getActivity(context, NEXT_ALARM_REQUEST,
                Intent(context, MainActivity::class.java).setAction(ACTION_OPEN_TASK)
                    .putExtra(EXTRA_TASK_ID, row.taskId).putExtra(EXTRA_TASK_PATH, row.taskPath),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(row.triggerAtMillis, showTask), pendingIntent)
            Log.i(TAG, "Armed next overlay alarm ${row.id} at ${row.triggerAtMillis}")
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, row.triggerAtMillis, pendingIntent)
            Log.i(TAG, "Scheduled exact reminder ${row.id} at ${row.triggerAtMillis}")
        }
    }

    private fun cancelRow(row: ScheduledNotificationEntity) {
        // Per-row PendingIntents only existed before the durable queue migration.
        if (row.id.startsWith("queue:")) return
        val broadcastIntent = PendingIntent.getBroadcast(
            context,
            row.id.hashCode(),
            Intent(context, ReminderReceiver::class.java).setAction(ACTION_SHOW),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (broadcastIntent != null) alarmManager.cancel(broadcastIntent)
        val serviceIntent = richAlarmServicePendingIntent(row, PendingIntent.FLAG_NO_CREATE)
        if (serviceIntent != null) alarmManager.cancel(serviceIntent)
    }

    private fun richAlarmServicePendingIntent(
        row: ScheduledNotificationEntity,
        flags: Int,
    ): PendingIntent? {
        return PendingIntent.getForegroundService(
            context,
            "rich-alarm-${row.id}".hashCode(),
            Intent(context, RichReminderAudioService::class.java)
                .setAction(RichReminderAudioService.ACTION_SHOW_RICH_REMINDER)
                .putReminderExtras(row),
            flags or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun ResolvedReminder.toEntity(kind: String): ScheduledNotificationEntity {
        return ScheduledNotificationEntity(
            id = "queue:${taskId.length}:$taskId:$id",
            taskId = taskId,
            taskPath = taskPath,
            taskTitle = taskTitle,
            reminderId = id,
            triggerAtMillis = triggerAt.toMillis(),
            kind = source.ifBlank { kind },
            description = description,
            repeatEveryMillis = repeatEvery?.toMillis(),
            repeatUntilCompleted = repeatUntilCompleted,
            repeatWindows = raw.repeatWindowsValue(),
            alertStyle = alert?.style,
            alertNote = alert?.note,
            alertImage = alert?.image,
            alertVideo = alert?.video,
            alertAudio = alert?.audio,
            alertAudioLoop = alert?.audioLoop ?: true,
            alertAudioUntil = alert?.audioUntil,
            alertAllowOverlay = alert?.allowOverlay ?: false,
        )
    }

    private fun ScheduledNotificationEntity.hasRichAlert(): Boolean {
        return alertStyle == "fullscreen" || alertStyle == "alarm" ||
            !alertNote.isNullOrBlank() ||
            !alertImage.isNullOrBlank() ||
            !alertVideo.isNullOrBlank() ||
            !alertAudio.isNullOrBlank()
    }

    private fun Intent.putReminderExtras(row: ScheduledNotificationEntity): Intent {
        return putExtra(EXTRA_SCHEDULE_ID, row.id)
            .putExtra(EXTRA_TASK_ID, row.taskId)
            .putExtra(EXTRA_TASK_PATH, row.taskPath)
            .putExtra(EXTRA_TASK_TITLE, row.taskTitle)
            .putExtra(EXTRA_REMINDER_ID, row.reminderId)
            .putExtra(EXTRA_KIND, row.kind)
            .putExtra(EXTRA_DESCRIPTION, row.description)
            .putExtra(EXTRA_TRIGGER_AT_MILLIS, row.triggerAtMillis)
            .putExtra(EXTRA_REPEAT_EVERY_MILLIS, row.repeatEveryMillis ?: 0L)
            .putExtra(EXTRA_REPEAT_UNTIL_COMPLETED, row.repeatUntilCompleted)
            .putExtra(EXTRA_REPEAT_WINDOWS, row.repeatWindows)
            .putExtra(EXTRA_ALERT_STYLE, row.alertStyle)
            .putExtra(EXTRA_ALERT_NOTE, row.alertNote)
            .putExtra(EXTRA_ALERT_IMAGE, resolveVaultPath(row.alertImage))
            .putExtra(EXTRA_ALERT_VIDEO, resolveVaultPath(row.alertVideo))
            .putExtra(EXTRA_ALERT_AUDIO, resolveVaultPath(row.alertAudio))
            .putExtra(EXTRA_ALERT_AUDIO_LOOP, row.alertAudioLoop)
            .putExtra(EXTRA_ALERT_AUDIO_UNTIL, row.alertAudioUntil)
            .putExtra(EXTRA_ALERT_ALLOW_OVERLAY, row.alertAllowOverlay)
    }

    private fun resolveVaultPath(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val file = File(value)
        if (file.isAbsolute) return value
        return File(mappingStore.vaultPath(), value).absolutePath
    }

    private fun ResolvedReminder.nextRepeatOccurrenceIfNeeded(now: LocalDateTime = LocalDateTime.now(), dismissedThrough: Long = 0L): ResolvedReminder? {
        if (isSchedulable(now) && triggerAt.toMillis() > dismissedThrough) return this
        val repeat = repeatEvery ?: return this
        if (!repeatUntilCompleted || repeat.isZero || repeat.isNegative) return this
        val next = nextRepeatDateTime(
            deliveredAt = triggerAt,
            repeatEvery = repeat,
            now = maxOf(now, LocalDateTime.ofInstant(Instant.ofEpochMilli(dismissedThrough), ZoneId.systemDefault())),
            repeatWindows = raw.repeatWindowsValue(),
        )
        return copy(triggerAt = next)
    }

    private fun nextRepeatMillis(
        deliveredAt: Long,
        repeatEveryMillis: Long,
        nowMillis: Long,
        repeatWindows: String?,
    ): Long {
        val zone = ZoneId.systemDefault()
        val delivered = LocalDateTime.ofInstant(Instant.ofEpochMilli(deliveredAt), zone)
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zone)
        return nextRepeatDateTime(
            deliveredAt = delivered,
            repeatEvery = Duration.ofMillis(repeatEveryMillis),
            now = now,
            repeatWindows = repeatWindows,
        ).toMillis()
    }

    private fun nextRepeatDateTime(
        deliveredAt: LocalDateTime,
        repeatEvery: Duration,
        now: LocalDateTime,
        repeatWindows: String?,
    ): LocalDateTime {
        var next = deliveredAt.plus(repeatEvery)
        while (!next.isAfter(now)) next = next.plus(repeatEvery)
        val windows = repeatWindows.parseRepeatWindows()
        if (windows.isEmpty()) return next
        return nextInsideWindows(next, windows)
    }

    private fun nextInsideWindows(candidate: LocalDateTime, windows: List<RepeatWindow>): LocalDateTime {
        var day = candidate.toLocalDate()
        var cursor = candidate
        repeat(32) {
            windows.forEach { window ->
                val start = day.atTime(window.start)
                val end = day.atTime(window.end)
                when {
                    cursor.isBefore(start) || cursor == start -> return start
                    !cursor.isBefore(start) && !cursor.isAfter(end) -> return cursor
                }
            }
            day = day.plusDays(1)
            cursor = day.atStartOfDay()
        }
        return candidate
    }

    private fun String?.parseRepeatWindows(): List<RepeatWindow> {
        if (isNullOrBlank()) return emptyList()
        return split(';', ',')
            .mapNotNull { part ->
                val pieces = part.trim().split('-', limit = 2)
                if (pieces.size != 2) return@mapNotNull null
                val start = runCatching { LocalTime.parse(pieces[0].trim()) }.getOrNull()
                val end = runCatching { LocalTime.parse(pieces[1].trim()) }.getOrNull()
                if (start != null && end != null && end.isAfter(start)) RepeatWindow(start, end) else null
            }
            .distinct()
            .sortedBy { it.start }
    }

    private fun Map<String, Any?>.repeatWindowsValue(): String? {
        return when (val value = this["repeatWindows"]) {
            is Iterable<*> -> value.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotBlank) }.joinToString(";").ifBlank { null }
            is Array<*> -> value.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotBlank) }.joinToString(";").ifBlank { null }
            else -> value?.toString()?.trim()?.takeIf(String::isNotBlank)
        }
    }

    companion object {
        const val CHANNEL_ID = "task_reminders_alarm_v2"
        const val RICH_STATUS_CHANNEL_ID = "task_rich_reminders_status_v1"
        const val RICH_CHANNEL_ID = "task_rich_reminders_alarm_v1"
        const val SERVICE_CHANNEL_ID = "task_reminders_service_v1"
        const val ACTION_SHOW = "com.local.tasknotescompanion.SHOW_REMINDER"
        const val ACTION_OPEN_TASK = "com.local.tasknotescompanion.OPEN_TASK"
        const val ACTION_COMPLETE = "com.local.tasknotescompanion.COMPLETE_TASK"
        const val ACTION_DISMISS = "com.local.tasknotescompanion.DISMISS_REMINDER"
        const val EXTRA_DISMISSED_AT_MILLIS = "dismissedAtMillis"
        const val ACTION_RICH_REMINDER = "com.local.tasknotescompanion.RICH_REMINDER"
        const val ACTION_SNOOZE_10 = "com.local.tasknotescompanion.SNOOZE_10"
        const val ACTION_SNOOZE_30 = "com.local.tasknotescompanion.SNOOZE_30"
        const val ACTION_SNOOZE_1H = "com.local.tasknotescompanion.SNOOZE_1H"
        const val ACTION_SNOOZE_TOMORROW = "com.local.tasknotescompanion.SNOOZE_TOMORROW"
        const val EXTRA_TASK_ID = "taskId"
        const val EXTRA_TASK_PATH = "path"
        const val EXTRA_TASK_TITLE = "title"
        const val EXTRA_REMINDER_ID = "reminderId"
        const val EXTRA_SCHEDULE_ID = "scheduleId"
        const val EXTRA_KIND = "kind"
        const val EXTRA_DESCRIPTION = "description"
        const val EXTRA_TRIGGER_AT_MILLIS = "triggerAtMillis"
        const val EXTRA_REPEAT_EVERY_MILLIS = "repeatEveryMillis"
        const val EXTRA_REPEAT_UNTIL_COMPLETED = "repeatUntilCompleted"
        const val EXTRA_REPEAT_WINDOWS = "repeatWindows"
        const val EXTRA_ALERT_STYLE = "alertStyle"
        const val EXTRA_ALERT_NOTE = "alertNote"
        const val EXTRA_ALERT_IMAGE = "alertImage"
        const val EXTRA_ALERT_VIDEO = "alertVideo"
        const val EXTRA_ALERT_AUDIO = "alertAudio"
        const val EXTRA_ALERT_AUDIO_LOOP = "alertAudioLoop"
        const val EXTRA_ALERT_AUDIO_UNTIL = "alertAudioUntil"
        const val EXTRA_ALERT_ALLOW_OVERLAY = "alertAllowOverlay"
        const val TOMORROW_MINUTES = -1L
        private const val RICH_STATUS_TIMEOUT_MS = 5_000L
        private const val DAILY_SUMMARY_ID = 710100
        private const val NEXT_ALARM_REQUEST = 710101
        private const val TAG = "TaskNotesReminder"
    }
}

private data class RepeatWindow(
    val start: LocalTime,
    val end: LocalTime,
)

private fun LocalDateTime.toMillis(): Long = atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

private fun String.defaultNotificationText(): String = when (this) {
    "due" -> "Due reminder"
    "scheduled" -> "Scheduled now"
    "snooze" -> "Snoozed reminder"
    else -> "Task reminder"
}
