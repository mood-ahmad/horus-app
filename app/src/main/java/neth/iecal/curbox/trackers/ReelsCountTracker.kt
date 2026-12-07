package neth.iecal.curbox.trackers

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Context.RECEIVER_EXPORTED
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.util.LruCache
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.BuildConfig
import neth.iecal.curbox.blockers.ReelChange
import neth.iecal.curbox.blockers.ReelDetectionLog
import neth.iecal.curbox.blockers.ReelIdentity
import neth.iecal.curbox.blockers.ReelTreeSnapshot
import neth.iecal.curbox.blockers.compareReelIdentity
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.data.db.AppDatabase
import neth.iecal.curbox.data.db.ReelStatsDao
import neth.iecal.curbox.data.db.ReelStatsEntity
import neth.iecal.curbox.data.models.ReelCounterOverlayConfig
import neth.iecal.curbox.hardcoded.ReelAppConfig.Companion.watchedData
import neth.iecal.curbox.services.BaseBlockingService
import neth.iecal.curbox.ui.overlay.ReelsOverlayManager
import neth.iecal.curbox.utils.TimeTools
import java.util.concurrent.ConcurrentHashMap
import android.view.inputmethod.InputMethodManager



class ReelsCountTracker {

    companion object {
        const val INTENT_ACTION_REFRESH_REEL_COUNTER = "neth.iecal.curbox.refresh.reel_counter"

        /** Delay after the last pager scroll before the service asks for one more settled read. */
        const val PAGER_SETTLE_RECHECK_MS = 250L

        private const val UNKNOWN_INDEX = -1

        /** The count for the app open now, published so the diagnostics screen can post it. */
        @Volatile
        var lastSessionCount: Int = 0
            private set
        // Scroll events repeat every 100 ms while the pager moves, so this gap means it has stopped.
        private const val PAGER_SETTLE_MS = 150L
        private const val PAGED_REEL_HISTORY = 50
        private const val MAX_SKIPPED_REELS = 10
        private const val TRACE_TAG = "ReelsCountTracker"

        /**
         * How long the session survives after the reel screen stops matching. An ad, the comments
         * sheet or a half-loaded page makes the detector return null for a while; ending the
         * session there is what used to wipe the counter mid-session.
         */
        private const val SESSION_GRACE_MS = 60_000L

        /** How long a session can be restored after the accessibility service was recreated. */
        private const val SESSION_RESUME_MS = 60_000L

        /**
         * How long a leave has to hold before a session ends.
         *
         * A session end cancels the Live update, so a false end is visible as a chip that vanishes
         * and a count that goes back to zero. The two ways one used to fire on a single sample were a
         * watched app's event with no detector result while one foreground read named another
         * package, and any foreign window-state change, which covers a screenshot preview, an input
         * method and a notification popup. None of those is proof he left, so the leave is confirmed
         * after this long and dropped if the app is back in front by then.
         */
        private const val LEAVE_CONFIRM_MS = 5_000L

        private const val SESSION_PREFS = "reel_counter_session"
        private const val KEY_PKG = "pkg"
        private const val KEY_COUNT = "count"
        private const val KEY_UPDATED_AT = "updated_at"
        private const val KEY_LAST_REEL = "last_reel"
    }

    private lateinit var service: BaseBlockingService
    private lateinit var overlayManager: ReelsOverlayManager
    private lateinit var reelStatsDao: ReelStatsDao
    private lateinit var crashLogger: CrashLogger

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var isOnDisplayCounter = true
    private var overlayConfig = ReelCounterOverlayConfig()
    private var todayCount = 0
    private var lastDateStr = TimeTools.getCurrentDate()
    private var reelCountedCallback: (String) -> Unit = {}


    private val lastDynamicText = mutableMapOf<String, String>()
    private val seenReelsCache = mutableMapOf<String, LruCache<String, Boolean>>()

    private class PagerPosition(val index: Int, val scrolledAt: Long)
    private class PagedReel(
        val sessionStartedAt: Long,
        val index: Int,
        val author: String,
        var text: String
    )
    private class PagedSession(val startedAt: Long) {
        var current: PagedReel? = null
        val seenIndices = HashSet<Int>()
    }

    // Written from onAccessibilityEvent and read by the background worker.
    private val pagerPositions = ConcurrentHashMap<String, PagerPosition>()
    private val pagedSessions = mutableMapOf<String, PagedSession>()
    private val recentPagedReels = mutableMapOf<String, ArrayDeque<PagedReel>>()

    private var ignored = listOf<String>()

    /**
     * True while the count lives in Android 16's promoted ongoing notification. The overlay and the
     * notification are never both on screen: one surface per device, chosen in [showCounterSurface].
     */
    private var liveUpdatePosted = false

    // One counter per app, and every app open starts again from zero. The daily total is separate,
    // and that is what the counter screen shows.
    private var sessionPkg: String? = null
    private val sessionCounts = mutableMapOf<String, Int>()
    private val sessionSeen = mutableMapOf<String, MutableSet<String>>()

    /** elapsedRealtime when the reel screen stopped matching; 0 while it still matches. */
    private var sessionMissingSince = 0L

    /** elapsedRealtime when something else came to the front, and the session it threatens. */
    private var pendingLeaveSince = 0L
    private var pendingLeavePkg: String? = null

    /** The count the system surface is showing, so an unchanged number is never re-posted. */
    private var lastPostedCount = -1

    /** Last counted reel key, so a restarted service can resume without counting it again. */
    private var lastReelKey = ""

    private data class RestoredSession(
        val pkg: String,
        val count: Int,
        val updatedAtMs: Long,
        val lastReel: String
    )

    private var pendingRestore: RestoredSession? = null

    private val sessionPrefs by lazy {
        service.getSharedPreferences(SESSION_PREFS, Context.MODE_PRIVATE)
    }
    fun setup(
        service: BaseBlockingService,
        overlayManager: ReelsOverlayManager,
        onReelCounted: (String) -> Unit
    ) {
        this.service = service
        this.overlayManager = overlayManager
        crashLogger = CrashLogger(service)
        reelCountedCallback = onReelCounted

        ignored = listOf("com.android.systemui",
            service.packageName,
            "com.google.android.apps.wellbeing")
        val db = AppDatabase.getInstance(service)
        this.reelStatsDao = db.reelStatsDao()

        scope.launch {
            service.dataStoreManager.settings.collectLatest { settings ->
                isOnDisplayCounter = settings.isReelCounterOn
                overlayConfig = settings.reelCounterOverlayConfig
                postOverlayUpdate {
                    overlayManager.binding?.reelCounter?.text = getSessionCount().toString()
                    overlayManager.setCounterVisible(shouldShowCounter())
                }
            }
        }

        scope.launch {
            try {
                lastDateStr = TimeTools.getCurrentDate()
                todayCount = reelStatsDao.getCount(lastDateStr) ?: 0
            } catch (_: Exception) {
                todayCount = 0
            }
        }

        pendingRestore = readPersistedSession()
    }

    /**
     * Records the reel pager position. Cheap enough to run inline, so the position survives even
     * when the conflated background channel drops the scroll event itself.
     * Returns true for reel pager scrolls, which need a settled read once the pager stops.
     */
    fun onPagerEvent(event: AccessibilityEvent): Boolean {
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val pkg = event.packageName?.toString() ?: return false
        val pagerClassName = watchedData[pkg]?.pagerClassName ?: return false
        // Horizontal pagers, such as the main tab pager, share the class but never scroll vertically.
        if (event.className?.toString() != pagerClassName || event.scrollDeltaY == 0) return false
        if (event.fromIndex < 0) return false
        pagerPositions[pkg] = PagerPosition(event.fromIndex, SystemClock.uptimeMillis())
        return true
    }

    fun onEvent(event: AccessibilityEvent?, dynamicComparator: String?, position: Int? = null) {
        try {
            val pkg = event?.packageName?.toString() ?: return
            if (ignored.contains(pkg)) return

            // The counter watches every app we can read a reel in, not the apps he blocks: a reel
            // is counted here whether or not shorts blocking is on for that app.
            val data = watchedData[pkg]

            if (data != null) {
                if (dynamicComparator == null) {
                    if (sessionPkg == pkg) {
                        val foreground = foregroundPackage()
                        if (foreground != null && foreground != pkg &&
                            foreground != service.packageName && !isInputMethod(foreground)) {
                            // One foreground read is not enough to end a session. This read is taken in
                            // the background worker, after the event, so it can name the launcher, a
                            // screenshot preview or a notification popup that is gone by the time
                            // anyone looks. Confirm the leave before throwing the session away.
                            confirmLeave(foreground)
                        } else {
                            // An ad, the comments sheet or a half-loaded page inside the app. The
                            // session and the last reel stay, so the next reel still counts and the
                            // one already on screen is not counted again.
                            if (sessionMissingSince == 0L) {
                                sessionMissingSince = SystemClock.elapsedRealtime()
                                session("reel screen lost inside the app, session kept")
                            }
                            hideReelCounter()
                        }
                    }
                    return
                }

                adoptRestoredSession(pkg)

                if (sessionPkg != pkg) {
                    beginSession(pkg)
                } else if (sessionMissingSince != 0L) {
                    val gap = SystemClock.elapsedRealtime() - sessionMissingSince
                    sessionMissingSince = 0L
                    if (gap > SESSION_GRACE_MS) {
                        session("reel screen gone for ${gap}ms, new session")
                        pagedSessions.remove(pkg)
                        beginSession(pkg)
                    }
                }
                if ((event.eventType and data.eventType) == 0) return
                showCounterSurface()

                when {
                    // The detector reads its own position, so wait for it instead of guessing from text.
                    data.positionMarker != null -> {
                        if (position != null) {
                            checkForScriptPositionProgression(pkg, position, dynamicComparator)
                        } else {
                            // The page carried no row, which some builds do. Counting nothing there
                            // would make the app look like it never fires, so use the reel's text.
                            checkForReelProgression(
                                pkg,
                                dynamicComparator,
                                data.deduplicateComparators,
                                data.initialComparator
                            )
                        }
                    }
                    data.pagerClassName != null -> checkForPagedReelProgression(pkg, dynamicComparator)
                    else -> checkForReelProgression(
                        pkg,
                        dynamicComparator,
                        data.deduplicateComparators,
                        data.initialComparator
                    )
                }
            } else {
                // A package that is not a supported app came to the front. Only a foreground change
                // counts as leaving: other event types from other packages, such as an input method
                // while he types a comment, must not end the session or take the counter away.
                if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                    // Not every foreign window is a leave: a screenshot preview, an input method and a
                    // notification popup all raise one, and each of them used to end the session and
                    // cancel the Live update on the spot. Confirm first, and keep the session when the
                    // window is gone again by the time the check runs.
                    confirmLeave(pkg)
                }
                return
            }


        } catch (error: Exception) {
            crashLogger.logNonFatalError(error)
        }
    }

    private fun checkForReelProgression(
        pkg: String,
        currentText: String,
        deduplicateComparators: Boolean,
        initialComparator: String?
    ) {
        if (currentText.trim().isBlank()) {
            if (!initialComparator.isNullOrBlank() && lastDynamicText[pkg].isNullOrEmpty()) {
                lastDynamicText[pkg] = initialComparator
            }
            return
        }

        val previousText = lastDynamicText[pkg] ?: ""
        if (currentText != previousText) {
            val isSubstantialChange = isSubstantialTextChange(currentText, previousText)

            // An empty previous text is the first reel of a session, and it counts like any other.
            // Repeats inside one session are stopped by the session's own seen set, not by this.
            if (isSubstantialChange) {
                if (!deduplicateComparators) {
                    onReelCounted(pkg, "text:" + currentText)
                } else {
                    val appCache = seenReelsCache.getOrPut(pkg) { LruCache(50) }
                    if (appCache.get(currentText) == null) {
                        onReelCounted(pkg, "text:" + currentText)
                        appCache.put(currentText, true)
                    }
                }
            }
            
            if (isSubstantialChange || currentText.length > previousText.length) {
                lastDynamicText[pkg] = currentText
            }
        }
    }

    /**
     * Counts reels in apps whose pager reports positions. A new pager position is always a new
     * reel. Without a position from this viewer session, a clear change in the reel text decides.
     * The first reel of a session counts too, unless it was just seen, such as after a tab switch.
     */
    private fun checkForPagedReelProgression(pkg: String, currentText: String) {
        val now = SystemClock.uptimeMillis()
        val session = pagedSessions.getOrPut(pkg) { PagedSession(startedAt = now) }
        val position = pagerPositions[pkg]
        // While the pager moves, its position lags behind and reads can mix two pages.
        if (position != null && now - position.scrolledAt < PAGER_SETTLE_MS) return
        val index = position?.takeIf { it.scrolledAt >= session.startedAt }?.index ?: UNKNOWN_INDEX
        recordPagedReel(pkg, session, index, currentText)
    }

    /** Detectors such as YouTube read the position from the page itself, so no event index is needed. */
    private fun checkForScriptPositionProgression(pkg: String, index: Int, currentText: String) {
        val now = SystemClock.uptimeMillis()
        val session = pagedSessions.getOrPut(pkg) { PagedSession(startedAt = now) }
        // The row is enough to count, so a page whose text has not loaded yet is still a reel.
        recordPagedReel(
            pkg,
            session,
            index,
            currentText.ifBlank { "position:$index" },
            restartOnLargeBackJump = true
        )
    }

    private fun recordPagedReel(
        pkg: String,
        session: PagedSession,
        index: Int,
        currentText: String,
        restartOnLargeBackJump: Boolean = false
    ) {
        if (currentText.isBlank()) return
        val author = currentText.substringBefore('\n').trim()
        if (author.isEmpty()) return

        val reel = PagedReel(session.startedAt, index, author, currentText)
        val previous = session.current
        // A large jump back means the feed restarted its positions, not that every reel was swiped.
        if (restartOnLargeBackJump && previous != null &&
            previous.index != UNKNOWN_INDEX && index != UNKNOWN_INDEX &&
            index < previous.index && previous.index - index > MAX_SKIPPED_REELS
        ) {
            val restarted = PagedSession(startedAt = SystemClock.uptimeMillis())
            pagedSessions[pkg] = restarted
            recordPagedReel(pkg, restarted, index, currentText)
            return
        }
        // The position decides when both reads have one; the text is the tiebreaker. A page with no
        // position whose text did not change is reported as ambiguous rather than silently dropped.
        val verdict = compareReelIdentity(
            previous?.let {
                ReelIdentity(
                    index = it.index.takeIf { previousIndex -> previousIndex != UNKNOWN_INDEX },
                    author = it.author,
                    text = it.text
                )
            },
            ReelIdentity(
                index = index.takeIf { it != UNKNOWN_INDEX },
                author = author,
                text = currentText
            ),
            ::isSubstantialTextChange
        )
        if (previous != null && verdict.change != ReelChange.NEW) {
            previous.text = currentText
            if (verdict.change == ReelChange.AMBIGUOUS) {
                ReelDetectionLog.recordCount(
                    packageName = pkg,
                    counted = false,
                    decidedBy = verdict.decidedBy,
                    detail = "same author and text, no page index: this page cannot be told from the last one"
                )
                // This is the one path that needs the tree and never had one: the detector read the
                // page fine, so no capture fired, and the page went uncounted with nothing to look at.
                captureUnreadablePage(pkg)
            }
            return
        }

        session.current = reel
        // A quick swipe may have counted this page already while passing it.
        val countedWhilePassing = index != UNKNOWN_INDEX && index in session.seenIndices
        if (previous != null && previous.index != UNKNOWN_INDEX && index != UNKNOWN_INDEX) {
            countPassedReels(pkg, session, previous.index, index)
        }
        if (index != UNKNOWN_INDEX) session.seenIndices.add(index)

        val recent = recentPagedReels.getOrPut(pkg) { ArrayDeque() }
        val seenRecently = recent.any { !isDifferentReel(it, reel) }
        if (!seenRecently) {
            recent.addLast(reel)
            if (recent.size > PAGED_REEL_HISTORY) recent.removeFirst()
        }
        if (seenRecently || countedWhilePassing) {
            trace("seen again at $index: $author")
            return
        }
        trace("new reel at $index after ${previous?.index}: $author")
        // The index alone is not enough to name a reel: a pager can report one row for every page,
        // and then a new reel would reuse the key of the last one and be refused as already seen.
        // The reel's own text is part of the key, so a new page at a repeated index still counts.
        val counted = onReelCounted(pkg, "pos:$index:$author")
        ReelDetectionLog.recordCount(
            packageName = pkg,
            counted = counted,
            decidedBy = verdict.decidedBy,
            detail = "index=$index author=$author"
        )
    }

    /**
     * Takes a tree of the page the detector read but could not tell apart from the last one, so the
     * report carries the ids that would settle it instead of a line saying it could not decide.
     */
    private fun captureUnreadablePage(pkg: String) {
        try {
            val root = service.rootInActiveWindow ?: return
            try {
                ReelTreeSnapshot.maybeCapture(
                    service,
                    pkg,
                    root,
                    reason = "cannot tell this page from the last one",
                    eager = true
                )
            } finally {
                @Suppress("DEPRECATION")
                root.recycle()
            }
        } catch (_: Throwable) {
        }
    }

    /** A quick swipe can pass a reel before it settles, but the pager still showed it. */
    private fun countPassedReels(pkg: String, session: PagedSession, from: Int, to: Int) {
        val passed = if (to > from) from + 1 until to else to + 1 until from
        for (passedIndex in passed.take(MAX_SKIPPED_REELS)) {
            if (session.seenIndices.add(passedIndex)) {
                trace("passed reel at $passedIndex between $from and $to")
                onReelCounted(pkg, "pos:$passedIndex")
            }
        }
    }

    /** Debug builds explain each counting decision, for tools/reel-counter-test. */
    private fun trace(message: String) {
        if (BuildConfig.DEBUG) Log.i(TRACE_TAG, message)
    }

    /**
     * A session event that has to reach the report, not only the debug log: a counter that drops to
     * zero mid-scroll is either a dead process or a session ended and begun again, and only these
     * lines tell the two apart on his phone, where the app is not a debug build.
     */
    private fun session(message: String) {
        if (BuildConfig.DEBUG) Log.i(TRACE_TAG, message)
        neth.iecal.curbox.blockers.ReelDetectionLog.noteSession(message)
    }

    private fun isDifferentReel(first: PagedReel, second: PagedReel): Boolean {
        // Positions restart in every pager, so they only compare within one session.
        if (first.sessionStartedAt == second.sessionStartedAt &&
            first.index != UNKNOWN_INDEX && second.index != UNKNOWN_INDEX &&
            first.index != second.index
        ) {
            return true
        }
        // Equal indices do not mean the same reel: some pagers report the same row on every page,
        // which made the counter stand still while the reel screen was open. The text decides here.
        // Without a position the reel's own text decides too.
        // Comparing the author alone counted two different reels by the same account as one.
        if (first.text == second.text) return false
        if (first.text.isEmpty() || second.text.isEmpty()) return true
        return isSubstantialTextChange(first.text, second.text)
    }

    /**
     * Puts the count on the surface this device has: Android 16's promoted ongoing notification when
     * the system allows it, our own overlay otherwise. Never both, and never a plain notification in
     * the shade as a consolation prize.
     */
    private fun showCounterSurface() {
        if (liveUpdatePosted && ReelLiveUpdate.state(service) == ReelLiveUpdate.State.ABSENT) {
            // He dismissed it, or the system took it away. The session is still running, so the
            // surface has to come back rather than staying gone until the app is restarted.
            liveUpdatePosted = false
        }
        if (!liveUpdatePosted && ReelLiveUpdate.canUse(service)) {
            val count = getSessionCount()
            val onScreen = ReelLiveUpdate.state(service) != ReelLiveUpdate.State.ABSENT
            if (onScreen && count == lastPostedCount) {
                // The surface already shows this number. Posting it again would be a second alert
                // for a count he has already seen, which is exactly what the recording shows.
                liveUpdatePosted = true
            } else {
                liveUpdatePosted = ReelLiveUpdate.post(service, count)
                if (liveUpdatePosted) lastPostedCount = count
            }
        }
        if (liveUpdatePosted) {
            if (overlayManager.isOverlayVisible) {
                postOverlayUpdate { overlayManager.removeOverlay() }
            }
            return
        }
        if (ReelLiveUpdate.isLiveUpdatePlatform) {
            // Android 16 and up has one surface only. When the Live update is not allowed, the
            // counter screen says which condition is missing; drawing the old overlay here would
            // put two counters on one phone.
            if (overlayManager.isOverlayVisible) {
                postOverlayUpdate { overlayManager.removeOverlay() }
            }
            return
        }
        if (Settings.canDrawOverlays(service) && !overlayManager.isOverlayVisible) {
            postOverlayUpdate {
                if (!overlayManager.isOverlayVisible) {
                    overlayManager.reelsScrolledThisSession = getSessionCount()
                    overlayManager.startDisplaying(overlayConfig, shouldShowCounter())
                }
            }
        }
    }

    fun getTodayCount(): Int = todayCount

    /** The count for the app that is open right now. Each open starts a new one at zero. */
    fun getSessionCount(): Int = (sessionCounts[sessionPkg] ?: 0).also {
        lastSessionCount = it
        neth.iecal.curbox.blockers.ReelDetectionLog.noteSessionCount(it)
    }

    /**
     * A session ends when the app is really gone, not the first time something else draws a window.
     *
     * The leave is recorded once and confirmed after [LEAVE_CONFIRM_MS]. If the watched app is back in
     * front at that point the leave did not hold and nothing happens; if something else is still in
     * front, the session ends, which is also the only thing that cancels the Live update. A foreground
     * read that cannot be taken keeps the session: a stale count for a moment is cheaper than throwing
     * away a session he is still in.
     */
    private fun confirmLeave(foreignPkg: String) {
        val pkg = sessionPkg ?: return
        if (foreignPkg == pkg || foreignPkg == service.packageName) return
        if (pendingLeaveSince != 0L) return
        pendingLeaveSince = SystemClock.elapsedRealtime()
        pendingLeavePkg = pkg
        session("something else came to the front ($foreignPkg), checking whether he left")
        mainHandler.postDelayed(leaveCheck, LEAVE_CONFIRM_MS)
    }

    private val leaveCheck = Runnable { recheckLeave() }

    private fun recheckLeave() {
        val pkg = pendingLeavePkg
        pendingLeaveSince = 0L
        pendingLeavePkg = null
        if (pkg == null || sessionPkg != pkg) return
        val now = foregroundPackage()
        if (now == null) {
            session("foreground unreadable at the leave check, session kept")
            return
        }
        if (now == pkg || now == service.packageName || isInputMethod(now)) {
            session("leave did not hold ($now), session kept")
            return
        }
        session("left $pkg for $now, session over")
        endSession()
        if (overlayManager.isOverlayVisible) {
            postOverlayUpdate { overlayManager.removeOverlay() }
        }
    }

    private fun beginSession(pkg: String) {
        sessionPkg = pkg
        sessionCounts[pkg] = 0
        sessionSeen[pkg] = mutableSetOf()
        sessionMissingSince = 0L
        pendingLeaveSince = 0L
        pendingLeavePkg = null
        lastReelKey = ""
        // Every open starts from zero, so nothing from the last visit to this app may decide what
        // counts as "already seen" now.
        lastDynamicText.remove(pkg)
        pagedSessions.remove(pkg)
        persistSession()
        // The count goes back to zero on the surface without cancelling anything. One notification
        // identity for the whole session: an update to the same id is not a new entry, while cancel
        // and re-post is what made the chip blink and start again at every session. A live update is
        // reused when it is still there; only when it is gone is a new one posted.
        if (liveUpdatePosted) {
            if (ReelLiveUpdate.update(service, 0) == ReelLiveUpdate.State.ABSENT) {
                liveUpdatePosted = false
                showCounterSurface()
            }
        } else {
            showCounterSurface()
        }
        session("new session for $pkg")
    }

    /**
     * Ends the session for the app he left: the count for that app is gone, the next open starts at
     * zero, and both surfaces come down. This is the only place that cancels the Live update, so an
     * ad or a comments sheet inside the app never takes it away mid-session.
     */
    private fun endSession() {
        val pkg = sessionPkg
        if (pkg != null) {
            session("session ended for $pkg at ${sessionCounts[pkg] ?: 0}")
            sessionCounts[pkg] = 0
            sessionSeen.remove(pkg)
            lastDynamicText.remove(pkg)
            pagedSessions.remove(pkg)
            lastReelKey = ""
            sessionPkg = null
            sessionMissingSince = 0L
            clearPersistedSession()
        }
        hideCounterSurface()
    }

    /** The package of the window in front, or null when the service cannot read one. */
    private fun foregroundPackage(): String? = try {
        service.rootInActiveWindow?.packageName?.toString()
    } catch (_: Throwable) {
        null
    }

    /** An input method window is not him leaving the app, so it never ends a session. */
    private fun isInputMethod(pkg: String): Boolean = try {
        val imm = service.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.enabledInputMethodList?.any { it.packageName == pkg } == true
    } catch (_: Throwable) {
        false
    }

    private fun clearPersistedSession() {
        try {
            sessionPrefs.edit().clear().apply()
        } catch (_: Throwable) {
        }
    }

    /**
     * Writes the live session down so a recreated accessibility service can pick it up again
     * instead of starting the counter from zero while the app is still open.
     */
    private fun persistSession() {
        val pkg = sessionPkg ?: return
        sessionPrefs.edit()
            .putString(KEY_PKG, pkg)
            .putInt(KEY_COUNT, sessionCounts[pkg] ?: 0)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .putString(KEY_LAST_REEL, lastReelKey)
            .apply()
    }

    private fun readPersistedSession(): RestoredSession? {
        return try {
            val prefs = sessionPrefs
            val pkg = prefs.getString(KEY_PKG, null)
            if (pkg.isNullOrBlank()) return null
            RestoredSession(
                pkg = pkg,
                count = prefs.getInt(KEY_COUNT, 0),
                updatedAtMs = prefs.getLong(KEY_UPDATED_AT, 0L),
                lastReel = prefs.getString(KEY_LAST_REEL, "") ?: ""
            )
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Resumes the persisted session for this package when it is still recent, and seeds the
     * duplicate guards so the reel already on screen is not counted a second time.
     */
    private fun adoptRestoredSession(pkg: String) {
        val restored = pendingRestore ?: return
        pendingRestore = null
        if (restored.pkg != pkg || sessionPkg != null) return
        if (System.currentTimeMillis() - restored.updatedAtMs > SESSION_RESUME_MS) return

        sessionPkg = pkg
        sessionCounts[pkg] = restored.count
        sessionMissingSince = 0L
        lastReelKey = restored.lastReel
        sessionSeen.getOrPut(pkg) { mutableSetOf() }.add(restored.lastReel)

        if (restored.lastReel.startsWith("pos:")) {
            val index = restored.lastReel.removePrefix("pos:").toIntOrNull()
            if (index != null) {
                val started = SystemClock.uptimeMillis()
                val session = PagedSession(startedAt = started)
                session.current = PagedReel(started, index, "", "")
                session.seenIndices.add(index)
                pagedSessions[pkg] = session
            }
        } else if (restored.lastReel.startsWith("text:")) {
            lastDynamicText[pkg] = restored.lastReel.removePrefix("text:")
        }

        session("resumed session for $pkg at ${restored.count}")
    }

    /**
     * Counts one reel. [reelKey] identifies the reel inside this app session, so going back to one
     * already seen cannot count it twice: the pager position, or the reel's own text when the app
     * exposes no position. A null key only comes from a caller that already knows it is new.
     */
    private fun onReelCounted(packageName: String, reelKey: String? = null): Boolean {
        if (reelKey != null) {
            val seen = sessionSeen.getOrPut(packageName) { mutableSetOf() }
            if (!seen.add(reelKey)) {
                trace("already counted in this session: $reelKey")
                return false
            }
        }

        val date = TimeTools.getCurrentDate()
        if (date != lastDateStr) {
            todayCount = 0
            lastDateStr = date
        }
        todayCount++
        val sessionCount = (sessionCounts[packageName] ?: 0) + 1
        sessionCounts[packageName] = sessionCount
        // The report reads this field, not the map. It used to be written only from
        // getSessionCount(), which nothing calls while the Live update is posted, so his dump said
        // "18 counted, session-count: 0": the tally climbed and the number he was shown stayed at
        // the last value written, zero. The decision and the display now come from the same place.
        neth.iecal.curbox.blockers.ReelDetectionLog.noteSessionCount(sessionCount)
        if (reelKey != null) lastReelKey = reelKey
        persistSession()
        reelCountedCallback(packageName)
        overlayManager.reelsScrolledThisSession = sessionCount

        // The day's total is what the counter screen reads back, so it is written whichever surface
        // is drawing the count. Skipping it while the Live update was posted is why the screen fell
        // back to an older number as soon as he opened the app.
        scope.launch {
            try {
                reelStatsDao.upsert(ReelStatsEntity(date = date, count = todayCount))
            } catch (_: Exception) { }
        }
        service.lastBackPressTimeStamp = SystemClock.uptimeMillis()

        if (liveUpdatePosted) {
            // Same count source as the overlay, on the system's own surface.
            val updated = ReelLiveUpdate.update(service, sessionCount)
            lastPostedCount = sessionCount
            if (updated == ReelLiveUpdate.State.ABSENT) {
                // The system dropped or the user dismissed it, so fall back to the overlay.
                liveUpdatePosted = false
                showCounterSurface()
            }
            return true
        }

        if (!ReelLiveUpdate.isLiveUpdatePlatform) {
            postOverlayUpdate {
                val shouldShow = shouldShowCounter()
                if (shouldShow) {
                    overlayManager.binding?.reelCounter?.apply {
                        text = sessionCount.toString()
                    }
                }
                overlayManager.setCounterVisible(shouldShow)
            }
        }
        return true
    }

    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                INTENT_ACTION_REFRESH_REEL_COUNTER -> setup(
                    service,
                    overlayManager,
                    reelCountedCallback
                )
            }
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    fun setupReceivers() {
        val filter = IntentFilter().apply {
            addAction(INTENT_ACTION_REFRESH_REEL_COUNTER)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            service.registerReceiver(refreshReceiver, filter, RECEIVER_EXPORTED)
        } else {
            service.registerReceiver(refreshReceiver, filter)
        }
    }

    fun onDestroy() {
        postOverlayUpdate {
            overlayManager.removeOverlay()
            overlayManager.binding = null
        }
        try { service.unregisterReceiver(refreshReceiver) } catch (_: Exception) {}
    }

    /** Hides the floating counter. The session and its Live update stay. */
    private fun hideReelCounter() {
        postOverlayUpdate { overlayManager.setCounterVisible(false) }
    }

    /** Takes both surfaces down. Only a session that is over does this. */
    private fun hideCounterSurface() {
        hideReelCounter()
        if (liveUpdatePosted) {
            liveUpdatePosted = false
            ReelLiveUpdate.cancel(service)
        }
    }

    private fun shouldShowCounter(): Boolean =
        isOnDisplayCounter && overlayConfig.shouldShowAtCount(getSessionCount())

    private fun postOverlayUpdate(block: () -> Unit) {
        mainHandler.post {
            try {
                block()
            } catch (error: Exception) {
                crashLogger.logNonFatalError(error)
            }
        }
    }

    private fun isSubstantialTextChange(currentText: String, previousText: String): Boolean {
        if (currentText.isEmpty() || previousText.isEmpty()) return true

        fun countWords(text: String, wordCounts: HashMap<String, Int>) {
            val len = text.length
            var start = -1
            for (i in 0 until len) {
                if (text[i].isWhitespace()) {
                    if (start != -1) {
                        val word = text.substring(start, i)
                        wordCounts[word] = wordCounts.getOrDefault(word, 0) + 1
                        start = -1
                    }
                } else {
                    if (start == -1) start = i
                }
            }
            if (start != -1) {
                val word = text.substring(start, len)
                wordCounts[word] = wordCounts.getOrDefault(word, 0) + 1
            }
        }

        val currentWords = HashMap<String, Int>()
        val previousWords = HashMap<String, Int>()
        
        countWords(currentText, currentWords)
        countWords(previousText, previousWords)

        if (currentWords.isEmpty() || previousWords.isEmpty()) return true

        var intersectionSize = 0
        var totalSmaller = 0
        
        val smallerMap = if (currentWords.size < previousWords.size) currentWords else previousWords
        val largerMap = if (currentWords.size < previousWords.size) previousWords else currentWords

        for ((word, count) in smallerMap) {
            totalSmaller += count
            val largerCount = largerMap[word] ?: 0
            intersectionSize += minOf(count, largerCount)
        }

        if (totalSmaller == 0) return true

        val overlapRatio = intersectionSize.toFloat() / totalSmaller
        return overlapRatio < 0.90f
    }
}
