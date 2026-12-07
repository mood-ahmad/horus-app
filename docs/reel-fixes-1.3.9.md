# Reel counter: the thirteen items, one line each

What was wrong, what changed and where, and how it was verified. Verified means one of three things:
a JVM test, an emulator instrumentation run, or nothing yet. "Constraint" means the behaviour changed
on purpose and there is something you have to do by hand now.

1. One swipe could count twice. The pager path counted the swipe and the app's own script counted the
   same page a moment later, and the two keys never collided, so YouTube could add two for one page.
   Now one page counts once per arrival (PageArrivalGate, ReelsCountTracker.onReelCounted).
   Verified: JVM tests, PageArrivalGateTest.

2. The counter disappeared and never came back. The overlay marked itself visible before addView, so a
   throw left the flag true and every later show was refused by the guard. The flag is now set only
   after addView returns, and a failure clears the view and the flag (ReelsOverlayManager.display).
   Verified: emulator, OverlayLatchTest.

3. The pill stayed invisible after a checkpoint hid it. Hiding wrote alpha 0 and left the window marked
   as up, so the show path returned early. The window being up and the pill being drawn are now two
   facts, and the show path restores the pill (ReelsOverlayManager.setCounterVisible,
   ReelsCountTracker.showCounterSurface). Verified: the state change is code, checked by reading it;
   the restore appearing on screen is NOT verified and needs his phone.

4. The counter was suppressed by a permission it never needed. A TYPE_ACCESSIBILITY_OVERLAY window
   belongs to the accessibility service, so Settings.canDrawOverlays was not required and the check only
   ever hid a counter the app was entitled to draw. Removed from showCounterSurface.
   Verified: code, against the platform rule.

5. Snapchat Spotlight read its text from the Stories viewer. The comparator came from opera_viewer,
   which is not on screen in Spotlight, so every Spotlight page was dropped. It now reads
   spotlight_container's own subtree (ReelAppConfig, snapchat entry). UNPROVEN: no tree from
   Spotlight exists here, so where the account and caption sit inside it is a guess, and this reads the
   whole viewer rather than a named child.

6. A page the detector could not name was never counted. Two reels by one account with no caption
   produced the same text, the identity check answered AMBIGUOUS, and the page was dropped every time.
   It now counts once per arrival (ReelsCountTracker, the AMBIGUOUS branch). Verified: JVM tests,
   PageArrivalGateTest.

7. One fling could add up to ten. The counter filled in every index between the two the pager reported,
   which is the visible range and not the pages he passed. That back-fill is gone, and a horizontal
   scroll no longer counts as a page (PagerMotion). Verified: JVM tests, PagerMotionTest.

8. The pill and the screen showed different numbers. The pill showed the current open, the screen shows
   today's total. Both now show today's total, and the checkpoint rule decides on that same number
   (ReelsCountTracker). Verified: code.

9. Detection needed a name from one device. Every watched app now gets a second attempt with no name in
   it: its own detector runs first, and when that reads nothing the shape rule runs on the same tree
   (ReelScriptRunner.runStructural, ReelAppConfig.structuralScript). Verified: JVM tests against five
   trees, StructuralRuleTest. UNPROVEN for every app: no app's own shape has been seen, so a rule may
   not fire on his phone. That is what item 11 is for.

10. A story could be counted as a reel. The shape rule refuses a fullscreen pager whose page draws a
    reply field, which a story has and a reel does not, so the marker needs no word and no name.
    Verified: JVM tests, StructuralRuleTest. UNPROVEN for every app, for the same reason as item 9.

11. An app that stopped matching went quiet. Every session now counts the reads that produced a page
    and the reads that did not, and a session with reads and no page writes one line into the
    diagnostics: NO RULE FIRED for <package>: N reads, 0 produced a page this session
    (ReelDetectionLog.noteNoRuleFired). Verified: code.

12. Proof that does not depend on one phone. The unit suite proves the rules against trees, and a new
    workflow job runs the instrumentation suite on an emulator matrix: API 26, 29, 33 and 35
    (device-matrix). Verified: the matrix itself. Constraint: it proves this app's behaviour on those
    Android versions, not that Instagram or Snapchat draw the shapes the rules expect.

13. Background activity starts. Two places opened a system screen from the background with
    startActivity: Samsung's App info page for the unrestricted battery step, and Android's
    device-admin activation screen when the shell refuses to activate it. Android refuses that for this
    app on every version that matters, and where it does not refuse it, it throws into a catch that says
    nothing. Both are removed (PersistentPrivilegesManager). Constraint: those two steps are yours to
    open now, from the row in the app; the accessibility service still taps through the screen once it
    is open.

## Found by the matrix while closing this out, and fixed here

14. The counter crashed on Android 8.0 and 8.1. ReelsOverlayManager.kt wrote layoutInDisplayCutoutMode,
    an API 28 field, with no version guard, on a minSdk of 26. On 8.0 the write threw NoSuchFieldError
    before addView was ever reached, so the pill never appeared there. The throw is an Error, and the
    guard that makes overlay failures survivable catches Exception (ReelsCountTracker.postOverlayUpdate),
    so nothing caught it: it went up the main looper and took the accessibility service process down,
    every time the counter would first appear. That is why it was never seen - no crash report named the
    overlay, and nothing in the app was listening for an Error. The write is now guarded on API 28
    (ReelsOverlayManager.display). Verified: the device-matrix 26 leg, which is what found it, with 29,
    33 and 35 staying green. Found by the matrix during this work, and it predates it: the line came in
    with cb0744b9, so the counter has never worked on Android 8.x.
