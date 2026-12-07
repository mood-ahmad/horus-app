package neth.iecal.curbox.remotecontrol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Asks the relay to carry a protection-removal request to the owner.
 *
 * The release build ships no mail credentials, so email cannot carry this. The relay already
 * authenticates this device with the compiled device key for the heartbeat, and this uses the same
 * key and the same host. Nothing but the two identifiers leaves the phone.
 */
object RemovalRequestRelay {

    const val PATH = "/api/device/removal-request"

    fun isConfigured(): Boolean = RelayNotifier.isConfigured()

    suspend fun send(deviceId: String, requestId: String): RelayNotifier.Result =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("deviceId", deviceId)
                .put("requestId", requestId)
            RelayNotifier.post(PATH, body)
        }
}
