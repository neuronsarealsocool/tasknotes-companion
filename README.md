# TaskNotes Companion

Local-only Android companion app for TaskNotes-style Obsidian task notes.

## Build

```powershell
.\gradlew.bat assembleDebug
```

The debug APK is generated at:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## What Works

- Select or enter an Obsidian vault path.
- Scan nested Markdown files.
- Detect TaskNotes by tag, frontmatter property, or task folder.
- Cache scanned tasks in Room while keeping Markdown files authoritative.
- List today, overdue, upcoming, and all tasks.
- Search, create, edit, save, and complete TaskNotes.
- Choose priorities in Quick Add and Edit Task, with colors on task cards.
- Read configured priorities from the vault TaskNotes settings and add custom names/colors. Custom definitions are saved on this device for the selected vault; task priority values are written to the standard Markdown frontmatter.
- Preserve unknown YAML frontmatter fields while updating app-managed fields.
- Schedule local reminder notifications from reminder metadata.
- Mark an event as Alarm — phone only to keep it in the phone Alarms tab and hide it from the updated desktop TaskNotes calendar. The note and its recurrence/media stay intact; turning Alarm off restores desktop calendar visibility. Alarms use the device alarm sound when no custom audio or video is selected.
- Complete tasks from notifications.
- Create the next file for simple recurring tasks.

## Notes

This is built as a personal APK rather than a Play Store-ready app. It requests broad file access because Obsidian vaults are plain folders on device storage.

Web addresses in reminder overlay titles and notification notes are clickable. Opening a link dismisses that overlay and stops its media without completing the task. Supports HTTP(S), www addresses, bare domains, and escaped dots.

Opening a reminder link, Dismiss, and Complete sync a dismissal to TaskNotes desktop 4.14.6 or later through the task note in your synced vault. Matching desktop overlays close after sync arrives; future reminder times remain available.

With TaskNotes desktop 4.14.7 or later, reminder links, Dismiss, and Complete sync in both directions. Active phone reminders watch their task note while visible, closing after a desktop dismissal or completion reaches the vault.

## Home-screen agenda widget

Add **TaskNotes Agenda** from your launcher widget picker. It shows Today, the next 14 days, and the previous 14 days in one scrollable list. Recurring occurrences and completed history are included; skipped instances are hidden. Tap an event to edit it, or use the refresh button to rescan the vault. The widget updates when tasks change and periodically in the background, and can be resized.

The agenda header **+** button opens the same full Quick Add dialog as a popup over your home screen. Create returns to the widget; Edit saves and opens the task editor.

## Reminder reliability

Times show both AM/PM and 24-hour notation. The time picker has an explicit AM/PM selector. Quick Add and changes to scheduled/due times warn before saving an explicit time that has already passed; historical events can still be saved deliberately.

Recurring RRULE tasks arm the next occurrence of each relative reminder, including reminders before and after the event, completed/skipped-instance exclusions, and due-date offsets. Delivery advances the series alarm without requiring the task to be completed. Completion-anchored tasks keep their current date until completion.

Reminders are stored in a durable queue with one system alarm for the next delivery. Simultaneous reminders are drained together; scans preserve snoozes and refresh the queue atomically. Full-screen/video alarms use Android alarm-clock scheduling when exact-alarm access is available. Widget refresh, reboot, app update, clock/timezone changes, and granting exact-alarm access refresh scheduling. Background vault scans run every 15 minutes, subject to Android background-work scheduling; newly synced PC events must reach the phone and be scanned before their reminder time. Open the app or use Scan/widget refresh after syncing an imminent event.
