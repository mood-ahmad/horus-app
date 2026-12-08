# Stability pass 1.3.11

A sweep of the whole project for instability, harmful behaviour and anything suspected of misbehaving,
with the rule that a fix must not change how the app works. Three things in the app were fixed. Everything else
found is listed with the reason it was left alone, and the checks that came back clean are listed with
their evidence, so "nothing else is wrong" is a claim with something behind it.

## Fixed

1. The counter's window could fail to come down and latch the counter off for good.
   `ReelsOverlayManager.hide()` called `windowManager.removeView` unguarded, and the four lines that
   clear `overlayView`, `binding`, `isOverlayVisible` and `isCounterShown` sat after it. A throw from
   `removeView` therefore left the manager marked as visible with a dead view, and `startDisplaying`
   refuses while that flag is up: the same latch 1.3.10 closed on the add path, still open on the remove
   path. `removeView` throws when the view is no longer attached, which is what happens when the window
   token dies under a live manager. Now guarded, and the state resets either way. It is the pattern the
   other two overlay managers already use (`MindfulMessageOverlayManager.hide()`,
   `UiHiderOverlayManager.removeView`). Behaviour when `removeView` succeeds: identical.
   Not reproducible from a test today: it needs the token to die while the manager is alive.

2. A destroyed counter tracker left work running against a dead service.
   `ReelsCountTracker.onDestroy()` took the overlay down and unregistered the receiver, but left the
   five-second leave check (`mainHandler.postDelayed(leaveCheck, LEAVE_CONFIRM_MS)`) and its own
   `CoroutineScope` (two collectors on `Dispatchers.IO`) alive. A service that is destroyed within five
   seconds of a leave therefore ran `recheckLeave` afterwards, which calls back into the service, and the
   settings collector kept writing to an overlay manager that no longer has a window. Both are stopped in
   `onDestroy` now. `ReelUsageTracker.onDestroy` and `AppUsageTracker.onDestroy` already cancel theirs;
   this brings the counter in line. Nothing the user can see changes.

3. `crash_log.txt` grew without limit.
   `CrashLogger.logNonFatalError` appends every caught exception to a file in `filesDir` and nothing ever
   trimmed it, so the file grows for the life of the install. It is now trimmed to the newest 256 KB once
   it passes 512 KB. The newest lines, which are the ones a report reads, are kept.

## Build tooling, found while building 1.3.11, not in the APK

4. `scripts/version_floor.txt` held the version name where the gate reads a version code.
   The version commit for 1.3.11 wrote `1.3.10` into `scripts/version_floor.txt`, where every earlier bump
   had written the previous version code (`113009`, `113008`, and so on back). `scripts/gate_artifact.py`
   line 88 reads that file as an integer, so the artifact gate raised
   `ValueError: invalid literal for int() with base 10: '1.3.10'` after the APK had already been built,
   signed and verified: run 47953085992 at `90bd14a4` went red with a good APK and no artifact uploaded.
   The file holds `113010`, the previous handed-over version code, in commit `9dd438d1`. It is build
   tooling only: nothing reads it at runtime and it is not compiled or packaged, so no app code or resource
   differs between that red run and the green one, which is one line in one file.

## Found and not fixed, with the reason

- **The database falls back to a destructive migration.** `AppDatabase.kt` builds Room with
  `fallbackToDestructiveMigration()`. Today the schema is version 12 with migrations 8 to 12, so nothing
  is lost; but a future version bumped without a migration deletes his database instead of failing loudly.
  Removing the fallback changes what happens on an update we cannot see: today a wipe, tomorrow a crash
  loop on a database we cannot open. Either choice is a behaviour change on an install we do not control,
  so it stays and is reported instead.
- **The counter keeps its old position across a rotation.** The window's x and y are computed once, when
  it is added, from the display metrics at that moment, and there is no `onConfigurationChanged` handler
  to recompute them. The pill can therefore sit off-centre after a rotation until the next show. Fixing it
  means re-laying out a window he is looking at, which is a visible change, so it is reported, not changed.
- **The crash handler opens the crash screen from the crash handler.** `CrashLogger.uncaughtException`
  calls `startActivity(CrashLogActivity)`. Background activity starts are blocked on Android 10+, so it
  only works when the app is in the foreground. It is the crash screen he has, so it stays.

## Checked and found clean, with the evidence

- **Receivers.** Every file that calls `registerReceiver` also calls `unregisterReceiver` (41 registration
  sites in 25 files, no file with one and not the other), and the accessibility service unregisters in
  `onDestroy` (`AppBlockerService.onDestroy`).
- **PendingIntents.** All 13 `PendingIntent.get*` calls pass `FLAG_IMMUTABLE`, so there is no
  `IllegalArgumentException` on Android 12+ from a missing mutability flag.
- **Wake locks.** None: no `newWakeLock` and no `PARTIAL_WAKE_LOCK` anywhere in the app.
- **Main-thread database work.** No `allowMainThreadQueries` anywhere, so Room cannot be opened on the
  main thread by that route.
- **Main-thread detection work.** `onAccessibilityEvent` records and posts to a conflated channel; the
  detector and the script interpreter run on `serviceScope` (`Dispatchers.Default`) with a 40 ms and
  300k-operation budget (`Budget.kt`), so a runaway script is aborted instead of hanging a worker.
- **Alarms and location.** No `AlarmManager` and no `requestLocationUpdates` in the app, so there is no
  exact-alarm or location polling path to be throttled or flagged.
- **Long-running loops.** Every `while (true)` in a tracker has a `delay` and a cancellation point
  (`ReelUsageTracker` heartbeat, `AutoDnd` ticker, `UsageStatsCleaner` watch).
- **Process death.** Today's count is restored from Room and the open session from preferences
  (`ReelsCountTracker` setup, `readPersistedSession`), so a restart does not lose the number or the page.
- **Service teardown.** `AppBlockerService.onDestroy` tears down every sub-tracker, closes both channels
  and cancels its scope.
- **The exported API.** `CurboxApiService` checks the calling package against `ApiAuthStore` on every
  call before it runs a command or reads state, so another app cannot drive the app without the grant.
- **The overlay permission.** The counter's window is a `TYPE_ACCESSIBILITY_OVERLAY` owned by the
  accessibility service, so it needs no draw-over-other-apps permission, and no `startActivity` from the
  background is left in the app after item 14 of the 1.3.10 work.

## Verification

The unit suite, the device matrix on API 26, 29, 33 and 35 and the overlay latch proof are the gates.
The baseline on the 1.3.10 code is run 47946603528 at 389e551f: 294 unit tests in 58 suites, no failures,
lint 0 new blocking findings, and all six jobs green. The build of 1.3.11 is run 47954928174 at
`9dd438d1`: six of six jobs green, artifact `horus-oss-release-113011` at 28,921,017 bytes, 294 unit tests
in 58 suites, lint 0 new blocking findings. `9dd438d1` stays the built and tested sha. The only commit
after it is this document, which is markdown and cannot change the APK.
