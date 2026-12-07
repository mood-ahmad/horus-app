# The shape rule, as it runs

This is the rule the reel counter uses when an app's own detector reads nothing: no view id, no word,
no app name. It is here in the form another project can test a node tree against, with the exact
predicates in the order they run and the failure each one is meant to catch.

Source: `ReelAppConfig.structuralScript()` (which is `feedScript` with no ids), compiled at service
start in `ReelScriptRunner.setup`, run by `ReelScriptRunner.runStructural`. It is the second attempt
only: the app's own detector runs first on the same tree, and the fallback runs on the null path.

## What the rule is handed

- `screen.width` and `screen.height` are `DisplayMetrics.widthPixels` and `heightPixels` of the
  service. Bounds are pixels in the same space as `AccessibilityNodeInfo.getBoundsInScreen`.
- Budget per run: 900000 ops, 60000 nodes, 200 ms. A run that breaks the budget or throws is logged as
  `structural-error` and counts nothing.
- Globals available to the script: `app` (package name), `screen`, `fbLabels`, `event`.

## Node properties, exactly

| property | value |
| --- | --- |
| `class` | `AccessibilityNodeInfo.getClassName()` |
| `id` | `getViewIdResourceName()`, fully qualified, e.g. `com.app:id/thing` |
| `text`, `desc` | `getText()`, `getContentDescription()` |
| `left`, `top`, `right`, `bottom` | bounds in screen, pixels |
| `w`, `h` | `right - left`, `bottom - top` |
| `visible` | `isVisibleToUser()` |
| `childCount`, `child(i)` | child count and the i-th child, `null` when out of range |
| `subtreeText(depth, chars)` | this node's text then its content description (only when the description differs from the text), then the same for each descendant depth first, each part trimmed, joined with a newline, cut at `chars` |

Selectors match as: `id` equals, `class` equals, `text` equals, `desc` equals, `textContains` and
`descContains` case-insensitive contains, plus `clickable`, `longClickable`, `scrollable`, `selected`,
`checked`. `findAll` walks the tree depth first, pre-order, and keeps at most 500 results.

## The predicates, in order

Each one returns `null` (this screen is not a reel, count nothing) when it fails.

**P1. Is the node on screen.** `visible` and the bounds overlap the screen at all: `right > 0`,
`left < screen.width`, `bottom > 0`, `top < screen.height`. Catches: nodes that are attached but
scrolled away, which some apps keep in the tree.

**P2. Find the pager.** Take every node whose `class` is `androidx.viewpager2.widget.ViewPager2` that
passes P1 and has `w >= screen.width * 0.95` and `h >= screen.height * 0.85`, and keep the LAST one in
tree order. If there is none, the same over `androidx.viewpager.widget.ViewPager`, then over
`androidx.recyclerview.widget.RecyclerView`. Catches: the timeline that these apps keep attached behind
the viewer (the old first-match rule picked that one and never found the viewer), and every list that
does not fill the screen, such as a feed with a tab bar or a grid.

**P3. No pager, no count.** If nothing passed P2, return null. Catches: a profile grid, a search
result, a home timeline. This is the predicate that keeps the fallback quiet on screens that are not
full-screen video.

**P4. The first item fills the pager.** `first = pager.child(0)`; return null when it is null or
`first.h < pager.h * 0.9`. Catches: a timeline post, which sits in a list with a header and buttons
above and below it and so is shorter than its own list; and a two-up grid, whose item is half the
pager. Measuring against the pager and not the screen is what makes this the same on every phone size.

**P5. The item fills the screen.** Return null when `first.h < screen.height * 0.8`. Catches: a small
pager that still holds one full item, such as a story tray or an inline carousel.

**P6. No reply field on screen.** `editor = find(class="android.widget.EditText")`; return null when an
`EditText` exists and passes P1. Catches: a story counted as a reel. A story has a reply field under
the video and a reel does not, and that is the one marker that separates them without reading a word.

**P7. Return the pager's text.** `pager.subtreeText(8, 4000)`: the pager's own text and description,
then its descendants depth first, at most 8 levels deep, at most 4000 characters. This string is the
page's identity input. The app's cleanser then runs over it, and a result that cleans to blank is not
counted at all.

## The rule, verbatim

This is the compiled program, with the id prefix resolved to nothing, exactly as `structuralScript()`
produces it.

```
fn isOnScreen(node) {
    if node == null or not node.visible { return false }
    return node.right > 0 and node.left < screen.width and
        node.bottom > 0 and node.top < screen.height
}

fn fillsScreen(node) {
    if node == null or not node.visible { return false }
    return node.w >= screen.width * 0.9 and node.h >= screen.height * 0.75
}

fn onScreenId(viewId) {
    for node in findAll(id="" + viewId) {
        if isOnScreen(node) { return node }
    }
    return null
}

feed = null
for node in findAll(class="androidx.viewpager2.widget.ViewPager2") {
    if isOnScreen(node) and node.w >= screen.width * 0.95 and node.h >= screen.height * 0.85 {
        feed = node
    }
}
if feed == null {
    for node in findAll(class="androidx.viewpager.widget.ViewPager") {
        if isOnScreen(node) and node.w >= screen.width * 0.95 and node.h >= screen.height * 0.85 {
            feed = node
        }
    }
}
if feed == null {
    for node in findAll(class="androidx.recyclerview.widget.RecyclerView") {
        if isOnScreen(node) and node.w >= screen.width * 0.95 and node.h >= screen.height * 0.85 {
            feed = node
        }
    }
}
if feed == null { return null }

first = feed.child(0)
if first == null or first.h < feed.h * 0.9 { return null }
if first.h < screen.height * 0.8 { return null }

editor = find(class="android.widget.EditText")
if editor != null and isOnScreen(editor) { return null }

return feed.subtreeText(8, 4000)
```

`fillsScreen` and `onScreenId` are used by the per-app detectors that call `feedScript` with ids; they
are defined here because the same function builds both, and the fallback passes no ids.

## How to test a tree against it

A tree is enough: for every node, `class`, `id`, `text`, `desc`, bounds and `visible`, plus
`screen.width` and `screen.height`. Nothing else is read. Then:

1. A reel tree must pass P2 through P6 and return a non-blank P7 string.
2. A story tree (same pager, an on-screen `EditText` under the video) must return null at P6.
3. A timeline tree (posts in a full-screen list, no pager) must return null at P2, or at P4 when the
   list is the pager.
4. A two-up grid must return null at P4.

Two properties are worth checking on every tree, because they are what the rule claims: nothing depends
on `left` or `right` alone, so a mirrored tree gives the same answer; and every size test is a fraction
of the pager or of the screen, so the same tree at another density gives the same answer.

## What it does not claim

- It says a screen is a full-screen one-at-a-time video surface, not that the app is Instagram or
  Snapchat. Anything shaped like that counts, which is the point and also the risk.
- P6 needs the reply field to be in the accessibility tree and on screen. A story viewer that does not
  expose it will pass P6.
- The pager classes are AndroidX. A pager built on a bare `ViewGroup` is only reached through the
  `RecyclerView` branch, and only when that list fills the screen.
- No tree from Snapchat Spotlight or from the nine other watched apps has been seen here. The rule is
  written to the shapes above and is unproven against those apps.
