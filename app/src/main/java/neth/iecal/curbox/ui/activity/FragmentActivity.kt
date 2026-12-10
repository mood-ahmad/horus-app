package neth.iecal.curbox.ui.activity

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import neth.iecal.curbox.utils.HorusAlertDialogBuilder
import neth.iecal.curbox.R
import neth.iecal.curbox.ui.fragments.installation.AccessibilityGuide
import neth.iecal.curbox.ui.fragments.installation.onboarding.OnboardingFragment
import neth.iecal.curbox.ui.fragments.main.DirectAccessFragment
import neth.iecal.curbox.ui.fragments.main.focus.FocusFragment
import neth.iecal.curbox.ui.fragments.main.reducers.ReducersFragment
import neth.iecal.curbox.ui.fragments.main.reducers.advanced.AntiUninstallFragment
import neth.iecal.curbox.ui.fragments.main.reducers.advanced.ServiceProtectionFragment
import neth.iecal.curbox.ui.fragments.main.reducers.advanced.SettingsChangeDelayFragment
import neth.iecal.curbox.ui.fragments.main.reducers.analytics.IntentsLogFragment
import neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.grayscale.CreateGrayscaleGroupFragment
import neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.grayscale.GrayscaleFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker.AppBlockerGroupsFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker.CreateAppGroupFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.autodnd.AutoDndFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.autodnd.CreateAutoDndGroupFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.keywordBlocker.CreateKeywordGroupFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.keywordBlocker.KeywordBlockerFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.reelBlocker.ReelBlockerFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.uiHider.UiHiderEditorFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.uiHider.UiHiderFragment
import neth.iecal.curbox.ui.fragments.main.usage.AllAppsUsageFragment
import neth.iecal.curbox.data.db.AppDatabase
import neth.iecal.curbox.ui.fragments.main.focus.achievement.FocusAchievement
import neth.iecal.curbox.ui.fragments.main.focus.achievement.FocusAchievementDialog
import neth.iecal.curbox.ui.fragments.main.focus.achievement.FocusTimelapse
import neth.iecal.curbox.utils.BlurFadeAnimator
import neth.iecal.curbox.utils.NavBlurBackdrop
import neth.iecal.curbox.utils.DataStoreManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** Blur radius of the content recorded behind the floating nav pill, in dp. */
private const val NAV_BLUR_RADIUS_DP = 24f

class FragmentActivity : AppCompatActivity() {

    override fun onCreate(
        savedInstanceState: Bundle?
    ) {
        val sharedPreferences =
            getSharedPreferences(
                "AppPreferences",
                Context.MODE_PRIVATE
            )

        val isFirstLaunchComplete =
            sharedPreferences.getBoolean(
                "isFirstLaunchComplete",
                false
            )

        val selectedFragment =
            intent.getStringExtra(
                "fragment"
            ) ?: if (!isFirstLaunchComplete) {
                OnboardingFragment.FRAGMENT_ID
            } else {
                AllAppsUsageFragment.FRAGMENT_ID
            }

        if (
            selectedFragment ==
            OnboardingFragment.FRAGMENT_ID
        ) {
            setTheme(
                R.style.Theme_Horus_Onboarding
            )
        }

        super.onCreate(
            savedInstanceState
        )

        // Screens for features this flavor does not ship stay unreachable even
        // through shortcuts or external intents.
        val strippedFromFlavor =
            (
                !neth.iecal.curbox.BuildConfig.SUPPORTS_UI_HIDER &&
                    (
                        selectedFragment ==
                            UiHiderFragment.FRAGMENT_ID ||
                            selectedFragment ==
                            UiHiderEditorFragment.FRAGMENT_ID
                        )
                ) ||
                (
                    !neth.iecal.curbox.BuildConfig.SUPPORTS_ANTI_UNINSTALL &&
                        selectedFragment ==
                        AntiUninstallFragment.FRAGMENT_ID
                    )

        if (strippedFromFlavor) {
            finish()
            return
        }

        enableEdgeToEdge()

        setContentView(
            R.layout.activity_fragment
        )

        maybeShowTermsConsent()
        maybeShowWhatsNew()
        watchFocusAchievements()

        supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentViewCreated(
                    fm: androidx.fragment.app.FragmentManager,
                    f: androidx.fragment.app.Fragment,
                    v: android.view.View,
                    savedInstanceState: Bundle?
                ) {
                    v.post { applyNavClearance(v) }
                    // The screen reads the current insets for itself. A screen that is opened as
                    // its own activity has its view created in onCreate, before this activity's
                    // first inset dispatch, so a value captured at creation time is always zero
                    // and the one dispatch that follows finds no fragment view to correct.
                    ViewCompat.setOnApplyWindowInsetsListener(v) { view, insets ->
                        val dispatched = insets.getInsets(
                            WindowInsetsCompat.Type.systemBars() or
                                WindowInsetsCompat.Type.displayCutout()
                        ).top
                        // A dispatch that lands before the status bar has a height reports 0,
                        // and on a fresh launch that can be the only dispatch this view ever
                        // gets. The window's own root insets are the authority the test reads,
                        // so fall back to them rather than trusting the dispatch alone.
                        val top = if (dispatched > 0) dispatched else statusBarTopNow()
                        if (top > 0) {
                            lastSystemTop = top
                            neth.iecal.curbox.ui.views.TopFade.applyTopInset(view, top)
                        }
                        insets
                    }
                    // onCreateView is not attached to the window yet, so a dispatch requested
                    // here is dropped. Ask again the moment it is attached, and use the inset
                    // the activity has already seen in case no further dispatch ever comes.
                    v.addOnAttachStateChangeListener(
                        object : android.view.View.OnAttachStateChangeListener {
                            override fun onViewAttachedToWindow(view: android.view.View) {
                                ViewCompat.requestApplyInsets(view)
                                // Posted, and posted again once if the window still reports no
                                // status bar: at attach time the decor has not been laid out yet
                                // on a cold launch, so the first read can legitimately be zero.
                                view.post {
                                    val first = statusBarTopNow()
                                    if (first > 0) {
                                        neth.iecal.curbox.ui.views.TopFade.applyTopInset(view, first)
                                    } else {
                                        view.post {
                                            val second = statusBarTopNow()
                                            if (second > 0) {
                                                neth.iecal.curbox.ui.views.TopFade.applyTopInset(view, second)
                                            }
                                        }
                                    }
                                }
                            }

                            override fun onViewDetachedFromWindow(view: android.view.View) = Unit
                        }
                    )
                    ViewCompat.requestApplyInsets(v)
                    // One motion system for every screen in the app: content rises in, filled
                    // controls shrink under the finger, a selected segment pops.
                    neth.iecal.curbox.ui.motion.MotionStagger.play(v)
                    neth.iecal.curbox.ui.motion.MotionPress.attach(v)
                    neth.iecal.curbox.ui.motion.MotionSelection.attach(v)
                    attachPressToLists(v)
                }
            },
            true
        )

        val bottomNav =
            findViewById<
                com.google.android.material.bottomnavigation.BottomNavigationView
                >(
                R.id.bottom_nav
            )

        navView = bottomNav
        navHost = bottomNav.parent as? android.view.ViewGroup
        navParams = bottomNav.layoutParams

        setupNavGlass()

        // Soft fade under the status bar (content scrolls under it).
        val topFade = neth.iecal.curbox.ui.views.TopFade.FadeView(this)
        findViewById<android.view.ViewGroup>(R.id.main).addView(
            topFade,
            android.widget.RelativeLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                0
            ).apply { addRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP) }
        )

        // Thin soft fade in the gap around the nav pill (under the pill).
        val bottomFade = neth.iecal.curbox.ui.views.BottomFadeView(this)
        run {
            val main = findViewById<android.view.ViewGroup>(R.id.main)
            val nav = findViewById<android.view.View>(R.id.bottom_nav)
            main.addView(
                bottomFade,
                main.indexOfChild(nav),
                android.widget.RelativeLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    bottomFade.heightFor((12 * resources.displayMetrics.density).toInt())
                ).apply { addRule(android.widget.RelativeLayout.ALIGN_PARENT_BOTTOM) }
            )
            navFade = bottomFade
            syncNavFade()
        }

        ViewCompat.setOnApplyWindowInsetsListener(
            findViewById(
                R.id.main
            )
        ) { v, insets ->

            val systemBars =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                )

            val ime =
                insets.getInsets(
                    WindowInsetsCompat.Type.ime()
                )

            val navPresent = bottomNav.parent != null && bottomNav.isVisible
            val bottomPadding =
                if (navPresent) {
                    ime.bottom
                } else {
                    maxOf(
                        systemBars.bottom,
                        ime.bottom
                    )
                }

            // The status bar inset goes to the screen content (and the fade
            // view) instead of this root, so lists can scroll under it.
            v.setPadding(
                systemBars.left,
                0,
                systemBars.right,
                bottomPadding
            )
            lastSystemTop = systemBars.top
            topFade.layoutParams = (topFade.layoutParams as android.widget.RelativeLayout.LayoutParams).apply {
                height = topFade.heightFor(systemBars.top)
            }
            topFade.setInset(systemBars.top)

            // Floating bottom bar: lift it above the system bar and keep
            // page content clear of it.
            val density =
                resources.displayMetrics.density

            (bottomNav.layoutParams as? android.view.ViewGroup.MarginLayoutParams)
                ?.let { lp ->
                    lp.bottomMargin =
                        (12 * density).toInt() +
                        systemBars.bottom
                    bottomNav.layoutParams = lp
                }

            bottomFade.setGap(
                (12 * density).toInt() + systemBars.bottom
            )

            // Content runs full height, under the floating bar: the bar's own
            // rounded shape is its only edge. Scrollers get bottom padding
            // (clipToPadding=false) so the last item scrolls fully clear.
            lastSystemBottom = systemBars.bottom

            findViewById<android.view.View>(
                R.id.fragment_holder
            )?.let { holder ->
                (holder.layoutParams as? android.view.ViewGroup.MarginLayoutParams)
                    ?.let { lp ->
                        lp.bottomMargin = 0
                        holder.layoutParams = lp
                    }
            }

            supportFragmentManager.fragments.forEach { f ->
                f.view?.let {
                    applyNavClearance(it)
                    neth.iecal.curbox.ui.views.TopFade.applyTopInset(it, lastSystemTop)
                }
            }

            insets
        }

        when (selectedFragment) {
            OnboardingFragment.FRAGMENT_ID,
            AccessibilityGuide.FRAGMENT_ID,
            DirectAccessFragment.FRAGMENT_ID,
            AppBlockerGroupsFragment.FRAGMENT_ID,
            CreateAppGroupFragment.FRAGMENT_ID,
            ReelBlockerFragment.FRAGMENT_ID,
            AutoDndFragment.FRAGMENT_ID,
            CreateAutoDndGroupFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.reel_counter.ReelCounterFragment.FRAGMENT_ID,
            GrayscaleFragment.FRAGMENT_ID,
            CreateGrayscaleGroupFragment.FRAGMENT_ID,
            UiHiderFragment.FRAGMENT_ID,
            UiHiderEditorFragment.FRAGMENT_ID,
            IntentsLogFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.mindful_messages.MindfulMessagesFragment.FRAGMENT_ID,
            KeywordBlockerFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.api.ApiFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.sync.SyncFragment.FRAGMENT_ID,
            AntiUninstallFragment.FRAGMENT_ID,
            ServiceProtectionFragment.FRAGMENT_ID,
            SettingsChangeDelayFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.urge_surf.UrgeSurfFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.sip_stretch.SipStretchFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.scheduled_notifications.ScheduledNotificationsFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.nudges.NudgesFragment.FRAGMENT_ID,
            neth.iecal.curbox.ui.fragments.main.reducers.analytics.AdvancedAnalyticsFragment.FRAGMENT_ID,
            CreateKeywordGroupFragment.FRAGMENT_ID -> {

                // These standalone screens have no bottom bar at all: it is taken out of
                // the view tree, not just hidden.
                detachBottomNav()

                val fragment =
                    when (selectedFragment) {
                        OnboardingFragment.FRAGMENT_ID ->
                            OnboardingFragment()

                        DirectAccessFragment.FRAGMENT_ID ->
                            DirectAccessFragment()

                        AppBlockerGroupsFragment.FRAGMENT_ID ->
                            AppBlockerGroupsFragment()

                        CreateAppGroupFragment.FRAGMENT_ID ->
                            CreateAppGroupFragment()

                        ReelBlockerFragment.FRAGMENT_ID ->
                            ReelBlockerFragment()

                        KeywordBlockerFragment.FRAGMENT_ID ->
                            KeywordBlockerFragment()

                        CreateKeywordGroupFragment.FRAGMENT_ID ->
                            CreateKeywordGroupFragment()

                        neth.iecal.curbox.ui.fragments.main.reducers.analytics.AdvancedAnalyticsFragment.FRAGMENT_ID ->
                            neth.iecal.curbox.ui.fragments.main.reducers.analytics.AdvancedAnalyticsFragment()

                        neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.urge_surf.UrgeSurfFragment.FRAGMENT_ID ->
                            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.urge_surf.UrgeSurfFragment()

                        neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.sip_stretch.SipStretchFragment.FRAGMENT_ID ->
                            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.sip_stretch.SipStretchFragment()

                        neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.scheduled_notifications.ScheduledNotificationsFragment.FRAGMENT_ID ->
                            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.scheduled_notifications.ScheduledNotificationsFragment()

                        neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.nudges.NudgesFragment.FRAGMENT_ID ->
                            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.nudges.NudgesFragment()

                        UiHiderFragment.FRAGMENT_ID ->
                            UiHiderFragment()

                        UiHiderEditorFragment.FRAGMENT_ID ->
                            UiHiderEditorFragment()

                        AutoDndFragment.FRAGMENT_ID ->
                            AutoDndFragment()

                        CreateAutoDndGroupFragment.FRAGMENT_ID ->
                            CreateAutoDndGroupFragment()

                        neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.reel_counter.ReelCounterFragment.FRAGMENT_ID ->
                            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.reel_counter.ReelCounterFragment()

                        GrayscaleFragment.FRAGMENT_ID ->
                            GrayscaleFragment()

                        CreateGrayscaleGroupFragment.FRAGMENT_ID ->
                            CreateGrayscaleGroupFragment()

                        neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.mindful_messages.MindfulMessagesFragment.FRAGMENT_ID ->
                            neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.mindful_messages.MindfulMessagesFragment()

                        IntentsLogFragment.FRAGMENT_ID ->
                            IntentsLogFragment()

                        neth.iecal.curbox.ui.fragments.main.reducers.api.ApiFragment.FRAGMENT_ID ->
                            neth.iecal.curbox.ui.fragments.main.reducers.api.ApiFragment()

                        neth.iecal.curbox.ui.fragments.main.reducers.sync.SyncFragment.FRAGMENT_ID ->
                            neth.iecal.curbox.ui.fragments.main.reducers.sync.SyncFragment()

                        AntiUninstallFragment.FRAGMENT_ID ->
                            AntiUninstallFragment()

                        ServiceProtectionFragment.FRAGMENT_ID ->
                            ServiceProtectionFragment()

                        SettingsChangeDelayFragment.FRAGMENT_ID ->
                            SettingsChangeDelayFragment()

                        else ->
                            AccessibilityGuide()
                    }

                fragment.arguments =
                    intent.extras

                supportFragmentManager
                    .beginTransaction()
                    .replace(
                        R.id.fragment_holder,
                        fragment
                    )
                    .commit()
            }

            else -> {
                // The four tabs carry the bar: put it back where it was.
                attachBottomNav()

                if (
                    !neth.iecal.curbox.BuildConfig
                        .OSS_VARIANT
                ) {
                    bottomNav
                        .menu
                        .findItem(
                            R.id.nav_info
                        )
                        ?.apply {
                            title =
                                getString(
                                    R.string.settings
                                )

                            setIcon(
                                R.drawable.ic_ui_gear
                            )
                        }
                }

                neth.iecal.curbox.utils
                    .DonationPrompt
                    .maybeShow(
                        this
                    )

                if (
                    savedInstanceState ==
                    null
                ) {
                    bottomNav.selectedItemId =
                        R.id.nav_usage

                    showTab(
                        R.id.nav_usage,
                        commitNow = true
                    )
                }

                bottomNav.setOnItemSelectedListener {
                        item ->

                    if (
                        item.itemId ==
                        bottomNav.selectedItemId
                    ) {
                        return@setOnItemSelectedListener false
                    }

                    switchTab(
                        item.itemId
                    )

                    // Small pop on the selected tab, like a tap response.
                    bottomNav
                        .findViewById<android.view.View>(
                            item.itemId
                        )
                        ?.let { tab ->
                            tab.animate()
                                .scaleX(1.15f)
                                .scaleY(1.15f)
                                .setDuration(neth.iecal.curbox.ui.motion.HorusMotion.FAST)
                                .setInterpolator(neth.iecal.curbox.ui.motion.HorusMotion.standard)
                                .withEndAction {
                                    tab.animate()
                                        .scaleX(1f)
                                        .scaleY(1f)
                                        .setDuration(neth.iecal.curbox.ui.motion.HorusMotion.BASE)
                                        .setInterpolator(neth.iecal.curbox.ui.motion.HorusMotion.standard)
                                        .start()
                                }
                                .start()
                        }

                    true
                }
            }
        }
    }

    /**
     * Shows the card for a focus session or Pomodoro that just ended.
     *
     * Room and DataStore both notify across processes, so a session the service finishes while the
     * app is open shows its card straight away. The end time of the last card shown is kept in the
     * preferences, so a card is shown once and not again on the next launch.
     */
    private fun watchFocusAchievements() {
        lifecycleScope.launch(Dispatchers.IO) {
            FocusTimelapse.deleteStale(this@FragmentActivity, System.currentTimeMillis())
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val prefs = getSharedPreferences("AppPreferences", Context.MODE_PRIVATE)
                combine(
                    AppDatabase.getInstance(this@FragmentActivity).focusStatsDao().getAllSessionsFlow(),
                    DataStoreManager(this@FragmentActivity).settings
                ) { rows, settings ->
                    FocusAchievement.findNew(
                        rows,
                        settings,
                        prefs.getLong(FocusAchievement.PREF_LAST_CELEBRATED_END, 0L),
                        System.currentTimeMillis(),
                        ZoneId.systemDefault()
                    )
                }.flowOn(Dispatchers.Default).collect { achievement ->
                    if (achievement == null) return@collect
                    if (supportFragmentManager.isStateSaved) return@collect
                    if (supportFragmentManager.findFragmentByTag(FocusAchievementDialog.TAG) != null) return@collect
                    prefs.edit().putLong(FocusAchievement.PREF_LAST_CELEBRATED_END, achievement.endMs).apply()
                    FocusAchievementDialog.newInstance(achievement)
                        .show(supportFragmentManager, FocusAchievementDialog.TAG)
                }
            }
        }
    }

    private fun maybeShowTermsConsent() {
        val prefs =
            getSharedPreferences(
                "AppPreferences",
                Context.MODE_PRIVATE
            )

        if (
            prefs.getBoolean(
                "hasAcceptedTerms",
                false
            )
        ) {
            return
        }

        val view =
            layoutInflater.inflate(
                R.layout.dialog_terms_consent,
                null
            )

        view.findViewById<TextView>(
            R.id.terms_link
        ).setOnClickListener {
            openUrl(
                getString(
                    R.string.terms_url
                )
            )
        }

        view.findViewById<TextView>(
            R.id.privacy_link
        ).setOnClickListener {
            openUrl(
                getString(
                    R.string.privacy_url
                )
            )
        }

        HorusAlertDialogBuilder(
            this
        )
            .setView(
                view
            )
            .setCancelable(
                false
            )
            .setPositiveButton(
                R.string.terms_consent_agree
            ) { _, _ ->
                prefs
                    .edit()
                    .putBoolean(
                        "hasAcceptedTerms",
                        true
                    )
                    .apply()
            }
            .setNegativeButton(
                R.string.terms_consent_exit
            ) { _, _ ->
                finishAffinity()
            }
            .show()
    }

    private fun maybeShowWhatsNew() {
        val prefs =
            getSharedPreferences(
                "AppPreferences",
                Context.MODE_PRIVATE
            )

        if (
            !prefs.getBoolean(
                "hasAcceptedTerms",
                false
            )
        ) {
            return
        }

        val currentVersion =
            neth.iecal.curbox.BuildConfig
                .VERSION_CODE

        if (
            prefs.getInt(
                "lastSeenVersionCode",
                0
            ) ==
            currentVersion
        ) {
            return
        }

        prefs
            .edit()
            .putInt(
                "lastSeenVersionCode",
                currentVersion
            )
            .apply()

        if (
            !prefs.getBoolean(
                "isFirstLaunchComplete",
                false
            )
        ) {
            return
        }

        val changelog =
            try {
                assets.open(
                    "changelogs/$currentVersion.txt"
                )
                    .bufferedReader()
                    .use {
                        it.readText()
                    }
                    .trim()
            } catch (e: Exception) {
                return
            }

        if (changelog.isEmpty()) {
            return
        }

        HorusAlertDialogBuilder(
            this
        )
            .setTitle(
                R.string.whats_new_title
            )
            .setMessage(
                changelog
            )
            .setPositiveButton(
                R.string.whats_new_dismiss,
                null
            )
            .show()
    }

    private fun openUrl(
        url: String
    ) {
        try {
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(
                        url
                    )
                )
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private val tabTags =
        mapOf(
            R.id.nav_usage to
                "tab_usage",
            R.id.nav_focus to
                "tab_focus",
            R.id.nav_reducers to
                "tab_reducers",
            R.id.nav_info to
                "tab_info"
        )

    private fun createTabFragment(
        itemId: Int
    ): Fragment =
        when (itemId) {
            R.id.nav_usage ->
                AllAppsUsageFragment()

            R.id.nav_focus ->
                FocusFragment()

            R.id.nav_reducers ->
                ReducersFragment()

            R.id.nav_info ->
                neth.iecal.curbox.ui.fragments.main.InfoFragment()

            else ->
                AllAppsUsageFragment()
        }

    private fun showTab(
        itemId: Int,
        commitNow: Boolean = false,
        withAnimation: Boolean = false
    ) {
        val tag =
            tabTags[itemId]
                ?: return

        val fm =
            supportFragmentManager

        fm.popBackStackImmediate(
            null,
            FragmentManager
                .POP_BACK_STACK_INCLUSIVE
        )

        val transaction =
            fm.beginTransaction()

        if (withAnimation) {
            // A tab change is a change between peers, so it is a fade through rather than a
            // push: the incoming tab fades in and lifts the last few dp.
            transaction.setCustomAnimations(
                R.anim.tab_enter,
                R.anim.tab_exit,
                R.anim.tab_enter,
                R.anim.tab_exit
            )
        }

        for (
            (id, otherTag) in
            tabTags
        ) {
            if (
                id !=
                itemId
            ) {
                fm.findFragmentByTag(
                    otherTag
                )
                    ?.let {
                        transaction.hide(
                            it
                        )
                    }
            }
        }

        val target =
            fm.findFragmentByTag(
                tag
            )

        if (target == null) {
            transaction.add(
                R.id.fragment_holder,
                createTabFragment(
                    itemId
                ),
                tag
            )
        } else {
            transaction.show(
                target
            )
        }

        if (commitNow) {
            transaction.commitNow()
        } else {
            transaction.commit()
        }
    }

    private fun switchTab(
        itemId: Int
    ) {
        val container =
            findViewById<
                android.view.View
                >(
                R.id.fragment_holder
            )

        if (
            Build.VERSION.SDK_INT >=
            Build.VERSION_CODES.S
        ) {
            BlurFadeAnimator.fadeOut(
                container
            ) {
                showTab(
                    itemId,
                    commitNow = true
                )

                BlurFadeAnimator.fadeIn(
                    container
                )
            }
        } else {
            showTab(
                itemId,
                withAnimation = true
            )
        }
    }

    /**
     * Lists build their rows after the screen is created, so a screen's lists are found once here
     * and every row they build is wired as it attaches.
     */
    private fun attachPressToLists(root: android.view.View) {
        if (root is androidx.recyclerview.widget.RecyclerView) {
            neth.iecal.curbox.ui.motion.MotionPress.attachRecycler(root)
            return
        }
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                attachPressToLists(root.getChildAt(i))
            }
        }
    }

    /**
     * The status bar height as the window itself reports it right now, which is what the
     * StatusBarInsetTest measures. A dispatch can arrive before the bar has a height, so this is
     * the authority the padding falls back to; [lastSystemTop] is the last value seen so far.
     */
    private fun statusBarTopNow(): Int {
        val insets = ViewCompat.getRootWindowInsets(window.decorView)
            ?: return lastSystemTop
        val top = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout()
        ).top
        if (top > 0) lastSystemTop = top
        return if (top > 0) top else lastSystemTop
    }

    private var lastSystemBottom = 0
    private var lastSystemTop = 0

    // The floating bar is removed from the view tree on standalone screens, not just
    // hidden, and put back in the same place when a tab comes back. These hold what is
    // needed to put it back exactly where it was.
    private var navView: com.google.android.material.bottomnavigation.BottomNavigationView? = null
    private var navHost: android.view.ViewGroup? = null
    private var navParams: android.view.ViewGroup.LayoutParams? = null
    private var navFade: android.view.View? = null
    private var navBlur: android.view.View? = null

    /** Keeps the fade under the pill in step with the pill, and drops it when the pill is gone. */
    private fun syncNavFade() {
        val fade = navFade ?: return
        val nav = navView
        fade.visibility =
            if (nav != null && nav.parent != null) nav.visibility else android.view.View.GONE
    }

    /** Takes the floating bar out of the view tree: a standalone screen has no bottom bar. */
    private fun detachBottomNav() {
        val nav = navView ?: return
        navParams = nav.layoutParams ?: navParams
        nav.visibility = android.view.View.GONE
        (nav.parent as? android.view.ViewGroup)?.removeView(nav)
        navBlur?.let { blur ->
            (blur.parent as? android.view.ViewGroup)?.removeView(blur)
        }
        syncNavFade()
    }

    /**
     * Puts the floating bar back, directly above the fade that sits under it, with the
     * layout params it had (the inset pass keeps its bottom margin up to date on that
     * same object, so it comes back lifted the same way it left).
     */
    private fun attachBottomNav() {
        val nav = navView ?: return
        val host = navHost ?: return
        nav.visibility = android.view.View.VISIBLE
        if (nav.parent !== host) {
            val params = navParams ?: nav.layoutParams
            if (params != null) {
                var index = navFade?.let { host.indexOfChild(it) }
                    ?.takeIf { it >= 0 }
                    ?.plus(1) ?: host.childCount
                val blur = navBlur
                if (blur != null && blur.parent == null) {
                    host.addView(
                        blur,
                        index.coerceIn(0, host.childCount),
                        blur.layoutParams ?: params
                    )
                    index = host.indexOfChild(blur) + 1
                }
                host.addView(nav, index.coerceIn(0, host.childCount), params)
            }
        }
        syncNavFade()
    }

    /**
     * Real backdrop blur behind the floating nav pill on Android 12+ (API 31).
     * Older devices, or any failure, keep the translucent glass fill, which is
     * more opaque there so it stays readable without blur.
     */
    private fun setupNavGlass() {
        // The blur layer is a sibling of the pill, added below it, so the items
        // and the pill's own fill always paint on top of the blurred content.
        //
        // Children are clipped to the pill's rounded shape. The selected tab
        // highlight has its own, smaller corner radius, so without this it
        // paints past the pill's rounded ends and shows as a coloured block
        // at the edge of the bar.
        val nav =
            findViewById<android.view.View>(R.id.bottom_nav)
                ?: return

        val radius =
            34 * resources.displayMetrics.density

        nav.outlineProvider =
            object : android.view.ViewOutlineProvider() {
                override fun getOutline(
                    view: android.view.View,
                    outline: android.graphics.Outline
                ) {
                    outline.setRoundRect(
                        0,
                        0,
                        view.width,
                        view.height,
                        radius
                    )
                }
            }

        nav.clipToOutline = true

        attachNavBlurBackdrop(nav, radius)
    }

    /**
     * A live blur of the content behind the pill. Only on Android 12+ with cross-window
     * blur available: the layer records the content under the pill into a RenderNode and
     * draws it blurred and clipped to the pill's shape. Without it the pill keeps the
     * fill it always had.
     */
    private fun attachNavBlurBackdrop(nav: android.view.View, radius: Float) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        val manager =
            getSystemService(android.content.Context.WINDOW_SERVICE) as? android.view.WindowManager
                ?: return
        if (!manager.isCrossWindowBlurEnabled) return
        val parent = nav.parent as? android.view.ViewGroup ?: return
        val content = findViewById<android.view.View>(R.id.fragment_holder) ?: return
        val source = nav.layoutParams
        val params: android.view.ViewGroup.LayoutParams =
            if (source is android.widget.RelativeLayout.LayoutParams) {
                android.widget.RelativeLayout.LayoutParams(source)
            } else {
                android.view.ViewGroup.LayoutParams(source)
            }
        val backdrop = NavBlurBackdrop(this)
        parent.addView(backdrop, parent.indexOfChild(nav), params)
        navBlur = backdrop
        backdrop.bind(
            content,
            radius,
            NAV_BLUR_RADIUS_DP * resources.displayMetrics.density
        )
        nav.setBackgroundResource(R.drawable.bg_floating_nav_blur)
    }

    private val navClearancePx: Int
        get() {
            val nav = navView
            val present = nav != null && nav.parent != null &&
                nav.visibility == android.view.View.VISIBLE
            return if (present) {
                (92 * resources.displayMetrics.density).toInt() + lastSystemBottom
            } else {
                0
            }
        }

    /**
     * Gives each top-level vertical scroller bottom padding equal to the
     * floating bar clearance, without clipping to it.
     */
    private fun applyNavClearance(root: android.view.View) {
        // A screen whose own layout already ends in a pinned row (buttons
        // under a scrolling output) asks for the padding on its root, so the
        // row clears the bar instead of sitting under it.
        if (root.tag == "navClearanceRoot" && root is android.view.ViewGroup) {
            val applied = root.getTag(R.id.main) as? Int ?: 0
            val base = root.paddingBottom - applied
            root.clipToPadding = false
            root.setPadding(
                root.paddingLeft,
                root.paddingTop,
                root.paddingRight,
                base + navClearancePx
            )
            root.setTag(R.id.main, navClearancePx)
            return
        }
        var handled = false
        fun visit(v: android.view.View, insideScroller: Boolean) {
            val isScroller =
                (v is androidx.core.widget.NestedScrollView) ||
                    (v is android.widget.ScrollView) ||
                    (v is androidx.recyclerview.widget.RecyclerView) ||
                    (v is android.widget.ListView)
            if (v.tag == "noNavClearance") {
                handled = true
                return
            }
            if (isScroller && !insideScroller) {
                handled = true
                val tag = v.getTag(R.id.main) as? Int ?: 0
                val base = v.paddingBottom - tag
                (v as? android.view.ViewGroup)?.clipToPadding = false
                v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, base + navClearancePx)
                v.setTag(R.id.main, navClearancePx)
                return
            }
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) visit(v.getChildAt(i), insideScroller || isScroller)
            }
        }
        visit(root, false)
        // Screens without any scroller (plain stacked views): pad the root itself.
        if (!handled && root is android.view.ViewGroup) {
            val tag = root.getTag(R.id.main) as? Int ?: 0
            val base = root.paddingBottom - tag
            root.clipToPadding = false
            root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, base + navClearancePx)
            root.setTag(R.id.main, navClearancePx)
        }
    }
}
