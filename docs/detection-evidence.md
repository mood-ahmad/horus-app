# Detection evidence: what the real captures from other projects decide

Three things were called unproven for the whole night: TikTok For You as a shape rule, Instagram
Reels, and the fold case (a feed video that fills its list inside a tappable row). Two more, Snapchat
Spotlight and stories and direct messages against real captures, were unknown.

This records what the trees actually decided, before any rule was changed for them, and the one rule
change that a real tree did force.

## Method

`scripts`-free: a model of `ReelAppConfig.structuralScript()` that mirrors it condition for condition
was run over the four fixtures already in the repository first. It reproduced their documented
verdicts, including the accepted false positive (the synthetic fold feed video counts). Only then were
the real trees run through it. The model is a model: the JVM suite running the real script is still
the proof, and the fixtures added here are what puts these trees in front of it.

## The captures

| Tree | Source | Commit | App | Screen | Licence |
| --- | --- | --- | --- | --- | --- |
| Instagram Reels open | masterFuf/taktik-bot `tests/unit/social_media/instagram/fixtures/ig447_fr_reel_open.xml` | 69b54bb0 | Instagram 447, fr | 1080x2400 | GPL-3.0 |
| Instagram Reels viewer | same, `ig410_en_reel_viewer.xml` | 69b54bb0 | Instagram 410, en | 576x1280 | GPL-3.0 |
| Instagram Reels paused | same, `ig410_fr_reel_viewer_paused.xml` | 69b54bb0 | Instagram 410, fr | 1080x2220 | GPL-3.0 |
| Instagram caption sheet | same, `ig447_fr_reel_caption_sheet.xml` | 69b54bb0 | Instagram 447, fr | 1080x2400 | GPL-3.0 |
| Instagram home feed with a video | same, `ig447_fr_home_feed.xml` | 69b54bb0 | Instagram 447, fr | 1080x2400 | GPL-3.0 |
| Instagram reel viewer (third capture) | sanjeevexe/envoy `eval/results/creator/recon/35-post-1-at-approval.xml` | 9cfa2609 | Instagram | 1080x2340 | see that repo |
| TikTok For You | masterFuf/taktik-bot `tests/unit/social_media/tiktok/fixtures/tt4703_fr_for_you_video.xml` | 69b54bb0 | TikTok 47.0.3, fr | 1080x2400 | GPL-3.0 |
| TikTok For You | same, `tt4693_en_for_you_video.xml` | 69b54bb0 | TikTok 46.9.3, en | 1080x2400 | GPL-3.0 |
| TikTok For You | kobiton/ai-mobile-testing-benchmark `data/xml/3a8497d2….xml` | 9ea899be | com.ss.android.ugc.trill | 1080x2400 | see that repo |

The taktik-bot dumps are anonymised by the project's own script: nodes, nesting, classes, resource-ids,
bounds and flags are untouched, text and content-desc are replaced. Their fixtures here are derived,
not copied: our own dump format, text and content-desc dropped, the same nodes and bounds, and the
provenance and licence in the header. The app is GPL-3 and so is that source, so there is no conflict
either way.

## The verdict table

| Tree | Before the narrowing | After |
| --- | --- | --- |
| instagram-reels-ig447 (real) | counted | counted |
| instagram-reels-ig410 en (real) | counted | counted |
| instagram-reels-ig410 paused (real) | counted | counted |
| instagram caption sheet (real) | **refused** (direct message, then story) | **counted** |
| instagram home feed video (real) | refused | refused |
| envoy instagram reel viewer (real) | counted | counted |
| tiktok for you 47.0.3 (real) | counted | counted |
| tiktok for you 46.9.3 (real) | counted | counted |
| kobiton tiktok for you (real) | counted | counted |
| facebook-katana reel (his phone) | counted | counted |
| facebook-lite reel (derived) | counted | counted |
| facebook-lite feed video (derived) | refused | refused |
| facebook-katana feed video (synthetic) | counted, the accepted false positive | counted, unchanged |

Exactly one verdict changed: the caption sheet. No tree that was refused before starts counting.

## What the trees settled, without a rule change

- **Instagram Reels counts.** Four real captures, three projects, two Instagram versions and two
  screen sizes. The counted node is the page's full-size container inside `RecyclerView` inside
  `ViewPager#clips_viewer_view_pager`, 0.786 to 0.887 of the screen, and no node in that chain is
  clickable.
- **TikTok For You counts.** Three real captures, two TikTok versions, one from another project. The
  counted node is a full-size container inside `ViewPager#viewpager`, 0.894 to 0.920 of the screen. The
  pager is a real `androidx.viewpager.widget.ViewPager`, so the rule finds it by class as it stands and
  no `scrollable` reading was needed.
- **The clickable full-screen frame on TikTok is a sibling, not an ancestor.** `View#long_press_layout`
  sits beside the video's container under the same `view_rootview`. A rule that refused a clickable
  ancestor would not have refused this tree.
- **TikTok's ids are obfuscated per release**, and not only the ones another project listed: the ids in
  these trees are `widget_container`, `co6`, `zqh`, `y8z`, `pgz`, `dpz`, `iiz`. The rule picks the node
  by shape, which is why it does not care.
- **The two apps do not need different rules.** Every app here has a non-tappable container that hugs
  the player: Facebook a `ViewGroup`, Instagram a `FrameLayout`, TikTok a `view_rootview`. The rule
  already asks for exactly that, so no app-specific branch is needed.

## The fold case now has a measured margin, and it is thin

The Instagram home feed video is `SurfaceView [0,624][1080,2211]`, 1587px inside `RecyclerView#list` at
2079px: **0.763 of its list**. The floor is 0.8. His own reel is 0.848, the highest non-reel we held
before tonight was 0.711.

So the real feed video is refused by **0.037 of a container**. Its clickable container
(`FrameLayout#media_group`) has exactly the video's bounds, which is the structure another project uses
to refuse it, but that condition never gets to decide here: the floor refuses the node first.

This is a measured margin, not a settled question. A feed video that fills slightly more of its list, on
a shorter screen, would pass the floor and be counted.

## The one rule change: a sheet over the reel is not a direct message

Cause: the reply-bar check refused any reply-shaped clickable bar below the player, and the story check
refused any reply-shaped bar near the bottom plus a progress row near the top. Instagram draws a
progress row at the top of the reel and a comment composer in the caption sheet, so a reel he can
scroll with the sheet open was refused twice over.

Change, in `ReelAppConfig.structuralScript()`: a reply bar now only counts as a direct message, or as a
story, when it lies **inside the page that holds the video**, read from the node path the runtime
already exposes (`insidePage`). The sheet's composer sits in a container of its own beside the page, so
it no longer refuses anything.

Witnesses: `instagram-reels-ig447-caption-sheet-reel.txt` (real, counted), the new
`aReelWithItsCaptionSheetOpenStillCounts` test, and the two tests that must keep refusing: a direct
message with the bar inside the page, and a story with a reply bar and a progress row.

## Still not proven, plainly

- **Snapchat Spotlight: no tree.** Nothing public was found: the Snapchat dumps read (kobiton's four,
  Snapify, autoSChat, Relaid-Views, ReturnGift) are chat, camera and login screens. The only claim is a
  resource id, `com.snapchat.android:id/spotlight_feed`, in another project's hand-written unit test.
- **The direct-message side of the narrowing has no tree.** The rule refuses a bar inside the page, and
  a pinned test builds that shape, but no real direct-message capture was available to confirm it.
- **The fold case is one capture, one margin.** See above.
- **Our own Facebook fixture carries no click flags.** The real dump marks nothing clickable, so the
  claim that his reel's player is itself tappable is only testable on a synthetic node
  (`aTappableContainerHuggingThePlayerIsCountedAndThatIsTheKnownRisk`). A faithful fixture with the
  flags would let the real tree test it.
