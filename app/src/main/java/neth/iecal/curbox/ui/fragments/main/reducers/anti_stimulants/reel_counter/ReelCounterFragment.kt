package neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.reel_counter

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.utils.ViewUtils
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.ReelCounterOverlayConfig
import neth.iecal.curbox.trackers.ReelLiveUpdate
import neth.iecal.curbox.databinding.FragmentReelCounterBinding
import neth.iecal.curbox.ui.overlay.OverlayDragHelper
import neth.iecal.curbox.ui.views.ColorPickerDialog
import java.util.Locale
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

class ReelCounterFragment : Fragment() {

    companion object {
        const val FRAGMENT_ID = "reel_counter"
        private const val PREFS = "reel_counter_prefs"
        private const val KEY_ASKED_NOTIFICATIONS = "asked_post_notifications"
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

        // Android 16 draws the counter as a Live update. When the system has not allowed that for
        // this app, name the missing condition and offer the page that grants it, instead of
        // falling back to the overlay without a word.
        binding.btnOpenLiveUpdateSettings.setOnClickListener {
            val context = requireContext()
            val reason = ReelLiveUpdate.reason(context)
            when {
                reason == ReelLiveUpdate.Reason.NOTIFICATIONS_OFF ->
                    ReelLiveUpdate.openNotificationSettings(context)
                // One UI keeps Live notifications off for apps until a developer option is set, so
                // that is the page that changes the answer there.
                reason == ReelLiveUpdate.Reason.LIVE_UPDATES_NOT_ALLOWED &&
                    ReelLiveUpdate.isSamsung() -> {
                    // The per-app switch is the page that decides this, on every phone that carries
                    // it. One UI's developer option is only the fallback for a build without it.
                    if (ReelLiveUpdate.hasPromotionSettingsPage(context)) {
                        ReelLiveUpdate.openPromotionSettings(context)
                    } else if (!ReelLiveUpdate.openDeveloperSettings(context)) {
                        ReelLiveUpdate.openPromotionSettings(context)
                    }
                }
                else -> ReelLiveUpdate.openPromotionSettings(context)
            }
        }
        refreshLiveUpdateNotice()
        requestNotificationPermissionOnce()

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
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.settings.collectLatest { settings ->
                isUpdatingUi = true
                if (binding.switchEnableCounter.isChecked != settings.isReelCounterOn) {
                    binding.switchEnableCounter.isChecked = settings.isReelCounterOn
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

                renderCounterPreview(config)

                isUpdatingUi = false
            }
        }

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
     * Android 13 and up need POST_NOTIFICATIONS before anything can be posted, and until it is
     * granted the Live update gate stays shut and the counter falls back to the overlay. It is asked
     * here, when the counter screen opens, rather than at cold start: this is the screen that needs
     * it, so the dialog arrives with context. It is asked once. If he refuses, the notice on this
     * screen says which condition is missing and the button opens the system page, which is also the
     * only way back after a permanent refusal, where the dialog will not show again.
     */
    private fun requestNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        val context = context ?: return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_ASKED_NOTIFICATIONS, false)) return
        prefs.edit().putBoolean(KEY_ASKED_NOTIFICATIONS, true).apply()
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshLiveUpdateNotice()
    }

    /** Says which of the two conditions is missing, and what to do about that one. */
    private fun refreshLiveUpdateNotice() {
        val context = context ?: return
        val reason = ReelLiveUpdate.reason(context)
        if (Build.VERSION.SDK_INT < 36 || reason == ReelLiveUpdate.Reason.AVAILABLE) {
            binding.liveUpdateNotice.visibility = View.GONE
            return
        }
        binding.liveUpdateNotice.visibility = View.VISIBLE
        binding.btnOpenLiveUpdateSettings.visibility = View.VISIBLE
        when (reason) {
            ReelLiveUpdate.Reason.NOTIFICATIONS_OFF -> {
                binding.tvLiveUpdateNotice.text = getString(R.string.reel_live_update_notifications_off)
                binding.btnOpenLiveUpdateSettings.setText(R.string.reel_live_update_open_notification_settings)
            }
            ReelLiveUpdate.Reason.LIVE_UPDATES_NOT_ALLOWED -> {
                // Posted, but the system has not promoted it. On Samsung that is a One UI default
                // rather than anything this app can ask for, so the notice names the switch that
                // changes it and the button opens that page. Everywhere else the plain statement is
                // right: promotion comes from the notification itself, and the app already asks.
                if (ReelLiveUpdate.isSamsung()) {
                    binding.tvLiveUpdateNotice.text =
                        getString(R.string.reel_live_update_samsung_not_promoted)
                    if (ReelLiveUpdate.hasDeveloperSettingsPage(context)) {
                        binding.btnOpenLiveUpdateSettings.setText(R.string.reel_live_update_open_developer_settings)
                    } else {
                        binding.btnOpenLiveUpdateSettings.visibility = View.GONE
                    }
                } else {
                    binding.tvLiveUpdateNotice.text =
                        getString(R.string.reel_live_update_not_promoted)
                    if (ReelLiveUpdate.hasPromotionSettingsPage(context)) {
                        binding.btnOpenLiveUpdateSettings.setText(R.string.reel_live_update_open_live_update_settings)
                    } else {
                        binding.btnOpenLiveUpdateSettings.visibility = View.GONE
                    }
                }
            }
            else -> {
                binding.tvLiveUpdateNotice.text = getString(
                    R.string.reel_live_update_unavailable,
                    ReelLiveUpdate.blockReason(context)
                )
                binding.btnOpenLiveUpdateSettings.visibility = View.GONE
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Coming back from the system page is the usual way the answer changes.
        refreshLiveUpdateNotice()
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
                viewModel.updateOverlayConfig(config.copy(positionX = x, positionY = y))
            },
            onDismiss = { positionScrim = null }
        )
    }

    private var previewWidget: View? = null

    /**
     * Draws the real widget on the settings page: the same layout the service draws, with the size,
     * colour, background and opacity from the settings, placed by the same fraction. The container
     * stands in for the screen, so the position is a fraction of it and nothing here depends on the
     * size of the phone it runs on. Nothing may land under the status bar, here as anywhere else.
     */
    private fun renderCounterPreview(config: ReelCounterOverlayConfig) {
        val container = binding.reelCounterPreview
        val ctx = container.context
        if (previewWidget == null) {
            previewWidget = LayoutInflater.from(ctx)
                .inflate(R.layout.overlay_usage_stat, container, false)
                .also { container.addView(it) }
        }
        val widget = previewWidget ?: return
        val r = (config.bgColor shr 16) and 0xFF
        val g = (config.bgColor shr 8) and 0xFF
        val b = config.bgColor and 0xFF
        widget.setBackgroundColor(Color.argb(config.bgOpacity * 255 / 100, r, g, b))
        widget.findViewById<TextView>(R.id.reel_counter)?.apply {
            visibility = View.VISIBLE
            text = binding.totalReelsCount.text?.takeIf { it.isNotEmpty() } ?: "0"
            textSize = config.textSize
            setTextColor(toOpaqueColor(config.textColor))
            alpha = config.textOpacity / 100f
        }
        widget.findViewById<TextView>(R.id.time_elapsed_txt)?.visibility = View.GONE
        widget.post {
            val dm = ctx.resources.displayMetrics
            val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
            val statusBar = if (id > 0) {
                runCatching { ctx.resources.getDimensionPixelSize(id) }.getOrDefault(0)
            } else 0
            val topInset = (if (statusBar > 0) statusBar else (24 * dm.density).toInt()) +
                    (6 * dm.density).toInt()
            val maxX = (container.width - widget.width).coerceAtLeast(0)
            val maxY = (container.height - widget.height).coerceAtLeast(0)
            val x = (container.width * config.positionX - widget.width / 2f).toInt()
            val y = (container.height * config.positionY - widget.height / 2f).toInt()
            widget.x = x.coerceIn(0, maxX).toFloat()
            widget.y = y.coerceIn(topInset.coerceAtMost(maxY), maxY).toFloat()
        }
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

    private fun toOpaqueColor(color: Int): Int = Color.rgb(
        (color shr 16) and 0xFF,
        (color shr 8) and 0xFF,
        color and 0xFF
    )

    override fun onDestroyView() {
        positionScrim?.let {
            (activity?.window?.decorView as? FrameLayout)?.removeView(it)
            positionScrim = null
        }
        super.onDestroyView()
        _binding = null
    }
}
