package neth.iecal.curbox.data.models

data class ReelCounterOverlayConfig(
    val textSize: Float = 56f,
    val textColor: Int = 0xFFFFFF,
    val textOpacity: Int = 80,
    val bgColor: Int = 0x000000,
    val bgOpacity: Int = 0,
    val checkpointsEnabled: Boolean = false,
    val checkpointInterval: Int = 10,
    val positionX: Float = 0.5f,
    val positionY: Float = 0.1f,
    /**
     * Draw the counter on the line under the status bar instead of at the stored position.
     *
     * null is what an install from before this field had, so it means "decide from the position":
     * a person who never moved the counter gets the new placement, and a saved position he set
     * himself is kept. Dragging the counter writes false, so the spot he dropped it at always wins.
     */
    val statusBarPlacement: Boolean? = null
) {
    fun useStatusBarPlacement(): Boolean = when (statusBarPlacement) {
        true -> true
        false -> false
        null -> kotlin.math.abs(positionX - 0.5f) < 0.001f && kotlin.math.abs(positionY - 0.1f) < 0.001f
    }

    fun shouldShowAtCount(reelCount: Int): Boolean {
        if (!checkpointsEnabled) return true
        val interval = checkpointInterval.coerceIn(2, 100)
        return reelCount > 0 && reelCount % interval == 0
    }
}
