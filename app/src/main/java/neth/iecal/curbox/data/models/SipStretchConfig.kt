package neth.iecal.curbox.data.models

/**
 * Sip and stretch: after this long in the chosen apps, the phone takes a break.
 *
 * Ported from curbox-app/curbox-android (GPL-3.0). Off unless the user turns it on, and the whole
 * config has a default so a settings file written by an older build still reads back correctly.
 */
data class SipStretchConfig(
    val isActive: Boolean = false,
    val selectedApps: List<String> = emptyList(),
    val usageLimitMinutes: Int = 30,
    val breakMinutes: Int = 5
) {
    companion object {
        const val MIN_USAGE_LIMIT_MINUTES = 5
        const val MAX_USAGE_LIMIT_MINUTES = 120
        const val MIN_BREAK_MINUTES = 1
        const val MAX_BREAK_MINUTES = 30
    }
}
