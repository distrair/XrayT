package app.xrayt

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DataTest {

    @Test
    fun subscriptionRoundTripSerialization() {
        val sub = Subscription(
            id = "test-id-123",
            name = "My Server",
            url = "https://example.com/sub",
            hwid = "my-hwid-abc",
            userAgent = "CustomUA/1.0",
            extraHeaders = "Authorization: Bearer token123",
            configs = listOf("""{"remarks":"Server 1"}""", """{"remarks":"Server 2"}"""),
            updatedAt = 1700000000000L
        )

        val json = sub.toJson()
        val restored = Subscription.fromJson(json)

        assertNotNull(restored)
        assertEquals("test-id-123", restored!!.id)
        assertEquals("My Server", restored.name)
        assertEquals("https://example.com/sub", restored.url)
        assertEquals("my-hwid-abc", restored.hwid)
        assertEquals("CustomUA/1.0", restored.userAgent)
        assertEquals("Authorization: Bearer token123", restored.extraHeaders)
        assertEquals(2, restored.configs.size)
        assertEquals(1700000000000L, restored.updatedAt)
    }

    @Test
    fun subscriptionFromJsonRecoversFromCorruptedData() {
        val corrupted = JSONObject().apply {
            put("id", "")
            put("configs", JSONArray().apply {
                put("valid-config")
                put("") // empty config
            })
        }

        val restored = Subscription.fromJson(corrupted)
        assertNotNull(restored)
        assertTrue(restored!!.id.isNotBlank()) // Auto-generates a UUID
        assertEquals(1, restored.configs.size)
        assertEquals("valid-config", restored.configs[0])
    }

    @Test
    fun configNameExtractsRemarksOrDefault() {
        assertEquals("Server Alpha", configName("""{"remarks":"Server Alpha"}"""))
        assertEquals("Config", configName("""{"remarks":""}"""))
        assertEquals("Config", configName("not valid json"))
    }

    @Test
    fun hasConnectionDataDetectsValidAndInvalidProfiles() {
        assertTrue(hasConnectionData("""{"outbounds":[{"protocol":"vless"}]}"""))
        assertTrue(hasConnectionData("""{"outbounds":[{"protocol":"vmess"}]}"""))
        assertTrue(hasConnectionData("""{"outbound":{"protocol":"shadowsocks"}}"""))
        assertFalse(hasConnectionData("""{"remarks":"Only Remarks"}"""))
        assertFalse(hasConnectionData("""{"remarks":"Empty Outbounds","outbounds":[]}"""))
        assertFalse(hasConnectionData("""{"outbounds":[{"protocol":"freedom"}]}"""))
        assertFalse(hasConnectionData("""{"outbounds":[{"protocol":"blackhole"}]}"""))
        assertFalse(hasConnectionData("""{"outbounds":[{}]}"""))
        assertFalse(hasConnectionData("not json"))
        assertFalse(hasConnectionData(""))
    }

    @Test
    fun profileTitleExtractsRemarksOrRawString() {
        assertEquals("Server Alpha", profileTitle("""{"remarks":"Server Alpha"}"""))
        assertEquals("Tag Alpha", profileTitle("""{"tag":"Tag Alpha"}"""))
        assertEquals("--- Separator ---", profileTitle("--- Separator ---"))
        assertEquals("Config", profileTitle("""{"remarks":""}"""))
        assertEquals("Config", profileTitle("{invalid}"))
    }

    @Test
    fun profileProtocolLabelFormatsSingleAndBalancerProfiles() {
        assertEquals("VLESS", profileProtocolLabel("""{"outbounds":[{"protocol":"vless"}]}"""))
        assertEquals("VMess", profileProtocolLabel("""{"outbounds":[{"protocol":"vmess"},{"protocol":"freedom"}]}"""))
        assertEquals("Trojan", profileProtocolLabel("""{"outbound":{"protocol":"trojan"}}"""))
        assertEquals(
            "Balancer · 3 servers",
            profileProtocolLabel("""{"outbounds":[{"protocol":"vless"},{"protocol":"vmess"},{"protocol":"trojan"},{"protocol":"freedom"}]}""")
        )
        assertNull(profileProtocolLabel("""{"outbounds":[{"protocol":"freedom"}]}"""))
        assertNull(profileProtocolLabel("not json"))
    }

    @Test
    fun addLocalProfilesCreatesAndAppendsToSingularSubscription() {
        val remote = Subscription(id = "remote-1", name = "Sub 1", url = "https://example.com/sub")
        val first = addLocalProfiles(listOf(remote), listOf("""{"remarks":"URI 1"}"""), now = 100L)

        assertEquals(2, first.size)
        assertEquals(LOCAL_PROFILES_SUB_ID, first[1].id)
        assertEquals(LOCAL_PROFILES_SUB_NAME, first[1].name)
        assertEquals("", first[1].url)
        assertEquals(listOf("""{"remarks":"URI 1"}"""), first[1].configs)
        assertEquals(100L, first[1].updatedAt)

        val second = addLocalProfiles(first, listOf("""{"remarks":"JSON 1"}""", """{"remarks":"JSON 2"}"""), now = 200L)
        assertEquals(2, second.size)
        assertEquals(3, second[1].configs.size)
        assertEquals(200L, second[1].updatedAt)
    }

    @Test
    fun moveSubscriptionReordersAndIgnoresInvalidIndices() {
        val subs = listOf(
            Subscription(id = "a", name = "A"),
            Subscription(id = "b", name = "B"),
            Subscription(id = "c", name = "C")
        )
        assertEquals(listOf("b", "a", "c"), moveSubscription(subs, 0, 1).map { it.id })
        assertEquals(listOf("c", "a", "b"), moveSubscription(subs, 2, 0).map { it.id })
        assertEquals(subs, moveSubscription(subs, 1, 1))
        assertEquals(subs, moveSubscription(subs, -1, 1))
        assertEquals(subs, moveSubscription(subs, 0, 5))
    }
}
