package neth.iecal.curbox.ui.fragments.main.reducers.blockertools.reelBlocker

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import neth.iecal.curbox.R
import neth.iecal.curbox.databinding.ReelBlockerFragmentBinding
import neth.iecal.curbox.hardcoded.ReelAppConfig
import neth.iecal.curbox.ui.activity.SelectAppsActivity
import neth.iecal.curbox.utils.SettingsChangeDelayUtils
import neth.iecal.curbox.utils.TemporaryDisableDialog
import neth.iecal.curbox.utils.ViewUtils
import neth.iecal.curbox.data.models.ReelBlocker
import neth.iecal.curbox.data.models.effectiveBlockedPackages

class ReelBlockerFragment : Fragment() {

    private var _binding: ReelBlockerFragmentBinding? = null
    private val binding get() = _binding!!
    
    private val viewModel: ReelBlockerViewModel by activityViewModels()
    private var isUpdatingUi = false

    private val selectExcludedAppsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == AppCompatActivity.RESULT_OK) {
            result.data?.getStringArrayListExtra("SELECTED_APPS")?.let { packages ->
                viewModel.updateBlockedPackages(packages)
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = ReelBlockerFragmentBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupListeners()
        observeViewModel()
    }

    private fun setupListeners() {
        // The counter screen is a section of this blocker now, so it opens from here and keeps its
        // own screen and settings untouched.
        binding.btnReelCounter.setOnClickListener {
            startActivity(
                Intent(requireContext(), neth.iecal.curbox.ui.activity.FragmentActivity::class.java)
                    .putExtra(
                        "fragment",
                        neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.reel_counter.ReelCounterFragment.FRAGMENT_ID
                    )
            )
        }

        binding.switchEnableBlocker.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) {
                val config = viewModel.reelBlockerConfig.value
                if (!isChecked && config.isActive && viewModel.temporaryDisableAvailable.value) {
                    isUpdatingUi = true
                    binding.switchEnableBlocker.isChecked = true
                    isUpdatingUi = false
                    TemporaryDisableDialog.show(
                        this,
                        getString(R.string.temporary_disable_title, getString(R.string.reel_blocker_title))
                    ) { minutes ->
                        viewModel.temporarilyDisable(minutes)
                    }
                } else {
                    viewModel.setIsActive(isChecked)
                }
            }
        }

        binding.btnWarningConfig.setOnClickListener {
            val configFragment = neth.iecal.curbox.ui.fragments.main.reducers.blockertools.shared.WarningConfigFragment.newInstance(viewModel.reelBlockerConfig.value.warningScreenConfig, "result_warning_config_reel")
            parentFragmentManager.beginTransaction()
                .setCustomAnimations(
                    R.anim.fade_in,
                    R.anim.fade_out,
                    R.anim.fade_in,
                    R.anim.fade_out
                )
                .hide(this)
                .add(R.id.fragment_holder, configFragment)
                .addToBackStack(null)
                .commit()
        }

        parentFragmentManager.setFragmentResultListener("result_warning_config_reel", viewLifecycleOwner) { _, bundle ->
            val configStr = bundle.getString("result_config")
            if (configStr != null) {
                viewModel.updateWarningConfig(com.google.gson.Gson().fromJson(configStr, neth.iecal.curbox.data.models.AppBlockerWarningScreenConfig::class.java))
            }
        }

        binding.btnConfigureSchedule.setOnClickListener {
            ReelBlockerTimeSettingsFragment().show(childFragmentManager, ReelBlockerTimeSettingsFragment.FRAGMENT_ID)
        }

        binding.btnConfigureUsage.setOnClickListener {
            ReelBlockerUsageSettingsFragment().show(childFragmentManager, ReelBlockerUsageSettingsFragment.FRAGMENT_ID)
        }

        binding.btnConfigureCount.setOnClickListener {
            ReelBlockerCountSettingsFragment().show(childFragmentManager, ReelBlockerCountSettingsFragment.FRAGMENT_ID)
        }

        binding.btnAllowedApps.setOnClickListener { openAppPicker() }

        binding.checkboxAllowInstagramDmReels.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) {
                viewModel.setAllowInstagramReelsFromDmInbox(isChecked)
            }
        }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.reelBlockerConfig.collectLatest { config ->
                isUpdatingUi = true
                // Avoid infinite loops by checking if state actually changed before triggering listeners
                if (binding.switchEnableBlocker.isChecked != config.isActive) {
                    binding.switchEnableBlocker.isChecked = config.isActive
                }
                val remaining = config.temporarilyDisabledUntilMs - System.currentTimeMillis()
                val untilManuallyEnabled =
                    config.temporarilyDisabledUntilMs ==
                        TemporaryDisableDialog.UNTIL_MANUALLY_ENABLED
                binding.textTemporaryDisableStatus.isVisible =
                    untilManuallyEnabled || remaining > 0L
                if (untilManuallyEnabled) {
                    binding.textTemporaryDisableStatus.text =
                        getString(R.string.temporary_disable_until_manually_enabled)
                } else if (remaining > 0L) {
                    binding.textTemporaryDisableStatus.text = getString(
                        R.string.temporary_disable_until,
                        SettingsChangeDelayUtils.formatRemaining(requireContext(), remaining)
                    )
                }

                val blocked = effectiveBlockedPackages(config)
                binding.btnAllowedApps.text = if (blocked.isEmpty()) {
                    getString(R.string.reel_blocker_choose_apps)
                } else {
                    getString(R.string.reel_blocker_blocked_apps_count, blocked.size)
                }
                binding.textNoBlockedApps.isVisible = blocked.isEmpty()
                // Off is a state of its own, not a broken screen: say it plainly.
                binding.textBlockerOff.isVisible = !config.isActive
                binding.checkboxAllowInstagramDmReels.isChecked =
                    config.allowInstagramReelsFromDmInbox
                isUpdatingUi = false
            }
        }
    }
    
    /**
     * The blocked list this screen shows. A config stored by an older build is read through the
     * migration here too, so the screen never shows an empty list for an install that blocks every
     * supported app.
     */
    private fun effectiveBlockedPackages(config: ReelBlocker): List<String> {
        config.blockedPackages?.let { return it }
        val context = context ?: return emptyList()
        val installed = try {
            context.packageManager.getInstalledPackages(0).mapTo(HashSet()) { it.packageName }
        } catch (_: Throwable) {
            ReelAppConfig.reelData.keys
        }
        return config.effectiveBlockedPackages(installed).sorted()
    }

    private fun openAppPicker() {
        val config = viewModel.reelBlockerConfig.value
        val intent = Intent(requireContext(), SelectAppsActivity::class.java).apply {
            putStringArrayListExtra("PRE_SELECTED_APPS", ArrayList(effectiveBlockedPackages(config)))
            putStringArrayListExtra("APP_LIST", ArrayList(ReelAppConfig.reelData.keys.sorted()))
            putExtra("ALLOW_CUSTOM_APPS", false)
            putExtra(SelectAppsActivity.EXTRA_TITLE, getString(R.string.reel_blocker_blocked_apps_title))
            putExtra(SelectAppsActivity.EXTRA_HELP, getString(R.string.reel_blocker_blocked_apps_help))
        }
        selectExcludedAppsLauncher.launch(intent)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val FRAGMENT_ID = "reel_blocker"
    }
}
