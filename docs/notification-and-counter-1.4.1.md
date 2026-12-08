# 1.4.1: the status bar icon and the counter that starts again

Two reports from the same evening, both about the same kind of event: something is torn down and put
back, and the user sees the seam. Each section gives the cause with file and line, the change, and
what proves it. What is not proven on a device is said at the end.

## 1. The status bar icon

### Cause

The blocker is a foreground service, and its notification is the app's only ongoing one besides the
node picker's. That notification is posted from `BaseBlockingService.startForegroundService()`, which
`onServiceConnected()` calls every time the accessibility service connects
(`services/BaseBlockingService.kt:41` -> `:99-130`).

What that method did on every connect:

- created the notification channel unconditionally. `createNotificationChannel` on an id that already
  exists only rewrites its metadata: it does not delete the channel and does not cancel notifications
  on it, so this was not the cause of anything disappearing, only work with no effect once per
  connect.
- rebuilt the notification and called `startForeground` again, with an id derived from the class name
  (`this.javaClass.simpleName.hashCode()`). The same id means the same notification, so a repeat post
  updates it in place. Nothing in this app called `cancel()` on it: the only notification cancels are
  in `NudgeNotifier`, `ServiceWatchdogJob` and `ScheduledNotificationsService`, each on its own id.
- `NodePickerService` posted a second ongoing notification of its own (id 2002,
  `services/NodePickerService.kt:31`) and recreated its channel on every start command, so opening or
  closing the node picker added and removed a second icon.

So the app's own code did not remove the icon on a connect; it re-added it. An icon that goes away
and comes back is the foreground notification going with the service instance that posted it: a
foreground notification belongs to its service, and when the system destroys that service the
notification goes with it and the next instance posts it again. That is the same event that takes the
counter's window off the screen, because a `TYPE_ACCESSIBILITY_OVERLAY` window belongs to the same
connection (`ui/overlay/ReelsOverlayManager.kt:114`), and the same event that restarts the count
(section 2). One event, three symptoms.

The channel is not deleted on connect, and no code path in the app deletes a notification channel at
all: there is no `deleteNotificationChannel` call in the tree. Deleting a channel would cancel every
notification on it, which is exactly the symptom, so it was the first thing checked and it is not
what happens.

### Change

`services/BaseBlockingService.kt`:

- `foregroundPosted` (`:34`), so a second connect on the same instance returns before touching the
  notification at all (`:100`).
- the channel is created only when `getNotificationChannel(CHANNEL_ID)` is null (`:103-110`), and it
  is never deleted.
- one fixed id, `FOREGROUND_NOTIFICATION_ID = 1101` (`:175`), and `setOnlyAlertOnce(true)` (`:120`),
  so a post that does happen updates the notification in place instead of alerting again.
- nothing in the path calls `cancel()` or `notify()`.

`services/NodePickerService.kt`: the same two changes, `foregroundPosted` (`:44`, guard `:72`) and a
channel created only when missing (`:74-81`).

What this cannot do: keep the icon up while the system destroys the service, or the process. A
foreground notification lives with the service that posted it, so a service that is destroyed takes
its icon with it. Making the post idempotent removes every re-post our code caused; it cannot remove
the removal the system does. The answer to that half is that the restart no longer costs him the
number, which is section 2.

### Evidence

- Read at head: every `startForeground`, `NotificationChannel`, `cancel` and `notify` call in the app
  (`services/`, `anti_stimulants/NudgeNotifier.kt`, `blockers/KeywordBlocker.kt`,
  `services/ServiceWatchdogJob.kt`, `services/ScheduledNotificationsService.kt`). The blocking
  service's notification is the only ongoing one besides the node picker's.
- The small icon is `R.drawable.ic_stat_horus` (`:118`), 192x192 line art with 29813 of 36864 pixels
  fully transparent, so it is drawn as a silhouette. The coloured square he sees is the app icon,
  which is what One UI shows for an ongoing foreground notification; `mipmap-*/ic_launcher.png` is
  orange-gold (centre pixel 216,168,106) with a white-edged foreground.
- UNVERIFIED ON A DEVICE: the icon flash itself. Across all 2124 frames of his recording there is no
  Horus icon in the status bar, so the disappearance was never captured. The mechanism above is read
  from code, not observed.

## 2. The counter that starts again

### Cause

`ReelsCountTracker` holds the day total in a field that starts at zero (`:138`) and was filled from
the database in a coroutine that runs after `setup()` returns (`:280-288`). The pill paints
`getTodayCount()` (`:684`) from three places: on every settings emission (`:271`), when the window is
added (`:678`), and when a reel is counted (`:1125`).

A recreated service therefore painted zero first and the real number a moment later, and if the
database read failed it stayed at zero, because the old catch block set `todayCount = 0`.

### Change

`trackers/ReelsCountTracker.kt`:

- the day total is written to its own `SharedPreferences` file (`DAY_PREFS = "reel_counter_day"`,
  `:123-125`, handle at `:233-235`) on every change, and read back synchronously in `setup()` before
  anything can paint (`:256-260`, `readStoredDayCount()` `:960-968`). A stored date that is not today
  reads as zero, so a rollover still starts the day at zero.
- the database load takes the larger of the stored number and the database's (`:280-285`), so a count
  the database has not caught up with is never replaced by a lower number or by a zero, and a failed
  read keeps the number already on screen instead of zeroing it.
- the write happens on every count (`:1097`) and after the database load (`:285`).
- the day total lives apart from the session file because `clearPersistedSession()` clears that file
  (`:981-986`), and the day's number has to survive a session ending.

Chosen option: hold the last known day total and paint it, rather than hide the pill until the
database answers. The pill keeps its place on screen and shows a number that was true a moment ago,
instead of blinking out and back.

### Evidence

- The three paint sites and their sources, read at head: `:271` (settings emission, day total since
  1.4.0), `:678` (attach, day total), `:1125` (counted reel, day total).
- `getSessionCount()` (`:687-690`) is now used only for the detection report, never for the pill.
- UNVERIFIED ON A DEVICE: that a reconnect now shows the last number instead of zero. It is proven in
  code and by the build gates, not observed on his phone.

## What this build does not change

- The fold case stays the accepted owner risk, with its test.
- The scrim fade (`fadePx = 28dp`) is untouched; he asked for the margins and the padding instead.
- No new strings, so no locale work: the two notifications keep their existing titles and text.
