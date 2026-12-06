package neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.reel_counter

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.blockers.ReelDiagnostics
import neth.iecal.curbox.hardcoded.SupportedReelApps
import neth.iecal.curbox.trackers.ReelLiveUpdate
import neth.iecal.curbox.ui.views.WeeklyBarGraphView
import neth.iecal.curbox.utils.DeviceFacts
import neth.iecal.curbox.utils.ViewUtils
import neth.iecal.curbox.BuildConfig
import neth.iecal.curbox.R
import neth.iecal.curbox.databinding.FragmentReelCounterBinding
import neth.iecal.curbox.ui.overlay.OverlayDragHelper
import neth.iecal.curbox.ui.views.ColorPickerDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ReelCounterFragment : Fragment() {

    companion object {
        const val FRAGMENT_ID = "reel_counter"

        /** SDK_INT_FULL of Android 16.1, the first release that carries Live updates promotion. */
        private const val SDK_FULL_16_1 = 361000

        // One stale-service dialog per app run, not one per visit to the screen.
        private var staleWarned = false
    }

    private var _binding: FragmentReelCounterBinding? = null
    private val binding get() = _binding!!

    private lateinit var viewModel: ReelCounterViewModel
    private var isUpdatingUi = false
    private var positionScrim: View? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentReelCounterBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel = ViewModelProvider(this)[ReelCounterViewModel::class.java]
        setupListeners()
        observeViewModel()
        viewModel.initialize()
    }

    private fun setupListeners() {
        binding.switchEnableCounter.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) viewModel.setIsActive(isChecked)
        }

        binding.btnHelp.setOnClickListener {
            ViewUtils.showHelpPopup(it, "Track how many short videos you watch to build better digital habits.", "https://github.com/mood-ahmad/horus-app#readme")
        }

        binding.btnPrevWeek.setOnClickListener { viewModel.goToPreviousWeek() }
        binding.btnNextWeek.setOnClickListener { viewModel.goToNextWeek() }

        binding.weeklyBarGraph.setOnBarSelectedListener { dayData ->
            val index = viewModel.weeklyData.value?.indexOf(dayData) ?: return@setOnBarSelectedListener
            if (index != -1) viewModel.selectDay(index)
        }

        binding.sliderReelTextSize.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            binding.tvReelTextSizeLabel.text = getString(
                R.string.reel_counter_text_size_value,
                value.toInt()
            )
            viewModel.updateOverlayConfig(viewModel.overlayConfig.value.copy(textSize = value))
        }

        binding.switchStatusBarPlacement.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            viewModel.updateOverlayConfig(
                viewModel.overlayConfig.value.copy(statusBarPlacement = isChecked)
            )
        }

        binding.switchReelCheckpoints.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            updateCheckpointControlsVisibility(isChecked, animate = true)
            viewModel.updateOverlayConfig(
                viewModel.overlayConfig.value.copy(checkpointsEnabled = isChecked)
            )
        }

        binding.sliderReelCheckpointInterval.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val interval = value.toInt()
            binding.tvReelCheckpointIntervalLabel.text = getString(
                R.string.reel_checkpoint_interval_value,
                interval
            )
            viewModel.updateOverlayConfig(
                viewModel.overlayConfig.value.copy(checkpointInterval = interval)
            )
        }

        binding.sliderReelTextOpacity.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            binding.tvReelTextOpacityLabel.text = getString(
                R.string.reel_counter_text_opacity_value,
                value.toInt()
            )
            viewModel.updateOverlayConfig(viewModel.overlayConfig.value.copy(textOpacity = value.toInt()))
        }

        binding.sliderReelOpacity.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            binding.tvReelOpacityLabel.text = getString(
                R.string.reel_counter_background_opacity_value,
                value.toInt()
            )
            viewModel.updateOverlayConfig(viewModel.overlayConfig.value.copy(bgOpacity = value.toInt()))
        }

        binding.rowReelBackgroundColor.setOnClickListener {
            val config = viewModel.overlayConfig.value
            ColorPickerDialog.show(
                context = requireContext(),
                title = getString(R.string.reel_counter_background_color),
                initialColor = config.bgColor,
                onColorSelected = { color ->
                    viewModel.updateOverlayConfig(config.copy(bgColor = color))
                }
            )
        }

        binding.rowReelTextColor.setOnClickListener {
            val config = viewModel.overlayConfig.value
            ColorPickerDialog.show(
                context = requireContext(),
                title = getString(R.string.reel_counter_text_color),
                initialColor = config.textColor,
                onColorSelected = { color ->
                    viewModel.updateOverlayConfig(config.copy(textColor = color))
                }
            )
        }

        binding.btnSetPosition.setOnClickListener { showPositionDragOverlay() }
        setupLiveUpdatesRow()
        warnIfServiceIsStale()
        binding.btnReelDiagnostics.setOnClickListener { showReelDiagnostics() }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.settings.collectLatest { settings ->
                isUpdatingUi = true
                if (binding.switchEnableCounter.isChecked != settings.isReelCounterOn) {
                    binding.switchEnableCounter.isChecked = settings.isReelCounterOn
                }
                if (binding.switchStatusChip.isChecked != settings.reelStatusChip) {
                    binding.switchStatusChip.isChecked = settings.reelStatusChip
                }
                isUpdatingUi = false
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.overlayConfig.collectLatest { config ->
                isUpdatingUi = true

                if (binding.sliderReelTextSize.value != config.textSize) {
                    binding.sliderReelTextSize.value = config.textSize.coerceIn(24f, 120f)
                }
                binding.tvReelTextSizeLabel.text = getString(
                    R.string.reel_counter_text_size_value,
                    config.textSize.toInt()
                )

                if (binding.switchStatusBarPlacement.isChecked != config.useStatusBarPlacement()) {
                    binding.switchStatusBarPlacement.isChecked = config.useStatusBarPlacement()
                }

                if (binding.switchReelCheckpoints.isChecked != config.checkpointsEnabled) {
                    binding.switchReelCheckpoints.isChecked = config.checkpointsEnabled
                }
                updateCheckpointControlsVisibility(config.checkpointsEnabled, animate = false)

                val checkpointInterval = config.checkpointInterval.coerceIn(2, 100)
                if (binding.sliderReelCheckpointInterval.value != checkpointInterval.toFloat()) {
                    binding.sliderReelCheckpointInterval.value = checkpointInterval.toFloat()
                }
                binding.tvReelCheckpointIntervalLabel.text = getString(
                    R.string.reel_checkpoint_interval_value,
                    checkpointInterval
                )

                if (binding.sliderReelTextOpacity.value != config.textOpacity.toFloat()) {
                    binding.sliderReelTextOpacity.value = config.textOpacity.toFloat().coerceIn(0f, 100f)
                }
                binding.tvReelTextOpacityLabel.text = getString(
                    R.string.reel_counter_text_opacity_value,
                    config.textOpacity
                )

                if (binding.sliderReelOpacity.value != config.bgOpacity.toFloat()) {
                    binding.sliderReelOpacity.value = config.bgOpacity.toFloat().coerceIn(0f, 100f)
                }
                binding.tvReelOpacityLabel.text = getString(
                    R.string.reel_counter_background_opacity_value,
                    config.bgOpacity
                )

                binding.reelBackgroundColorPreview.setCardBackgroundColor(toOpaqueColor(config.bgColor))
                binding.tvReelBackgroundColorHex.text = colorHex(config.bgColor)
                binding.reelTextColorPreview.setCardBackgroundColor(toOpaqueColor(config.textColor))
                binding.tvReelTextColorHex.text = colorHex(config.textColor)

                isUpdatingUi = false
            }
        }

        // This chart is shared with the time screens; here the series is reels, not hours.
        binding.weeklyBarGraph.setUnit(WeeklyBarGraphView.UnitMode.COUNT)

        viewModel.weeklyData.observe(viewLifecycleOwner) { data ->
            binding.weeklyBarGraph.setData(data, viewModel.selectedDayIndex.value ?: 6)
        }

        viewModel.selectedDayIndex.observe(viewLifecycleOwner) { index ->
            binding.weeklyBarGraph.setSelectedIndex(index)
        }

        viewModel.selectedDayTotal.observe(viewLifecycleOwner) { count ->
            binding.totalReelsCount.text = count.toString()
        }

        viewModel.dateSublabel.observe(viewLifecycleOwner) { label ->
            binding.dateSublabel.text = label
        }

        viewModel.weekRangeLabel.observe(viewLifecycleOwner) { label ->
            binding.tvWeekRange.text = label
        }

        viewModel.canGoNext.observe(viewLifecycleOwner) { canGo ->
            binding.btnNextWeek.alpha = if (canGo) 1f else 0.3f
            binding.btnNextWeek.isEnabled = canGo
        }
    }

    /**
     * A package update kills the app process and Android rebinds the accessibility service, so a new
     * build normally starts by itself. When it does not, the service keeps running the previous build
     * and every setting looks ignored, which is impossible to tell from the outside. The service
     * stamps its own compiled version into the status file, so this screen can tell and say so.
     */
    private fun warnIfServiceIsStale() {
        if (staleWarned) return
        val context = context ?: return
        val status = ReelDiagnostics.readStatus(context)
        if (status.isEmpty()) return
        val serviceCode = status["serviceVersionCode"] ?: return
        if (serviceCode == BuildConfig.VERSION_CODE.toString()) return
        staleWarned = true
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.reel_service_stale_title)
            .setMessage(
                getString(
                    R.string.reel_service_stale_message,
                    status["serviceVersionName"] ?: "?",
                    BuildConfig.VERSION_NAME
                )
            )
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showPositionDragOverlay() {
        if (positionScrim != null) return
        val config = viewModel.overlayConfig.value
        positionScrim = OverlayDragHelper.showDragOverlay(
            fragment = this,
            layoutResId = R.layout.overlay_usage_stat,
            positionX = config.positionX,
            positionY = config.positionY,
            setupWidget = { widget ->
                val r = (config.bgColor shr 16) and 0xFF
                val g = (config.bgColor shr 8) and 0xFF
                val b = config.bgColor and 0xFF
                widget.setBackgroundColor(Color.argb(config.bgOpacity * 255 / 100, r, g, b))
                widget.findViewById<TextView>(R.id.reel_counter).apply {
                    visibility = View.VISIBLE
                    text = "42"
                    textSize = config.textSize
                    setTextColor(toOpaqueColor(config.textColor))
                    alpha = config.textOpacity / 100f
                }
                widget.findViewById<TextView>(R.id.time_elapsed_txt).apply {
                    visibility = View.GONE
                }
            },
            onPositionSaved = { x, y ->
                // Dragging is the opt-out: the spot he dropped it at is where it stays.
                viewModel.updateOverlayConfig(
                    config.copy(positionX = x, positionY = y, statusBarPlacement = false)
                )
            },
            onDismiss = { positionScrim = null }
        )
    }

    private fun colorHex(color: Int): String =
        String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

    private fun updateCheckpointControlsVisibility(isVisible: Boolean, animate: Boolean) {
        val container = binding.reelCheckpointIntervalContainer
        container.animate().cancel()
        if (isVisible) {
            if (container.visibility != View.VISIBLE) {
                container.alpha = if (animate) 0f else 1f
                container.visibility = View.VISIBLE
            }
            if (animate) {
                container.animate().alpha(1f).setDuration(200).start()
            } else {
                container.alpha = 1f
            }
        } else if (animate && container.visibility == View.VISIBLE) {
            container.animate().alpha(0f).setDuration(160).withEndAction {
                if (!binding.switchReelCheckpoints.isChecked) {
                    container.visibility = View.GONE
                }
            }.start()
        } else {
            container.alpha = 0f
            container.visibility = View.GONE
        }
    }

    /**
     * Why the counter did or did not move. Per supported app, whether the package resolves and what
     * its label is; then the counter's own state; then the last [ReelDiagnostics.MAX_LOG_LINES]
     * decisions, each naming the signal that decided it and the values behind it.
     *
     * The log is a file, not memory: the accessibility service runs in its own process, so an
     * in-memory buffer read from this screen would always be empty.
     */
    private fun showReelDiagnostics() {
        val context = requireContext()
        val status = ReelDiagnostics.readStatus(context)
        val log = ReelDiagnostics.readLog(context)
        val now = System.currentTimeMillis()

        val report = buildString {
            append("Reel counter diagnostics ")
            append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(now)))
            append("\n\n")

            val serviceCode = status["serviceVersionCode"]
            if (status.isNotEmpty() && serviceCode != null &&
                serviceCode != neth.iecal.curbox.BuildConfig.VERSION_CODE.toString()
            ) {
                append("!! THE SERVICE IS RUNNING AN OLDER BUILD (")
                append(status["serviceVersionName"] ?: "?")
                append(") THAN THIS SCREEN (")
                append(neth.iecal.curbox.BuildConfig.VERSION_NAME)
                append(").\n   Turn Horus App Blocker off and on in Accessibility settings.\n\n")
            }

            append("Device\n")
            for (line in DeviceFacts.lines(context)) {
                append("  ").append(line).append('\n')
            }
            append('\n')

            append("Supported apps (")
            append(SupportedReelApps.reelData.size)
            append(")\n")
            for (pkg in SupportedReelApps.reelData.keys.sorted()) {
                val resolution = SupportedReelApps.resolve(context, pkg)
                append("  ").append(pkg).append("  ")
                val info = resolution.applicationInfo
                if (info == null) {
                    append("not resolved ")
                    append(resolution.error ?: "unknown error")
                } else {
                    append("resolved")
                    val label = try {
                        info.loadLabel(context.packageManager).toString()
                    } catch (t: Throwable) {
                        append(" label threw ").append(t.javaClass.simpleName)
                        null
                    }
                    if (label != null) append(" \"").append(label).append('"')
                    append(" profile=").append(resolution.profileLabel ?: "this one")
                }
                append('\n')
            }
            append('\n')

            append("Counter state, from the accessibility service\n")
            if (status.isEmpty()) {
                append("  NO STATUS FILE. The service has not run since this build was installed, so the\n")
                append("  counter cannot draw. Toggle the accessibility service off and on, then retry.\n")
            } else {
                append("  session count (what the counter shows): ")
                append(status["sessionCount"] ?: "?").append('\n')
                append("  today's count, all apps (record only): ")
                append(status["todayCount"] ?: "?").append('\n')
                append("  switch: ").append(if (status["switchOn"] == "true") "ON" else "OFF").append('\n')
                append("  checkpoints: ").append(status["checkpointsEnabled"] ?: "?")
                append(" every ").append(status["checkpointInterval"] ?: "?").append('\n')
                append("  display rule: ").append(status["displayRule"] ?: "?").append('\n')
                append("  path: ").append(status["displayPath"] ?: "?").append('\n')
                val pathNote = status["pathNote"]
                if (!pathNote.isNullOrBlank()) {
                    append("  path note: ").append(pathNote).append('\n')
                }
                append("  live update state: ").append(status["liveUpdateState"] ?: "?").append('\n')
                append("  placement: ").append(status["placement"] ?: "?").append('\n')
                append("  placement note: ").append(status["placementNote"] ?: "?").append('\n')
                append("  position: x=").append(status["positionX"] ?: "?")
                append(" y=").append(status["positionY"] ?: "?").append('\n')
                append("  overlay attached: ").append(status["overlayAttached"] ?: "?").append('\n')
                append("  last decision: ").append(status["lastDecision"] ?: "none").append('\n')
                append("  log file: ")
                append(if (status["logFileExists"] == "true") "present" else "MISSING")
                append(", ").append(status["logBytes"] ?: "?").append(" bytes, ")
                append(status["logLinesThisRun"] ?: "?").append(" lines written this run\n")
                val appendError = status["lastAppendError"] ?: "none"
                if (appendError != "none") {
                    append("  last append error: ").append(appendError).append('\n')
                }
                val clearedAt = status["clearedAtMs"]?.toLongOrNull() ?: 0L
                if (clearedAt > 0L) {
                    append("  log cleared at: ")
                    append(SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(clearedAt)))
                    append('\n')
                }
                val updated = status["updatedAtMs"]?.toLongOrNull() ?: 0L
                if (updated > 0L) {
                    val minutes = (now - updated) / 60_000L
                    append("  snapshot age: ")
                    append(if (minutes <= 0L) "just now" else minutes.toString() + " min old")
                    append('\n')
                }
            }
            append('\n')

            append("Decisions (oldest first, up to ")
            append(ReelDiagnostics.MAX_LOG_LINES)
            append(" lines)\n")
            append(log.ifBlank { "  nothing recorded yet - the service has not seen a reel event\n" })
        }
        showCopyableReport(report) { ReelDiagnostics.clear(context) }
    }

    private fun showCopyableReport(report: String, clearAction: () -> Unit) {
        val context = requireContext()
        val textView = TextView(context).apply {
            text = report
            typeface = Typeface.MONOSPACE
            textSize = 10f
            setTextIsSelectable(true)
            setPadding(32, 24, 32, 24)
        }
        val scroll = ScrollView(context).apply { addView(textView) }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.reel_diagnostics_title)
            .setView(scroll)
            .setPositiveButton(R.string.reel_diagnostics_copy) { _, _ ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Horus reel diagnostics", report))
            }
            .setNeutralButton(R.string.reel_diagnostics_clear) { _, _ -> clearAction() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun toOpaqueColor(color: Int): Int = Color.rgb(
        (color shr 16) and 0xFF,
        (color shr 8) and 0xFF,
        color and 0xFF
    )

    /**
     * The Live updates row. Android 16 keeps the status bar chip off unless the person allows Live
     * updates for this app, and that allowance lives on a settings page rather than behind a
     * permission dialog, so the row says which half is missing and the button opens the page.
     */
    private fun setupLiveUpdatesRow() {
        if (Build.VERSION.SDK_INT < 36) {
            binding.tvLiveUpdatesState.visibility = View.GONE
            binding.tvLiveUpdatesHint.visibility = View.GONE
            binding.btnAllowLiveUpdates.visibility = View.GONE
            binding.rowStatusChip.visibility = View.GONE
            return
        }
        binding.switchStatusChip.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) viewModel.setStatusChip(isChecked)
        }
        binding.btnAllowLiveUpdates.setOnClickListener {
            ReelLiveUpdate.openPromotionSettings(requireContext())
        }
        refreshLiveUpdatesRow()
    }

    private fun refreshLiveUpdatesRow() {
        if (Build.VERSION.SDK_INT < 36 || _binding == null) return
        val context = context ?: return
        val allowed = ReelLiveUpdate.canUse(context)
        val promotable = ReelLiveUpdate.hasPromotableCharacteristics(context, 1)
        // Android 16 shipped twice under API 36, and only 16.1 carries the promotion surface, so on a
        // 16.0 phone there is no page to send him to and saying "not allowed yet" would be a lie.
        val full = DeviceFacts.sdkFull().toIntOrNull()
        val baseOnly = full != null && full < SDK_FULL_16_1
        binding.tvLiveUpdatesState.text = when {
            allowed && promotable -> getString(R.string.reel_live_updates_state_allowed)
            allowed -> getString(R.string.reel_live_updates_state_shape)
            baseOnly -> getString(R.string.reel_live_updates_state_base_only)
            else -> getString(R.string.reel_live_updates_state_blocked)
        }
        binding.btnAllowLiveUpdates.isEnabled = !allowed
        binding.btnAllowLiveUpdates.visibility = if (baseOnly) View.GONE else View.VISIBLE
        binding.tvLiveUpdatesHint.visibility = if (baseOnly) View.GONE else View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        // He may be coming back from the page the button opened.
        refreshLiveUpdatesRow()
    }

    override fun onDestroyView() {
        positionScrim?.let {
            (activity?.window?.decorView as? FrameLayout)?.removeView(it)
            positionScrim = null
        }
        super.onDestroyView()
        _binding = null
    }
}
