package neth.iecal.curbox.ui.fragments.main.reducers

import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import android.os.Bundle
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import neth.iecal.curbox.BuildConfig
import neth.iecal.curbox.R

import android.content.Context
import android.content.Intent
import neth.iecal.curbox.ui.activity.FragmentActivity
import neth.iecal.curbox.utils.ViewUtils
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.grayscale.GrayscaleFragment
import neth.iecal.curbox.ui.fragments.main.reducers.blockertools.appBlocker.AppBlockerGroupsFragment

class ReducersFragment : Fragment() {
    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_reducers, container, false)
        val appBlockerCard = view.findViewById<MaterialCardView>(R.id.card_app_blocker)
        val reelBlockerCard = view.findViewById<MaterialCardView>(R.id.card_reels_blocker)
        val keywordBlockerCard = view.findViewById<MaterialCardView>(R.id.card_keyword_blocker)
        val autoDndCard = view.findViewById<MaterialCardView>(R.id.card_autodnd)
        
        view.findViewById<MaterialButton>(R.id.btn_help).setOnClickListener {
            ViewUtils.showHelpPopup(it, "Blocker tools and stimulation reducers help you regain focus.", "https://github.com/mood-ahmad/horus-app#readme")
        }

        appBlockerCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", AppBlockerGroupsFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }
        
        reelBlockerCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.blockertools.reelBlocker.ReelBlockerFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        keywordBlockerCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.blockertools.keywordBlocker.KeywordBlockerFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        autoDndCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.blockertools.autodnd.AutoDndFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        val reelCounterCard = view.findViewById<MaterialCardView>(R.id.card_reel_counter)
        reelCounterCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.reel_counter.ReelCounterFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }
        
        val grayscaleCard = view.findViewById<MaterialCardView>(R.id.card_grayscale)
        grayscaleCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", GrayscaleFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }
        
        val scheduledNotificationsCard = view.findViewById<MaterialCardView>(R.id.card_scheduled_notifications)
        scheduledNotificationsCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.scheduled_notifications.ScheduledNotificationsFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        val sipStretchCard = view.findViewById<MaterialCardView>(R.id.card_sip_stretch)
        sipStretchCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.sip_stretch.SipStretchFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        val nudgesCard = view.findViewById<MaterialCardView>(R.id.card_nudges)
        nudgesCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.nudges.NudgesFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        val urgeSurfCard = view.findViewById<MaterialCardView>(R.id.card_urge_surf)
        urgeSurfCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.urge_surf.UrgeSurfFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        val advancedAnalyticsCard = view.findViewById<MaterialCardView>(R.id.card_advanced_analytics)
        advancedAnalyticsCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra(
                    "fragment",
                    neth.iecal.curbox.ui.fragments.main.reducers.analytics.AdvancedAnalyticsFragment.FRAGMENT_ID
                )
            }
            startActivity(intent)
        }

        val intentsCard = view.findViewById<MaterialCardView>(R.id.card_intents)
        intentsCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.anti_stimulants.mindful_messages.MindfulMessagesFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        val uiHiderCard = view.findViewById<MaterialCardView>(R.id.card_ui_hider)
        uiHiderCard.isVisible = BuildConfig.SUPPORTS_UI_HIDER
        uiHiderCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.blockertools.uiHider.UiHiderFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        val intentsLogCard = view.findViewById<MaterialCardView>(R.id.card_logged_intents)
        intentsLogCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.analytics.IntentsLogFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        val apiCard = view.findViewById<MaterialCardView>(R.id.card_api)
        apiCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.api.ApiFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        val antiUninstallCard = view.findViewById<MaterialCardView>(R.id.card_anti_uninstall)
        antiUninstallCard.isVisible = BuildConfig.SUPPORTS_ANTI_UNINSTALL
        antiUninstallCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.advanced.AntiUninstallFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        val settingsChangeDelayCard = view.findViewById<MaterialCardView>(R.id.card_settings_change_delay)
        settingsChangeDelayCard.setOnClickListener {
            val intent = Intent(requireContext(), FragmentActivity::class.java).apply {
                putExtra("fragment", neth.iecal.curbox.ui.fragments.main.reducers.advanced.SettingsChangeDelayFragment.FRAGMENT_ID)
            }
            startActivity(intent)
        }

        val removalRequestCard = view.findViewById<MaterialCardView>(R.id.card_removal_request)
        removalRequestCard.isVisible = neth.iecal.curbox.BuildConfig.SUPPORTS_ANTI_UNINSTALL
        removalRequestCard.setOnClickListener {
            val appContext = requireContext().applicationContext
            val deviceId = neth.iecal.curbox.remotecontrol.ProtectionRemoval.deviceId(appContext)
            val requestId = neth.iecal.curbox.remotecontrol.ProtectionRemoval.newRequest(appContext)
            val block = "Device: " + deviceId + "\nRequest: " + requestId
            viewLifecycleOwner.lifecycleScope.launch {
                // The relay carries the request, authenticated with the same device key the
                // heartbeat uses. Mail is not an option: the release build ships no credentials.
                val result = try {
                    neth.iecal.curbox.remotecontrol.RemovalRequestRelay
                        .send(deviceId, requestId)
                } catch (t: Throwable) {
                    neth.iecal.curbox.remotecontrol.RelayNotifier.Result
                        .Failed(t.javaClass.simpleName)
                }
                when (result) {
                    is neth.iecal.curbox.remotecontrol.RelayNotifier.Result.Sent -> {
                        // "Sent" on its own left the person with nothing to hand over, so the values
                        // are shown here too: the request can then reach the owner by chat even when
                        // the relay never carries an approval back.
                        showRemovalRequestBlock(block, sent = true)
                    }
                    is neth.iecal.curbox.remotecontrol.RelayNotifier.Result.Failed -> {
                        // Say what actually went wrong, and hand him the request so it is never lost.
                        showRemovalRequestBlock(block, result.reason)
                    }
                }
            }
        }


        val advancedHeader = view.findViewById<View>(R.id.advanced_header)
        val advancedContent = view.findViewById<View>(R.id.advanced_content)
        val advancedArrow = view.findViewById<ImageView>(R.id.advanced_arrow)
        advancedHeader.setOnClickListener {
            val isVisible = advancedContent.isVisible
            TransitionManager.beginDelayedTransition(view.findViewById(R.id.reducers_root), AutoTransition())
            advancedContent.isVisible = !isVisible
            advancedArrow.animate().rotation(if (isVisible) 0f else 90f).start()
        }

        neth.iecal.curbox.ui.utils.LargeHeader.install(view, getString(R.string.reducers))
        return view
    }

    /**
     * Shows the identifiers a signed approval has to echo, copies them, and takes an approval back.
     *
     * Shown after a failed send and after a successful one. The approval is verified and applied by
     * the same code the relay heartbeat uses, so this is a second way in, not a second rule.
     */
    private fun showRemovalRequestBlock(block: String, reason: String = "", sent: Boolean = false) {
        val context = requireContext()
        val input = android.widget.EditText(context).apply {
            hint = context.getString(R.string.removal_request_approval_hint)
            minLines = 3
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            setPadding(32, 32, 32, 32)
        }
        val message = if (sent) {
            getString(R.string.removal_request_sent_body, block)
        } else {
            getString(R.string.removal_request_manual_body, reason, block)
        }
        androidx.appcompat.app.AlertDialog.Builder(context)
            .setTitle(R.string.removal_request_manual_title)
            .setMessage(message)
            .setView(input)
            .setPositiveButton(R.string.removal_request_approval_check) { _, _ ->
                val approval = input.text?.toString().orEmpty()
                viewLifecycleOwner.lifecycleScope.launch {
                    val verdict = neth.iecal.curbox.remotecontrol.ProtectionRemoval
                        .consume(context.applicationContext, approval)
                    val valid = verdict == neth.iecal.curbox.remotecontrol.ProtectionRemoval.Verdict.VALID
                    val text = if (valid) {
                        getString(R.string.removal_request_approved)
                    } else {
                        getString(R.string.removal_request_rejected, verdict.name)
                    }
                    android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton(R.string.removal_request_copy) { _, _ ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                clipboard.setPrimaryClip(
                    android.content.ClipData.newPlainText("Horus protection removal", block)
                )
                android.widget.Toast.makeText(
                    context,
                    R.string.removal_request_copied,
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
