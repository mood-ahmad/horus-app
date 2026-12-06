package neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.mindful_messages

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import neth.iecal.curbox.R
import neth.iecal.curbox.anti_stimulants.MindfulDiagnostics
import neth.iecal.curbox.databinding.FragmentMindfulMessagesBinding
import neth.iecal.curbox.hardcoded.SupportedReelApps
import neth.iecal.curbox.services.AppBlockerService
import neth.iecal.curbox.ui.activity.SelectAppsActivity
import neth.iecal.curbox.ui.overlay.OverlayDragHelper
import neth.iecal.curbox.ui.views.ColorPickerDialog
import neth.iecal.curbox.utils.DeviceFacts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MindfulMessagesFragment : Fragment() {

    companion object {
        const val FRAGMENT_ID = "MINDFUL_MESSAGES"
    }

    private var _binding: FragmentMindfulMessagesBinding? = null
    private val binding get() = _binding!!

    private val viewModel: MindfulMessagesViewModel by viewModels()
    private var selectedApps = arrayListOf<String>()
    private var isUpdatingFromViewModel = false
    private var positionScrim: View? = null

    private val selectAppsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == AppCompatActivity.RESULT_OK) {
            val apps = result.data?.getStringArrayListExtra("SELECTED_APPS")
            if (apps != null) {
                selectedApps = apps
                updateAppsButtonText()
                viewModel.updateSelectedApps(apps.toList())
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMindfulMessagesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.toolbar.setNavigationOnClickListener { requireActivity().finish() }

        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.menu_help) {
                val url = "https://github.com/mood-ahmad/horus-app#readme"
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    startActivity(intent)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                true
            } else {
                false
            }
        }

        setupUI()
        observeViewModel()
    }

    private fun setupUI() {
        binding.switchIsActive.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingFromViewModel) return@setOnCheckedChangeListener
            viewModel.updateIsActive(isChecked)
        }

        binding.btnSelectApps.setOnClickListener {
            val intent = Intent(requireContext(), SelectAppsActivity::class.java)
            intent.putStringArrayListExtra("PRE_SELECTED_APPS", selectedApps)
            selectAppsLauncher.launch(intent)
        }

        binding.etMessages.hint = getString(R.string.mindful_messages_presets_hint)
        binding.etMessages.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (isUpdatingFromViewModel) return
                viewModel.updateMessages(s?.toString() ?: "")
            }
        })

        binding.sliderTextSize.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            binding.tvTextSizeLabel.text = getString(R.string.text_size_value, value.toInt())
            viewModel.updateTextSize(value)
        }

        binding.sliderTextOpacity.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            binding.tvTextOpacityLabel.text = getString(R.string.text_opacity_value, value.toInt())
            viewModel.updateTextOpacity(value.toInt())
        }

        binding.sliderOpacity.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            binding.tvOpacityLabel.text = getString(R.string.opacity_value, value.toInt())
            viewModel.updateBgOpacity(value.toInt())
        }

        binding.rowBackgroundColor.setOnClickListener {
            val config = viewModel.configState.value
            ColorPickerDialog.show(
                context = requireContext(),
                title = getString(R.string.background_color),
                initialColor = config.bgColor,
                onColorSelected = viewModel::updateBgColor
            )
        }

        binding.rowTextColor.setOnClickListener {
            val config = viewModel.configState.value
            ColorPickerDialog.show(
                context = requireContext(),
                title = getString(R.string.text_color),
                initialColor = config.textColor,
                onColorSelected = viewModel::updateTextColor
            )
        }

        binding.btnSetPosition.setOnClickListener { showPositionDragOverlay() }
        binding.btnMindfulDiagnostics.setOnClickListener { showMindfulDiagnostics() }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.configState.collect { config ->
                    isUpdatingFromViewModel = true

                    if (binding.switchIsActive.isChecked != config.isActive) {
                        binding.switchIsActive.isChecked = config.isActive
                    }

                    val effectiveApps = config.effectiveSelectedApps {
                        neth.iecal.curbox.hardcoded.SupportedReelApps
                            .installedPackages(requireContext())
                    }
                    if (selectedApps.toList() != effectiveApps) {
                        selectedApps = ArrayList(effectiveApps)
                        updateAppsButtonText()
                    }

                    // Blank means the rotating presets are in use, so show the empty box and its hint.
                    val shownMessage = if (config.usesPresets()) "" else config.messages
                    if (binding.etMessages.text.toString() != shownMessage) {
                        val cursor = binding.etMessages.selectionStart
                        binding.etMessages.setText(shownMessage)
                        if (cursor >= 0 && cursor <= (binding.etMessages.text?.length ?: 0)) {
                            binding.etMessages.setSelection(cursor)
                        }
                    }

                    if (binding.sliderTextSize.value != config.textSize) {
                        binding.sliderTextSize.value = config.textSize.coerceIn(8f, 28f)
                    }
                    binding.tvTextSizeLabel.text = getString(R.string.text_size_value, config.textSize.toInt())

                    if (binding.sliderTextOpacity.value != config.textOpacity.toFloat()) {
                        binding.sliderTextOpacity.value = config.textOpacity.toFloat().coerceIn(0f, 100f)
                    }
                    binding.tvTextOpacityLabel.text = getString(R.string.text_opacity_value, config.textOpacity)

                    if (binding.sliderOpacity.value != config.bgOpacity.toFloat()) {
                        binding.sliderOpacity.value = config.bgOpacity.toFloat().coerceIn(0f, 100f)
                    }
                    binding.tvOpacityLabel.text = getString(R.string.opacity_value, config.bgOpacity)

                    binding.backgroundColorPreview.setCardBackgroundColor(toOpaqueColor(config.bgColor))
                    binding.tvBackgroundColorHex.text = colorHex(config.bgColor)
                    binding.textColorPreview.setCardBackgroundColor(toOpaqueColor(config.textColor))
                    binding.tvTextColorHex.text = colorHex(config.textColor)

                    isUpdatingFromViewModel = false
                }
            }
        }
    }

    private fun showPositionDragOverlay() {
        if (positionScrim != null) return
        val config = viewModel.configState.value
        positionScrim = OverlayDragHelper.showDragOverlay(
            fragment = this,
            layoutResId = R.layout.mindfulmsg_overlay,
            positionX = config.positionX,
            positionY = config.positionY,
            setupWidget = { widget ->
                val r = (config.bgColor shr 16) and 0xFF
                val g = (config.bgColor shr 8) and 0xFF
                val b = config.bgColor and 0xFF
                widget.findViewById<TextView>(R.id.mindful_txt).apply {
                    text = (if (config.usesPresets()) {
                        resources.getStringArray(R.array.mindful_message_presets).firstOrNull()
                    } else {
                        config.messages.lines().firstOrNull()
                    })?.ifBlank { null } ?: getString(R.string.mindful_messages)
                    textSize = config.textSize
                    setTextColor(Color.argb(
                        config.textOpacity * 255 / 100,
                        (config.textColor shr 16) and 0xFF,
                        (config.textColor shr 8) and 0xFF,
                        config.textColor and 0xFF
                    ))
                    setBackgroundColor(Color.argb(config.bgOpacity * 255 / 100, r, g, b))
                    setPadding(32, 32, 32, 32)
                }
            },
            onPositionSaved = { x, y -> viewModel.updatePosition(x, y) },
            onDismiss = { positionScrim = null }
        )
    }

    /**
     * Why the phrase did or did not appear. The service runs in its own process, so the live half of
     * this comes from the status file it writes; the press-time half is computed here.
     */
    private fun showMindfulDiagnostics() {
        val context = requireContext()
        val now = System.currentTimeMillis()
        val config = viewModel.configState.value
        val installed = SupportedReelApps.installedPackages(context)
        val targetsNow = config.effectiveSelectedApps { installed }
        val status = MindfulDiagnostics.readStatus(context)
        val log = MindfulDiagnostics.readLog(context)

        val report = buildString {
            append("Mindful diagnostics ")
            append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(now)))
            append("\n\n")

            append("Device\n")
            for (line in DeviceFacts.lines(context)) {
                append("  ").append(line).append('\n')
            }
            append('\n')

            append("Press-time checks (this screen, now)\n")
            append("  switch stored: ").append(if (config.isActive) "ON" else "OFF").append('\n')
            append("  targets resolved now (").append(targetsNow.size).append("): ")
            append(if (targetsNow.isEmpty()) "none" else targetsNow.joinToString(", ")).append('\n')
            append("  installed supported apps (").append(installed.size).append("): ")
            append(if (installed.isEmpty()) "none" else installed.joinToString(", ")).append('\n')
            append("  Display over other apps: ")
            append(if (Settings.canDrawOverlays(context)) "granted" else "MISSING - nothing can draw").append('\n')
            append("  accessibility service enabled in system settings: ")
            append(if (isAccessibilityServiceEnabled(context)) "yes" else "NO - nothing can draw").append('\n')
            append("  app version: ").append(appVersion(context)).append('\n')
            append('\n')

            append("From the accessibility service\n")
            if (status.isEmpty()) {
                append("  NO STATUS FILE. The service has not run since this build was installed, so no\n")
                append("  phrase can appear. Toggle the accessibility service off and on, then retry.\n")
            } else {
                val overlayReady = status["overlayReady"] == "true"
                val dayCounterReady = status["dayCounterReady"] == "true"
                val setupError = status["setupError"] ?: "none"
                if (!overlayReady || !dayCounterReady || setupError != "none") {
                    append("  !! SETUP INCOMPLETE - the silent-death path: the service runs and the phrase cannot draw\n")
                }
                append("  setup ran: ").append(timeOf(status["setupAtMs"])).append('\n')
                append("  overlayManager initialised: ").append(overlayReady).append('\n')
                append("  dayCounter initialised: ").append(dayCounterReady).append('\n')
                append("  setup error: ").append(setupError).append('\n')
                append("  switch resolved by the service: ")
                append(if (status["isActive"] == "true") "ON" else "OFF").append('\n')
                append("  targets resolved by the service: ")
                append(status["targets"].orEmpty().ifEmpty { "none" }).append('\n')
                append("  Display over other apps as the service sees it: ")
                append(status["canDrawOverlays"] ?: "unknown").append('\n')
                append("  current package: ").append(status["currentPkg"] ?: "none").append('\n')
                append("  waiting: ").append(waitingLine(status, now)).append('\n')
                append("  drawn: ").append(drawLine(status)).append('\n')
                append("  ignored packages: ")
                append(status["ignoredPackages"].orEmpty().ifEmpty { "none" }).append('\n')
                append("  home packages: ")
                append(status["homePackages"].orEmpty().ifEmpty { "none" }).append('\n')
                append("  log file: ")
                append(if (status["logFileExists"] == "true") "present" else "MISSING")
                append(", ").append(status["logBytes"] ?: "?").append(" bytes, ")
                append(status["logLinesThisRun"] ?: "?").append(" lines written this run\n")
                val appendError = status["lastAppendError"] ?: "none"
                if (appendError != "none") {
                    append("  last append error: ").append(appendError).append('\n')
                }
                if ((status["clearedAtMs"]?.toLongOrNull() ?: 0L) > 0L) {
                    append("  log cleared at: ").append(timeOf(status["clearedAtMs"])).append('\n')
                }
                append("  last window event: ").append(status["lastEventPkg"] ?: "none")
                append(' ').append(status["lastEventType"].orEmpty())
                append(" at ").append(timeOf(status["lastEventAtMs"])).append('\n')
                append("  snapshot age: ").append(ageLine(status, now)).append('\n')
            }
            append('\n')

            append("Decisions (oldest first, up to ")
            append(MindfulDiagnostics.MAX_LOG_LINES)
            append(" lines)\n")
            append(log.ifBlank { "  nothing recorded yet - the service has not seen a window event\n" })
        }
        showCopyableReport(report) { MindfulDiagnostics.clear(context) }
    }

    private fun timeOf(value: String?): String {
        val ms = value?.toLongOrNull() ?: 0L
        if (ms <= 0L) return "never"
        return SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ms))
    }

    private fun waitingLine(status: Map<String, String>, now: Long): String {
        val pkg = status["waitingPkg"] ?: "none"
        if (pkg == "none") return "not waiting"
        val until = status["waitingUntilMs"]?.toLongOrNull() ?: 0L
        val remaining = ((until - now) / 1000L).coerceAtLeast(0L)
        return "$pkg, ${remaining}s remaining"
    }

    private fun drawLine(status: Map<String, String>): String {
        val count = status["drawCount"]?.toIntOrNull() ?: 0
        val last = status["lastDrawnAtMs"]?.toLongOrNull() ?: 0L
        if (last <= 0L) return "never"
        return timeOf(last.toString()) + " (" + count + " this service run)"
    }

    private fun ageLine(status: Map<String, String>, now: Long): String {
        val updated = status["updatedAtMs"]?.toLongOrNull() ?: 0L
        if (updated <= 0L) return "unknown"
        val minutes = (now - updated) / 60_000L
        return if (minutes <= 0L) "just now" else minutes.toString() + " min old"
    }

    private fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.contains(AppBlockerService::class.java.name) }
    }

    private fun appVersion(context: Context): String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        (info.versionName ?: "?") + " (" + code + ")"
    } catch (t: Throwable) {
        "unknown"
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
            .setTitle(R.string.mindful_diagnostics_title)
            .setView(scroll)
            .setPositiveButton(R.string.mindful_diagnostics_copy) { _, _ ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Horus mindful diagnostics", report))
            }
            .setNeutralButton(R.string.mindful_diagnostics_clear) { _, _ -> clearAction() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun updateAppsButtonText() {
        binding.btnSelectApps.text = getString(R.string.select_apps_count, selectedApps.size)
    }

    private fun colorHex(color: Int): String =
        String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)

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
