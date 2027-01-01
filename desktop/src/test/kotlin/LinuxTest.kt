package app.xrayt

import androidx.compose.ui.renderComposeScene
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.*

class LinuxTest {
    private val raw = """{"remarks":"Amsterdam","inbounds":[{"tag":"old"}],"outbounds":[{"protocol":"vless"}],"routing":{"rules":[{"inboundTag":["old"],"outboundTag":"proxy"}]}}"""
    private val prefs = Preferences(subs = listOf(Subscription(name = "Europe", configs = listOf(raw,raw.replace("Amsterdam","Paris")))))

    @Test fun setupActionTracksInstallationAndRoutingUpgrades() {
        val units = Files.createTempDirectory("xrayt-units").toFile()
        try {
            assertEquals(ServiceSetup.Missing, ServiceSetup.detect(units))
            assertTrue(ServiceSetup.detect(units).showAction(false))
            units.resolve("xrayt.socket").createNewFile()
            assertFalse(ServiceSetup.detect(units).showAction(false))
            assertTrue(ServiceSetup.detect(units).showAction(true))
            val routing = units.resolve("xrayt.service.d/app-routing.conf")
            routing.parentFile.mkdirs()
            routing.writeText("AmbientCapabilities=CAP_SYS_PTRACE")
            assertTrue(ServiceSetup.detect(units).showAction(false))
            routing.writeText("AmbientCapabilities=CAP_SYS_PTRACE CAP_DAC_READ_SEARCH")
            assertFalse(ServiceSetup.detect(units).showAction(false))
            assertFalse(ServiceSetup.detect(units).showAction(true))
        } finally {
            units.deleteRecursively()
        }
    }

    @Test fun serviceProfileOverridesSelection() {
        val request = prefs.profile()
        assertEquals(prefs.sub!!.id, request.getString("SubscriptionID"))
        val status = org.json.JSONObject().put("Name", "Amsterdam").put("SubscriptionID", prefs.sub!!.id)
        fun header(state: String) = connectionHeader(
            parseStatus(status.put("State", state)).activeProfile, prefs.sub, 1, "Empty"
        )
        assertEquals(ConnectionProfile("Amsterdam", prefs.sub!!.id), header("Connecting"))
        assertEquals(header("Connecting"), header("Connected"))
        assertEquals("Paris", header("Disconnected").name)
        status.remove("SubscriptionID")
        assertEquals(ConnectionProfile("Amsterdam", null), header("Connected"))
    }

    @Test fun bypassPreservesExtractedAppImagePath() {
        val path = "/home/example/Applications/.installed/helium/opt/helium/helium"
        val request = prefs.copy(apps = setOf(path), mode = AppMode.BYPASS_SELECTED).profile()
        assertEquals("BYPASS_SELECTED", request.getString("Mode"))
        assertEquals(listOf(path), request.getJSONArray("Apps").toList())
    }

    @Test fun subscriptionHealthChecks() {
        for (section in listOf("observatory", "burstObservatory")) {
            val config = org.json.JSONObject(raw)
                .put(section, org.json.JSONObject("""{"subjectSelector":["node"]}"""))
                .put("api", org.json.JSONObject())
            val group = Subscription(configs = Fetcher.parse("[$config]"))
            val request = Preferences(subs = listOf(group)).profile()
            assertTrue(request.getJSONObject(section.replaceFirstChar { it.uppercase() })
                .similar(config.getJSONObject(section)))
            assertFalse(request.has("api"))
            assertTrue(request.getJSONObject("Routing").toString().contains("tun-in"))
        }
    }

    @Test fun hysteriaMask() {
        val link = "hysteria2://testpassword@example.com:443?sni=example.com&obfs=salamander&obfs-password=testmask#Example"
        val request = Preferences(subs = listOf(Subscription(configs = Fetcher.parse(link)))).profile()
        val stream = request.getJSONArray("Outbounds").getJSONObject(0).getJSONObject("streamSettings")
        val mask = stream.getJSONObject("finalmask").getJSONArray("udp").getJSONObject(0)
        assertEquals("salamander", mask.getString("type"))
        assertEquals("testmask", mask.getJSONObject("settings").getString("password"))
    }

    @Test fun geoStatus() {
        val json = org.json.JSONObject("""{"State":"Connected","GeoAuto":false,"GeoUpdating":true,"GeoUpdated":1700000000000,"GeoError":"checksum mismatch"}""")
        val status = parseStatus(json)
        assertEquals(false, status.geoAuto)
        assertTrue(status.geoUpdating)
        assertEquals(1700000000000L, status.geoUpdated)
        assertEquals("checksum mismatch", status.geoError)
        json.remove("GeoAuto")
        assertNull(parseStatus(json).geoAuto)
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun connectionError() {
        val status = parseStatus(org.json.JSONObject("""{"State":"Disconnected","Error":"Xray: Failed to start: resolvectl dns failed"}"""))
        assertContains(status.error, "resolvectl dns failed")
        renderComposeScene(280, 130) {
            androidx.compose.material3.MaterialTheme { ConnectionError(status.error) }
        }.use { image ->
            File("build/preview-error.png").writeBytes(image.encodeToData()!!.bytes)
        }
    }

    @Test fun persistence() {
        val dir = Files.createTempDirectory("xrayt-test").toFile()
        try {
            val file = dir.resolve("state")
            prefs.save(file)
            assertEquals(prefs, Preferences.load(file))
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
            val request = prefs.profile()
            assertFalse(request.has("inbounds"))
            assertTrue(request.getJSONObject("Routing").toString().contains("tun-in"))
        } finally { dir.deleteRecursively() }
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun render() {
        for (width in listOf(740,1000)) {
            val image = renderComposeScene(width, 630) { Desktop(prefs) }
            val file = File("build/preview-$width.png")
            file.writeBytes(image.encodeToData()!!.bytes)
            image.close()
        }
    }
}
