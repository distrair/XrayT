package app.xrayt

import kotlin.test.*
import kotlinx.coroutines.runBlocking

class BridgeTest {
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
