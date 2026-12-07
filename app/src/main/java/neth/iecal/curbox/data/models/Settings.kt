package neth.iecal.curbox.data.models

data class Settings(
    val blockedAppGroups: List<AppGroup> = listOf(),
    val manualFocusGroups: List<ManualFocusGroup> = listOf(),
    val autoDndGroups: List<AutoDndGroup> = listOf(),
    /**
     * Stores info about active manual focus mode.
     * Format Pair<GroupId?, system ms when it ends>.
     * Set group id as null when no active focus mode is running
     */
    val activeManualFocusGroupId: Pair<String?, Long> = Pair(null, 0),
    val activePomodoroState: PomodoroState = PomodoroState(),

    val reelBlockerConfig: ReelBlocker = ReelBlocker(),
    val keywordBlockerConfig: KeywordBlocker = KeywordBlocker(),
    val isReelCounterOn: Boolean = true,
    val grayscaleGroups: List<GrayscaleGroup> = listOf(),
    val usageTrackerIgnoredApps: List<String> = listOf(),
    val isAppUsageTrackingEnabled: Boolean = true,
    val isWebsiteUsageTrackingEnabled: Boolean = true,
    val mindfulMessageConfig: MindfulMessageConfig = MindfulMessageConfig(),
    val uiHiderConfig: UiHiderConfig = UiHiderConfig(),
    val reelCounterOverlayConfig: ReelCounterOverlayConfig = ReelCounterOverlayConfig(),
    val nextWebsiteRecheckTime: Long = 0L,
    val serviceProtectionConfig: ServiceProtectionConfig = ServiceProtectionConfig(),
    val antiUninstallConfig2: AntiUninstallConfig = AntiUninstallConfig(),
    val settingsChangeDelayConfig2: SettingsChangeDelayConfig = SettingsChangeDelayConfig(),
    /**
     * True once the TikTok and Likee group has been put in [blockedAppGroups], or found already
     * there. It is what keeps the group from coming back after he deletes it: the migration adds it
     * once, and after that the group is his to keep, change or remove.
     */
    val shortFormVideoGroupAdded: Boolean = false,
    /**
     * Whether a focus session may suspend the apps it blocks, so Android refuses to open them even
     * with the accessibility service off.
     *
     * Off by default, deliberately. `pm suspend` records the suspender as the shell user, so a
     * suspension outlives an uninstall and a reboot, and there is a report of it wedging per package
     * on a One UI build in his device family. Opt-in until that is proven on the phone it runs on.
     */
    val suspendAppsInFocusMode: Boolean = false,
    /**
     * Apps that flash a window for a split second and hand the screen straight back. The blocker
     * and the grayscale skip them, so a blip does not read as leaving the app in use.
     */
    val ghostAppsConfig: GhostAppsConfig = GhostAppsConfig(),
    /** Whether the tip that explains detected ghost apps has been dismissed. */
    val isGhostAppsTipHidden: Boolean = false,
    /** The urge surfing screen: the button on block screens and the offer after repeat unlocks. */
    val urgeSurfConfig: UrgeSurfConfig = UrgeSurfConfig(),
    /** Sip and stretch: a break after too long in the chosen apps. Off unless asked for. */
    val sipStretchConfig: SipStretchConfig = SipStretchConfig(),
    /** When the running break ends, in wall-clock millis. Zero when no break is running. */
    val sipStretchBreakEndsAtMs: Long = 0L,
    /** Notifications held and handed back together at the delivery times he picks. */
    val scheduledNotificationsConfig: ScheduledNotificationsConfig = ScheduledNotificationsConfig(),
    /** Friendly nudges when phone use looks like autopilot. */
    val nudgeConfig: NudgeConfig = NudgeConfig()
)
