package app.xrayt

import kotlin.test.*

class BridgeTest {
    @Test fun shareLink() {
        val link = "vless://11111111-1111-4111-8111-111111111111@example.com:443?security=tls#Paris"
        val profile = Fetcher.parse(link).single()
        assertTrue(hasConnectionData(profile))
        assertTrue(Fetcher.convertXrayJsonToShareLink(profile)!!.startsWith("vless://"))
    }
}

class PingTest {
    @Test fun loopbackFailure() {
        val raw = """{"outbounds":[{"protocol":"socks","settings":{"address":"127.0.0.1","port":1}}]}"""
        val ping = XrayPinger.ping(listOf(raw)).single()
        assertNull(ping.delayMs)
    }
}
