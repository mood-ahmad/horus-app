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

9. Detection needed a name from one device. Every watched app now gets a second attempt with no name
   and no id in it: its own detector runs first, and when that reads nothing the shape rule runs on the
   same tree (ReelScriptRunner.runStructural, ReelAppConfig.structuralScript). Ids are corroboration,
   never a requirement, because an id-only rule breaks on the version nobody has seen: three projects
   use three different Instagram Reels ids and three different YouTube Shorts ids. Verified: JVM tests,
   StructuralRuleTest, and his own reel as the reference case. UNPROVEN for every app whose tree has not
   been seen, which is what item 11 is for.

10. Size was tried and it does not discriminate. The rule used to be height cuts, and they were never a
    discriminator: Mohamad's own Facebook reel measures 0.833 of the screen tall and 0.90 wide, while a
    real Instagram home feed measures 0.842 tall and 1.00 wide, so the reel is the shorter and narrower
    of the two, and any size gate that admits one admits the other. The 0.85 and 0.95 floors would have
    rejected his own reel. What separates them is the item against its own scrolling container: his reel
    fills its list at 1.000, the Instagram post fills its list at 0.706, a Lite feed video fills its list
    at 0.71. So the rule is now: find the player, and require it to fill its nearest scrolling ancestor
    at 0.9. Nothing above that ancestor is consulted, the screen is only a sanity floor, and a story or
    a single video, which has no scrolling ancestor at all, is refused. Verified: JVM tests,
    StructuralRuleTest, including his own capture.

11. A story, a shared reel and a direct message are three different things. A reply bar alone is not a
    veto: a real reel opened from a direct message carries one over the video and is still a reel, and
    its reply bar's class is AutoCompleteTextView, not EditText, so an exact-class test would miss it.
    Now a story is a reply affordance together with a progress row of thin segments across the top, and
    a direct message is a reply bar that sits under the player rather than over it
    (ReelAppConfig.structuralScript). Verified: JVM tests, StructuralRuleTest, on a story, a shared reel
    with a reply bar over it, and a direct message. UNPROVEN against real stories and real direct
    messages: no such tree exists here.

12. An app that stopped matching went quiet. Every session now counts the reads that produced a page and
    the reads that did not, and a session with reads and no page writes one line into the diagnostics:
    NO RULE FIRED for <package>: N reads, 0 produced a page this session
    (ReelDetectionLog.noteNoRuleFired). Verified: code.

13. Proof that does not depend on one phone. The unit suite proves the rules against trees, a workflow
    job runs the instrumentation suite on an emulator matrix, and a fixture directory holds captured or
    reconstructed trees whose names carry the verdict (device-matrix, ReelTreeFixtureTest). Verified: the
    matrix itself, on API 26, 29, 33 and 35. Constraint: it proves this app's behaviour on those Android
    versions, not that Instagram or Snapchat draw the shapes the rules expect.

14. Background activity starts. Two places opened a system screen from the background with startActivity:
    Samsung's App info page for the unrestricted battery step, and Android's device-admin activation
    screen when the shell refuses to activate it. Android refuses that for this app on every version that
    matters, and where it does not refuse it, it throws into a catch that says nothing. Both are removed
    (PersistentPrivilegesManager). Constraint: those two steps are yours to open now, from the row in the
    app; the accessibility service still taps through the screen once it is open.

## Found by the matrix

15. The counter crashed on Android 8.0 and 8.1. ReelsOverlayManager wrote layoutInDisplayCutoutMode, an
    API 28 field, with no version guard, on a minSdk of 26. On 8.0 the write threw NoSuchFieldError before
    addView was ever reached, so the pill never appeared there. The throw is an Error, and the guard that
    makes overlay failures survivable catches Exception (ReelsCountTracker.postOverlayUpdate), so nothing
    caught it: it went up the main looper and took the accessibility service process down, every time the
    counter would first appear. That is why it was never seen. The write is now guarded on API 28
    (ReelsOverlayManager.display). Verified: the device-matrix 26 leg, which is what found it, with 29, 33
    and 35 staying green. It predates this work: the line came in with cb0744b9.

## Changed by the trees other projects hold

16. The rule was rebuilt on the relationship between the player and its scrolling container. The old
    rule used height cuts, then a low height floor with structural conditions, and neither held: the
    cuts sit inside the spread of real devices and the wrong node was measured. The rule now finds the
    player and requires it to fill its nearest scrolling ancestor at 0.9, with the screen used only as a
    sanity floor. The fractions measured on the twelve trees: his own reel 1.000 of its list, Lite Reels
    tab 0.909, Lite Fold inner 1.000, Lite feed reel 1.000, Lite "More videos" 1.000, Lite home feed
    0.71, Lite profile video 0.29, Instagram home post 0.706. The threshold of 0.9 sits 0.009 above the
    lowest reel in the set and 0.19 above the highest feed, and the lowest reel is a derived tree, so it
    is still a knife edge and it is named as one (ReelAppConfig.structuralScript). Verified: JVM tests,
    StructuralRuleTest, including his own capture as the reference case. UNPROVEN on the two TikTok
    trees, which carry no class attribute.

17. Facebook Lite's rule was another project's rule written into our source. Removed. Lite runs the app's
    own paths and then the shape rule like every other app, and only the citation stays (ReelAppConfig).
    Verified: code, and the Lite fixtures in the shape rule's directory.



## What the evidence is worth

Of the twelve trees this rule was checked against, exactly one is a complete real capture we own: the
Facebook reel, Mohamad's own phone, katana, 1080x2400, Arabic UI, no app or Android version recorded
(REAL-OURS). One is a real third-party capture: the Instagram home feed, from astraedus/nudge GPL-3.0 at
commit 4374d37a, Instagram 447.0.0.55.81 on a Pixel 3, Android 12, converted with its text scrubbed by
the source (REAL-THIRD-PARTY). Six are derived, not captured: the Facebook Lite trees, whose classes and
height fractions are another project's measurements applied to a declared 1080x2400 reference, so the
ratios are real and the coordinates are invented (DERIVED). Four are converted real dumps but
incomplete: the TikTok trees carry no class attribute at all, so a rule that finds a scrolling container
by class cannot be evaluated on them (CONVERTED-INCOMPLETE). There is no Instagram Reels or Story tree
anywhere we could find, in any of the projects checked.

Known risks, in the words they deserve:

- The discriminator assumes a feed item does not fill its list. Another project's own note on Facebook
  Lite says that on short or wide screens a feed video can fill the whole feed list, which would put a
  real non-reel at or near 1.00 and collide with the reel signature. Our 0.71 for the Lite home feed is
  one device.
- The Facebook Lite "More videos" list, opened from a landscape video, fills its list at 1.000 and is
  counted. It is the one tree in the set the rule gets wrong, and it is a real surface: a list of videos
  is structurally a viewer.
- TikTok For You is UNPROVEN as a shape rule, because the only TikTok trees carry no class. It is not a
  regression: the shape rule is a second attempt that runs only after the named-id path has failed, and
  TikTok, Instagram, YouTube and Facebook all have ids. An unproven shape rule costs those apps nothing.
  It matters only for the apps whose ids never fire, which is the nine this work set out to fix.
- Instagram Reels is a rule with no witness. Nine projects were checked and none has committed a Reels
  tree. What backs the Instagram path is another project's tested ids at sdk 28, 35 and 37, not a tree,
  and it is documented as an inference rather than a proof.

The reference case is his own reel: one RecyclerView [51,93][1023,2091] with eight visible children, six
at exactly the list's bounds (1.000), one at 0.865 and one at 0.162. It is the only real reel signature
we hold, and it is the one the rule must never lose.

## Provenance

The shape rule, the tests and the trees in the fixture directory were written here. Where another
project's evidence changed what we build, the source is named in a comment and nothing else is taken from
it: Scrolless (GPL-3) for the Facebook Lite facts and the structural conditions, AwayDoomscrollin
(GPL-3) for the window-equality and pager-motion ideas, DetoxDroid (GPL-3) for the foreground monitor,
the short-video runs and the pager table, which each carry their own notice in the file. This app is
GPL-3, so all of it is licence-compatible. No file of theirs is copied into this tree, and the one rule
of theirs that had been written into ReelAppConfig is gone.
