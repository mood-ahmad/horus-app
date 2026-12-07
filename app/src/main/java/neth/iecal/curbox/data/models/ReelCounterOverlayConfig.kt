package neth.iecal.curbox.data.models

data class ReelCounterOverlayConfig(
    val textSize: Float = 64f,
    val textColor: Int = 0xFFFFFF,
    val textOpacity: Int = 100,
    val bgColor: Int = 0x000000,
    val bgOpacity: Int = 0,
    val checkpointsEnabled: Boolean = false,
    val checkpointInterval: Int = 10,
    val positionX: Float = 0.5f,
    // Top centre, under the status bar: the counter is the app's Now Bar, and that is its place
    // until he drags it somewhere else. A saved position always wins over this default.
    val positionY: Float = 0.06f
) {
    fun shouldShowAtCount(reelCount: Int): Boolean {
        if (!checkpointsEnabled) return true
        val interval = checkpointInterval.coerceIn(2, 100)
        return reelCount > 0 && reelCount % interval == 0
    }
}
