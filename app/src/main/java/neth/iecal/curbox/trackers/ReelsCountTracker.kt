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
import android.util.Log
import android.util.LruCache
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.BuildConfig
import neth.iecal.curbox.blockers.ReelChange
import neth.iecal.curbox.blockers.ReelDetectionLog
import neth.iecal.curbox.blockers.ReelIdentity
import neth.iecal.curbox.blockers.ReelTreeSnapshot
import neth.iecal.curbox.blockers.PageArrivalGate
import neth.iecal.curbox.blockers.PagerMotion
import neth.iecal.curbox.blockers.WindowAgreement
import neth.iecal.curbox.blockers.compareReelIdentity
import neth.iecal.curbox.CrashLogger
import neth.iecal.curbox.data.db.AppDatabase
import neth.iecal.curbox.data.db.ReelStatsDao
import neth.iecal.curbox.data.db.ReelStatsEntity
import neth.iecal.curbox.data.models.ReelCounterOverlayConfig
import neth.iecal.curbox.hardcoded.ReelAppConfig.Companion.watchedData
import neth.iecal.curbox.reels.ForegroundAppMonitor
import neth.iecal.curbox.reels.ForegroundDecision
import neth.iecal.curbox.reels.ScrollSurfaces
import neth.iecal.curbox.reels.ShortVideoRuns
import neth.iecal.curbox.reels.WindowSignal
import neth.iecal.curbox.utils.privileged.PrivilegedBackend
import neth.iecal.curbox.utils.privileged.PrivilegedRunner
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

        /**
         * After a confirmed leave the reel app is not watched again for this long. A launcher
         * animation or a quick switch puts it back in front for a moment, and starting a session on
         * that is what used to make the counter flash and restart from zero. The same idea as
         * speedbump's post-interception cooldown.
         */
        const val POST_LEAVE_COOLDOWN_MS = 1_200L

        /**
         * The one shell command the counter ever runs, and only at the leave check. It asks which
         * activity is resumed; the accessibility read is still the source when the shell is absent.
         */
        private const val FOREGROUND_COMMAND =
            "dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity'"

        private const val UNKNOWN_INDEX = -1

        /** The count for the app open now, published so the diagnostics screen can post it. */
        @Volatile
        var lastSessionCount: Int = 0
            private set
        // Scroll events repeat every 100 ms while the pager moves, so this gap means it has stopped.
        private const val PAGER_SETTLE_MS = 150L
        private const val PAGED_REEL_HISTORY = 50
        private const val MAX_SKIPPED_REELS = 10

        /** Below this many reads a session is a glance, not a detector that failed. */
        private const val NO_RULE_MIN_READS = 10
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

        /**
         * The day total lives in its own file. A session ending clears the session file, and the
         * day's number has to survive that, a service restart, and a fresh process: it is what the
         * pill paints before the database answers.
         */
        private const val DAY_PREFS = "reel_counter_day"
        private const val KEY_DAY_DATE = "day"
        private const val KEY_DAY_COUNT = "day_count"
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
     * Decides which app is in front from the window events, so the keyboard, the share sheet, the
     * app switcher and our own overlay do not read as him leaving. Ported from DetoxDroid, GPL-3.
     */
    private var foregroundMonitor: ForegroundAppMonitor? = null

    /** One run of swipes per app: on a pager we know by id, one swipe is one video. */
    private val shortVideoRuns = ShortVideoRuns()
    private val runVideos = mutableMapOf<String, Int>()

    /**
     * One gate per app, so a page counts once whichever path saw it. See [PageArrivalGate]: a scroll
     * opens an arrival and the first path to count closes it, with no timer in between.
     */
    private val arrivalGates = ConcurrentHashMap<String, PageArrivalGate>()

    /** The window the last event came from, so a count can check it belongs to the app it names. */
    @Volatile
    private var lastEventWindowId = -1

    /**
     * What the detector answered for this app in this session: reads that produced a page, and reads
     * that did not. A session with reads and no page is the shape of a rule that stopped matching,
     * and it is reported once when the session ends.
     */
    private val sessionPages = mutableMapOf<String, Int>()
    private val sessionReads = mutableMapOf<String, Int>()

    /** See [POST_LEAVE_COOLDOWN_MS]. */
    private var leaveCooldownUntil = 0L

    /** Which source settled the last leave: the shell, or an accessibility read. */
    @Volatile
    var lastLeaveSource: String = "none"
        private set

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

    private val dayPrefs by lazy {
        service.getSharedPreferences(DAY_PREFS, Context.MODE_PRIVATE)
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
        foregroundMonitor = ForegroundAppMonitor(service.packageName).apply {
            ignorePackages(ignored)
            ignoreKeyboardsOf(inputMethodPackages())
        }
        val db = AppDatabase.getInstance(service)
        this.reelStatsDao = db.reelStatsDao()

        // The number this phone was last showing today, read from disk before anything can paint.
        // Without it the first paint after a reconnect is zero, which is not the count: todayCount
        // started at 0 and only the database read filled it in, asynchronously. A stored date that
        // is not today means the day rolled over, and zero is then the truth.
        todayCount = readStoredDayCount()

        scope.launch {
            service.dataStoreManager.settings.collectLatest { settings ->
                isOnDisplayCounter = settings.isReelCounterOn
                overlayConfig = settings.reelCounterOverlayConfig
                postOverlayUpdate {
                    // The day's total, which is what the count path (:1125) and the attach path
                    // (:678) both write. This line used to write the open's tally, and that tally
                    // is zeroed by endSession(), so any settings emission after a session ended
                    // painted a 0 on the pill until the next reel corrected it.
                    overlayManager.binding?.reelCounter?.text = getTodayCount().toString()
                    overlayManager.setCounterVisible(shouldShowCounter())
                }
            }
        }

        scope.launch {
            try {
                lastDateStr = TimeTools.getCurrentDate()
                // The database is the record; the stored number is what this phone last showed.
                // The larger of the two is taken, so a count the database has not caught up with
                // is never replaced by a lower number, and never by a zero.
                val stored = readStoredDayCount()
                todayCount = maxOf(reelStatsDao.getCount(lastDateStr) ?: 0, stored)
                storeDayCount()
            } catch (_: Exception) {
                // Keep the number already on screen rather than dropping it to zero.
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
        lastEventWindowId = event.windowId
        // A scroll is an arrival. This is the only place one opens, because the service calls this
        // before the script path, so the pager's count and the script's count race for the same
        // arrival instead of both landing.
        if (watchedData.containsKey(pkg)) arrivalGate(pkg).onScroll()
        // An app whose script has no pager of its own is counted by the pager we know by view id.
        // Apps that do have one keep their own path, so one swipe is never counted twice.
        if (watchedData[pkg]?.pagerClassName == null) countKnownShortVideoPager(event, pkg)
        val pagerClassName = watchedData[pkg]?.pagerClassName ?: return false
        // Horizontal pagers, such as the main tab pager, share the class but never scroll vertically.
        if (event.className?.toString() != pagerClassName || event.scrollDeltaY == 0) return false
        // RecyclerView-backed pagers do not set fromIndex, so this used to return false on every
        // Facebook and Instagram scroll: the position was never recorded and the settled re-read
        // after the pager stops never ran. The scroll itself is what needs the re-read; the index is
        // recorded when the app actually reports one, and the progression check falls back to the
        // reel text when it does not, exactly as it did before.
        if (event.fromIndex >= 0) {
            pagerPositions[pkg] = PagerPosition(event.fromIndex, SystemClock.uptimeMillis())
        }
        return true
    }

    fun onEvent(event: AccessibilityEvent?, dynamicComparator: String?, position: Int? = null) {
        try {
            val pkg = event?.packageName?.toString() ?: return
            lastEventWindowId = event.windowId
            if (ignored.contains(pkg)) return
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                noteWindowSignal(pkg, event)
            }

            // The counter watches every app we can read a reel in, not the apps he blocks: a reel
            // is counted here whether or not shorts blocking is on for that app.
            val data = watchedData[pkg]

            // Just after a confirmed leave the reel app can flash back in front for a moment. That is
            // not a new session, and starting one there is what made the counter restart at zero.
            if (sessionPkg == null && SystemClock.elapsedRealtime() < leaveCooldownUntil) return

            if (data != null) {
                sessionReads[pkg] = (sessionReads[pkg] ?: 0) + 1
                if (dynamicComparator != null && dynamicComparator.isNotBlank()) {
                    sessionPages[pkg] = (sessionPages[pkg] ?: 0) + 1
                }
                if (dynamicComparator == null) {
                    if (sessionPkg == pkg) {
                        val foreground = confirmedForeground()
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
                // No index and the same text: either a page the detector cannot name, or the same
                // page read again. The arrival gate tells them apart, so a page he really watched
                // counts once instead of never. Refusing it was the half of his complaint that said
                // the count came out lower than what he watched.
                session.current = reel
                if (index != UNKNOWN_INDEX) session.seenIndices.add(index)
                val counted = onReelCounted(pkg, "amb:$author")
                ReelDetectionLog.recordCount(
                    packageName = pkg,
                    counted = counted,
                    decidedBy = verdict.decidedBy,
                    detail = if (counted) {
                        "no page index and the text did not change: counted once for this scroll"
                    } else {
                        "same author and text, no page index: already counted for this scroll"
                    }
                )
                if (!counted) {
                    // This is the one path that needs the tree and never had one: the detector read
                    // the page fine, so no capture fired, and the page went uncounted with nothing
                    // to look at.
                    captureUnreadablePage(pkg)
                }
            }
            return
        }

        session.current = reel
        // A quick swipe may have counted this page already while passing it.
        // Nothing is counted between the two positions. fromIndex..toIndex is the visible range the
        // pager reported, not the number of pages he passed, so counting the numbers in between added
        // up to ten for one fling. The pager's own arrival counts the page it landed on, and no timer
        // is used to guess how many pages he saw.
        val countedWhilePassing = index != UNKNOWN_INDEX && index in session.seenIndices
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
     * Puts the count on the screen. Our own drawing is the only surface: the system's Live update
     * was cancelled, so nothing here posts a notification.
     */
    private fun showCounterSurface() {
        // The panel reads the watched app's time for the day, so the counter says which app it is.
        overlayManager.watchedPackage = sessionPkg
        // The system's Live update is cancelled, so our own drawing is the only surface. It is
        // drawn from the accessibility service, which is the one process that can put a window over
        // another app without a permission dialog of its own.
        // A TYPE_ACCESSIBILITY_OVERLAY window belongs to the accessibility service, so it does not
        // need the draw-over-other-apps permission: the check that used to sit here only ever
        // suppressed a counter we were entitled to draw.
        if (overlayManager.isOverlayVisible) {
            // The window is up but the pill is faded out, which is how a checkpoint hides it. It
            // used to stay invisible until the next reel happened to be counted.
            if (!overlayManager.isCounterShown) {
                postOverlayUpdate { overlayManager.setCounterVisible(shouldShowCounter()) }
            }
            return
        }
        postOverlayUpdate {
            if (!overlayManager.isOverlayVisible) {
                // The drawing shows the day's total, which is the number the counter screen shows.
                // It used to show the count for this open, so the pill and the screen disagreed
                // whenever he had watched anything earlier that day.
                overlayManager.reelsScrolledThisSession = getTodayCount()
                overlayManager.startDisplaying(overlayConfig, shouldShowCounter())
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
        confirmForegroundWithShell { shellPkg ->
            val now = shellPkg ?: accessibilityForeground()
            if (now == null) {
                session("foreground unreadable at the leave check, session kept")
                return@confirmForegroundWithShell
            }
            if (now == pkg || now == service.packageName || isInputMethod(now)) {
                session("leave did not hold ($now), session kept")
                return@confirmForegroundWithShell
            }
            session("left $pkg for $now, session over [$lastLeaveSource]")
            endSession()
            leaveCooldownUntil = SystemClock.elapsedRealtime() + POST_LEAVE_COOLDOWN_MS
            if (overlayManager.isOverlayVisible) {
                postOverlayUpdate { overlayManager.removeOverlay() }
            }
        }
    }

    /**
     * Asks the privileged shell which activity is resumed, once, at the leave check. This is the
     * only shell call the counter makes: one `dumpsys activity` per leave is affordable, one per
     * scroll event is not, and it is never on the path that counts. Without a shell, or when the
     * shell answers with nothing, the accessibility read decides and [lastLeaveSource] says so.
     */
    private fun confirmForegroundWithShell(onResult: (String?) -> Unit) {
        if (!PrivilegedRunner.isAvailable()) {
            lastLeaveSource = "accessibility, no shell"
            onResult(null)
            return
        }
        var answered = false
        val listener = object : PrivilegedBackend.CommandResultListener {
            override fun onCommandResult(output: String, done: Boolean) {
                if (answered) return
                val parsed = parseResumedPackage(output)
                if (parsed == null) {
                    if (!done) return
                    answered = true
                    lastLeaveSource = "accessibility, shell gave nothing"
                    mainHandler.post { onResult(null) }
                    return
                }
                answered = true
                lastLeaveSource = "shell"
                mainHandler.post { onResult(parsed) }
            }

            override fun onCommandError(error: String) {
                if (answered) return
                answered = true
                lastLeaveSource = "accessibility, shell error"
                mainHandler.post { onResult(null) }
            }
        }
        try {
            PrivilegedRunner.executeCommand(
                FOREGROUND_COMMAND,
                listener,
                lineBundle = 50,
                timeoutMs = 4_000L
            )
        } catch (t: Throwable) {
            if (!answered) {
                answered = true
                lastLeaveSource = "accessibility, shell threw"
                onResult(null)
            }
        }
    }

    /** The package out of a `mResumedActivity` line, or null when the line is not there. */
    private fun parseResumedPackage(output: String): String? {
        val line = output.lineSequence().firstOrNull {
            it.contains("mResumedActivity") || it.contains("topResumedActivity")
        } ?: return null
        val token = line.trim().substringAfterLast(' ')
        if (token.isEmpty()) return null
        val pkg = token.substringBefore('/')
        return pkg.takeIf { it.contains('.') && !it.contains(' ') && !it.contains('{') }
    }

    /**
     * Feeds one window event to the foreground monitor. The monitor drops the surfaces that are not
     * a switch and waits out a switch that lands on the heels of another, which is what an
     * app-switch animation or a share sheet looks like from here.
     */
    private fun noteWindowSignal(pkg: String, event: AccessibilityEvent) {
        val monitor = foregroundMonitor ?: return
        val className = try { event.className?.toString() ?: "" } catch (_: Throwable) { "" }
        when (val decision = monitor.onWindow(WindowSignal(pkg, className, true), SystemClock.elapsedRealtime())) {
            is ForegroundDecision.Changed -> notePublishedForeground(decision.packageName)
            is ForegroundDecision.Settling -> mainHandler.postDelayed({
                val settled = monitor.settle(SystemClock.elapsedRealtime())
                if (settled != null) notePublishedForeground(settled.packageName)
            }, decision.delayMs)
            else -> {}
        }
    }

    private fun notePublishedForeground(pkg: String) {
        val session = sessionPkg ?: return
        if (pkg == session || pkg == service.packageName) return
        confirmLeave(pkg)
    }

    /** The app in front as the window events settled it, falling back to one accessibility read. */
    private fun confirmedForeground(): String? {
        val settled = foregroundMonitor?.currentPackage
        if (settled != null && settled.isNotEmpty()) return settled
        return foregroundPackage()
    }

    private fun accessibilityForeground(): String? = confirmedForeground()

    /** The input methods installed on this phone, so their windows never read as a leave. */
    private fun inputMethodPackages(): List<String> = try {
        val imm = service.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.enabledInputMethodList?.map { it.packageName } ?: emptyList()
    } catch (_: Throwable) {
        emptyList()
    }

    /**
     * Counts a swipe on a pager we know by view id, whether or not that app's own script recognises
     * the page: one swipe is one video. The pager's first visible position decides where it reports
     * one, and a forward swipe where it reports none; swiping back counts nothing.
     */
    private fun countKnownShortVideoPager(event: AccessibilityEvent, pkg: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (sessionPkg != pkg) return
        val source = try { event.source } catch (_: Throwable) { null } ?: return
        val surface = try {
            ScrollSurfaces.surfaceOf(service, pkg, source, climb = true)
        } catch (_: Throwable) {
            null
        } finally {
            try { source.recycle() } catch (_: Throwable) {}
        }
        if (surface == null) return
        if (!ScrollSurfaces.isShortVideoPager(service, pkg, surface)) return
        // A horizontal scroll on a reel surface is a tab change, not a new video.
        if (!PagerMotion.isVertical(event.scrollDeltaX, event.scrollDeltaY)) return
        val run = shortVideoRuns.onScrollEvent(pkg, surface, event.fromIndex, event.scrollDeltaY > 0)
        val before = if (run.fresh) 0 else (runVideos[pkg] ?: 0)
        runVideos[pkg] = run.videos
        if (run.videos <= before) return
        onReelCounted(pkg, "sv:$surface:${run.videos}")
    }

    /** One gate per app, created on first use. */
    private fun arrivalGate(pkg: String): PageArrivalGate =
        arrivalGates.getOrPut(pkg) { PageArrivalGate() }

    /**
     * The window the app is drawing in, or -1 when the service cannot name one. A count is refused
     * only when both this and the event's own window are known and they differ.
     */
    @Suppress("DEPRECATION")
    private fun appWindowId(pkg: String): Int = try {
        service.windows.firstOrNull {
            it.id >= 0 && it.root?.packageName?.toString() == pkg
        }?.id ?: -1
    } catch (_: Throwable) {
        -1
    }

    private fun beginSession(pkg: String) {
        sessionReads[pkg] = 0
        sessionPages[pkg] = 0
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
        // A new session starts at zero on the same drawing: the overlay stays where it is and only
        // the number changes, so nothing on screen blinks or moves when he opens the app again.
        shortVideoRuns.reset(pkg)
        runVideos[pkg] = 0
        arrivalGate(pkg).reset()
        showCounterSurface()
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
            // A rule that stopped matching looks exactly like this: events arrived, nothing was read.
            // It is recorded once per session, so an app breaking after an update is loud in the
            // report instead of silently counting nothing.
            val reads = sessionReads[pkg] ?: 0
            val pages = sessionPages[pkg] ?: 0
            if (reads >= NO_RULE_MIN_READS && pages == 0) {
                ReelDetectionLog.noteNoRuleFired(pkg, reads, pages)
            }
            session("session ended for $pkg at ${sessionCounts[pkg] ?: 0}")
            sessionCounts[pkg] = 0
            sessionSeen.remove(pkg)
            lastDynamicText.remove(pkg)
            pagedSessions.remove(pkg)
            arrivalGates.remove(pkg)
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

    /**
     * The day total as this phone last showed it, or zero when the stored day is not today.
     *
     * Read on the calling thread on purpose: it is one int out of SharedPreferences, and it is what
     * keeps the first paint after a restart from being a zero that is not the count.
     */
    private fun readStoredDayCount(): Int {
        return try {
            val prefs = dayPrefs
            val storedDate = prefs.getString(KEY_DAY_DATE, null)
            if (storedDate == TimeTools.getCurrentDate()) prefs.getInt(KEY_DAY_COUNT, 0) else 0
        } catch (_: Throwable) {
            0
        }
    }

    /** Writes the day total down, so a recreated service paints it before the database answers. */
    private fun storeDayCount() {
        try {
            dayPrefs.edit()
                .putString(KEY_DAY_DATE, TimeTools.getCurrentDate())
                .putInt(KEY_DAY_COUNT, todayCount)
                .apply()
        } catch (_: Throwable) {
        }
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

        // A count that came from a window the app is not drawing in is not a page he is looking at.
        // It is checked before the arrival is claimed, so a refused count does not eat the arrival
        // the page he really is looking at will need.
        val appWindow = appWindowId(packageName)
        if (!WindowAgreement.sameWindow(lastEventWindowId, appWindow)) {
            ReelDetectionLog.recordCount(
                packageName = packageName,
                counted = false,
                decidedBy = "window agreement",
                detail = "count came from window $lastEventWindowId, the app is in window $appWindow"
            )
            return false
        }
        // One page counts once, whichever path saw it. A scroll opens an arrival and the first
        // count closes it, so the pager's count and the script's count cannot both land. There is no
        // timer here on purpose: an arrival ends because it was counted, not because it expired.
        if (!arrivalGate(packageName).claim()) {
            trace("already counted this arrival: $reelKey")
            ReelDetectionLog.recordCount(
                packageName = packageName,
                counted = false,
                decidedBy = "arrival",
                detail = "this page was already counted for this scroll: $reelKey"
            )
            return false
        }

        val date = TimeTools.getCurrentDate()
        if (date != lastDateStr) {
            todayCount = 0
            lastDateStr = date
        }
        todayCount++
        // Trace line: the counter is what the flashing icon gets blamed on, so every increment
        // leaves a line in the notification log with the number it reached.
        neth.iecal.curbox.utils.NotifLog.note(service.applicationContext, "count", "pkg=" + packageName + " today=" + todayCount)
        storeDayCount()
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
        // The same number the screen shows: today's total, not this open's tally.
        overlayManager.reelsScrolledThisSession = todayCount

        // The day's total is what the counter screen reads back, so it is written whichever surface
        // is drawing the count. Skipping it while the Live update was posted is why the screen fell
        // back to an older number as soon as he opened the app.
        scope.launch {
            try {
                reelStatsDao.upsert(ReelStatsEntity(date = date, count = todayCount))
            } catch (_: Exception) { }
        }
        service.lastBackPressTimeStamp = SystemClock.uptimeMillis()

        postOverlayUpdate {
            val shouldShow = shouldShowCounter()
            if (shouldShow) {
                overlayManager.binding?.reelCounter?.apply {
                    text = todayCount.toString()
                }
            }
            overlayManager.setCounterVisible(shouldShow)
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
        // Nothing may run against a destroyed service: the leave check is delayed by five seconds and
        // the settings collector lives on the scope, so both are stopped here rather than left to fire
        // into a service that is gone.
        mainHandler.removeCallbacks(leaveCheck)
        postOverlayUpdate {
            overlayManager.removeOverlay()
            overlayManager.binding = null
        }
        try { service.unregisterReceiver(refreshReceiver) } catch (_: Exception) {}
        scope.cancel()
    }

    /** Hides the floating counter. The session and its Live update stay. */
    private fun hideReelCounter() {
        postOverlayUpdate { overlayManager.setCounterVisible(false) }
    }

    /** Takes the drawing down. Only a session that is over does this. */
    private fun hideCounterSurface() {
        hideReelCounter()
    }

    private fun shouldShowCounter(): Boolean =
        isOnDisplayCounter && overlayConfig.shouldShowAtCount(getTodayCount())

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
