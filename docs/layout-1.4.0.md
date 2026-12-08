# Layout fixes 1.4.0

Two screens reported from the phone on 8 Dec 2026. Everything below is read from the tree at
`82a73073`. The screenshot the numbers come from is 540x1157, a 360dp wide screen, so 1dp = 1.5px.

## L1 - Info tab: the cards below the usage card had no gap. Fixed.

`fragment_info.xml` gives `card_account` (:27), `card_browser_extension` (:76),
`card_direct_access` (:139) and the usage card (:199) `android:layout_marginBottom="16dp"`. The
suspend-session card (:250), the ghost-apps card (:282) and `card_crash_logs` (:338) had no margin
at all. Two cards with the same fill, touching stroke to stroke, have no visible seam, so their
28dp inner paddings added up to a 56dp dead band with nothing in it.

Evidence: in his screenshot the card edges are single hairlines at y=317, y=653 and y=891, where
the cards above them show a 16dp gap between edges.

Change: `android:layout_marginBottom="16dp"` on those three cards, nothing else.

## L2 - Info tab: the last 64dp of the page sat under the floating nav. Fixed.

`activity_fragment.xml:16-20` puts the fragment in a `match_parent` container and `:24-49` floats
`bottom_nav` over it, 68dp tall with a 12dp bottom margin, so the nav covers the bottom 80dp of the
screen. `fragment_info.xml:18` set the scroll content to `padding="16dp"` with no `paddingBottom`
override, so the page could never be scrolled clear of the pill, and the label of `btn_docs` was
readable through it: `values-night/colors.xml:150` `glass_nav_fill` is `#E61C1C1C`, 90% opaque.

Four other nav-hosted scroll screens already use `clipToPadding="false"` with
`paddingBottom="80dp"`: `fragment_grayscale.xml:67-68`, `fragment_keyword_blocker.xml:37-38`,
`fragment_autodnd.xml:26-27`, `fragment_app_blocker_groups.xml:26-27`.

Change: `android:paddingBottom="80dp"` on the same LinearLayout, matching those four.

## L3 - Info tab: the first line of the first card looks cut off. Cause found, not changed.

The creator card is pinned over the scroll view and `creator_scrim` (`fragment_info.xml:438`) is
drawn over the content: opaque `colorSurface` down to `cardPx + 16dp + topInset`, then a 28dp fade
to transparent (`InfoFragment.kt:145`, `:150-158`, `:180`). Text that lands in those 28dp is dimmed
rather than hidden. Measured on the paragraph he circled: peak 155 of 255 against 181-184 for the
three lines under it, a 15% dim. The card edge above that line is also invisible, because the
suspend card had no top margin and the pinned card sits directly on it, which is what made the text
read as running into the card above.

Nothing changed. The fade is a deliberate design constant and the decision was to keep it and see
whether L1 and L2 are enough. If the paragraph still reads as cut off after this build, the
question goes to the owner rather than changing the constant on a guess.

Also recorded, not changed: the spacer that reserves room for the header is a fixed 208dp
(`fragment_info.xml:66-69`) while the card shrinks from 148dp to 72dp (`InfoFragment.kt:129-132`,
`:170-176`), so the gap between the card's bottom edge and the first card closes by 76dp as you
scroll. The comment at `InfoFragment.kt:120-125` says the spacer keeps the card's bottom edge and
the list moving at the same speed, which holds only at scroll 0. Making the spacer shrink with the
card would stop content passing under the header at all, but it changes how the screen scrolls and
needs a device to judge.

## L4 - Counter settings: the preview block had square corners. Fixed.

`fragment_reel_counter.xml:436-441` was a bare `FrameLayout` with
`android:background="?attr/colorSurfaceVariant"`, a flat colour, so it had no shape and therefore
no radius. Every other block on that screen is a `MaterialCardView` with
`cardCornerRadius="28dp"` (:16-21, :157-163, :245-251, :356-364).

Change: the same element is a `MaterialCardView` with the same id, `cardCornerRadius="28dp"`,
`cardBackgroundColor="?attr/colorSurfaceVariant"`, `cardElevation="0dp"` and `strokeWidth="0dp"`.
The id keeps its type compatibility for `renderCounterPreview` (`ReelCounterFragment.kt:311`),
because MaterialCardView is a FrameLayout. CardView clips its children to the rounded outline, so
the counter widget can no longer paint outside the block.

## L5 - Counter settings: the heading over the preview. Checked, not present. No change.

Reported as the heading and hint drawn over the preview. In the screenshot the preview's fill ends
at y=900, the ink of `reel_counter_position` starts at y=926 and the hint at y=971. The layout
agrees: the preview is a fixed 180dp and the heading is the next child, with a 12dp margin
(`fragment_reel_counter.xml:438-439`). The counter widget inside is about 117dp tall in a 180dp
box, so it is not clipped either. What the block and the heading do share is that the square bottom
edge sat 12dp above the heading, which makes them read as one shape.

Not verified without a device: whether rounding the corners is enough to stop that reading. If it
is not, the one-attribute change is the preview's `layout_marginBottom` from 12dp to 20dp.

## L6 - the switches on four screens are deformed. One widget, four screens. Fixed.

Reported from Urge Surfing, Nudges, Sip & Stretch and Scheduled Notifications: the white thumb is
an ellipse that overhangs a short, squashed track.

The app has two switch implementations and the screens disagree about which one they use. The
custom `neth.iecal.curbox.ui.views.IosSwitch` paints its own 51x31dp pill and a 27dp thumb
(`IosSwitchPainter.kt:30-33`) and replaces both host drawables with empty placeholders of the right
size (`IosSwitch.kt:31-32`), so nothing the theme says about thumb or track can affect it. 24
layouts use it, including the screen he named as the reference, Mindful Messages
(`fragment_mindful_messages.xml:35`).

Six switches in four layouts used a plain `MaterialSwitch` instead, and the theme handed that widget
a thumb it cannot lay out: `values/widget_styles.xml:133-141` `Widget.Horus.Switch` overrode
`android:thumb` with `@drawable/ios_thumb_round`, a fixed 27dp oval. That is what produced the
ellipse overhanging the track on exactly those four screens.

Change:
- the six `MaterialSwitch` elements became `IosSwitch`, the same widget as the reference:
  `fragment_urge_surf.xml:43` and `:51`, `fragment_nudges.xml:43` and `:191`,
  `fragment_sip_stretch.xml:43`, `fragment_scheduled_notifications.xml:43`. Only `isChecked` and
  `setOnCheckedChangeListener` are used on them in Kotlin, so the binding type change is safe.
- the `android:thumb` override is gone from `Widget.Horus.Switch` and `ios_thumb_round.xml` with it,
  so no plain switch can be handed a thumb it cannot lay out again. The style keeps its tints.

Blast radius: six switches on four screens changed. Every other switch in the app already used
`IosSwitch` or `IosSwitchCompat`, which share `IosSwitchPainter`, and are unchanged.

## L7 - the reel counter can show 0 mid-scroll. Fixed.

`ReelsCountTracker.kt:246-252`, the settings collector, wrote `getSessionCount()` into the counter,
while the other two writers use the day's total: the count path at `:1065-1072` and the attach path
at `:650`. `getSessionCount()` reads `sessionCounts[pkg]`, which `endSession()` (`:886-907`) sets to
0. So any settings emission after a session ended painted a 0 on the pill, and the next counted reel
rewrote it with the day's total. That is the "shows zero for a moment and then continues counting".

Change: that one line writes `getTodayCount()`, the same number as the other two writers. Nothing
else about the counter changed.

## Not changed: the counter disappearing mid-scroll, and the status bar icon.

The counter is not a notification. It is a `TYPE_ACCESSIBILITY_OVERLAY` window
(`ReelsOverlayManager.kt:107-115`), and nothing on the reel-count path posts or cancels a
notification (`ReelsCountTracker.kt:626-628`). The app's only notification sites are the foreground
service notification (`BaseBlockingService.kt:106-111`), the nudge and win notifications
(`NudgeNotifier.kt:105-108`, `:148-155`), the timer notification (`TimerNotification.kt:157`,
`:164`), the scheduled ping (`ScheduledNotificationsService.kt:159`), the node picker
(`NodePickerService.kt:93-95`) and the Direct ADB return fallback (`AppBlockerService.kt:780`).

What takes the pill off the screen and puts it back:
- `endSession()` (`:886-907`) fades it through `hideCounterSurface()` (`:1113-1117`), and the
  confirmed-leave path also removes the window (`:704`).
- the next counted reel calls `showCounterSurface()` (`:628-652`), which re-adds the window and
  repaints the number from `getTodayCount()`.
- with checkpoints on, `ReelCounterOverlayConfig.shouldShowAtCount` (`:16-20`) hides the pill except
  on multiples of the interval. That one is by design.

Measured on his 25 second recording, all 2124 frames: the status bar icon at x=283..293, y=17..26 is
present and pixel-identical in every frame (49-56 orange pixels, 42-44 white), so no notification
appears or disappears in that clip. That icon is also not Horus's: `ic_stat_horus.png` is the Eye of
Horus line art with a transparent background (alpha 0 in 29813 of its 36864 pixels), which the
status bar would draw as a white eye, not an orange square. No Horus icon appears in the status bar
anywhere in the clip.

## What is not verified without a device

Every change here is an attribute or one element, and each follows from the layout rather than from
a look at a rendered screen: three 16dp margins the file already uses four times, one 80dp bottom
padding four other screens already use, and one card style the same screen already uses four times.
Nothing has been seen on a phone. The two open questions are named above: whether L1 and L2 are
enough for the paragraph he circled, and whether the rounded preview separates the block from its
heading.
