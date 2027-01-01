package app.xrayt

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import libXray.LibXray
import org.json.JSONArray
import org.json.JSONObject

data class ProfilePing(
    val delayMs: Long?,
    val timedOut: Boolean = false,
    val error: String? = null
)

object XrayPinger {
    private const val TIMEOUT_SECONDS = 5
    private const val TEST_URL = "https://www.gstatic.com/generate_204"

    internal fun buildPingConfig(raw: String): String {
        check(hasConnectionData(raw)) { "No connection data in profile" }
        val config = JSONObject(raw)
        val outbounds = config.optJSONArray("outbounds")?.takeIf { it.length() > 0 }
            ?: JSONArray().put(config.getJSONObject("outbound"))
        return JSONObject().put("outbounds", ConfigBuilder.proxyFirst(outbounds)).toString()
    }

    // libXray serializes pingBatch calls and only returns complete batches.
    // Request one profile at a time so the UI gets each result immediately.
    internal suspend fun ping(
        configs: List<String>,
        onResult: (Int, ProfilePing) -> Unit
    ) {
        configs.forEachIndexed { index, raw ->
            val result = withContext(Dispatchers.IO) {
                try {
                    pingOne(raw)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ProfilePing(delayMs = null)
                }
            }
            onResult(index, result)
        }
    }

    private fun pingOne(raw: String): ProfilePing {
        val config = runCatching { buildPingConfig(raw) }
            .getOrElse { return ProfilePing(delayMs = null, error = "Invalid") }
        val payload = JSONObject()
            .put("configs", JSONArray().put(JSONObject().put("xrayJson", config)))
            .put("timeout", TIMEOUT_SECONDS)
            .put("url", TEST_URL)
        val request = JSONObject()
            .put("apiVersion", LibXray.LibXrayAPIVersion)
            .put("method", "pingBatch")
            .put("payload", payload)
        val response = JSONObject(LibXray.invoke(request.toString()))
        if (!response.optBoolean("success")) return ProfilePing(delayMs = null)
        val result = response.getJSONObject("data").getJSONArray("results").getJSONObject(0)
        val delay = result.optLong("delay", -1L)
        return if (result.optBoolean("success") && delay >= 0L) {
            ProfilePing(delayMs = delay)
        } else {
            ProfilePing(delayMs = null, timedOut = delay == 11000L)
        }
    }
}
