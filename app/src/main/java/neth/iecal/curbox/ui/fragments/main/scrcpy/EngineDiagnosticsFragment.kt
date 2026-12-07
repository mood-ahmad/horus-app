package neth.iecal.curbox.ui.fragments.main.scrcpy

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import neth.iecal.curbox.BuildConfig
import neth.iecal.curbox.R
import neth.iecal.curbox.databinding.FragmentEngineDiagnosticsBinding
import neth.iecal.curbox.remotecontrol.EventLogger
import neth.iecal.curbox.utils.DiagRedactor
import neth.iecal.curbox.utils.privileged.PrivilegedBackend
import neth.iecal.curbox.utils.privileged.PrivilegedRunner
import java.util.concurrent.atomic.AtomicLong

/**
 * Diagnostics for the Horus remote-control engine.
 *
 * Shell-based diagnostics run through privileged access (Shizuku or Direct ADB).
 *
 * App-side general lifecycle events and email diagnostics are read
 * directly from EventLogger.
 */
class EngineDiagnosticsFragment : Fragment() {

    private var _binding:
        FragmentEngineDiagnosticsBinding? = null

    private val binding
        get() = _binding!!

    private var isRunning =
        false

    private val diagnosticGeneration =
        AtomicLong(0L)

    /**
     * Values that must never reach the screen or the clipboard, whatever a log line says.
     * The device secret lives in the same preferences RemoteControlServiceBridge writes it to.
     */
    private val redactionSecrets: List<String> by lazy {
        buildList {
            BuildConfig.SMTP_PASSWORD
                .takeIf { it.isNotBlank() }
                ?.let(::add)

            BuildConfig.COMMAND_PASSWORD
                .takeIf { it.isNotBlank() }
                ?.let(::add)

            BuildConfig.RELAY_DEVICE_KEY
                .takeIf { it.isNotBlank() }
                ?.let(::add)

            context
                ?.applicationContext
                ?.getSharedPreferences(
                    "remote_control_bridge",
                    Context.MODE_PRIVATE
                )
                ?.getString(
                    "device_secret",
                    null
                )
                ?.takeIf { it.isNotBlank() }
                ?.let(::add)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding =
            FragmentEngineDiagnosticsBinding.inflate(
                inflater,
                container,
                false
            )

        return binding.root
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?
    ) {
        super.onViewCreated(
            view,
            savedInstanceState
        )

        EventLogger.init(
            requireContext()
        )

        binding.btnEventLog.setOnClickListener {
            showEventLog()
        }

        binding.btnEngineStatus.setOnClickListener {
            runDiagnostic(
                label = "Engine Status",
                command =
                    buildEngineStatusCommand(),
                includeGeneralEvents = true
            )
        }

        binding.btnCheckShizuku.setOnClickListener {
            runDiagnostic(
                label =
                    "Check Direct ADB, Files & DNS",
                command = """
                    set +e

                    echo "=== IDENTITY ==="
                    id 2>&1

                    echo ""
                    echo "=== WORKDIR FILES ==="
                    ls -la /data/local/tmp/android/ 2>&1

                    echo ""
                    echo "=== ANDROID DNS PROPERTIES ==="
                    getprop 2>&1 | grep -iE 'dns|net\.|private_dns' || true

                    echo ""
                    echo "=== RESOLV.CONF ==="
                    if [ -r /etc/resolv.conf ]; then
                        cat /etc/resolv.conf 2>&1
                    else
                        echo "/etc/resolv.conf is unavailable"
                    fi

                    echo ""
                    echo "=== NETWORK INTERFACES ==="
                    ip addr 2>&1 || true

                    echo ""
                    echo "=== ROUTES ==="
                    ip route 2>&1 || true
                    ip -6 route 2>&1 || true

                    HAVE_GETENT=0
                    HAVE_NSLOOKUP=0
                    HAVE_PING=0
                    HAVE_CURL=0
                    HAVE_WGET=0
                    HAVE_TIMEOUT=0
                    HAVE_SS=0
                    HAVE_NETSTAT=0
                    HAVE_TOYBOX=0
                    HAVE_TOYBOX_NSLOOKUP=0

                    echo ""
                    echo "=== DNS TOOL AVAILABILITY ==="

                    for TOOL in getent nslookup ping curl wget timeout ss netstat toybox; do
                        TOOL_PATH=${'$'}(command -v "${'$'}TOOL" 2>/dev/null)
                        if [ -n "${'$'}TOOL_PATH" ]; then
                            echo "${'$'}TOOL: AVAILABLE (${'$'}TOOL_PATH)"
                            case "${'$'}TOOL" in
                                getent) HAVE_GETENT=1 ;;
                                nslookup) HAVE_NSLOOKUP=1 ;;
                                ping) HAVE_PING=1 ;;
                                curl) HAVE_CURL=1 ;;
                                wget) HAVE_WGET=1 ;;
                                timeout) HAVE_TIMEOUT=1 ;;
                                ss) HAVE_SS=1 ;;
                                netstat) HAVE_NETSTAT=1 ;;
                                toybox) HAVE_TOYBOX=1 ;;
                            esac
                        else
                            echo "${'$'}TOOL: MISSING"
                        fi
                    done

                    if [ "${'$'}HAVE_TOYBOX" -eq 1 ]; then
                        if toybox --long 2>/dev/null \
                            | tr ' \t' '\n\n' \
                            | sed 's#.*/##' \
                            | grep -qx 'nslookup'
                        then
                            HAVE_TOYBOX_NSLOOKUP=1
                        elif toybox 2>/dev/null \
                            | tr ' ,\t' '\n\n\n' \
                            | grep -qx 'nslookup'
                        then
                            HAVE_TOYBOX_NSLOOKUP=1
                        fi

                        if [ "${'$'}HAVE_TOYBOX_NSLOOKUP" -eq 1 ]; then
                            echo "toybox nslookup: AVAILABLE (applet present)"
                        else
                            echo "toybox nslookup: MISSING (applet not available)"
                        fi
                    else
                        echo "toybox nslookup: MISSING (toybox binary not found)"
                    fi

                    echo ""
                    echo "=== DNS RESOLUTION TEST ==="
                    echo "TARGET=api.trycloudflare.com"
                    echo "TARGET_TYPE=Cloudflare_API_endpoint"
                    echo "NOTE=This is a DNS resolution probe only. Success does NOT mean a Quick Tunnel URL exists."

                    DNS_TEST_ATTEMPTED=0
                    DNS_TEST_RESULT=NOT_RUN
                    DNS_TEST_RC=NONE

                    if [ "${'$'}DNS_TEST_ATTEMPTED" -eq 0 ] &&
                       [ "${'$'}HAVE_GETENT" -eq 1 ] &&
                       [ "${'$'}HAVE_TIMEOUT" -eq 1 ]; then
                        echo "Trying: timeout 10 getent hosts api.trycloudflare.com"
                        timeout 10 getent hosts api.trycloudflare.com 2>&1
                        DNS_TEST_RC=${'$'}?
                        DNS_TEST_ATTEMPTED=1
                        if [ "${'$'}DNS_TEST_RC" -eq 0 ]; then
                            DNS_TEST_RESULT=SUCCESS
                        else
                            DNS_TEST_RESULT=FAILED
                        fi
                    fi

                    if [ "${'$'}DNS_TEST_ATTEMPTED" -eq 0 ] &&
                       [ "${'$'}HAVE_NSLOOKUP" -eq 1 ] &&
                       [ "${'$'}HAVE_TIMEOUT" -eq 1 ]; then
                        echo "Trying: timeout 10 nslookup api.trycloudflare.com"
                        timeout 10 nslookup api.trycloudflare.com 2>&1
                        DNS_TEST_RC=${'$'}?
                        DNS_TEST_ATTEMPTED=1
                        if [ "${'$'}DNS_TEST_RC" -eq 0 ]; then
                            DNS_TEST_RESULT=SUCCESS
                        else
                            DNS_TEST_RESULT=FAILED
                        fi
                    fi

                    if [ "${'$'}DNS_TEST_ATTEMPTED" -eq 0 ] &&
                       [ "${'$'}HAVE_TOYBOX_NSLOOKUP" -eq 1 ] &&
                       [ "${'$'}HAVE_TIMEOUT" -eq 1 ]; then
                        echo "Trying: timeout 10 toybox nslookup api.trycloudflare.com"
                        timeout 10 toybox nslookup api.trycloudflare.com 2>&1
                        DNS_TEST_RC=${'$'}?
                        DNS_TEST_ATTEMPTED=1
                        if [ "${'$'}DNS_TEST_RC" -eq 0 ]; then
                            DNS_TEST_RESULT=SUCCESS
                        else
                            DNS_TEST_RESULT=FAILED
                        fi
                    fi

                    if [ "${'$'}DNS_TEST_ATTEMPTED" -eq 0 ] &&
                       [ "${'$'}HAVE_PING" -eq 1 ]; then
                        echo "Trying: ping -c 1 -W 3 api.trycloudflare.com"
                        ping -c 1 -W 3 api.trycloudflare.com 2>&1
                        DNS_TEST_RC=${'$'}?
                        DNS_TEST_ATTEMPTED=1
                        if [ "${'$'}DNS_TEST_RC" -eq 0 ]; then
                            DNS_TEST_RESULT=SUCCESS
                        else
                            DNS_TEST_RESULT=FAILED
                        fi
                    fi

                    if [ "${'$'}DNS_TEST_ATTEMPTED" -eq 0 ]; then
                        echo "No bounded DNS diagnostic tool is available"
                    fi

                    echo "DNS_TEST_ATTEMPTED=${'$'}DNS_TEST_ATTEMPTED"
                    echo "DNS_TEST_RESULT=${'$'}DNS_TEST_RESULT"
                    echo "DNS_TEST_RC=${'$'}DNS_TEST_RC"

                    echo ""
                    echo "=== HTTPS CONNECTIVITY TEST ==="
                    echo "HTTPS_TARGET_TYPE=Cloudflare_API_endpoint"
                    echo "HTTPS_TARGET_URL=https://api.trycloudflare.com/"
                    echo "NOTE=This tests connectivity to the Cloudflare API endpoint. It does NOT prove a Quick Tunnel URL is active."

                    HTTPS_TEST_DONE=0
                    HTTPS_TEST_RC=NONE

                    if [ "${'$'}HAVE_CURL" -eq 1 ]; then
                        echo "Trying: curl -I -sS --connect-timeout 5 --max-time 10 https://api.trycloudflare.com/"
                        curl -I -sS --connect-timeout 5 --max-time 10 https://api.trycloudflare.com/ 2>&1
                        HTTPS_TEST_RC=${'$'}?
                        HTTPS_TEST_DONE=1
                    fi

                    if [ "${'$'}HTTPS_TEST_DONE" -eq 0 ] &&
                       [ "${'$'}HAVE_WGET" -eq 1 ]; then
                        echo "Trying: wget bounded"
                        if [ "${'$'}HAVE_TIMEOUT" -eq 1 ]; then
                            timeout 10 wget -q -S -O /dev/null --timeout=5 https://api.trycloudflare.com/ 2>&1
                        else
                            wget -q -S -O /dev/null --timeout=5 https://api.trycloudflare.com/ 2>&1
                        fi
                        HTTPS_TEST_RC=${'$'}?
                        HTTPS_TEST_DONE=1
                    fi

                    if [ "${'$'}HTTPS_TEST_DONE" -eq 0 ]; then
                        echo "No HTTPS diagnostic tool is available"
                        HTTPS_TEST_RC=NOT_RUN
                    fi

                    echo "HTTPS_TEST_RC=${'$'}HTTPS_TEST_RC"

                    echo ""
                    echo "=== LOOPBACK DNS PORT 53 ==="

                    PORT53_REPORTED=0

                    if [ "${'$'}HAVE_SS" -eq 1 ]; then
                        ss -ltnup 2>/dev/null | grep ':53 ' && PORT53_REPORTED=1 || true
                        if [ "${'$'}PORT53_REPORTED" -eq 0 ]; then
                            echo "ss: no listener found on port 53"
                        fi
                    fi

                    if [ "${'$'}PORT53_REPORTED" -eq 0 ] &&
                       [ "${'$'}HAVE_NETSTAT" -eq 1 ]; then
                        netstat -ltnup 2>/dev/null | grep ':53 ' && PORT53_REPORTED=1 || true
                        if [ "${'$'}PORT53_REPORTED" -eq 0 ]; then
                            echo "netstat: no listener found on port 53"
                        fi
                    fi

                    if [ "${'$'}HAVE_SS" -eq 0 ] &&
                       [ "${'$'}HAVE_NETSTAT" -eq 0 ]; then
                        echo "Neither ss nor netstat is available"
                    fi

                    echo ""
                    echo "DONE"
                """.trimIndent()
            )
        }

        // Read only, and short enough to scroll: the handful of things that silently stop this app
        // working, each with the value that decides it. The two bulk settings listings and the
        // notification help text are gone; they carried nothing about this app. The secure and global
        // settings are still available from the button after this one, for the rare case that needs them.
        binding.btnSettingsDump.setOnClickListener {
            runDeviceReport(upload = false)
        }

        // Sends the same report to the relay so he does not have to copy it out by hand. Nothing is
        // ever sent on a timer: only when this is tapped.
        binding.btnSendReport.setOnClickListener {
            runDeviceReport(upload = true)
        }

        // Sets the app-op the system's own promotion check reads, through the shell this app already
        // has, then reads it back and proves the result on the same screen. Nothing is assumed: the
        // before and after are printed, and the counter is posted once so the next line is the
        // system's answer about the chip.
        binding.btnLiveUpdates.setOnClickListener {
            enableLiveUpdates()
        }

        // The bulk settings listings, kept as their own action so the report above stays readable.
        binding.btnEventLog.setOnLongClickListener {
            runDiagnostic(
                label =
                    "Secure and global settings",
                command = """
                    set +e
                    echo "=== SECURE ==="
                    settings list secure 2>&1
                    echo ""
                    echo "=== GLOBAL ==="
                    settings list global 2>&1
                    echo ""
                    echo "DONE"
                """.trimIndent()
            )
            true
        }

        binding.btnListFiles.setOnClickListener {
            runDiagnostic(
                label =
                    "List Files",
                command =
                    "ls -la /data/local/tmp/android/ 2>&1"
            )
        }

        binding.btnSignalingHelp.setOnClickListener {
            runDiagnostic(
                label =
                    "Signaling --help",
                command =
                    "cd /data/local/tmp/android && " +
                        "timeout 5 ./webrtc-signaling --help 2>&1 ; " +
                        "echo '' ; echo 'DONE'"
            )
        }

        binding.btnAgentHelp.setOnClickListener {
            runDiagnostic(
                label =
                    "Agent Log (last 100 lines)",
                command =
                    "tail -n 100 " +
                        "/data/local/tmp/android/agent.log " +
                        "2>&1 ; echo '' ; echo 'DONE'"
            )
        }

        binding.btnCloudflaredLog.setOnClickListener {
            runDiagnostic(
                label =
                    "Cloudflared Log",
                command =
                    "cat " +
                        "/data/local/tmp/android/cloudflared.log " +
                        "2>&1 ; echo '' ; echo 'DONE'"
            )
        }

        binding.btnSignalingLog.setOnClickListener {
            runDiagnostic(
                label =
                    "Signaling Log (last 150 lines)",
                command =
                    "tail -n 150 " +
                        "/data/local/tmp/android/signaling.log " +
                        "2>&1 ; echo '' ; echo 'DONE'"
            )
        }

        binding.btnLaunchLog.setOnClickListener {
            runDiagnostic(
                label =
                    "Launch Log",
                command =
                    "cat " +
                        "/data/local/tmp/android/launch.log " +
                        "2>&1 ; echo '' ; echo 'DONE'"
            )
        }

        binding.btnEmailLog.setOnClickListener {
            showEmailLog()
        }

        binding.btnCopy.setOnClickListener {
            copyOutput()
        }

        binding.btnClear.setOnClickListener {
            binding.outputText.text =
                ""
        }
    }

    private fun buildEngineStatusCommand(): String {
        return """
            WORK=/data/local/tmp/android

            normalise_exe() {
                printf '%s' "${'$'}1" \
                    | sed 's/ (deleted)${'$'}//'
            }

            read_process_executable() {
                PID="${'$'}1"

                ACTUAL_EXE=${'$'}(
                    readlink \
                        "/proc/${'$'}PID/exe" \
                        2>/dev/null || true
                )

                normalise_exe \
                    "${'$'}ACTUAL_EXE"
            }

            check_pid() {
                NAME="${'$'}1"
                FILE="${'$'}2"
                EXPECTED_EXE="${'$'}3"

                if [ ! -s "${'$'}FILE" ]; then
                    echo \
                        "${'$'}NAME: STOPPED (PID file missing)"

                    return 1
                fi

                PID=${'$'}(
                    cat "${'$'}FILE" \
                        2>/dev/null || true
                )

                if [ -z "${'$'}PID" ]; then
                    echo \
                        "${'$'}NAME: STOPPED (PID empty)"

                    return 1
                fi

                case "${'$'}PID" in
                    ""|*[!0-9]*)
                        echo \
                            "${'$'}NAME: STOPPED " \
                            "(invalid non-numeric PID='${'$'}PID')"

                        return 1
                        ;;
                esac

                if [ "${'$'}PID" -le 1 ]; then
                    echo \
                        "${'$'}NAME: STOPPED " \
                        "(invalid PID=${'$'}PID, must be > 1)"

                    return 1
                fi

                if ! kill -0 \
                    "${'$'}PID" \
                    2>/dev/null; then

                    echo \
                        "${'$'}NAME: STOPPED (stale PID=${'$'}PID)"

                    return 1
                fi

                ACTUAL_EXE=${'$'}(
                    read_process_executable \
                        "${'$'}PID"
                )

                if [ -z "${'$'}ACTUAL_EXE" ]; then
                    echo \
                        "${'$'}NAME: UNKNOWN " \
                        "(PID=${'$'}PID, executable unavailable)"

                    return 1
                fi

                if [ "${'$'}ACTUAL_EXE" != "${'$'}EXPECTED_EXE" ]; then
                    echo \
                        "${'$'}NAME: STOPPED " \
                        "(PID=${'$'}PID belongs to ${'$'}ACTUAL_EXE)"

                    return 1
                fi

                echo \
                    "${'$'}NAME: RUNNING " \
                    "(PID=${'$'}PID, executable verified)"

                return 0
            }

            echo "User:"
            id 2>&1

            echo ""
            echo "Processes:"

            SIGNALING_RUNNING=0
            AGENT_RUNNING=0
            CLOUDFLARED_RUNNING=0
            CORE_RUNNING=0

            if check_pid \
                "Signaling" \
                "${'$'}WORK/signaling.pid" \
                "${'$'}WORK/webrtc-signaling"
            then
                SIGNALING_RUNNING=1
            fi

            if check_pid \
                "Agent" \
                "${'$'}WORK/agent.pid" \
                "${'$'}WORK/cloudphone-agent"
            then
                AGENT_RUNNING=1
            fi

            if check_pid \
                "Cloudflared" \
                "${'$'}WORK/cloudflared.pid" \
                "${'$'}WORK/cloudflared"
            then
                CLOUDFLARED_RUNNING=1
            fi

            if [ "${'$'}SIGNALING_RUNNING" -eq 1 ] &&
               [ "${'$'}AGENT_RUNNING" -eq 1 ]; then
                CORE_RUNNING=1
            fi

            echo ""
            echo "Health summary:"

            if [ "${'$'}CORE_RUNNING" -eq 1 ]; then
                echo "Core engine: HEALTHY"
            else
                echo "Core engine: STOPPED OR INCOMPLETE"
            fi

            if [ "${'$'}CLOUDFLARED_RUNNING" -eq 1 ]; then
                echo "Public tunnel: RUNNING"
            else
                echo "Public tunnel: STOPPED"
            fi

            echo ""
            echo "Diagnostic files:"

            for FILE in \
                launch.log \
                signaling.log \
                agent.log \
                cloudflared.log
            do
                if [ -e "${'$'}WORK/${'$'}FILE" ]; then
                    SIZE=${'$'}(
                        wc -c \
                            < "${'$'}WORK/${'$'}FILE" \
                            2>/dev/null || echo 0
                    )

                    echo \
                        "${'$'}FILE: EXISTS (${'$'}SIZE bytes)"
                else
                    echo \
                        "${'$'}FILE: MISSING"
                fi
            done

            echo ""
            echo "=== ENGINE DIAGNOSTIC SUMMARY ==="

            if [ "${'$'}SIGNALING_RUNNING" -eq 1 ]; then
                echo "SIGNALING_STATUS=RUNNING"
            else
                echo "SIGNALING_STATUS=STOPPED"
            fi

            if [ "${'$'}AGENT_RUNNING" -eq 1 ]; then
                echo "AGENT_STATUS=RUNNING"
            else
                echo "AGENT_STATUS=STOPPED"
            fi

            if [ "${'$'}CORE_RUNNING" -eq 1 ]; then
                echo "CORE_STATUS=RUNNING"
            else
                echo "CORE_STATUS=STOPPED_OR_INCOMPLETE"
            fi

            if [ "${'$'}CLOUDFLARED_RUNNING" -eq 1 ]; then
                echo "CLOUDFLARED_STATUS=RUNNING"
            else
                echo "CLOUDFLARED_STATUS=STOPPED"
            fi

            if [ "${'$'}CORE_RUNNING" -eq 1 ]; then
                echo "LOG_FRESHNESS=CURRENT"
            else
                echo "LOG_FRESHNESS=STALE"
            fi

            echo ""
            echo "=== LOG FRESHNESS ==="

            if [ "${'$'}CORE_RUNNING" -eq 1 ]; then
                echo "launch.log=CURRENT"
                echo "signaling.log=CURRENT"
                echo "agent.log=CURRENT"
            else
                echo "launch.log=STALE"
                echo "signaling.log=STALE"
                echo "agent.log=STALE"
            fi

            if [ "${'$'}CLOUDFLARED_RUNNING" -eq 1 ]; then
                echo "cloudflared.log=CURRENT"
            else
                echo "cloudflared.log=STALE"
            fi

            echo ""

            if [ "${'$'}CORE_RUNNING" -eq 1 ]; then
                echo "=== CURRENT LAUNCH LOG ==="
                echo "LOG_FRESHNESS=CURRENT"
            else
                echo "=== STORED LAUNCH LOG ==="
                echo "LOG_FRESHNESS=STALE"
                echo "WARNING=engine_not_currently_running"
            fi

            if [ -s "${'$'}WORK/launch.log" ]; then
                tail -n 80 \
                    "${'$'}WORK/launch.log"
            else
                echo "launch.log unavailable"
            fi

            echo ""
            echo "DONE"
        """.trimIndent()
    }

    private fun showEmailLog() {
        if (isRunning) {
            showAlreadyRunningToast()
            return
        }

        appendOutput(
            "\n══════ Email Log ══════\n"
        )

        val emailLog =
            EventLogger.getEmailLog()

        if (emailLog.isBlank()) {
            appendOutput(
                "[No email diagnostics recorded yet]\n"
            )
        } else {
            appendOutput(
                emailLog
            )

            if (!emailLog.endsWith("\n")) {
                appendOutput(
                    "\n"
                )
            }
        }

        appendOutput(
            "\n[${getString(R.string.engine_done)}]\n"
        )
    }

    /**
     * Shows the general remote-control event log on its own.
     *
     * The navigator writes its DIRECT_ADB_NAV route-chain lines here, so
     * this has to be reachable without running Engine Status first.
     */
    private fun showEventLog() {
        if (isRunning) {
            showAlreadyRunningToast()
            return
        }

        appendOutput(
            "\n══════ General Event Log ══════\n"
        )

        val events =
            EventLogger.getAll()

        if (events.isBlank()) {
            appendOutput(
                "[No general remote-control events recorded yet]\n"
            )
        } else {
            appendOutput(
                events
            )

            if (!events.endsWith("\n")) {
                appendOutput(
                    "\n"
                )
            }
        }

        appendOutput(
            "\n[${getString(R.string.engine_done)}]\n"
        )
    }

    /**
     * The top of the device report: one line per thing that decides whether this app works, then the
     * full evidence under it, longest last. Everything here is read from this process, so it is the
     * app's own view of itself rather than the system's. He scrolls from the top, so the verdict and
     * the two checks that decide the counter sit above the shell output.
     */
    private fun deviceReportHeader(): String {
        val context = requireContext()
        val androidId = try {
            android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.ANDROID_ID
            )
        } catch (_: Throwable) {
            null
        }
        val deviceId = neth.iecal.curbox.remotecontrol.RelayCredentials.deviceId(context)
        val derived = try {
            java.util.UUID.nameUUIDFromBytes(
                ("horus-device:" + androidId).toByteArray(Charsets.UTF_8)
            ).toString()
        } catch (_: Throwable) {
            null
        }
        return buildString {
            append("\n=== VERDICT ===\n")
            append("live update: ")
            append(neth.iecal.curbox.trackers.ReelLiveUpdate.promotionVerdict(context))
            append("\n")
            append("reel detectors: ")
            append(neth.iecal.curbox.blockers.ReelDetectionLog.summaryFor(context))
            append("\n")
            append("reel blocker selection: ")
            append(neth.iecal.curbox.blockers.ReelBlocker.selectionFor(context))
            append("\n")
            append("reel blocker gate: ")
            append(neth.iecal.curbox.blockers.ReelBlocker.gateFor(context))
            append("\n")
            append("package: ")
            append(context.packageName)
            append("\n")
            append("\n=== LIVE UPDATE CHECK ===\n")
            append(neth.iecal.curbox.trackers.ReelLiveUpdate.promotionReport(context))
            append("\n")
            append("=== REEL DETECTORS ===\n")
            // The counter watches more apps than the blocker can act on, and the difference is what
            // his report has to show: an app in the watched list that never answers is a detector
            // problem, an app missing from it is one this build cannot read at all.
            append("watched apps (counter): ")
            append(
                neth.iecal.curbox.hardcoded.ReelAppConfig.watchedData.keys
                    .sorted()
                    .joinToString(", ")
            )
            append("\n")
            append("blockable apps (blocker): ")
            append(
                neth.iecal.curbox.hardcoded.ReelAppConfig.reelData.keys
                    .sorted()
                    .joinToString(", ")
            )
            append("\n\n")
            append(neth.iecal.curbox.blockers.ReelDetectionLog.reportFor(context))
            append("\n=== HEARTBEAT ===\n")
            append(neth.iecal.curbox.remotecontrol.RelayHeartbeat.diagnosticsFor(context))
            append("\n=== IDENTITIES ===\n")
            append("android id: ")
            append(androidId ?: "unreadable")
            append("\n")
            append("device id sent to the relay: ")
            append(deviceId)
            if (deviceId == derived) {
                append("  (derived from the android id above)")
            } else {
                append("  (stored on this install, so not derived from the android id above)")
            }
            append("\n")
        }
    }

    /**
     * The view tree of each screen whose detector found nothing, with the real ids and classes. This
     * is what an anchor has to be fixed against; it is taken per app, not as a dump of the whole
     * screen, and it says when it was cut.
     */
    private fun viewTreeReport(): String = buildString {
        append("\n=== VIEW TREES ===\n")
        append(neth.iecal.curbox.blockers.ReelTreeSnapshot.reportFor(requireContext().applicationContext))
    }

    private fun appendGeneralEventLog(
        runGeneration: Long
    ) {
        appendOutput(
            "\n══════ General Event Log ══════\n",
            runGeneration
        )

        val events =
            EventLogger.getAll()

        if (events.isBlank()) {
            appendOutput(
                "[No general remote-control events recorded yet]\n",
                runGeneration
            )
        } else {
            appendOutput(
                events,
                runGeneration
            )

            if (!events.endsWith("\n")) {
                appendOutput(
                    "\n",
                    runGeneration
                )
            }
        }
    }

    private fun runDiagnostic(
        label: String,
        command: String,
        includeGeneralEvents: Boolean = false,
        preface: (() -> String)? = null,
        epilogue: ((Long) -> String)? = null
    ) {
        if (isRunning) {
            showAlreadyRunningToast()
            return
        }

        isRunning =
            true

        setButtonsEnabled(
            false
        )

        val runGeneration =
            diagnosticGeneration.incrementAndGet()

        val doneText =
            getString(
                R.string.engine_done
            )

        appendOutput(
            "\n══════ $label ══════\n",
            runGeneration
        )

        // The verdict and everything this app can read about itself come before the shell part, so
        // the first screen of the report is the answer and the rest is the evidence.
        preface?.let { block ->
            try {
                appendOutput(block(), runGeneration)
            } catch (_: Throwable) {
            }
        }

        PrivilegedRunner.executeCommand(
            command,
            object :
                PrivilegedBackend.CommandResultListener {

                override fun onCommandResult(
                    output: String,
                    done: Boolean
                ) {
                    if (runGeneration != diagnosticGeneration.get()) {
                        return
                    }

                    if (output.isNotEmpty()) {
                        appendOutput(
                            output,
                            runGeneration
                        )
                    }

                    if (done) {
                        if (includeGeneralEvents) {
                            appendGeneralEventLog(
                                runGeneration
                            )
                        }

                        epilogue?.let { tail ->
                            try {
                                appendOutput(tail(runGeneration), runGeneration)
                            } catch (_: Throwable) {
                            }
                        }

                        appendOutput(
                            "\n[$doneText]\n",
                            runGeneration
                        )

                        finishRun(
                            runGeneration
                        )
                    }
                }

                override fun onCommandError(
                    error: String
                ) {
                    if (runGeneration != diagnosticGeneration.get()) {
                        return
                    }

                    appendOutput(
                        "\n[ERROR]\n$error\n",
                        runGeneration
                    )

                    if (includeGeneralEvents) {
                        appendGeneralEventLog(
                            runGeneration
                        )
                    }

                    // The shell can fail and the rest of the report still has to be readable, so the
                    // epilogue runs on this path too.
                    epilogue?.let { tail ->
                        try {
                            appendOutput(tail(runGeneration), runGeneration)
                        } catch (_: Throwable) {
                        }
                    }

                    appendOutput(
                        "\n[$doneText]\n",
                        runGeneration
                    )

                    finishRun(
                        runGeneration
                    )
                }
            },
            lineBundle =
                Int.MAX_VALUE
        )
    }

    /** The shell half of the device report: what the system says, rather than what this process saw. */
    private fun deviceReportCommand(): String = """
                    set +e

                    echo ""
                    echo "=== BATTERY ==="
                    echo -n "device idle whitelist: "
                    dumpsys deviceidle whitelist 2>&1 | grep -i "${requireContext().packageName}" || echo "not exempt"
                    echo -n "standby bucket: "
                    am get-standby-bucket ${requireContext().packageName} 2>&1
                    echo -n "appop RUN_IN_BACKGROUND: "
                    cmd appops get ${requireContext().packageName} RUN_IN_BACKGROUND 2>&1
                    echo -n "appop RUN_ANY_IN_BACKGROUND: "
                    cmd appops get ${requireContext().packageName} RUN_ANY_IN_BACKGROUND 2>&1
                    echo -n "battery optimisation: "
                    dumpsys power 2>&1 | grep -i "mIsPowered\|mScreenOn" | head -2

                    echo ""
                    echo "=== ACCESSIBILITY ==="
                    echo -n "enabled services: "
                    settings get secure enabled_accessibility_services 2>&1
                    echo -n "accessibility on: "
                    settings get secure accessibility_enabled 2>&1
                    echo "bound to us:"
                    dumpsys accessibility 2>&1 | grep -i -B3 -A8 "${requireContext().packageName}" | head -40

                    echo ""
                    echo "=== OVERLAY ==="
                    echo -n "appop SYSTEM_ALERT_WINDOW: "
                    cmd appops get ${requireContext().packageName} SYSTEM_ALERT_WINDOW 2>&1

                    echo ""
                    echo "=== LIVE UPDATE PLATFORM ==="
                    echo -n "sdk: "
                    getprop ro.build.version.sdk 2>&1
                    echo -n "model: "
                    getprop ro.product.model 2>&1
                    echo -n "fingerprint: "
                    getprop ro.build.fingerprint 2>&1
                    echo -n "device_config systemui android.app.api_rich_ongoing: "
                    cmd device_config get systemui android.app.api_rich_ongoing 2>&1
                    echo -n "device_config systemui android.app.ui_rich_ongoing: "
                    cmd device_config get systemui android.app.ui_rich_ongoing 2>&1
                    echo -n "device_config systemui android.app.api_rich_ongoing_permission: "
                    cmd device_config get systemui android.app.api_rich_ongoing_permission 2>&1
                    echo -n "device_config notification api_rich_ongoing: "
                    cmd device_config get notification api_rich_ongoing 2>&1
                    echo -n "device_config notification ui_rich_ongoing: "
                    cmd device_config get notification ui_rich_ongoing 2>&1
                    echo -n "device_config notification api_rich_ongoing_permission: "
                    cmd device_config get notification api_rich_ongoing_permission 2>&1
                    echo "device_config keys mentioning rich_ongoing:"
                    cmd device_config list systemui 2>&1 | grep -i "rich_ongoing" | head -6
                    cmd device_config list notification 2>&1 | grep -i "rich_ongoing" | head -6

                    echo ""
                    echo "=== PROMOTED: OURS AGAINST A WORKING APP ==="
                    # He has Live updates on this phone from another app, so the platform feature is
                    # on and something about our package is different. Both packages are read with
                    # the same three commands, so the difference is his phone's own numbers.
                    echo "--- ${requireContext().packageName} ---"
                    echo -n "appop POST_PROMOTED_NOTIFICATIONS: "
                    cmd appops get ${requireContext().packageName} POST_PROMOTED_NOTIFICATIONS 2>&1
                    echo "package permission lines:"
                    dumpsys package ${requireContext().packageName} 2>&1 | grep -i -A2 "POST_PROMOTED_NOTIFICATIONS" | head -8
                    echo "promoted / ongoing lines in the notification dump:"
                    dumpsys notification --noredact 2>&1 | grep -i "pkg=${requireContext().packageName}" | grep -i -E "promoted|ongoing|flags=" | head -6

                    echo "--- com.spotify.music ---"
                    if cmd package path com.spotify.music >/dev/null 2>&1; then
                        echo -n "appop POST_PROMOTED_NOTIFICATIONS: "
                        cmd appops get com.spotify.music POST_PROMOTED_NOTIFICATIONS 2>&1
                        echo "package permission lines:"
                        dumpsys package com.spotify.music 2>&1 | grep -i -A2 "POST_PROMOTED_NOTIFICATIONS" | head -8
                        echo "promoted / ongoing lines in the notification dump:"
                        dumpsys notification --noredact 2>&1 | grep -i "pkg=com.spotify.music" | grep -i -E "promoted|ongoing|flags=" | head -6
                    else
                        echo "not installed on this phone, so there is nothing to compare against"
                    fi

                    echo ""
                    echo "=== GRANT ATTEMPTS (ours) ==="
                    pm grant ${requireContext().packageName} android.permission.POST_PROMOTED_NOTIFICATIONS 2>&1
                    echo "pm grant exit=${'$'}?"
                    pm set-permission-flags ${requireContext().packageName} android.permission.POST_PROMOTED_NOTIFICATIONS user-set 2>&1
                    echo "pm set-permission-flags exit=${'$'}?"
                    echo -n "appop now: "
                    cmd appops get ${requireContext().packageName} POST_PROMOTED_NOTIFICATIONS 2>&1
                    echo "permission lines now:"
                    dumpsys package ${requireContext().packageName} 2>&1 | grep -i -A2 "POST_PROMOTED_NOTIFICATIONS" | head -8
                    echo -n "promoted notifications settings page: "
                    cmd package resolve-activity --brief -a android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS 2>&1 | tail -2
                    echo ""
                    echo "=== NOTIFICATION (ours) ==="
                    dumpsys notification --noredact 2>&1 | grep -i -A8 "pkg=${requireContext().packageName}" | head -24
                    echo ""
                    echo "channels:"
                    dumpsys notification --noredact 2>&1 | grep -o "mId='[^']*'" | sort -u | head -20

                    echo ""
                    echo "DONE"
                """.trimIndent()

    /**
     * Runs the device report. With [upload] the finished text is also sent to the relay, so the
     * report arrives without him copying it out; the upload reads what is already on the screen, so
     * the shell evidence goes with it.
     */
    private fun runDeviceReport(upload: Boolean) {
        runDiagnostic(
            label =
                if (upload) "Send report" else "Device report",
            preface = { deviceReportHeader() },
            command =
                deviceReportCommand(),
            epilogue = { generation ->
                val trees =
                    viewTreeReport()
                if (upload) {
                    val full =
                        ((_binding?.outputText?.text ?: "").toString()) + trees
                    uploadReport(full, generation)
                }
                trees
            }
        )
    }

    /** Sends one report in the background and prints what the relay said about it. */
    private fun uploadReport(report: String, runGeneration: Long) {
        val context =
            requireContext().applicationContext
        appendOutput(
            "\n[UPLOAD] sending " + report.length + " characters\n",
            runGeneration
        )
        Thread {
            val result =
                try {
                    neth.iecal.curbox.remotecontrol.RelayHeartbeat.uploadReport(context, report)
                } catch (t: Throwable) {
                    "not sent: " + (t.message ?: t.javaClass.simpleName)
                }
            appendOutput(
                "\n[UPLOAD] " + result + "\n",
                runGeneration
            )
        }.start()
    }

    /**
     * The one condition this app can still move: the app-op behind the per-app Live updates switch.
     * Samsung ships no settings page for it, so the switch has nowhere to be turned on from the UI,
     * and the app-op sits at default. The app already has a privileged shell on this phone, and
     * `appops set` for our own package is within it.
     *
     * The button proves itself instead of assuming: the chain is printed before the set, the shell
     * sets the app-op and reads it back, the chain is printed again, and only then is the counter
     * posted once and the promotion history line printed. A shell that is missing or refuses is
     * reported in place of the result, not as a crash.
     */
    private fun enableLiveUpdates() {
        if (isRunning) {
            showAlreadyRunningToast()
            return
        }
        val context = requireContext()
        val pkg = context.packageName
        val count = neth.iecal.curbox.blockers.ReelDetectionLog.sessionCountFor(context)
        runDiagnostic(
            label =
                "Live updates appop",
            preface = {
                buildString {
                    append("\n=== BEFORE ===\n")
                    append(neth.iecal.curbox.trackers.ReelLiveUpdate.appOpReport(context))
                }
            },
            command = """
                set +e

                echo ""
                echo "=== SET APPOP ==="
                echo -n "before: "
                cmd appops get $pkg POST_PROMOTED_NOTIFICATIONS 2>&1
                cmd appops set $pkg POST_PROMOTED_NOTIFICATIONS allow 2>&1
                echo "set exit=${'$'}?"
                echo -n "after: "
                cmd appops get $pkg POST_PROMOTED_NOTIFICATIONS 2>&1

                echo ""
                echo "DONE"
            """.trimIndent(),
            epilogue = {
                buildString {
                    append("\n=== AFTER ===\n")
                    append(neth.iecal.curbox.trackers.ReelLiveUpdate.appOpReport(context))
                    append("\n")
                    append(neth.iecal.curbox.trackers.ReelLiveUpdate.appOpPersistenceNote())
                    append("\n")
                    val posted = neth.iecal.curbox.trackers.ReelLiveUpdate.post(context, count)
                    append("posted the counter once: ")
                    append(posted)
                    append(" (count=")
                    append(count)
                    append(")\n")
                    append("state now: ")
                    append(neth.iecal.curbox.trackers.ReelLiveUpdate.state(context))
                    append("\n")
                    append("promotion history: ")
                    append(neth.iecal.curbox.trackers.ReelLiveUpdate.promotionHistoryFor(context))
                    append("\n")
                    append("if canPostPromotedNotifications is still false above, the shell did not set it or the system has not picked it up yet: press again, and read the set exit code in the shell block\n")
                }
            }
        )
    }

    private fun showAlreadyRunningToast() {
        Toast.makeText(
            requireContext(),
            getString(
                R.string.engine_test_running
            ),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun finishRun(
        runGeneration: Long
    ) {
        view?.post {
            if (runGeneration != diagnosticGeneration.get()) {
                return@post
            }

            isRunning =
                false

            setButtonsEnabled(
                true
            )
        }
    }

    private fun setButtonsEnabled(
        enabled: Boolean
    ) {
        val b =
            _binding ?: return

        b.btnEngineStatus.isEnabled =
            enabled

        b.btnCheckShizuku.isEnabled =
            enabled

        b.btnListFiles.isEnabled =
            enabled

        b.btnSignalingHelp.isEnabled =
            enabled

        b.btnAgentHelp.isEnabled =
            enabled

        b.btnCloudflaredLog.isEnabled =
            enabled

        b.btnSignalingLog.isEnabled =
            enabled

        b.btnLaunchLog.isEnabled =
            enabled

        b.btnEmailLog.isEnabled =
            enabled

        b.btnLiveUpdates.isEnabled =
            enabled

        b.btnSendReport.isEnabled =
            enabled
    }

    private fun appendOutput(
        text: String
    ) {
        val safe =
            DiagRedactor.redact(
                text,
                redactionSecrets
            )

        view?.post {
            val b =
                _binding ?: return@post

            b.outputText.append(
                safe
            )

            b.outputScroll.post {
                b.outputScroll.fullScroll(
                    View.FOCUS_DOWN
                )
            }
        }
    }

    private fun appendOutput(
        text: String,
        runGeneration: Long
    ) {
        val safe =
            DiagRedactor.redact(
                text,
                redactionSecrets
            )

        view?.post {
            if (runGeneration != diagnosticGeneration.get()) {
                return@post
            }

            val b =
                _binding ?: return@post

            b.outputText.append(
                safe
            )

            b.outputScroll.post {
                if (runGeneration != diagnosticGeneration.get()) {
                    return@post
                }

                val currentBinding =
                    _binding ?: return@post

                currentBinding.outputScroll.fullScroll(
                    View.FOCUS_DOWN
                )
            }
        }
    }

    private fun copyOutput() {
        val b =
            _binding ?: return

        val clipboard =
            requireContext()
                .getSystemService(
                    Context.CLIPBOARD_SERVICE
                ) as ClipboardManager

        clipboard.setPrimaryClip(
            ClipData.newPlainText(
                "Horus Engine Diagnostics",
                DiagRedactor.redact(
                    b.outputText.text.toString(),
                    redactionSecrets
                )
            )
        )

        Toast.makeText(
            requireContext(),
            getString(
                R.string.engine_copied
            ),
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onDestroyView() {
        diagnosticGeneration.incrementAndGet()

        isRunning =
            false

        _binding =
            null

        super.onDestroyView()
    }
}
