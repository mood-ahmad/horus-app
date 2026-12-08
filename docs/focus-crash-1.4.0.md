# Focus crash 1.4.0

His crash log from the phone at 03:17 EET on 8 Dec 2026 carried three signatures. One of them is
fixed here, one was checked and cannot happen at head, and the third turned out to be the same
defect as the one that killed the app. Everything below is read from the tree at `9dd438d1`, the
sha 1.3.11 was built and tested at.

The two layout defects that also ship in 1.4.0 are in `docs/layout-1.4.0.md`.

## D1 - the Looper crash. Checked, not present at head. No change made.

Reported three times, 01:03:17, 01:23:29 and 01:28:49, on the SM-A528B: `RuntimeException: Can't
create handler inside thread Thread[DefaultDispatcher-worker-N,5,main] that has not called
Looper.prepare()`, frames `Handler.<init>` <- `ViewRootImpl$ViewRootHandler.<init>` <-
`ViewRootImpl.<init>` <- `WindowManagerGlobal.addView` <- `WindowManagerImpl.addView` <-
`MindfulMessageOverlayManager.setupView(MindfulMessageOverlayManager.kt:103)` <-
`startDisplaying(MindfulMessageOverlayManager.kt:51)` <-
`MindfulMessage$startSession$1.invokeSuspend(MindfulMessage.kt:143)`.

The path at head, in order:

- `MindfulMessage.kt:37` `scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)`
- `MindfulMessage.kt:130` `startSession(pkg)`, `:133` `sessionJob = scope.launch { ... }`, so a worker thread
- `MindfulMessage.kt:143` `overlayManager.startDisplaying(pkg, config.copy(messages = message), appGroups)`
- `MindfulMessageOverlayManager.kt:47` `startDisplaying` -> `:56` `main.run { show(pkgName, config, appGroups) }`
- `MindfulMessageOverlayManager.kt:61` `show` -> `:67` `setupView(config)`
- `MindfulMessageOverlayManager.kt:79` `setupView` -> `:121-123` `main.run { windowManager?.addView(overlayView, params) }`

Every window call on that path is on the main thread: `startDisplaying` hops before `show` is
called at all, `setupView` hops again around `addView`, `:137` hops around `updateViewLayout`, and
`:218` -> `:223` `hide` -> `:226` hops around `removeView`. `show` and `setupView` are private and
each has exactly one caller, both inside a hop.

His line numbers are the file before that fix: at head `setupView` starts at `:79` and `addView`
sits at `:122`, so the build he crashed on had no hop on this path at all. The three times are
before 1.3.10 was handed over at 01:49, which fits, but the timestamp is not the reason: the code
at head cannot reach `addView` off the main thread here. The unit guard in
`OverlayWindowCallsTest` covers the whole `ui/overlay` package for exactly this shape.

## D2 - the end time of the focus state can be null, and three readers unboxed it. Fixed.

The value is `Settings.activeManualFocusGroupId` (`data/models/Settings.kt:12`), declared
`Pair<String?, Long>` and documented as `Pair<GroupId?, system ms when it ends>`.

His log has it twice. Non-fatal, caught by `launchSafely`, at 03:15:45 and 03:16:35:
`NullPointerException: Attempt to invoke virtual method 'long java.lang.Number.longValue()' on a
null object reference`, frames `FocusModeBlocker.applySettings` <-
`FocusModeBlocker.setupFocusMode$4$1.invokeSuspend`. And hard, at 03:16:44, the same exception out
of `FocusFragment$onViewCreated$1$1$1$2.emit` on `Dispatchers.Main.immediate` with `Cancelling`
suppressed: that is the one that took the process down.

Cause. The settings are stored as JSON through Gson (`utils/DataStore.kt:42-58`, file
`datastore/settings.json`). Gson does not enforce Kotlin's non-null types, so a pair whose end time
was absent when it was written comes back with that component missing, and the declared `Long` is a
lie. Verified, not assumed: a class with two `Object` fields and no no-arg constructor, deserialised
from `{"first":"group-1"}`, comes back with `second == null` and `first == "group-1"`, and the same
field deserialised from a present number comes back as `java.lang.Double` (Gson 2.11.0, the version
this app pins). The pair in his file therefore carries a group id and no end time, which is why
every `groupId != null` guard let it through to the unboxing.

The unboxings at head, all guarded only by the group id:
`FocusModeBlocker.kt:366-367` (`applySettings`, his B), `FocusFragment.kt:64` then `:107`
`viewModel.startTimer(endTime)` (his C), `FocusViewModel.kt:82`, `FocusModeBlocker.kt:154` and
`:200-201`, `NfcFocusHandler.kt:115` and `:120`, `CurboxApiCommands.kt:176` and `:331`.

Change.
- `Settings.kt:12` is now `Pair<String?, Long?>`, the honest type, so the compiler forces every
  reader to decide instead of assuming. Same JSON shape, no field renamed or moved.
- `Settings.activeFocusSession` (`data/models/Settings.kt:71`) is the single reader: it returns
  `(group id, end time)` only when both are present, converts the end time through `Number`, and
  returns null otherwise. Every site above now goes through it.
- A pair with a group id and no end time reads as "no session", which is what the app already does
  with a session whose end time has passed: the blocker stops its timer and the screen offers Start
  again. Nothing new was invented for the corrupt case.

## D3 - the stored end time is a Double, so two equality guards never matched. Fixed with D2.

Found while proving D2, from the same stored value, and present at head.

`FocusModeBlocker.turnOffFocusMode` (`:139`) and `DataStore.advancePomodoroState` (`:326`) compared
`settings.activeManualFocusGroupId != Pair(groupId, expectedEndTimeInMillis)` and
`.second != expectedEndTimeInMillis`. The stored end time is a `Double` and the expected one is a
`Long`, so `Pair.equals` and boxed `Long.equals` are false for the same instant. After any app
restart, which is when the value comes from the file, a finished session could not complete itself:
`completeRunningSessions` did not run, the state was not cleared, no completion sound, and a pomodoro
phase did not advance. Both now compare through `activeFocusSession`, where the end time is a real
`Long` and the comparison is numeric.

## Verification

- New unit test `app/src/test/java/neth/iecal/curbox/data/models/SettingsFocusStateTest.kt`: five
  cases over the real Gson the app uses. A stored pair with the end time left out comes back with a
  null component; the same pair reads as no session; a stored session reads back as a group id and
  a `Long`; a session written by the app survives the round trip; an idle settings object reads as
  no session.
- The full gates on the run that builds this version: unit suite, lint, the four-leg device matrix
  and the overlay latch proof. The numbers are in the handover.
- Not verified on his phone. Nothing here has run on the SM-A528B or his One UI build, and the
  corrupt value in his `settings.json` is not something this change rewrites: it stops the crash and
  treats the value as no session, and the next session he starts writes a clean pair.
- The `full`/sync flavour is not built by the release workflow. `PlaystoreSyncProvider.kt` reads the
  same field and was updated with the same accessor, so that flavour's compile is not covered by the
  gate that proves this build.

## Version numbering, as he set it at 03:23 EET on 8 Dec 2026

The patch number runs 0 to 9. After 1.3.9 the next version is 1.4.0, then 1.4.1 through 1.4.9, then
1.5.0, and so on up to 1.9.9, after which the next is 2.0.0.

`versionCode` is 100000 + major*10000 + minor*1000 + patch, which is the encoding this line actually
uses from 1.3.1 on: 1.3.9 = 113009, 1.3.10 = 113010, 1.3.11 = 113011, 1.4.0 = 114000, 1.9.9 =
119009, 2.0.0 = 120000. It always climbs, and 114000 is above 113011, so this build installs over
1.3.11. The 1.1.x builds used a tighter form, 100000 + major*10000 + minor*100 + patch (1.1.9 =
110109), which stopped fitting once the patch could pass 9; the numbers he already has are not
changed. This build was first dispatched as 1.3.12 (113012) before the rule
arrived; that number was never handed over and is replaced by 1.4.0, with the code unchanged. The
1.3.10 and 1.3.11 numbers he already has came from the old counting and stay as they are.
