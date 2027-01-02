package app.xrayt

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DataTest {
    @Test
    fun onlyLocalProxyDestinationsBecomeNotices() {
        val local = """{"protocol":"vless","settings":{"vnext":[{"address":"LOCALHOST"}]}}"""
        val remote = """{"protocol":"trojan","settings":{"servers":[{"address":"localhost.example"}]}}"""
        assertEquals(ProfileKind.NOTICE, profileKind("""{"outbounds":[$local,{"protocol":"blackhole"}]}"""))
        assertFalse(hasConnectionData("""{"outbound":{"protocol":"socks","settings":{"address":"::1"}}}"""))
        assertTrue(hasConnectionData("""{"outbounds":[$local,$remote]}"""))
        assertTrue(hasConnectionData("""{"inbounds":[{"listen":"127.0.0.1"}],"outbounds":[$remote]}"""))
    }


    @Test
    fun headerFollowsTheTunnelUntilDisconnect() {
        val active = ConnectionProfile("Paris", "europe")
        val selected = Subscription(id = "asia", configs = listOf(
            """{"remarks":"Tokyo","outbounds":[{"protocol":"vless"}]}"""
        ))
        assertEquals(active, connectionHeader(active, selected, 0, "Empty"))
        assertEquals(active, connectionHeader(active, null, 0, "Empty"))
        assertEquals(ConnectionProfile("Tokyo", "asia"), connectionHeader(null, selected, 0, "Empty"))
        assertEquals(ConnectionProfile("Empty", null), connectionHeader(null, null, 0, "Empty"))
    }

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
    fun proxyAfterUtilityOutboundsIsVisibleAndUsedForPingAndTun() {
        val raw = """{"remarks":"Group","outbounds":[
            {"protocol":"blackhole","tag":"block"},{"protocol":"freedom","tag":"direct"},
            {"protocol":"vless","tag":"a"},{"protocol":"vmess","tag":"b"}],
            "routing":{"rules":[{"outboundTag":"direct","port":"80"}]}}"""
        assertTrue(hasConnectionData(raw))
        assertEquals("Balancer · 2 servers", profileProtocolLabel(raw))
        val built = JSONObject(ConfigBuilder.build(raw))
        val ping = JSONObject(XrayPinger.buildPingConfig(raw))
        for (cfg in listOf(built, ping)) {
            val out = cfg.getJSONArray("outbounds")
            assertEquals(listOf("a", "block", "direct", "b"),
                (0 until out.length()).map { out.getJSONObject(it).getString("tag") })
        }
        assertEquals("direct", built.getJSONObject("routing").getJSONArray("rules").getJSONObject(0).getString("outboundTag"))
        assertFalse(hasConnectionData("""{"outbounds":[{"protocol":"dns"},{"protocol":"freedom"}]}"""))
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
        assertEquals(
            "VLESS · TCP · Reality",
            profileProtocolLabel("""{"outbounds":[{"protocol":"vless","streamSettings":{"network":"tcp","security":"reality"}}]}""")
        )
        assertEquals(
            "VLESS · WS · TLS",
            profileProtocolLabel("""{"outbounds":[{"protocol":"vless","streamSettings":{"network":"ws","security":"tls"}}]}""")
        )
        assertEquals(
            "VLESS · XHTTP · None",
            profileProtocolLabel("""{"outbounds":[{"protocol":"vless","streamSettings":{"network":"xhttp","security":"none"}}]}""")
        )
        assertEquals(
            "VLESS · gRPC",
            profileProtocolLabel("""{"outbounds":[{"protocol":"vless","streamSettings":{"network":"grpc"}}]}""")
        )
        assertEquals("VMess", profileProtocolLabel("""{"outbounds":[{"protocol":"vmess","streamSettings":{"network":"ws","security":"tls"}},{"protocol":"freedom"}]}"""))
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

    @Test
    fun removeProfileRemovesEntryAndDropsEmptyLocalProfilesSub() {
        val local = Subscription(
            id = LOCAL_PROFILES_SUB_ID,
            name = LOCAL_PROFILES_SUB_NAME,
            configs = listOf("""{"remarks":"A"}""", """{"remarks":"B"}""")
        )
        val remote = Subscription(id = "r1", name = "Remote", url = "https://example.com/sub", configs = listOf("""{"remarks":"R"}"""))

        val afterFirst = removeProfile(listOf(local, remote), LOCAL_PROFILES_SUB_ID, 0)
        assertEquals(2, afterFirst.size)
        assertEquals(listOf("""{"remarks":"B"}"""), afterFirst[0].configs)

        val afterLast = removeProfile(afterFirst, LOCAL_PROFILES_SUB_ID, 0)
        assertEquals(1, afterLast.size)
        assertEquals("r1", afterLast[0].id)

        assertEquals(afterFirst, removeProfile(afterFirst, "missing", 0))
        assertEquals(afterFirst, removeProfile(afterFirst, LOCAL_PROFILES_SUB_ID, 5))
    }

    @Test
    fun reconcileActiveSelectionHandlesDeletedMovedAndRemovedConfigs() {
        val cfgA = """{"remarks":"A"}"""
        val cfgB = """{"remarks":"B"}"""
        val sub = Subscription(id = "s1", name = "Sub", url = "https://example.com/sub", configs = listOf(cfgA, cfgB))
        val oldSubs = listOf(sub)

        assertEquals(null to 0, reconcileActiveSelection(oldSubs, emptyList(), "s1", 0))
        assertEquals("s1" to 1, reconcileActiveSelection(oldSubs, listOf(sub.copy(configs = listOf(cfgB, cfgA))), "s1", 0))
        assertEquals("s1" to 0, reconcileActiveSelection(oldSubs, oldSubs, "s1", 0))
        assertEquals(null to 0, reconcileActiveSelection(oldSubs, listOf(sub.copy(configs = listOf(cfgB))), "s1", 0))
        assertEquals(null to 0, reconcileActiveSelection(oldSubs, oldSubs, null, 0))
    }

    @Test
    fun profileEndpointLabelAndFormatProfileJsonHandleValidAndInvalidConfigs() {
        assertEquals(
            "example.com:443",
            profileEndpointLabel("""{"outbounds":[{"protocol":"vless","settings":{"vnext":[{"address":"example.com","port":443}]}}]}""")
        )
        assertEquals(
            "1.2.3.4:8443",
            profileEndpointLabel("""{"outbounds":[{"protocol":"trojan","settings":{"servers":[{"address":"1.2.3.4","port":8443}]}}]}""")
        )
        assertNull(
            profileEndpointLabel("""{"outbounds":[{"protocol":"vless"},{"protocol":"vmess"}]}""")
        )
        assertEquals("not json", formatProfileJson("not json"))
        val sample = """{"remarks":"Test","outbounds":[{"protocol":"vless"}]}"""
        assertEquals(org.json.JSONObject(sample).toString(2), formatProfileJson(sample))
    }

    @Test
    fun buildPingConfigSupportsOutboundsAndLegacyOutbound() {
        val arrayCfg = """{"remarks":"A","outbounds":[{"protocol":"vless"}]}"""
        val arrayOut = JSONObject(XrayPinger.buildPingConfig(arrayCfg))
        assertEquals("vless", arrayOut.getJSONArray("outbounds").getJSONObject(0).getString("protocol"))

        val legacyCfg = """{"remarks":"B","outbound":{"protocol":"vmess"}}"""
        val legacyOut = JSONObject(XrayPinger.buildPingConfig(legacyCfg))
        assertEquals(1, legacyOut.getJSONArray("outbounds").length())
        assertEquals("vmess", legacyOut.getJSONArray("outbounds").getJSONObject(0).getString("protocol"))
    }
}
