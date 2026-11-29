package com.local.tasknotescompanion

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import com.local.tasknotescompanion.data.TaskPriorityStore
import com.local.tasknotescompanion.domain.DefaultTaskPriorities
import com.local.tasknotescompanion.domain.createCustomPriority
import com.local.tasknotescompanion.notifications.ReminderScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A separate translucent task keeps the home screen behind the shared Quick Add dialog. */
class QuickAddActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext as TaskNotesApp
        val vaultPath = app.mappingStore.vaultPath()
        if (vaultPath.isBlank() || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager())) {
            Toast.makeText(this, "Connect your vault and allow file access first", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        setContent {
            val store = remember { TaskPriorityStore(this) }
            var priorities by remember { mutableStateOf(DefaultTaskPriorities) }
            var revision by remember { mutableIntStateOf(0) }
            var saving by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()
            LaunchedEffect(vaultPath) {
                val initialRevision = revision
                val loaded = withContext(Dispatchers.IO) { store.load(vaultPath) }
                if (revision == initialRevision) priorities = loaded
            }
            MaterialTheme(colorScheme = lightTaskScheme()) {
                QuickAddDialog(
                    vaultPath = vaultPath,
                    priorities = priorities,
                    onCreatePriority = { name, color ->
                        val priority = createCustomPriority(name, color, priorities)
                        store.add(vaultPath, priority)
                        revision++
                        priorities = (priorities + priority).sortedByDescending { it.weight }
                        priority
                    },
                    onDismiss = { if (!saving) finish() },
                    isSaving = saving,
                    onCreate = { draft, openEditor ->
                        if (!saving) {
                            saving = true
                            scope.launch {
                                try {
                                    val defaults = app.notificationPreferencesStore.load().defaultReminders
                                    val task = app.repository.create(draft, defaults)
                                    runCatching { app.reminderScheduler.rescheduleTask(task) }
                                        .onFailure {
                                            if (it is CancellationException) throw it
                                            android.util.Log.e("WidgetQuickAdd", "Task saved but reminders could not be scheduled", it)
                                            Toast.makeText(this@QuickAddActivity, "Task saved; open the app to check reminder permissions", Toast.LENGTH_LONG).show()
                                        }
                                    if (openEditor) {
                                        startActivity(Intent(this@QuickAddActivity, MainActivity::class.java)
                                            .setAction(ReminderScheduler.ACTION_OPEN_TASK)
                                            .putExtra(ReminderScheduler.EXTRA_TASK_ID, task.id)
                                            .putExtra(ReminderScheduler.EXTRA_TASK_PATH, task.path)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                                    }
                                    finish()
                                } catch (cancelled: CancellationException) { throw cancelled }
                                catch (failure: Exception) {
                                    saving = false
                                    android.util.Log.e("WidgetQuickAdd", "Could not create task", failure)
                                    Toast.makeText(this@QuickAddActivity, "Could not save task. Check vault access and try again.", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}
