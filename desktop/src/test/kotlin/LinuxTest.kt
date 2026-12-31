package app.xrayt

import androidx.compose.ui.renderComposeScene
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.*

class LinuxTest {
    private val raw = """{"remarks":"Amsterdam","inbounds":[{"tag":"old"}],"outbounds":[{"protocol":"vless"}],"routing":{"rules":[{"inboundTag":["old"],"outboundTag":"proxy"}]}}"""
    private val prefs = Preferences(subs = listOf(Subscription(name = "Europe", configs = listOf(raw,raw.replace("Amsterdam","Paris")))))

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
