package neth.iecal.curbox.data.models

data class MindfulMessageConfig(
    val isActive: Boolean = true,
    val selectedApps: List<String> = emptyList(),
    /**
     * The user's own text. Empty means "use the built in messages", which is the shipped default:
     * a saved text always wins over the built in set.
     */
    val messages: String = "",
    val textSize: Float = 14f,
    val textColor: Int = 0xFFFFFF,
    val textOpacity: Int = 100,
    val bgColor: Int = 0x000000,
    val bgOpacity: Int = 37,
    val positionX: Float = 0.5f,
    val positionY: Float = 0.05f
)
