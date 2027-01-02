package app.xrayt

import org.json.JSONObject
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class BridgeTest {
    @Test fun shareUsesRemarksAndSkipsUtilityOutbounds() {
        val profile = JSONObject(Fetcher.parse("trojan://pass@example.com:443#proxy").single())
        val name = "Paris #1 & 東京"
        profile.put("remarks", name)
        profile.getJSONArray("outbounds").put(JSONObject().put("protocol", "freedom"))
        val uri = assertNotNull(Fetcher.convertXrayJsonToShareLink(profile.toString()))
        assertEquals(name, profileTitle(Fetcher.parse(uri).single()))
    }

    @Test fun balancersHaveNoShareUri() {
        val profile = JSONObject(Fetcher.parse("trojan://pass@example.com:443#proxy").single())
        profile.put("routing", JSONObject("""{"balancers":[{"tag":"pool","selector":["proxy"]}]}"""))
        assertNull(Fetcher.convertXrayJsonToShareLink(profile.toString()))
        profile.remove("routing")
        val outbounds = profile.getJSONArray("outbounds")
        outbounds.put(JSONObject(outbounds.getJSONObject(0).toString()).put("tag", "second"))
        assertNull(Fetcher.convertXrayJsonToShareLink(profile.toString()))
    }

    @Test fun shareLink() {
        val link = "vless://11111111-1111-4111-8111-111111111111@example.com:443?security=tls#Paris"
        val profile = Fetcher.parse(link).single()
        assertTrue(hasConnectionData(profile))
        assertTrue(Fetcher.convertXrayJsonToShareLink(profile)!!.startsWith("vless://"))
    }
}

class PingTest {
    @Test fun loopbackFailure() = runBlocking {
        val raw = """{"outbounds":[{"protocol":"socks","settings":{"address":"127.0.0.1","port":1}}]}"""
        val results = mutableMapOf<Int, ProfilePing>()
        XrayPinger.ping(listOf(raw, "invalid")) { index, ping -> results[index] = ping }
        assertEquals(2, results.size)
        assertNull(results.getValue(0).delayMs)
        assertEquals("Invalid", results.getValue(1).error)
    }

    @Test fun reportsResultsBeforeReadingTheNextProfile() = runBlocking {
        val reported = mutableListOf<Int>()
        val configs = object : AbstractList<String>() {
            override val size = 3
            override fun get(index: Int): String {
                assertEquals(index, reported.size)
                return "invalid"
            }
        }
        XrayPinger.ping(configs) { index, result ->
            assertEquals("Invalid", result.error)
            reported += index
        }
        assertEquals(listOf(0, 1, 2), reported)
    }
}
