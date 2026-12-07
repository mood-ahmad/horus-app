# Reel counter 1.3.10: the thirteen items, and what the trees changed

What was wrong, what changed and where, and how it was verified. Verified means one of three things: a
JVM test, an emulator instrumentation run, or nothing yet. "Constraint" means the behaviour changed on
purpose and there is something you have to do by hand now. UNPROVEN means exactly that: no tree from
that app has been seen here, so the rule is a guess about what it draws.

1. One swipe could count twice. The pager path counted the swipe and the app's own script counted the
   same page a moment later, and the two keys never collided, so YouTube could add two for one page.
   Now one page counts once per arrival (PageArrivalGate, ReelsCountTracker.onReelCounted).
   Verified: JVM tests, PageArrivalGateTest.

2. The counter disappeared and never came back. The overlay marked itself visible before addView, so a
   throw left the flag true and every later show was refused by the guard. The flag is now set only
   after addView returns, and a failure clears the view and the flag (ReelsOverlayManager.display).
   Verified: emulator, OverlayLatchTest, on API 26, 29, 33 and 35.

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
   spotlight_container's own subtree (ReelAppConfig, snapchat entry). UNPROVEN: no tree from Spotlight
   exists here, so where the account and caption sit inside it is a guess. Nothing corroborates
   spotlight_container either: the projects checked use it only as a marker or use a different id
   entirely, and the one published report of a Spotlight blocker failing is about that. This stays
   UNPROVEN until a Spotlight tree is captured.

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

9. Detection needed a name from one device. Every watched app now gets a second attempt with no name and
   no id in it: its own detector runs first, and when that reads nothing the shape rule runs on the same
   tree (ReelScriptRunner.runStructural, ReelAppConfig.structuralScript). Ids are corroboration, never a
   requirement, because an id-only rule breaks on the version nobody has seen: three projects use three
   different Instagram Reels ids and three different YouTube Shorts ids. Verified: JVM tests,
   StructuralRuleTest and ReelTreeFixtureTest. UNPROVEN for every app whose tree has not been seen, which
   is what item 11 is for.

10. A story could be counted as a reel, and a message could too. The marker used to be an EditText under
    the video, which was both too narrow and too broad: a real TikTok direct message has a reply field
    with no EditText node in the tree at all, and a story shows a progress row across the top whether or
    not a text field is present. Now a reply bar is any clickable bar in the bottom tenth of the screen
    whose text reads like a reply, a story progress row is a row of thin segments across the top, and
    either one refuses the page (ReelAppConfig.structuralScript). Verified: JVM tests,
    StructuralRuleTest, on a TikTok direct message, a story with a reply bar, a story with only a
    progress row, and a reel with a clickable caption that must still count. UNPROVEN against real
    stories and real direct messages: the trees that shaped it are not in the repo.

11. An app that stopped matching went quiet. Every session now counts the reads that produced a page and
    the reads that did not, and a session with reads and no page writes one line into the diagnostics:
    NO RULE FIRED for <package>: N reads, 0 produced a page this session
    (ReelDetectionLog.noteNoRuleFired). Verified: code.

12. Proof that does not depend on one phone. The unit suite proves the rules against trees, a workflow
    job runs the instrumentation suite on an emulator matrix, and a fixture directory holds captured or
    reconstructed trees whose names carry the verdict (device-matrix, ReelTreeFixtureTest). Verified: the
    matrix itself, on API 26, 29, 33 and 35. Constraint: it proves this app's behaviour on those Android
    versions, not that Instagram or Snapchat draw the shapes the rules expect.

13. Background activity starts. Two places opened a system screen from the background with startActivity:
    Samsung's App info page for the unrestricted battery step, and Android's device-admin activation
    screen when the shell refuses to activate it. Android refuses that for this app on every version that
    matters, and where it does not refuse it, it throws into a catch that says nothing. Both are removed
    (PersistentPrivilegesManager). Constraint: those two steps are yours to open now, from the row in the
    app; the accessibility service still taps through the screen once it is open.

## Found by the matrix

14. The counter crashed on Android 8.0 and 8.1. ReelsOverlayManager wrote layoutInDisplayCutoutMode, an
    API 28 field, with no version guard, on a minSdk of 26. On 8.0 the write threw NoSuchFieldError before
    addView was ever reached, so the pill never appeared there. The throw is an Error, and the guard that
    makes overlay failures survivable catches Exception (ReelsCountTracker.postOverlayUpdate), so nothing
    caught it: it went up the main looper and took the accessibility service process down, every time the
    counter would first appear. That is why it was never seen. The write is now guarded on API 28
    (ReelsOverlayManager.display). Verified: the device-matrix 26 leg, which is what found it, with 29, 33
    and 35 staying green. It predates this work: the line came in with cb0744b9.

## Changed by the trees other projects hold

15. The height floor was a knife edge, and it measured the wrong node. A real Facebook Lite reel measures
    0.88 of the screen from the Reels tab, 0.93 from the feed and 0.85 on a fold's inner screen, while the
    same phone's home feed list measures 0.83, so a 0.85 floor sits inside that spread. The rule also
    tested the pager's first child, which is a page container, when the player inside it is the node that
    is or is not clickable. Now the pager only has to be 0.6 of the screen tall, it must start at the top
    of the app's content, its first child must fill it, and the player is the deepest node that fills its
    own parent and is not clickable (ReelAppConfig.structuralScript). Verified: JVM tests,
    StructuralRuleTest, on reconstructions of a Lite reel, the "More videos" list, a feed below an app
    bar, and a two-up list. UNPROVEN against the real trees: they are evidence outside the repo until the
    licence check clears them for fixtures, and the "More videos" refusal rests on that list's item being
    a direct child of the list rather than a page container.

16. Facebook Lite's rule was another project's rule written into our source. Removed. Lite runs the app's
    own paths and then the shape rule like every other app, and only the citation stays (ReelAppConfig).
    Verified: code, and the Lite fixtures in the shape rule's directory.

17. A story, a direct message and a feed are three different surfaces and the rule treated two of them as
    one. See item 10 for the marker. The third, a TikTok direct message, is now an exclusion surface in
    its own right: it is a full-screen player with a reply bar under it, and it is not a reel
    (ReelAppConfig.structuralScript, StructuralRuleTest.aTikTokDirectMessageVideoIsNotAReel).
    Verified: JVM tests. UNPROVEN against the real tree.

## Provenance

The shape rule, the tests and the trees in the fixture directory were written here. Where another
project's evidence changed what we build, the source is named in a comment and nothing else is taken from
it: Scrolless (GPL-3) for the Facebook Lite facts and the structural conditions, AwayDoomscrollin
(GPL-3) for the window-equality and pager-motion ideas, DetoxDroid (GPL-3) for the foreground monitor,
the short-video runs and the pager table, which each carry their own notice in the file. This app is
GPL-3, so all of it is licence-compatible. No file of theirs is copied into this tree, and the one rule
of theirs that had been written into ReelAppConfig is gone.
