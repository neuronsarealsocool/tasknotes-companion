package com.local.tasknotescompanion.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.AlarmManager
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.local.tasknotescompanion.worker.NotificationResyncWorker

class NotificationRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (
            action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED ||
            action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) {
            WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<NotificationResyncWorker>().build())
        }
    }
}
