package neth.iecal.curbox.data.models

/**
 * [messages] is the user's own text. Blank means "use the built-in rotating presets"
 * (string array `mindful_message_presets`, one set per locale). The text that older versions saved as
 * the default is treated as not written by the user, so those installs get the rotation too. Any other
 * saved text is the user's own and always wins.
 *
 * [selectedApps] is the user's explicit choice only when [selectedAppsChosen] is true or the list is
 * not empty. Otherwise every supported app that is installed is targeted, see [effectiveSelectedApps].
 *
 * Every field needs a default and none may be renamed: this is stored as Gson JSON.
 */
data class MindfulMessageConfig(
    val isActive: Boolean = false,
    val selectedApps: List<String> = emptyList(),
    val selectedAppsChosen: Boolean = false,
    val messages: String = "",
    val textSize: Float = 17f,
    val textColor: Int = 0xFFFFFF,
    val textOpacity: Int = 100,
    val bgColor: Int = 0x000000,
    val bgOpacity: Int = 37,
    val positionX: Float = 0.5f,
    val positionY: Float = 0.2f
) {
    /** True when no message of the user's own is saved. */
    fun usesPresets(): Boolean =
        messages.isBlank() || messages.trim() == LEGACY_DEFAULT_MESSAGE.trim()

    /** The apps to target: the user's choice if they made one, otherwise [installedSupported]. */
    fun effectiveSelectedApps(installedSupported: () -> List<String>): List<String> =
        if (selectedAppsChosen || selectedApps.isNotEmpty()) selectedApps else installedSupported()

    companion object {
        /** The text older versions stored as the default. Only used to recognise it. */
        const val LEGACY_DEFAULT_MESSAGE =
            "Is this really important? \n App Usage: {app_usage_today} \n Screen Time: {screentime_today} \n Session: {live_session_duration}"
    }
}
