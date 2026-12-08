# Reel counter 1.3.10: the seventeen items, and what the trees changed

What was wrong, what changed and where, and how it was verified. Verified means one of three things: a
JVM test, an emulator instrumentation run, or nothing yet. "Constraint" means the behaviour changed on
purpose and there is something you have to do by hand now. UNPROVEN means exactly that: no tree from
that app has been seen here, so the rule is a guess about what it draws.

## Status

Seventeen items, sixteen resolved and documented, one accepted by the owner as a known risk. That one is
the fold case in "What the evidence is worth": a feed video that fills its whole list inside a tappable
row. It cannot be refused without also refusing the one real reel we hold, because a tappable player and
a tappable container are structurally identical without an identifier. Mohamad decided on 8 December 2026
at 02:13 to leave it as it is and not chase it, so it stays counted, the test that pins it stays, and no
code change is planned. What would close it later: a capture of a feed video on a fold's inner screen, or
of a reel whose player is not tappable.

Items 3, 5, 9 and 11 carry UNPROVEN parts that are named in place.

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

10. Size was tried and it does not discriminate, and neither does the fraction on its own. Mohamad's
    own Facebook reel measures 0.833 of the screen tall and 0.90 wide, a real Instagram home feed
    measures 0.842 tall and 1.00 wide, so the reel is the shorter and the narrower of the two and the
    0.85 and 0.95 cuts would have rejected his own reel. The fraction of the player against its own
    scrolling list does not separate them either: across the twelve trees we hold, reels measure 1.000,
    0.909, 0.860 and 1.000 and non-reels measure 0.711, 0.706, 0.287 and 0.860. The lowest reel and the
    highest non-reel are the same number, 0.860, and they are the same case pair, a 0.93 list with an
    0.80 child. The safe window is empty. What decides is structure: the player must fill the nearest
    scrolling container above it, never the first or the outermost one; an intermediate container must
    sit between that list and the player, hug the player's bounds, and not be tappable itself. The fraction is the fifth and last condition and a backstop,
    not the decision: a floor at 0.8 that stops a thumbnail passing. It sits in a gap only 0.137 wide,
    between the highest non-reel we hold at 0.711 and the lowest real reel at 0.848, and it is the one
    condition of the five that could be wrong on a phone we have not seen. A device outside that band
    is misjudged, and the not-firing counter in item 12 is what would reveal it
    (ReelAppConfig.structuralScript, line 359). Every fraction here is the player against its NEAREST scrolling
    container, and the denominator is part of the number: against the outermost list his own reel
    measures 1.000 instead of 0.848, and the TikTok home player measures 0.940 of the screen and 1.000
    of the content area above the bottom bar, six points apart on the same tree. Measured, nearest
    list: his reel 0.848, Lite Reels tab 0.909, Lite fold inner 1.000, Lite feed reel 0.860, Lite
    "More videos" 1.000, Lite home feed 0.711, Lite profile video 0.287, Instagram home post 0.706.
    Verified: JVM tests, StructuralRuleTest, including his own capture.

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

16. The rule was rebuilt on the relationship between the player and the container that scrolls it, and
    then rebuilt again when the numbers came back. The first attempt used the fraction of the nearest
    list with a 0.9 cut, and it worked on nine of the twelve trees; the twelve-tree table showed why it
    cannot work at all, because a real reel and a real non-reel both land on 0.860. The rule that ships
    requires all three structural signals and keeps the fraction as a floor at 0.8. On the twelve trees
    it counts every reel that has a class attribute and refuses every non-reel that has one: ten of
    twelve, with the two TikTok trees unreadable because the dumps carry no class. It refuses the Lite
    "More videos" list, which the fraction alone counted, and it refuses the Instagram home feed, whose
    tab pager's page is a full-size wrapper that the first attempt mistook for a player
    (ReelAppConfig.structuralScript, ReelAppConfig.fillsIntoScrolling). Verified: JVM tests,
    StructuralRuleTest, twelve cases, and the twelve-tree table below.

17. Facebook Lite's rule was another project's rule written into our source. Removed. Lite runs the app's
    own paths and then the shape rule like every other app, and only the citation stays (ReelAppConfig).
    Verified: code, and the Lite fixtures in the shape rule's directory.



## What the evidence is worth

Of the twelve trees the rule was checked against, exactly one is a complete real capture of the app in
question: the Facebook reel, Mohamad's own phone, katana, 1080x2400, Arabic UI, no app or Android version
recorded (REAL-OURS). One is a real third-party capture: the Instagram home feed, from astraedus/nudge
GPL-3.0 at commit 4374d37a, Instagram 447.0.0.55.81 on a Pixel 3, Android 12, converted with its text
scrubbed by the source (REAL-THIRD-PARTY). Six are derived, not captured: the Facebook Lite trees, whose
classes and height fractions are another project's measurements applied to a declared 1080x2400
reference, so the ratios are real and the coordinates are invented (DERIVED). Four are converted real
dumps but incomplete: the TikTok trees carry no class attribute at all, so a rule that finds a scrolling
container by class cannot be evaluated on them (CONVERTED-INCOMPLETE). There is no Instagram Reels or
Story tree anywhere we could find, in any of the projects checked.

Every fixture in the repository carries its class in a `# CLASS:` line, and ReelTreeFixtureTest fails if
one does not and prints the class beside every verdict, so a green suite says how much of it rests on a
real capture.

The verdict per tree, with the condition that decided it:

- facebook-katana-reel (REAL-OURS): counted, player 0.848 of its nearest list, container hugs it and is
  not tappable.
- facebook-lite-reels-tab (DERIVED): counted, 0.909.
- facebook-lite-fold-inner (DERIVED): counted, 1.000.
- facebook-lite-feed-reel (DERIVED): counted, 0.860. This is the reel half of the 0.860 pair.
- facebook-lite-more-videos (DERIVED): refused, 0.860, by the missing intermediate container: list >
  post > player with nothing hugging the player. This is the non-reel half of the same pair, and the
  structure is the only thing that separates them.
- facebook-lite-home-feed (DERIVED): refused by the 0.8 floor at 0.711.
- facebook-lite-profile-video (DERIVED): refused by the floor at 0.287.
- instagram-home-feed (REAL-THIRD-PARTY): refused, no node that fills a container that hugs it without
  a filling child of its own: the tab pager's page is a full-size wrapper.
- the fold's feed video that fills its whole list (DERIVED, the case another project refuses because
  size alone would match it): COUNTED, and it is the known false positive. Its player sits inside a
  tappable container, which the rule could refuse only by also refusing our own reel, whose player is
  itself tappable. StructuralRuleTest pins the decision.
- tiktok-home-feed, tiktok-dm-video (CONVERTED-INCOMPLETE): no player found, because there is no class
  to find a scrolling container with. UNPROVEN, not refused.
- tiktok-comments, tiktok-inbox (CONVERTED-INCOMPLETE): no player found, which is the right answer for
  the wrong reason and is counted as unproven too.

Known risks, in the words they deserve:

- The peer's own warning, which is the risk that matters most: a fraction threshold would block some
  feeds and miss some reels, and the first thing he would notice is a feed getting blocked. Requiring
  all three signals biases toward not counting rather than counting wrongly, which is the side to err
  on.
- ACCEPTED BY OWNER as a known risk, decided by Mohamad at 02:13 on 8 December 2026: leave it, do not
  chase it, keep the deliberate test as the record. The case: a feed video that fills the whole feed list on a short
  or wide screen, inside a tappable row, which the other project refuses because its player sits inside
  a tappable container. We cannot refuse it. In our own capture the player is itself tappable and
  carries a full-size overlay child, so the tappable node is sometimes the player and sometimes the
  container, and the two trees are structurally identical: same bounds, same depth, same flags apart
  from which node carries them. A rule that refused a tappable container would lose the one real reel we
  hold, so the rule counts this shape and the false positive is named rather than hidden.
  StructuralRuleTest pins the decision (`aTappableContainerHuggingThePlayerIsCountedAndThatIsTheKnownRisk`)
  so nobody closes it quietly without a capture. What would settle it: a capture of a feed video on a
  fold's inner screen, or of a reel whose player is not tappable.
- The flag the published capture uses to separate a reel from a feed is clickable, not long-clickable:
  the feed rows are `isClickable = true` (lines 80, 84, 87) while the reel opened from the feed is
  `.copy(isLongClickable = true)` (line 68, "its player container is long-clickable only"). The rule
  therefore reads clickable only, on the container that hugs the player, and a long-clickable container
  is counted. StructuralRuleTest pins that direction
  (`aLongClickableWrapperDoesNotRefuseAReel`), so nobody adds long-clickable and loses the reel.
- Facebook Lite's "More videos" list fills its list at 1.000 and is refused only by the missing
  intermediate container, so the margin there is one view group deep.
- TikTok For You is UNPROVEN as a shape rule, because the only TikTok trees carry no class. It is not a
  regression: the shape rule is a second attempt that runs only after the named-id path has failed, and
  TikTok, Instagram, YouTube and Facebook all have ids. An unproven shape rule costs those apps nothing.
  It matters only for the apps whose ids never fire, which is the nine this work set out to fix.
- Instagram Reels is a rule with no witness. Nine projects were checked and none has committed a Reels
  tree. What backs the Instagram path is another project's tested ids at sdk 28, 35 and 37, not a tree,
  and it is documented as an inference rather than a proof.

Five things stay unknown, in those words: TikTok as a shape rule, Snapchat Spotlight, Instagram Reels,
and stories and direct messages against real captures, and whether a real feed reel's own item is
tappable, which is the same fact as the false positive above seen from the other side: we cannot tell a
tappable player from a tappable container without a capture that shows one of them.

One fixture was corrected, not fitted. `facebook-lite-reel.txt` had the page and the player with nothing
between them. The published capture it is derived from builds `list > page > player container > player`
with the container at 0.8 hugging the player: duartebarbosadev/Scrolless at commit d5d74f21,
`core/domain/src/test/kotlin/com/scrolless/app/core/domain/model/FacebookLiteDetectionTest.kt`, line 63,
`container(2, 1, 0.8f)` under `list(0.88f)` and `container(1, 0, 0.88f)`. The fixture was missing a node
the source has, so it was misrepresenting the tree and the node is now there.

The reference case is his own reel: one RecyclerView [51,93][1023,2091] with eight visible children, six
at exactly the list's bounds, one at 0.865 and one at 0.162. It is the only real reel signature we hold,
and it is the one the rule must never lose.

## Provenance

The shape rule, the tests and the trees in the fixture directory were written here. Where another
project's evidence changed what we build, the source is named in a comment and nothing else is taken from
it: Scrolless (GPL-3) for the Facebook Lite facts and the structural conditions, AwayDoomscrollin
(GPL-3) for the window-equality and pager-motion ideas, DetoxDroid (GPL-3) for the foreground monitor,
the short-video runs and the pager table, which each carry their own notice in the file. This app is
GPL-3, so all of it is licence-compatible. No file of theirs is copied into this tree, and the one rule
of theirs that had been written into ReelAppConfig is gone.
