package com.local.tasknotescompanion.widget

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.local.tasknotescompanion.TaskNotesApp
import kotlinx.coroutines.CancellationException

class AgendaRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!AgendaWidgetProvider.hasWidgets(applicationContext)) return Result.success()
        return try {
            (applicationContext as TaskNotesApp).repository.scanVault()
            AgendaWidgetProvider.refreshAll(applicationContext)
            Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            android.util.Log.w("AgendaWidget", "Could not refresh agenda notes", failure)
            AgendaWidgetProvider.refreshAll(applicationContext)
            Result.retry()
        }
    }
}
