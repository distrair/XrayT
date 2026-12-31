package app.xrayt

import androidx.compose.ui.renderComposeScene
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.*

class LinuxTest {
    private val raw = """{"remarks":"Amsterdam","inbounds":[{"tag":"old"}],"outbounds":[{"protocol":"vless"}],"routing":{"rules":[{"inboundTag":["old"],"outboundTag":"proxy"}]}}"""
    private val prefs = Preferences(subs = listOf(Subscription(name = "Europe", configs = listOf(raw,raw.replace("Amsterdam","Paris")))))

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
