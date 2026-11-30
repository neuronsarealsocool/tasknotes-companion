package com.local.tasknotescompanion

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.widget.Toast
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.local.tasknotescompanion.data.TaskPriorityStore
import com.local.tasknotescompanion.domain.isPhoneOnlyAlarm
import com.local.tasknotescompanion.domain.withPhoneOnlyAlarm
import androidx.compose.material.icons.filled.Alarm
import com.local.tasknotescompanion.domain.TaskPriority
import com.local.tasknotescompanion.domain.DefaultTaskPriorities
import com.local.tasknotescompanion.domain.createCustomPriority
import com.local.tasknotescompanion.domain.priorityForValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.local.tasknotescompanion.data.toRecord
import com.local.tasknotescompanion.domain.DetectionMode
import com.local.tasknotescompanion.domain.NotificationPreferences
import com.local.tasknotescompanion.domain.ReminderAlert
import com.local.tasknotescompanion.domain.ReminderAnchor
import com.local.tasknotescompanion.domain.ReminderSpec
import com.local.tasknotescompanion.domain.TaskMappingConfig
import com.local.tasknotescompanion.domain.TaskRecord
import com.local.tasknotescompanion.domain.editorReminderOverlay
import com.local.tasknotescompanion.domain.editSharedOverlay
import com.local.tasknotescompanion.domain.withReminderOverlay
import com.local.tasknotescompanion.notifications.ReminderScheduler
import com.local.tasknotescompanion.domain.formatReminderTime
import com.local.tasknotescompanion.domain.pastExplicitTimes
import com.local.tasknotescompanion.quickadd.QuickAddDateTarget
import com.local.tasknotescompanion.quickadd.QuickAddDraft
import com.local.tasknotescompanion.quickadd.QuickAddParser
import com.local.tasknotescompanion.tasknotes.TaskRecurrence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import androidx.compose.material3.rememberTimePickerState

class MainActivity : ComponentActivity() {
    private val requestedTask = mutableStateOf<RequestedTask?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedTask.value = intent.taskToOpen()
        setContent {
            MaterialTheme(colorScheme = lightTaskScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    TaskNotesAppUi(
                        requestedTask = requestedTask.value,
                        onTaskRequestConsumed = { requestedTask.value = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        requestedTask.value = intent.taskToOpen()
    }
}

private data class RequestedTask(val id: String?, val path: String?, val occurrenceDate: LocalDate? = null)

private fun Intent.taskToOpen(): RequestedTask? {
    return if (action == ReminderScheduler.ACTION_OPEN_TASK) {
        RequestedTask(
            id = getStringExtra(ReminderScheduler.EXTRA_TASK_ID),
            path = getStringExtra(ReminderScheduler.EXTRA_TASK_PATH),
            occurrenceDate = getStringExtra(com.local.tasknotescompanion.widget.AgendaWidgetProvider.EXTRA_OCCURRENCE_DATE)
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        )
    } else {
        null
    }
}

class MainViewModel(private val app: TaskNotesApp) : ViewModel() {
    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(TaskFilter.TODAY)
    private val editing = MutableStateFlow<TaskRecord?>(null)
    private val settingsOpen = MutableStateFlow(false)
    private val config = MutableStateFlow(app.mappingStore.load())
    private val notificationPreferences = MutableStateFlow(app.notificationPreferencesStore.load())
    private val vaultPath = MutableStateFlow(app.mappingStore.vaultPath())
    private val message = MutableStateFlow("")
    private val priorityStore = TaskPriorityStore(app)
    private val priorities = MutableStateFlow(DefaultTaskPriorities)
    private var priorityRevision = 0

    init { refreshPriorities() }

    private fun refreshPriorities() {
        viewModelScope.launch {
            val path = vaultPath.value
            val revision = priorityRevision
            val loaded = withContext(Dispatchers.IO) { priorityStore.load(path) }
            if (path == vaultPath.value && revision == priorityRevision) priorities.value = loaded
        }
    }

    fun addPriority(name: String, color: String): TaskPriority {
        val priority = createCustomPriority(name, color, priorities.value)
        priorityStore.add(vaultPath.value, priority)
        priorityRevision++
        priorities.value = (priorities.value + priority).sortedByDescending { it.weight }
        return priority
    }
    private val indexedTasks = app.repository.observeTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val state: StateFlow<MainState> = combine(
        indexedTasks,
        query,
        filter,
        editing,
        settingsOpen,
        config,
        notificationPreferences,
        vaultPath,
        message,
        priorities,
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val tasks = values[0] as List<TaskRecord>
        val q = values[1] as String
        val activeFilter = values[2] as TaskFilter
        @Suppress("UNCHECKED_CAST")
        val availablePriorities = values[9] as List<TaskPriority>
        MainState(
            tasks = tasks.filterBy(activeFilter, q),
            allCount = tasks.size,
            query = q,
            filter = activeFilter,
            editing = values[3] as TaskRecord?,
            settingsOpen = values[4] as Boolean,
            config = values[5] as TaskMappingConfig,
            notificationPreferences = values[6] as NotificationPreferences,
            vaultPath = values[7] as String,
            message = values[8] as String,
            priorities = availablePriorities,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MainState())

    fun setQuery(value: String) { query.value = value }
    fun setFilter(value: TaskFilter) { filter.value = value }
    fun edit(task: TaskRecord?) {
        if (task == null) {
            editing.value = null
        } else {
            // Edit the stored series, never a projected calendar date.
            val indexed = indexedTasks.value.firstOrNull { it.id == task.id }
            if (indexed != null) {
                editing.value = indexed.copy(occurrenceDate = task.occurrenceDate)
            } else {
                viewModelScope.launch {
                    editing.value = app.repository.findTask(task.id, task.path)
                        ?.copy(occurrenceDate = task.occurrenceDate) ?: task
                }
            }
        }
    }
    fun openSettings(open: Boolean) { settingsOpen.value = open }

    fun openTask(taskId: String?, taskPath: String?, occurrenceDate: LocalDate? = null) {
        viewModelScope.launch {
            val task = indexedTasks.value.firstOrNull { it.id == taskId || (taskPath != null && it.path == taskPath) }
                ?: app.repository.findTask(taskId, taskPath)
            if (task != null) {
                settingsOpen.value = false
                editing.value = if (task.recurrence != null && occurrenceDate != null) task.copy(occurrenceDate = occurrenceDate) else task
            } else {
                message.value = "Task not found"
            }
        }
    }

    fun saveVault(path: String) {
        app.mappingStore.saveVaultPath(path)
        vaultPath.value = app.mappingStore.vaultPath()
        config.value = app.mappingStore.load()
        refreshPriorities()
        scan()
    }

    fun saveConfig(value: TaskMappingConfig) {
        app.mappingStore.save(value)
        config.value = value
        scan()
    }

    fun saveNotificationPreferences(value: NotificationPreferences) {
        app.notificationPreferencesStore.save(value)
        notificationPreferences.value = value
        scan()
    }

    fun scan() {
        viewModelScope.launch {
            message.value = "Scanning vault..."
            try {
                val count = app.repository.scanVault()
                refreshPriorities()
                app.reminderScheduler.rescheduleAll(app.database.taskDao().snapshot().map { it.toRecord() })
                message.value = "Indexed $count task notes"
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                android.util.Log.e("TaskNotesScan", "Vault scan failed", failure)
                message.value = "Could not refresh the vault. Check file access and try Scan again."
            }
        }
    }

    fun createTask(title: String) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val task = app.repository.create(title.trim(), notificationPreferences.value.defaultReminders)
            app.reminderScheduler.rescheduleTask(task)
            editing.value = task
            message.value = "Created ${task.title}"
        }
    }

    fun createQuickTask(draft: QuickAddDraft, openEditor: Boolean = false) {
        if (draft.title.isBlank()) return
        viewModelScope.launch {
            val task = app.repository.create(draft, notificationPreferences.value.defaultReminders)
            app.reminderScheduler.rescheduleTask(task)
            editing.value = if (openEditor) task else null
            message.value = "Created ${task.title}"
        }
    }

    fun saveTask(task: TaskRecord) {
        viewModelScope.launch {
            val saved = app.repository.save(task)
            app.reminderScheduler.cancelTask(task.id)
            app.reminderScheduler.rescheduleTask(saved)
            editing.value = null
            message.value = "Saved ${saved.title}"
        }
    }

    fun complete(task: TaskRecord) {
        viewModelScope.launch {
            app.repository.complete(task)
            app.reminderScheduler.cancelTask(task.id)
            app.database.taskDao().findById(task.id)?.toRecord()?.let { app.reminderScheduler.rescheduleTask(it) }
            editing.value = null
            message.value = "Completed ${task.title}"
        }
    }

    fun delete(task: TaskRecord) {
        viewModelScope.launch {
            app.repository.delete(task)
            app.reminderScheduler.cancelTask(task.id)
            editing.value = null
            message.value = "Deleted ${task.title}"
        }
    }
}

data class MainState(
    val tasks: List<TaskRecord> = emptyList(),
    val allCount: Int = 0,
    val query: String = "",
    val filter: TaskFilter = TaskFilter.TODAY,
    val editing: TaskRecord? = null,
    val settingsOpen: Boolean = false,
    val config: TaskMappingConfig = TaskMappingConfig(),
    val notificationPreferences: NotificationPreferences = NotificationPreferences(),
    val vaultPath: String = "",
    val message: String = "",
    val priorities: List<TaskPriority> = DefaultTaskPriorities,
)

enum class TaskFilter { TODAY, OVERDUE, UPCOMING, ALL, ALARMS }

internal fun List<TaskRecord>.filterBy(filter: TaskFilter, query: String, now: LocalDateTime = LocalDateTime.now()): List<TaskRecord> {
    val today = now.toLocalDate()
    return asSequence()
        .map { TaskRecurrence().forDisplay(it, today) }
        .filter { task ->
            val anchors = if (task.occurrenceDate != null) {
                listOfNotNull(task.scheduled?.atTime(task.scheduledTime ?: DefaultTaskAnchorTime))
            } else task.dateTimeAnchors()
            val isOverdue = anchors.any { it.isBefore(now) }
            when (filter) {
                TaskFilter.TODAY -> !task.isDone && anchors.any { it.toLocalDate() == today }
                TaskFilter.OVERDUE -> !task.isDone && isOverdue
                TaskFilter.UPCOMING -> !task.isDone && !isOverdue && anchors.any { it.toLocalDate().isAfter(today) }
                TaskFilter.ALL -> true
                TaskFilter.ALARMS -> task.isPhoneOnlyAlarm && !task.isDone
            }
        }
        .filter { query.isBlank() || it.title.contains(query, true) || it.body.contains(query, true) }
        .toList()
}

private fun TaskRecord.dateTimeAnchors(): List<LocalDateTime> =
    listOfNotNull(
        due?.atTime(dueTime ?: DefaultTaskAnchorTime),
        scheduled?.atTime(scheduledTime ?: DefaultTaskAnchorTime),
    )

private val DefaultTaskAnchorTime: LocalTime = LocalTime.of(9, 0)

@Suppress("UNCHECKED_CAST")
class MainViewModelFactory(private val app: TaskNotesApp) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T = MainViewModel(app) as T
}

@Composable
private fun TaskNotesAppUi(requestedTask: RequestedTask?, onTaskRequestConsumed: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as TaskNotesApp
    val viewModel: MainViewModel = viewModel(factory = MainViewModelFactory(app))
    val state by viewModel.state.collectAsState()
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.saveVault(resolveTreePath(context = context, uri = it) ?: it.toString()) }
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (app.mappingStore.vaultPath().isNotBlank() &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager())) {
            viewModel.scan()
        }
    }

    LaunchedEffect(requestedTask) {
        requestedTask?.let {
            viewModel.openTask(it.id, it.path, it.occurrenceDate)
            onTaskRequestConsumed()
        }
    }

    when {
        state.settingsOpen -> SettingsScreen(state, viewModel::saveConfig, viewModel::saveNotificationPreferences, { viewModel.openSettings(false) })
        state.editing != null -> EditorScreen(
            task = state.editing, config = state.config, vaultPath = state.vaultPath,
            priorities = state.priorities, onCreatePriority = viewModel::addPriority,
            onSave = viewModel::saveTask, onComplete = viewModel::complete, onDelete = viewModel::delete,
        ) { viewModel.edit(null) }
        state.vaultPath.isBlank() -> SetupScreen(
            path = state.vaultPath,
            onPick = { folderLauncher.launch(null) },
            onAllFiles = {
                ContextCompat.startActivity(context, Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                }, null)
            },
            onSave = viewModel::saveVault,
        )
        else -> TaskListScreen(state, viewModel)
    }
}

@Composable
fun lightTaskScheme() = androidx.compose.material3.lightColorScheme(
    primary = androidx.compose.ui.graphics.Color(0xFF2D6A4F),
    secondary = androidx.compose.ui.graphics.Color(0xFF6B5B95),
    tertiary = androidx.compose.ui.graphics.Color(0xFFC17C45),
    background = androidx.compose.ui.graphics.Color(0xFFFBFAF7),
    surface = androidx.compose.ui.graphics.Color(0xFFFBFAF7),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetupScreen(path: String, onPick: () -> Unit, onAllFiles: () -> Unit, onSave: (String) -> Unit) {
    var value by remember { mutableStateOf(path) }
    Scaffold(topBar = { CenterAlignedTopAppBar(title = { Text("TaskNotes Companion") }) }) { padding ->
        Column(Modifier.padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Connect your Obsidian vault", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(value, { value = it }, label = { Text("Vault path") }, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPick) {
                    Icon(Icons.Default.FolderOpen, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Choose")
                }
                TextButton(onClick = onAllFiles) { Text("All files access") }
            }
            Button(onClick = { onSave(value) }, enabled = value.isNotBlank()) { Text("Use vault") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TaskListScreen(state: MainState, viewModel: MainViewModel) {
    val context = LocalContext.current
    val needsAllFilesAccess = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()
    var quickAddOpen by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Tasks (${state.allCount})") },
                actions = {
                    IconButton(onClick = viewModel::scan) { Icon(Icons.Default.Refresh, contentDescription = "Scan") }
                    IconButton(onClick = { viewModel.openSettings(true) }) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { quickAddOpen = true }) {
                Icon(Icons.Default.Add, contentDescription = "Add task")
            }
        },
        bottomBar = {
            NavigationBar {
                TaskFilter.entries.forEach { filter ->
                    NavigationBarItem(
                        selected = state.filter == filter,
                        onClick = { viewModel.setFilter(filter) },
                        icon = { if (filter == TaskFilter.ALARMS) Icon(Icons.Default.Alarm, null) else Text(filter.name.first().toString()) },
                        label = { Text(filter.name.lowercase().replaceFirstChar { it.uppercase() }) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (needsAllFilesAccess) {
                Surface(
                    tonalElevation = 2.dp,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "All files access is needed to scan Obsidian notes and schedule their reminders.",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = {
                            ContextCompat.startActivity(context, Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }, null)
                        }) { Text("Grant") }
                    }
                }
            }
            OutlinedTextField(state.query, viewModel::setQuery, label = { Text("Search") }, modifier = Modifier.fillMaxWidth())
            if (state.message.isNotBlank()) Text(state.message, style = MaterialTheme.typography.bodySmall)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.tasks, key = { it.id }) { task ->
                    Surface(
                        onClick = { viewModel.edit(task) },
                        tonalElevation = 1.dp,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(task.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Row {
                                    IconButton(onClick = { viewModel.delete(task) }) { Icon(Icons.Default.Delete, "Delete") }
                                    IconButton(onClick = { viewModel.complete(task) }) { Icon(Icons.Default.Check, "Complete") }
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (task.isPhoneOnlyAlarm) AssistChip(onClick = {}, label = { Text("Alarm") }, leadingIcon = { Icon(Icons.Default.Alarm, null) })
                                task.scheduled?.let { AssistChip(onClick = {}, label = { Text("Scheduled ${formatDateWithTime(it, task.scheduledTime)}") }) }
                                task.due?.let { AssistChip(onClick = {}, label = { Text("Due ${formatDateWithTime(it, task.dueTime)}") }) }
                                task.priority?.let { value ->
                                    val priority = priorityForValue(state.priorities, value)
                                    AssistChip(onClick = {}, label = { Text(priority.label) }, leadingIcon = { PriorityDot(priority.color) })
                                }
                                task.recurrence?.let { AssistChip(onClick = {}, label = { Text("Repeats") }) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (quickAddOpen) {
        QuickAddDialog(
            vaultPath = state.vaultPath,
            priorities = state.priorities,
            onCreatePriority = viewModel::addPriority,
            onDismiss = { quickAddOpen = false },
            onCreate = { draft, openEditor ->
                viewModel.createQuickTask(draft, openEditor)
                quickAddOpen = false
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuickAddDialog(
    vaultPath: String,
    priorities: List<TaskPriority>,
    onCreatePriority: (String, String) -> TaskPriority,
    onDismiss: () -> Unit,
    onCreate: (QuickAddDraft, Boolean) -> Unit,
    isSaving: Boolean = false,
) {
    val context = LocalContext.current
    val parser = remember { QuickAddParser() }
    var rawText by remember { mutableStateOf("") }
    var target by remember { mutableStateOf(QuickAddDateTarget.SCHEDULED) }
    val parsed = remember(rawText, target) { parser.parse(rawText, target) }
    var title by remember { mutableStateOf("") }
    var removedTags by remember { mutableStateOf(setOf<String>()) }
    var removedProjects by remember { mutableStateOf(setOf<String>()) }
    var removedContexts by remember { mutableStateOf(setOf<String>()) }
    var dateRemoved by remember { mutableStateOf(false) }
    var timeRemoved by remember { mutableStateOf(false) }
    var pendingPastTimeCreate by remember { mutableStateOf<Boolean?>(null) }
    var priorityRemoved by remember { mutableStateOf(false) }
    var priorityOverride by rememberSaveable { mutableStateOf<String?>(null) }
    var phoneOnlyAlarm by rememberSaveable { mutableStateOf(false) }
    var alertNote by rememberSaveable { mutableStateOf("") }
    var alertImage by rememberSaveable { mutableStateOf<String?>(null) }
    var alertVideo by rememberSaveable { mutableStateOf<String?>(null) }
    var alertAudio by rememberSaveable { mutableStateOf<String?>(null) }
    var alertAudioLoop by rememberSaveable { mutableStateOf(true) }
    var recurrenceMode by rememberSaveable { mutableStateOf<String?>(null) }
    var recurrenceDays by rememberSaveable { mutableStateOf(setOf<Int>()) }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val relative = copyPickedMedia(context, vaultPath, uri, "image")
            if (relative != null) {
                alertImage = relative
                Toast.makeText(context, "Photo added to default reminders", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Could not copy photo into vault", Toast.LENGTH_LONG).show()
            }
        }
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val relative = copyPickedMedia(context, vaultPath, uri, "audio")
            if (relative != null) {
                alertAudio = relative
                Toast.makeText(context, "Audio added to default reminders", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Could not copy audio into vault", Toast.LENGTH_LONG).show()
            }
        }
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val relative = copyPickedMedia(context, vaultPath, uri, "video")
            if (relative != null) {
                alertVideo = relative
                Toast.makeText(context, "Video added to default reminders", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Could not copy video into vault", Toast.LENGTH_LONG).show()
            }
        }
    }

    LaunchedEffect(rawText, target) {
        title = parsed.title
        removedTags = emptySet()
        removedProjects = emptySet()
        removedContexts = emptySet()
        dateRemoved = false
        timeRemoved = false
        priorityRemoved = false
    }

    val effectiveScheduled = if (dateRemoved) null else parsed.scheduled
    val effectiveScheduledTime = if (dateRemoved || timeRemoved) null else parsed.scheduledTime
    val recurrenceBaseDate = effectiveScheduled ?: LocalDate.now()
    val recurrenceSelection = recurrenceMode?.let {
        buildQuickAddRecurrence(
            mode = it,
            date = recurrenceBaseDate,
            time = effectiveScheduledTime,
            selectedDays = recurrenceDays.mapNotNull { value -> DayOfWeek.entries.firstOrNull { day -> day.value == value } },
        )
    }

    val finalDraft = parsed.copy(
        title = title.trim(),
        scheduled = effectiveScheduled,
        scheduledTime = effectiveScheduledTime,
        due = if (dateRemoved) null else parsed.due,
        dueTime = if (dateRemoved || timeRemoved) null else parsed.dueTime,
        tags = parsed.tags.filterNot { it in removedTags },
        projects = parsed.projects.filterNot { it in removedProjects },
        contexts = parsed.contexts.filterNot { it in removedContexts },
        priority = priorityOverride ?: parsed.priority.takeUnless { priorityRemoved },
        phoneOnlyAlarm = phoneOnlyAlarm,
        alert = ReminderAlert(
            style = "fullscreen",
            note = alertNote.ifBlank { null },
            image = alertImage,
            video = alertVideo,
            audio = alertAudio,
            audioLoop = alertAudioLoop,
            audioUntil = "dismiss",
        ),
        recurrenceRule = recurrenceSelection?.first,
        recurrenceAnchor = recurrenceSelection?.second,
    )
    val hasSingleDate = parsed.scheduled != null && parsed.due == null || parsed.due != null && parsed.scheduled == null
    fun requestCreate(openEditor: Boolean) {
        if (pastExplicitTimes(finalDraft.scheduled, finalDraft.scheduledTime, finalDraft.due, finalDraft.dueTime).isNotEmpty()) {
            pendingPastTimeCreate = openEditor
        } else onCreate(finalDraft, openEditor)
    }

    Dialog(onDismissRequest = { if (!isSaving) onDismiss() }) {
        Surface(
            tonalElevation = 6.dp,
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    label = { Text("Quick add") },
                    supportingText = { Text("Use AM/PM for clock times, for example today at 3:22pm (15:22).") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Task title") },
                    modifier = Modifier.fillMaxWidth(),
                )
                PriorityDropdown(
                    value = finalDraft.priority,
                    priorities = priorities,
                    onSelect = { priorityOverride = it; priorityRemoved = false },
                    onCreate = onCreatePriority,
                )
                if (hasSingleDate && !dateRemoved) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = target == QuickAddDateTarget.SCHEDULED,
                            onClick = { target = QuickAddDateTarget.SCHEDULED },
                            label = { Text("Scheduled") },
                        )
                        FilterChip(
                            selected = target == QuickAddDateTarget.DUE,
                            onClick = { target = QuickAddDateTarget.DUE },
                            label = { Text("Due") },
                        )
                    }
                }
                Text("Detected", style = MaterialTheme.typography.labelLarge)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    finalDraft.scheduled?.let {
                        AssistChip(
                            onClick = {
                                dateRemoved = true
                            },
                            label = { Text("Scheduled ${formatDateWithTime(it, finalDraft.scheduledTime)} x") },
                        )
                    }
                    finalDraft.due?.let {
                        AssistChip(
                            onClick = {
                                dateRemoved = true
                            },
                            label = { Text("Due ${formatDateWithTime(it, finalDraft.dueTime)} x") },
                        )
                    }
                    finalDraft.tags.forEach { tag ->
                        AssistChip(
                            onClick = {
                                removedTags = removedTags + tag
                            },
                            label = { Text("#$tag x") },
                        )
                    }
                    finalDraft.projects.forEach { project ->
                        AssistChip(
                            onClick = {
                                removedProjects = removedProjects + project
                            },
                            label = { Text("+$project x") },
                        )
                    }
                    finalDraft.contexts.forEach { context ->
                        AssistChip(
                            onClick = {
                                removedContexts = removedContexts + context
                            },
                            label = { Text("@$context x") },
                        )
                    }
                    finalDraft.priority?.takeUnless { it == "none" }?.let { priority ->
                        AssistChip(
                            onClick = {
                                priorityRemoved = true
                                priorityOverride = "none"
                            },
                            label = { Text("${priorityForValue(priorities, priority).label} priority x") },
                            leadingIcon = { PriorityDot(priorityForValue(priorities, priority).color) },
                        )
                    }
                    AssistChip(onClick = {}, label = { Text("Task File") })
                }
                PhoneOnlyAlarmToggle(phoneOnlyAlarm) { phoneOnlyAlarm = it }
                Text("Reminder overlay", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = alertNote,
                    onValueChange = { alertNote = it },
                    label = { Text("Notification note") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { imagePicker.launch("image/*") },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (alertImage.isNullOrBlank()) "Pick photo/GIF" else "Change photo/GIF") }
                    OutlinedButton(
                        onClick = { audioPicker.launch("audio/*") },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (alertAudio.isNullOrBlank()) "Pick audio" else "Change audio") }
                }
                OutlinedButton(
                    onClick = { videoPicker.launch("video/*") },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (alertVideo.isNullOrBlank()) "Pick video" else "Change video") }
                alertImage?.let {
                    Text("Photo/GIF: $it", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                alertVideo?.let {
                    Text("Video: $it", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                alertAudio?.let {
                    Text("Audio: $it", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = alertAudioLoop,
                        onClick = { alertAudioLoop = !alertAudioLoop },
                        label = { Text("Loop audio") },
                    )
                    TextButton(onClick = { alertImage = null }) { Text("Remove photo", maxLines = 1) }
                    TextButton(onClick = { alertVideo = null }) { Text("Remove video", maxLines = 1) }
                    TextButton(onClick = { alertAudio = null }) { Text("Remove audio", maxLines = 1) }
                }
                QuickAddRecurrenceSection(
                    recurrenceMode = recurrenceMode,
                    onRecurrenceMode = { recurrenceMode = it },
                    recurrenceDays = recurrenceDays,
                    onRecurrenceDays = { recurrenceDays = it },
                    recurrenceBaseDate = recurrenceBaseDate,
                    recurrenceSelection = recurrenceSelection,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = onDismiss, enabled = !isSaving) {
                        Text("Cancel", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { requestCreate(true) },
                        enabled = finalDraft.title.isNotBlank() && !isSaving,
                    ) {
                        Icon(Icons.Default.Edit, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Edit", maxLines = 1)
                    }
                    Button(
                        onClick = { requestCreate(false) },
                        enabled = finalDraft.title.isNotBlank() && !isSaving,
                    ) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (isSaving) "Creating…" else "Create", maxLines = 1)
                    }
                }
            }
        }
    }
    pendingPastTimeCreate?.let { openEditor ->
        PastReminderTimeDialog(
            times = pastExplicitTimes(finalDraft.scheduled, finalDraft.scheduledTime, finalDraft.due, finalDraft.dueTime),
            onDismiss = { pendingPastTimeCreate = null },
            onSaveAnyway = { pendingPastTimeCreate = null; onCreate(finalDraft, openEditor) },
        )
    }
}

@Composable
private fun QuickAddRecurrenceSection(
    recurrenceMode: String?,
    onRecurrenceMode: (String?) -> Unit,
    recurrenceDays: Set<Int>,
    onRecurrenceDays: (Set<Int>) -> Unit,
    recurrenceBaseDate: LocalDate,
    recurrenceSelection: Pair<String, String>?,
) {
    fun chooseWeeklyMode(mode: String) {
        onRecurrenceMode(mode)
        if (recurrenceDays.isEmpty()) onRecurrenceDays(setOf(recurrenceBaseDate.dayOfWeek.value))
    }

    Text("Recurrence", style = MaterialTheme.typography.labelLarge)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            FilterChip(
                selected = recurrenceMode == null,
                onClick = { onRecurrenceMode(null) },
                label = { Text("None") },
            )
            FilterChip(
                selected = recurrenceMode == "daily",
                onClick = { onRecurrenceMode("daily") },
                label = { Text("Daily") },
            )
            FilterChip(
                selected = recurrenceMode == "weekdays",
                onClick = { onRecurrenceMode("weekdays") },
                label = { Text("Weekdays") },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            FilterChip(
                selected = recurrenceMode == "weekly",
                onClick = { chooseWeeklyMode("weekly") },
                label = { Text("Weekly") },
            )
            FilterChip(
                selected = recurrenceMode == "biweekly",
                onClick = { chooseWeeklyMode("biweekly") },
                label = { Text("Every 2 weeks") },
            )
        }
        FilterChip(
            selected = recurrenceMode == "completion_weekly",
            onClick = { chooseWeeklyMode("completion_weekly") },
            label = { Text("Weekly after completion") },
        )
        if (recurrenceMode in setOf("weekly", "biweekly", "completion_weekly")) {
            DayOfWeek.entries.chunked(4).forEach { rowDays ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    rowDays.forEach { day ->
                        FilterChip(
                            selected = day.value in recurrenceDays,
                            onClick = {
                                onRecurrenceDays(
                                    if (day.value in recurrenceDays) {
                                        recurrenceDays - day.value
                                    } else {
                                        recurrenceDays + day.value
                                    },
                                )
                            },
                            label = { Text(day.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).take(1)) },
                        )
                    }
                }
            }
        }
        recurrenceSelection?.let {
            Text(
                "${it.first} (${it.second})",
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorScreen(
    task: TaskRecord?,
    config: TaskMappingConfig,
    vaultPath: String,
    priorities: List<TaskPriority>,
    onCreatePriority: (String, String) -> TaskPriority,
    onSave: (TaskRecord) -> Unit,
    onComplete: (TaskRecord) -> Unit,
    onDelete: (TaskRecord) -> Unit,
    onBack: () -> Unit,
) {
    if (task == null) return
    var title by remember(task.id) { mutableStateOf(task.title) }
    var body by remember(task.id) { mutableStateOf(task.body) }
    var status by remember(task.id) { mutableStateOf(task.status) }
    var due by remember(task.id) { mutableStateOf(task.due) }
    var dueTime by remember(task.id) { mutableStateOf(task.dueTime) }
    var scheduled by remember(task.id) { mutableStateOf(task.scheduled) }
    var scheduledTime by remember(task.id) { mutableStateOf(task.scheduledTime) }
    var openDateField by remember(task.id) { mutableStateOf<DateEditorField?>(null) }
    var visibleMonth by remember(task.id, openDateField) {
        mutableStateOf(YearMonth.from(
            when (openDateField) {
                DateEditorField.SCHEDULED -> scheduled
                DateEditorField.DUE -> due
                null -> scheduled ?: due ?: LocalDate.now()
            } ?: LocalDate.now(),
        ))
    }
    var priority by remember(task.id) { mutableStateOf(task.priority.orEmpty()) }
    var phoneOnlyAlarm by remember(task.id) { mutableStateOf(task.isPhoneOnlyAlarm) }
    var tags by remember(task.id) { mutableStateOf(task.tags.joinToString(" ")) }
    var reminders by remember(task.id) { mutableStateOf(task.reminders) }
    var overlay by remember(task.id) { mutableStateOf(task.editorReminderOverlay()) }
    var overlayChanged by remember(task.id) { mutableStateOf(false) }
    var confirmPastTime by remember(task.id) { mutableStateOf(false) }
    fun save() {
        onSave(task.copy(
            title = title, body = body, status = status, priority = priority.ifBlank { null },
            due = due, dueTime = dueTime, scheduled = scheduled, scheduledTime = scheduledTime,
            tags = tags.split(" ", ",").map { it.trim() }.filter { it.isNotBlank() },
            reminders = reminders,
        ).withPhoneOnlyAlarm(phoneOnlyAlarm).let { if (overlayChanged) it.withReminderOverlay(overlay) else it })
    }
    fun updateReminders(updated: List<ReminderSpec>) {
        val existingIds = reminders.map { it.id }.toSet()
        reminders = updated.map { if (it.id !in existingIds && it.alert == null) it.withAlert(overlay) else it }
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Edit task") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = {
                        val changedTime = scheduled != task.scheduled || scheduledTime != task.scheduledTime ||
                            due != task.due || dueTime != task.dueTime
                        if (changedTime && pastExplicitTimes(scheduled, scheduledTime, due, dueTime).isNotEmpty()) {
                            confirmPastTime = true
                        } else save()
                    }) { Icon(Icons.Default.Save, "Save") }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            task.occurrenceDate?.let { date ->
                item { Text("Occurrence: ${date.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy"))}", style = MaterialTheme.typography.labelLarge) }
            }
            item { OutlinedTextField(title, { title = it }, label = { Text(config.titleField) }, modifier = Modifier.fillMaxWidth()) }
            item { PhoneOnlyAlarmToggle(phoneOnlyAlarm) { phoneOnlyAlarm = it } }
            item { OutlinedTextField(status, { status = it }, label = { Text(config.statusField) }, modifier = Modifier.fillMaxWidth()) }
            item {
                PriorityDropdown(priority, priorities, onSelect = { priority = it }, onCreate = onCreatePriority)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateField(
                        label = config.scheduledField,
                        value = scheduled,
                        onOpen = {
                            openDateField = if (openDateField == DateEditorField.SCHEDULED) null else DateEditorField.SCHEDULED
                        },
                        onClear = {
                            scheduled = null
                            scheduledTime = null
                            if (openDateField == DateEditorField.SCHEDULED) openDateField = null
                        },
                        modifier = Modifier.weight(1f),
                    )
                    DateField(
                        label = config.dueField,
                        value = due,
                        onOpen = {
                            openDateField = if (openDateField == DateEditorField.DUE) null else DateEditorField.DUE
                        },
                        onClear = {
                            due = null
                            dueTime = null
                            if (openDateField == DateEditorField.DUE) openDateField = null
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (openDateField != null) {
                item {
                    InlineCalendar(
                        visibleMonth = visibleMonth,
                        selected = if (openDateField == DateEditorField.SCHEDULED) scheduled else due,
                        onPrevious = { visibleMonth = visibleMonth.minusMonths(1) },
                        onNext = { visibleMonth = visibleMonth.plusMonths(1) },
                        onSelect = {
                            if (openDateField == DateEditorField.SCHEDULED) scheduled = it else due = it
                            openDateField = null
                        },
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeField(
                        label = "scheduled time",
                        date = scheduled,
                        value = scheduledTime,
                        onValue = { scheduledTime = it },
                        modifier = Modifier.weight(1f),
                    )
                    TimeField(
                        label = "due time",
                        date = due,
                        value = dueTime,
                        onValue = { dueTime = it },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            item { OutlinedTextField(tags, { tags = it }, label = { Text(config.tagsField) }, modifier = Modifier.fillMaxWidth()) }
            item(key = "task-overlay") {
                EditorReminderOverlay(overlay, vaultPath, onChange = { next ->
                    reminders = reminders.editSharedOverlay(overlay, next)
                    overlay = next
                    overlayChanged = true
                })
            }
            item(key = "reminders-heading") { Text("Reminders", style = MaterialTheme.typography.titleMedium) }
            if (reminders.isEmpty()) {
                item { Text("No reminders", style = MaterialTheme.typography.bodySmall) }
            }
            items(reminders, key = { "reminder-${it.id}" }) { reminder ->
                EditorReminderCard(
                    reminder = reminder,
                    vaultPath = vaultPath,
                    onChange = { updated -> reminders = reminders.map { if (it.id == updated.id) updated else it } },
                    onRemove = { reminders = reminders.filterNot { it.id == reminder.id } },
                )
            }
            item(key = "add-reminders") { ReminderAddControls(reminders = reminders, onReminders = ::updateReminders) }
            item { OutlinedTextField(body, { body = it }, label = { Text("Markdown body") }, modifier = Modifier.fillMaxWidth(), minLines = 8) }
            item {
                Button(onClick = { onComplete(task) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Check, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Complete")
                }
            }
            item {
                TextButton(onClick = { onDelete(task) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Delete, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Delete from vault")
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
    if (confirmPastTime) {
        PastReminderTimeDialog(
            times = pastExplicitTimes(scheduled, scheduledTime, due, dueTime),
            onDismiss = { confirmPastTime = false },
            onSaveAnyway = { confirmPastTime = false; save() },
        )
    }
}

@Composable
private fun EditorReminderCard(
    reminder: ReminderSpec,
    vaultPath: String,
    onChange: (ReminderSpec) -> Unit,
    onRemove: () -> Unit,
) {
    var customize by rememberSaveable(reminder.id) { mutableStateOf(false) }
    Surface(tonalElevation = 1.dp, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween) {
                Text(reminder.describe(), modifier = Modifier.weight(1f))
                IconButton(onClick = onRemove) { Icon(Icons.Default.Delete, "Remove reminder") }
            }
            TextButton(onClick = { customize = !customize }) {
                Text(if (customize) "Hide overlay settings" else "Customize overlay")
            }
            if (customize) {
                EditorReminderOverlay(
                    alert = reminder.alertForEdit(),
                    vaultPath = vaultPath,
                    onChange = { onChange(reminder.withAlert(it)) },
                    shared = false,
                )
            }
        }
    }
}

@Composable
private fun ReminderAddControls(reminders: List<ReminderSpec>, onReminders: (List<ReminderSpec>) -> Unit) {
    var absoluteDate by remember { mutableStateOf(LocalDate.now()) }
    var absoluteTime by remember { mutableStateOf(LocalTime.now().plusHours(1).withSecond(0).withNano(0)) }
    var absoluteCalendarOpen by remember { mutableStateOf(false) }
    var absoluteVisibleMonth by remember { mutableStateOf(YearMonth.from(absoluteDate)) }
    var absoluteDescription by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Add reminders", style = MaterialTheme.typography.titleSmall)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.DUE, Duration.ofMinutes(-5), "5m before due")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("5 minutes before due time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.SCHEDULED, Duration.ofMinutes(-5), "5m before scheduled")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("5 minutes before scheduled time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.DUE, Duration.ofMinutes(-10), "10m before due")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("10 minutes before due time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.SCHEDULED, Duration.ofMinutes(-10), "10m before scheduled")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("10 minutes before scheduled time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.DUE, Duration.ofMinutes(-15), "15m before due")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("15 minutes before due time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.SCHEDULED, Duration.ofMinutes(-15), "15m before scheduled")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("15 minutes before scheduled time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.DUE, Duration.ofMinutes(-30), "30m before due")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("30 minutes before due time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.SCHEDULED, Duration.ofMinutes(-30), "30m before scheduled")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("30 minutes before scheduled time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.DUE, Duration.ofHours(-1), "1h before due")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("1 hour before due time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.SCHEDULED, Duration.ofHours(-1), "1h before scheduled")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("1 hour before scheduled time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.DUE, Duration.ofDays(-1), "1d before due")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("1 day before due time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.SCHEDULED, Duration.ofDays(-1), "1d before scheduled")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("1 day before scheduled time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.DUE, Duration.ofHours(-2), "2h before due")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("2 hours before due time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelative(ReminderAnchor.SCHEDULED, Duration.ofHours(-2), "2h before scheduled")) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("2 hours before scheduled time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelativeSeries(ReminderAnchor.DUE, before = true)) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Every day for 14 days before due time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelativeSeries(ReminderAnchor.DUE, before = false)) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Every day for 14 days after due time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelativeSeries(ReminderAnchor.SCHEDULED, before = true)) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Every day for 14 days before scheduled time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRelativeSeries(ReminderAnchor.SCHEDULED, before = false)) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Every day for 14 days after scheduled time")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRepeatingScheduled(Duration.ofMinutes(5))) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Every 5 minutes after scheduled time until complete")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRepeatingScheduled(Duration.ofMinutes(10))) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Every 10 minutes after scheduled time until complete")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRepeatingScheduled(Duration.ofMinutes(15))) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Every 15 minutes after scheduled time until complete")
            }
            TextButton(
                onClick = { onReminders(reminders + quickRepeatingScheduled(Duration.ofMinutes(30))) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Every 30 minutes after scheduled time until complete")
            }
        }
        Text("Absolute reminder", style = MaterialTheme.typography.titleSmall)
        OutlinedButton(onClick = { absoluteCalendarOpen = !absoluteCalendarOpen }, modifier = Modifier.fillMaxWidth()) {
            Text(absoluteDate.toString())
        }
        if (absoluteCalendarOpen) {
            InlineCalendar(
                visibleMonth = absoluteVisibleMonth,
                selected = absoluteDate,
                onPrevious = { absoluteVisibleMonth = absoluteVisibleMonth.minusMonths(1) },
                onNext = { absoluteVisibleMonth = absoluteVisibleMonth.plusMonths(1) },
                onSelect = {
                    absoluteDate = it
                    absoluteCalendarOpen = false
                },
            )
        }
        InlineTimePicker(
            label = "Absolute reminder time",
            value = absoluteTime,
            onValue = { absoluteTime = it },
        )
        OutlinedTextField(
            absoluteDescription,
            { absoluteDescription = it },
            label = { Text("Reminder message") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                onReminders(
                    reminders + ReminderSpec.Absolute(
                        id = "rem_${System.currentTimeMillis()}",
                        absoluteTime = absoluteDate.atTime(absoluteTime),
                        description = absoluteDescription.ifBlank { null },
                    )
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Add absolute reminder")
        }
    }
}

private fun quickRelative(anchor: ReminderAnchor, offset: Duration, description: String): ReminderSpec.Relative {
    return ReminderSpec.Relative(
        id = "rem_${System.currentTimeMillis()}_${anchor.name.lowercase()}",
        relatedTo = anchor,
        offset = offset,
        description = description,
    )
}

private fun quickRelativeSeries(anchor: ReminderAnchor, before: Boolean): List<ReminderSpec.Relative> {
    val now = System.currentTimeMillis()
    val direction = if (before) "before" else "after"
    val sign = if (before) -1 else 1
    val anchorName = anchor.name.lowercase()
    return (1..14).map { day ->
        ReminderSpec.Relative(
            id = "rem_${now}_${anchorName}_${direction}_${day}d",
            relatedTo = anchor,
            offset = Duration.ofDays((day * sign).toLong()),
            description = "${day}d $direction $anchorName",
        )
    }
}

private fun quickRepeatingScheduled(interval: Duration): ReminderSpec.Relative {
    return ReminderSpec.Relative(
        id = "rem_${System.currentTimeMillis()}_scheduled_repeat_${interval.toMinutes()}m",
        relatedTo = ReminderAnchor.SCHEDULED,
        offset = Duration.ZERO,
        description = "Every ${interval.toMinutes()} minutes until complete",
        repeatEvery = interval,
        repeatUntilCompleted = true,
    )
}

private fun ReminderSpec.alertForEdit(): ReminderAlert {
    return alert ?: ReminderAlert(style = "fullscreen", audioLoop = true, audioUntil = "dismiss", allowOverlay = false)
}

private fun ReminderSpec.withAlert(alert: ReminderAlert): ReminderSpec {
    val normalized = alert.takeIf {
        it.style == "fullscreen" ||
            !it.note.isNullOrBlank() ||
            !it.image.isNullOrBlank() ||
            !it.video.isNullOrBlank() ||
            !it.audio.isNullOrBlank() ||
            it.allowOverlay ||
            it.audioLoop != true ||
            it.audioUntil != "dismiss"
    }
    return when (this) {
        is ReminderSpec.Absolute -> copy(alert = normalized)
        is ReminderSpec.Relative -> copy(alert = normalized)
    }
}

internal fun copyPickedMedia(context: Context, vaultPath: String, uri: Uri, prefix: String): String? {
    val vault = File(vaultPath)
    if (!vault.isDirectory) return null
    val mediaDir = File(vault, "TaskNotes Companion/Media").apply { mkdirs() }
    val extension = context.contentResolver.getType(uri)
        ?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        ?: when (prefix) {
            "image" -> "jpg"
            "video" -> "mp4"
            else -> "mp3"
        }
    val target = uniqueMediaFile(mediaDir, "${prefix}_${System.currentTimeMillis()}.$extension")
    context.contentResolver.openInputStream(uri)?.use { input ->
        target.outputStream().use { output -> input.copyTo(output) }
    } ?: return null
    return target.relativeTo(vault).path.replace('\\', '/')
}

private fun uniqueMediaFile(folder: File, name: String): File {
    var candidate = File(folder, name)
    var index = 2
    while (candidate.exists()) {
        candidate = File(folder, "${name.substringBeforeLast('.')}_$index.${name.substringAfterLast('.', "")}")
        index++
    }
    return candidate
}

private fun ReminderSpec.describe(): String {
    return when (this) {
        is ReminderSpec.Absolute -> "At $absoluteTime${description?.let { " - $it" } ?: ""}"
        is ReminderSpec.Relative -> "${offset.toHumanOffset()} ${relatedTo.name.lowercase()}${repeatEvery?.let { ", repeats every ${it.toHumanValue()} until complete" } ?: ""}${description?.let { " - $it" } ?: ""}"
    }
}

private fun Duration.toHumanOffset(): String {
    val prefix = if (isNegative) "before" else "after"
    val abs = if (isNegative) negated() else this
    val value = when {
        abs.toDays() > 0 -> "${abs.toDays()}d"
        abs.toHours() > 0 -> "${abs.toHours()}h"
        else -> "${abs.toMinutes()}m"
    }
    return "$value $prefix"
}

private fun Duration.toHumanValue(): String {
    return when {
        toDays() > 0 -> "${toDays()}d"
        toHours() > 0 -> "${toHours()}h"
        else -> "${toMinutes()}m"
    }
}

private enum class DateEditorField { SCHEDULED, DUE }

private fun formatDateWithTime(date: LocalDate, time: LocalTime?): String {
    return if (time == null) date.toString() else "$date ${formatReminderTime(time)}"
}

@Composable
private fun PastReminderTimeDialog(times: List<String>, onDismiss: () -> Unit, onSaveAnyway: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("This time has already passed") },
        text = { Text(times.joinToString("\n") + "\n\nIts at-time reminder will not fire. Check AM/PM and the date, or save it as a past event.") },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Check time") } },
        dismissButton = { TextButton(onClick = onSaveAnyway) { Text("Save anyway") } },
    )
}

private fun buildQuickAddRecurrence(
    mode: String,
    date: LocalDate,
    time: LocalTime?,
    selectedDays: List<DayOfWeek>,
): Pair<String, String> {
    val dtStart = "DTSTART:${formatTaskNotesDtStart(date, time)}"
    val rule = when (mode) {
        "daily" -> "FREQ=DAILY;INTERVAL=1"
        "weekdays" -> "FREQ=WEEKLY;INTERVAL=1;BYDAY=MO,TU,WE,TH,FR"
        "weekly", "completion_weekly" -> "FREQ=WEEKLY;INTERVAL=1;BYDAY=${formatByDay(selectedDays.ifEmpty { listOf(date.dayOfWeek) })}"
        "biweekly" -> "FREQ=WEEKLY;INTERVAL=2;BYDAY=${formatByDay(selectedDays.ifEmpty { listOf(date.dayOfWeek) })}"
        else -> return "" to "scheduled"
    }
    val anchor = if (mode == "completion_weekly") "completion" else "scheduled"
    return "$dtStart;$rule" to anchor
}

private fun formatTaskNotesDtStart(date: LocalDate, time: LocalTime?): String {
    return if (time == null) {
        date.format(DateTimeFormatter.BASIC_ISO_DATE)
    } else {
        "${date.format(DateTimeFormatter.BASIC_ISO_DATE)}T${time.format(DateTimeFormatter.ofPattern("HHmm"))}00Z"
    }
}

private fun formatByDay(days: List<DayOfWeek>): String {
    return days.distinct().sortedBy { it.value }.joinToString(",") {
        when (it) {
            DayOfWeek.MONDAY -> "MO"
            DayOfWeek.TUESDAY -> "TU"
            DayOfWeek.WEDNESDAY -> "WE"
            DayOfWeek.THURSDAY -> "TH"
            DayOfWeek.FRIDAY -> "FR"
            DayOfWeek.SATURDAY -> "SA"
            DayOfWeek.SUNDAY -> "SU"
        }
    }
}

@Composable
private fun TimeField(
    label: String,
    date: LocalDate?,
    value: LocalTime?,
    onValue: (LocalTime?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        InlineTimePicker(
            label = label,
            value = value ?: LocalTime.of(9, 0),
            onValue = onValue,
            enabled = date != null,
        )
        TextButton(onClick = { onValue(null) }, enabled = date != null && value != null, modifier = Modifier.fillMaxWidth()) {
            Text("Clear time")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InlineTimePicker(
    label: String,
    value: LocalTime,
    onValue: (LocalTime) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        OutlinedButton(
            onClick = { open = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(formatReminderTime(value))
        }
    }
    if (open) {
        ClockTimePickerDialog(
            title = label,
            initialTime = value,
            onDismiss = { open = false },
            onConfirm = {
                onValue(it)
                open = false
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClockTimePickerDialog(
    title: String,
    initialTime: LocalTime,
    onDismiss: () -> Unit,
    onConfirm: (LocalTime) -> Unit,
) {
    val state = rememberTimePickerState(
        initialHour = initialTime.hour,
        initialMinute = initialTime.minute,
        is24Hour = false,
    )
    var textEntry by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            tonalElevation = 6.dp,
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(title.uppercase(Locale.getDefault()), style = MaterialTheme.typography.labelLarge)
                OutlinedButton(
                    onClick = { textEntry = !textEntry },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        formatReminderTime(LocalTime.of(state.hour, state.minute)),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                }
                if (textEntry) {
                    TimeInput(state = state, modifier = Modifier.fillMaxWidth())
                } else {
                    TimePicker(state = state, modifier = Modifier.fillMaxWidth())
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    TextButton(onClick = { onConfirm(LocalTime.of(state.hour, state.minute)) }) {
                        Text("Set")
                    }
                }
            }
        }
    }
}

@Composable
private fun DateField(
    label: String,
    value: LocalDate?,
    onOpen: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        OutlinedButton(
            onClick = onOpen,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(value?.toString() ?: "Pick date")
        }
        if (value != null) {
            TextButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) {
                Text("Clear")
            }
        }
    }
}

@Composable
private fun InlineCalendar(
    visibleMonth: YearMonth,
    selected: LocalDate?,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSelect: (LocalDate) -> Unit,
) {
    Surface(tonalElevation = 1.dp, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onPrevious) { Text("<") }
                Text(
                    "${visibleMonth.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${visibleMonth.year}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 12.dp),
                )
                TextButton(onClick = onNext) { Text(">") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                    Text(it, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                }
            }

            val first = visibleMonth.atDay(1)
            val leadingBlanks = first.dayOfWeek.value - 1
            val days = (1..visibleMonth.lengthOfMonth()).map { visibleMonth.atDay(it) }
            val cells = List(leadingBlanks) { null } + days
            cells.chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    (week + List(7 - week.size) { null }).forEach { day ->
                        if (day == null) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            val isSelected = day == selected
                            if (isSelected) {
                                Button(onClick = { onSelect(day) }, modifier = Modifier.weight(1f)) {
                                    Text(day.dayOfMonth.toString())
                                }
                            } else {
                                TextButton(onClick = { onSelect(day) }, modifier = Modifier.weight(1f)) {
                                    Text(day.dayOfMonth.toString())
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    state: MainState,
    onSave: (TaskMappingConfig) -> Unit,
    onNotificationSave: (NotificationPreferences) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var config by remember { mutableStateOf(state.config) }
    var notificationPrefs by remember { mutableStateOf(state.notificationPreferences) }
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { IconButton(onClick = { onSave(config); onNotificationSave(notificationPrefs); onBack() }) { Icon(Icons.Default.Save, "Save") } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetectionMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.detectionMode == mode,
                            onClick = { config = config.copy(detectionMode = mode) },
                            label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) },
                        )
                    }
                }
            }
            item { SettingsField("Detection tag", config.detectionTag) { config = config.copy(detectionTag = it) } }
            item { SettingsField("Detection property", config.detectionProperty) { config = config.copy(detectionProperty = it) } }
            item { SettingsField("Detection value", config.detectionPropertyValue) { config = config.copy(detectionPropertyValue = it) } }
            item { SettingsField("Task folder", config.taskFolder) { config = config.copy(taskFolder = it) } }
            item { SettingsField("Status field", config.statusField) { config = config.copy(statusField = it) } }
            item { SettingsField("Done status", config.doneStatus) { config = config.copy(doneStatus = it) } }
            item { SettingsField("Due field", config.dueField) { config = config.copy(dueField = it) } }
            item { SettingsField("Reminder field", config.remindersField) { config = config.copy(remindersField = it) } }
            item { Text("Notifications", style = MaterialTheme.typography.titleMedium) }
            item {
                OutlinedButton(
                    onClick = {
                        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                                .setData(Uri.parse("package:${context.packageName}"))
                        } else {
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                        ContextCompat.startActivity(context, intent, null)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Full-screen reminder permission")
                }
            }
            item {
                OutlinedButton(
                    onClick = {
                        ContextCompat.startActivity(
                            context,
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                                .setData(Uri.parse("package:${context.packageName}")),
                            null,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Overlay reminder permission")
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = notificationPrefs.remindersEnabled,
                        onClick = { notificationPrefs = notificationPrefs.copy(remindersEnabled = !notificationPrefs.remindersEnabled) },
                        label = { Text("Reminders") },
                    )
                    FilterChip(
                        selected = notificationPrefs.dailySummaryEnabled,
                        onClick = { notificationPrefs = notificationPrefs.copy(dailySummaryEnabled = !notificationPrefs.dailySummaryEnabled) },
                        label = { Text("Daily summary") },
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = notificationPrefs.overdueReminderEnabled,
                        onClick = { notificationPrefs = notificationPrefs.copy(overdueReminderEnabled = !notificationPrefs.overdueReminderEnabled) },
                        label = { Text("Due alerts") },
                    )
                    FilterChip(
                        selected = notificationPrefs.badgeEnabled,
                        onClick = { notificationPrefs = notificationPrefs.copy(badgeEnabled = !notificationPrefs.badgeEnabled) },
                        label = { Text("Badge") },
                    )
                }
            }
            item {
                SettingsField("Date-only reminder time", notificationPrefs.dateOnlyAnchorTime.toString()) {
                    runCatching { LocalTime.parse(it) }.getOrNull()?.let { time ->
                        notificationPrefs = notificationPrefs.copy(dateOnlyAnchorTime = time)
                    }
                }
            }
            item {
                SettingsField("Daily summary time", notificationPrefs.dailySummaryTime.toString()) {
                    runCatching { LocalTime.parse(it) }.getOrNull()?.let { time ->
                        notificationPrefs = notificationPrefs.copy(dailySummaryTime = time)
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Default reminders", style = MaterialTheme.typography.titleSmall)
                    Text(
                        notificationPrefs.defaultReminders.joinToString { it.describe() }.ifBlank { "None" },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            notificationPrefs = notificationPrefs.copy(
                                defaultReminders = notificationPrefs.defaultReminders + quickRelative(ReminderAnchor.DUE, Duration.ofMinutes(-15), "15m before due"),
                            )
                        }) { Text("Add due -15m") }
                        TextButton(onClick = {
                            notificationPrefs = notificationPrefs.copy(
                                defaultReminders = notificationPrefs.defaultReminders + quickRelative(ReminderAnchor.SCHEDULED, Duration.ofMinutes(-15), "15m before scheduled"),
                            )
                        }) { Text("Add scheduled -15m") }
                    }
                    TextButton(onClick = { notificationPrefs = notificationPrefs.copy(defaultReminders = emptyList()) }) {
                        Text("Clear defaults")
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsField(label: String, value: String, onValue: (String) -> Unit) {
    OutlinedTextField(value, onValue, label = { Text(label) }, modifier = Modifier.fillMaxWidth())
}

private fun resolveTreePath(context: android.content.Context, uri: Uri): String? {
    val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
    val parts = docId.split(":", limit = 2)
    val type = parts.firstOrNull() ?: return null
    val relative = parts.getOrNull(1).orEmpty()
    return when (type.lowercase()) {
        "primary" -> File(Environment.getExternalStorageDirectory(), relative).absolutePath
        else -> null
    }
}
