package app.xrayt

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// Only display metadata crosses the service boundary on status updates.
internal data class ConnectionProfile(val name: String, val subscriptionId: String?)

internal fun connectionHeader(
    active: ConnectionProfile?,
    selected: Subscription?,
    index: Int,
    emptyTitle: String
): ConnectionProfile {
    if (active != null) return active
    val raw = selected?.configs?.getOrNull(index)?.takeIf(::hasConnectionData)
    return ConnectionProfile(raw?.let(::profileTitle) ?: emptyTitle, selected?.id)
}

enum class AppMode { PROXY_SELECTED, BYPASS_SELECTED }

data class Subscription(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val url: String = "",
    val hwid: String = "",            // sent as "x-hwid" header
    val userAgent: String = "",       // custom User-Agent
    val extraHeaders: String = "",    // "Name: value" per line (the "specific request" part)
    val configs: List<String> = emptyList(),
    val updatedAt: Long = 0
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("url", url)
        .put("hwid", hwid).put("ua", userAgent).put("hdr", extraHeaders)
        .put("configs", JSONArray(configs)).put("t", updatedAt)

    companion object {
        fun fromJson(o: JSONObject): Subscription? {
            return try {
                val id = o.optString("id").ifBlank { UUID.randomUUID().toString() }
                val a = o.optJSONArray("configs") ?: JSONArray()
                val configs = (0 until a.length()).mapNotNull { idx ->
                    a.optString(idx)?.takeIf { it.isNotBlank() }
                }
                Subscription(
                    id = id,
                    name = o.optString("name"),
                    url = o.optString("url"),
                    hwid = o.optString("hwid"),
                    userAgent = o.optString("ua"),
                    extraHeaders = o.optString("hdr"),
                    configs = configs,
                    updatedAt = o.optLong("t", 0L)
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

const val LOCAL_PROFILES_SUB_ID = "local-profiles"
const val LOCAL_PROFILES_SUB_NAME = "Local Profiles"

fun isLocalProfilesSub(sub: Subscription): Boolean =
    sub.id == LOCAL_PROFILES_SUB_ID || (sub.url.isBlank() && sub.name == LOCAL_PROFILES_SUB_NAME)

fun addLocalProfiles(
    subs: List<Subscription>,
    newConfigs: List<String>,
    now: Long = System.currentTimeMillis()
): List<Subscription> {
    if (newConfigs.isEmpty()) return subs
    val idx = subs.indexOfFirst(::isLocalProfilesSub)
    return if (idx >= 0) {
        subs.mapIndexed { i, sub ->
            if (i == idx) sub.copy(configs = sub.configs + newConfigs, updatedAt = now) else sub
        }
    } else {
        subs + Subscription(
            id = LOCAL_PROFILES_SUB_ID,
            name = LOCAL_PROFILES_SUB_NAME,
            configs = newConfigs,
            updatedAt = now
        )
    }
}

fun removeProfile(subs: List<Subscription>, subId: String, index: Int): List<Subscription> {
    val sub = subs.firstOrNull { it.id == subId } ?: return subs
    if (index !in sub.configs.indices) return subs
    val updatedConfigs = sub.configs.filterIndexed { i, _ -> i != index }
    return if (updatedConfigs.isEmpty() && isLocalProfilesSub(sub)) {
        subs.filter { it.id != subId }
    } else {
        subs.map { if (it.id == subId) it.copy(configs = updatedConfigs) else it }
    }
}

fun reconcileActiveSelection(
    oldSubs: List<Subscription>,
    newSubs: List<Subscription>,
    activeSub: String?,
    activeIdx: Int
): Pair<String?, Int> {
    if (activeSub == null) return null to 0
    val newSub = newSubs.firstOrNull { it.id == activeSub } ?: return null to 0
    val oldConfig = oldSubs.firstOrNull { it.id == activeSub }?.configs?.getOrNull(activeIdx)
        ?: return null to 0
    if (newSub.configs.getOrNull(activeIdx) == oldConfig) return activeSub to activeIdx
    val movedIdx = newSub.configs.indexOf(oldConfig)
    return if (movedIdx >= 0) activeSub to movedIdx else null to 0
}

fun moveSubscription(subs: List<Subscription>, fromIndex: Int, toIndex: Int): List<Subscription> {
    if (fromIndex == toIndex || fromIndex !in subs.indices || toIndex !in subs.indices) return subs
    val mutable = subs.toMutableList()
    val item = mutable.removeAt(fromIndex)
    mutable.add(toIndex, item)
    return mutable
}

fun configName(raw: String): String =
    try { JSONObject(raw).optString("remarks").ifBlank { "Config" } } catch (e: Exception) { "Config" }

internal enum class ProfileKind { PROXY, NOTICE, UNSUPPORTED }

internal fun profileKind(raw: String): ProfileKind {
    val proxies = proxyOutbounds(raw)
    if (proxies.isEmpty()) return ProfileKind.UNSUPPORTED
    return if (proxies.all { it.targetsLocalhost() }) ProfileKind.NOTICE else ProfileKind.PROXY
}

fun hasConnectionData(raw: String): Boolean = profileKind(raw) == ProfileKind.PROXY

internal fun JSONObject.targetsLocalhost(): Boolean {
    val settings = optJSONObject("settings") ?: return false
    val servers = settings.optJSONArray("vnext") ?: settings.optJSONArray("servers")
        ?: return settings.isLocalAddress()
    return servers.length() > 0 && (0 until servers.length()).all {
        servers.optJSONObject(it)?.isLocalAddress() == true
    }
}

private fun JSONObject.isLocalAddress(): Boolean =
    when (optString("address").trim().lowercase()) {
        "localhost", "localhost.", "127.0.0.1", "::1", "[::1]" -> true
        else -> false
    }

private val nonProxyProtocols = setOf("freedom", "blackhole", "dns")

internal fun JSONObject.isProxyOutbound(): Boolean {
    val protocol = optString("protocol").trim().lowercase()
    return protocol.isNotEmpty() && protocol !in nonProxyProtocols
}

private fun formatProtocolName(protocol: String): String = when (protocol.lowercase()) {
    "vless" -> "VLESS"
    "vmess" -> "VMess"
    "trojan" -> "Trojan"
    "shadowsocks" -> "Shadowsocks"
    "socks" -> "SOCKS"
    "http" -> "HTTP"
    "wireguard" -> "WireGuard"
    "hysteria" -> "Hysteria"
    "hysteria2" -> "Hysteria2"
    else -> protocol.uppercase()
}

private fun formatTransportName(network: String): String = when (network.lowercase()) {
    "tcp" -> "TCP"
    "raw" -> "RAW"
    "ws" -> "WS"
    "grpc" -> "gRPC"
    "xhttp" -> "XHTTP"
    "splithttp" -> "SplitHTTP"
    "httpupgrade" -> "HTTPUpgrade"
    "h2", "http" -> "H2"
    "kcp" -> "mKCP"
    "quic" -> "QUIC"
    else -> network.uppercase()
}

private fun formatSecurityName(security: String): String = when (security.lowercase()) {
    "tls" -> "TLS"
    "reality" -> "Reality"
    "none" -> "None"
    else -> security.uppercase()
}

internal fun proxyOutbounds(json: JSONObject): List<JSONObject> {
    val outbounds = json.optJSONArray("outbounds")
    return if (outbounds != null && outbounds.length() > 0) {
        (0 until outbounds.length()).mapNotNull { i ->
            outbounds.optJSONObject(i)?.takeIf { it.isProxyOutbound() }
        }
    } else {
        listOfNotNull(json.optJSONObject("outbound")?.takeIf { it.isProxyOutbound() })
    }
}

private fun proxyOutbounds(raw: String) = runCatching {
    proxyOutbounds(JSONObject(raw))
}.getOrDefault(emptyList())

fun profileProtocolLabel(raw: String): String? {
    val proxyOutbounds = proxyOutbounds(raw)
    return when {
        proxyOutbounds.size > 1 -> "Balancer · ${proxyOutbounds.size} servers"
        proxyOutbounds.size == 1 -> {
            val outbound = proxyOutbounds[0]
            val protocol = outbound.optString("protocol").trim().lowercase()
            if (protocol == "vless") {
                val stream = outbound.optJSONObject("streamSettings")
                val network = stream?.optString("network")?.trim()?.takeIf { it.isNotEmpty() }
                val security = stream?.optString("security")?.trim()?.takeIf { it.isNotEmpty() }
                listOfNotNull(
                    "VLESS",
                    network?.let(::formatTransportName),
                    security?.let(::formatSecurityName)
                ).joinToString(" · ")
            } else {
                formatProtocolName(protocol)
            }
        }
        else -> null
    }
}

fun profileEndpointLabel(raw: String): String? {
    val outbound = proxyOutbounds(raw).singleOrNull() ?: return null
    val settings = outbound.optJSONObject("settings") ?: return null
    val target = settings.optJSONArray("vnext")?.optJSONObject(0)
        ?: settings.optJSONArray("servers")?.optJSONObject(0)
        ?: settings
    val address = target.optString("address").trim()
    val port = target.optInt("port", 0)
    return when {
        address.isNotEmpty() && port > 0 -> "$address:$port"
        address.isNotEmpty() -> address
        else -> null
    }
}

fun formatProfileJson(raw: String): String =
    runCatching { JSONObject(raw).toString(2) }.getOrDefault(raw)

fun profileTitle(raw: String): String =
    try {
        val obj = JSONObject(raw)
        obj.optString("remarks")
            .ifBlank { obj.optString("tag") }
            .ifBlank { "Config" }
    } catch (_: Exception) {
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty() && !trimmed.startsWith("{") && !trimmed.startsWith("[")) {
            trimmed
        } else {
            "Config"
        }
    }
