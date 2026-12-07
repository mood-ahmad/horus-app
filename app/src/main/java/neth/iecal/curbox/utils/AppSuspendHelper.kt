package neth.iecal.curbox.utils

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Log
import neth.iecal.curbox.data.models.FocusBlockMode
import neth.iecal.curbox.utils.privileged.PrivilegedBackend
import neth.iecal.curbox.utils.privileged.PrivilegedRunner

object AppSuspendHelper {

    /**
     * Suspends the apps a focus session wants out of reach, so the launcher greys them out and
     * Android refuses to open them even while the accessibility service is not running.
     *
     * This used to be commented out, so focus mode asked for suspension and nothing happened. It is
     * live again, and it carries three guards, because a wrong suspension is felt on the phone
     * rather than in a log:
     *
     *  - only apps that have a launcher entry are suspended, so no background service, system
     *    provider or framework package can be caught by the "block everything else" mode;
     *  - the packages that make a phone a phone are never suspended, see [protectedPackages];
     *  - what was suspended is written down before the command runs, and the set is restored when
     *    the blocker starts again, so a process death or a privileged backend that goes away in the
     *    middle of a session cannot leave apps suspended with nothing left to release them.
     *
     * The last one is the failure the old comment warned about. Nothing can make `pm suspend` a
     * transaction; the record is what makes it recoverable.
     */
    fun suspendApps(context: Context, packages: List<String>) {
        val protected = protectedPackages(context)
        val launchable = launchablePackages(context)
        val allowed = packages
            .filter { it !in protected }
            .filter { it in launchable }
        executePmCommand(context, allowed, "suspend")
    }

    fun unsuspendApps(context: Context, packages: List<String>) {
        executePmCommand(context, packages, "unsuspend")
    }

    /**
     * Whether Android itself now considers the package suspended.
     *
     * `pm suspend` answers with the state it claims to have reached, and a state of false is a
     * failed suspension however the command exited. This reads the same flag the launcher reads, so
     * a suspension the phone did not take is caught here instead of being remembered as done.
     */
    fun isPackageSuspended(context: Context, packageName: String): Boolean {
        return try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            (info.flags and ApplicationInfo.FLAG_SUSPENDED) != 0
        } catch (e: PackageManager.NameNotFoundException) {
            // Not installed any more. It cannot be suspended, and it needs no release either.
            true
        }
    }

    /** Packages this app has suspended and not yet released, as written before the command ran. */
    fun suspendedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_SUSPENDED, emptySet())?.toSet() ?: emptySet()

    fun unsuspendAllApps(context: Context) {
        if (!isPrivilegedAccessAvailable()) {
            return
        }

        Thread {
            try {
                val allPackages = getInstalledPackagesSafe(context)
                executePmCommand(
                    context = context,
                    packages = allPackages,
                    commandType = "unsuspend"
                )
            } catch (e: Exception) {
                Log.e(
                    "AppSuspendHelper",
                    "Failed to unsuspend all apps",
                    e
                )
            }
        }.start()
    }

    fun getPackagesToSuspend(
        context: Context,
        blockMode: FocusBlockMode,
        groupPackages: Set<String>,
        essentialPackages: Set<String>
    ): List<String> {
        val launchable = launchablePackages(context)
        val protected = protectedPackages(context)
        return if (
            blockMode == FocusBlockMode.BLOCK_SELECTED
        ) {
            groupPackages.filter { it in launchable && it !in protected }
        } else {
            val allPackages =
                getInstalledPackagesSafe(context)

            allPackages.filter {
                it in launchable &&
                    it !in protected &&
                    it !in groupPackages &&
                    it !in essentialPackages
            }
        }
    }

    /**
     * The apps that have a launcher entry: what a user would call "an app".
     *
     * "Block everything except these" is computed from the installed packages, which includes
     * services, providers and framework packages with no icon and no screen. Suspending those is how
     * a phone stops working, so only launchable packages are ever suspended.
     */
    fun launchablePackages(context: Context): Set<String> = try {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        context.packageManager
            .queryIntentActivities(intent, PackageManager.GET_META_DATA)
            .map { it.activityInfo.packageName }
            .toSet()
    } catch (e: Exception) {
        Log.w("AppSuspendHelper", "Could not list launchable packages", e)
        emptySet()
    }

    /**
     * Packages that are never suspended, whatever a focus group asks for: this app, the system UI,
     * Settings and the permission screens, and the apps that are the phone itself, the dialer and
     * the default messaging app.
     *
     * An empty set from [launchablePackages] makes suspension a no-op rather than a wildcard, which
     * is the failure direction to want.
     */
    fun protectedPackages(context: Context): Set<String> {
        val out = mutableSetOf(
            context.packageName,
            "com.android.systemui",
            "com.android.settings",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller"
        )
        defaultPackage(context, Intent(Intent.ACTION_DIAL).apply { data = android.net.Uri.parse("tel:") })
            ?.let { out.add(it) }
        try {
            Telephony.Sms.getDefaultSmsPackage(context)?.let { out.add(it) }
        } catch (e: Exception) {
            Log.w("AppSuspendHelper", "Could not read the default messaging app", e)
        }
        defaultPackage(context, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
            ?.let { out.add(it) }
        return out
    }

    private fun defaultPackage(context: Context, intent: Intent): String? = try {
        @Suppress("DEPRECATION")
        context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
    } catch (e: Exception) {
        null
    }

    private fun getInstalledPackagesSafe(
        context: Context
    ): List<String> {
        return try {
            context.packageManager
                .getInstalledPackages(0)
                .map { it.packageName }
        } catch (e: Exception) {
            Log.w(
                "AppSuspendHelper",
                "getInstalledPackages failed, " +
                    "falling back to queryIntentActivities",
                e
            )

            val intent =
                Intent(Intent.ACTION_MAIN).apply {
                    addCategory(
                        Intent.CATEGORY_LAUNCHER
                    )
                }

            context.packageManager
                .queryIntentActivities(
                    intent,
                    0
                )
                .map {
                    it.activityInfo.packageName
                }
                .distinct()
        }
    }

    private fun executePmCommand(
        context: Context,
        packages: List<String>,
        commandType: String
    ) {
        if (
            !isPrivilegedAccessAvailable() ||
            packages.isEmpty()
        ) {
            return
        }

        recordSuspended(context, packages, suspend = commandType == "suspend")

        Thread {
            packages
                .chunked(40)
                .forEach { chunk ->

                    val command =
                        "pm $commandType " +
                            chunk.joinToString(" ")

                    PrivilegedRunner.executeCommand(
                        command = command,
                        listener = object :
                            PrivilegedBackend.CommandResultListener {

                            override fun onCommandError(
                                error: String
                            ) {
                                Log.e(
                                    "AppSuspendHelper",
                                    "pm $commandType failed: $error"
                                )
                            }
                        }
                    )
                }
        }.start()
    }

    /**
     * Returns true when any privileged command backend is ready.
     *
     * This means Direct ADB is paired, connected and verified.
     */
    fun isPrivilegedAccessAvailable(): Boolean {
        return PrivilegedRunner.isAvailable()
    }

    /**
     * Kept temporarily for compatibility with existing callers while
     * the project migrates from Shizuku-specific checks to the unified
     * privileged-access layer.
     */

    private const val PREFS = "app_suspend"
    private const val KEY_SUSPENDED = "suspended"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Writes down what is about to be suspended before the command runs, so a process that dies
     * before the unsuspend can still find out what it owes the phone. Written for an unsuspend too,
     * so the record shrinks as apps come back.
     */
    private fun recordSuspended(context: Context, packages: List<String>, suspend: Boolean) {
        try {
            val stored = suspendedPackages(context).toMutableSet()
            if (suspend) stored.addAll(packages) else stored.removeAll(packages.toSet())
            prefs(context).edit().putStringSet(KEY_SUSPENDED, stored).apply()
        } catch (e: Exception) {
            Log.w("AppSuspendHelper", "Could not record the suspended packages", e)
        }
    }
}
