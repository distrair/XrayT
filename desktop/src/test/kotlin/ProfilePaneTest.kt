package app.xrayt

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.*
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class ProfilePaneTest {
    private val raw = """{"remarks":"Paris","outbounds":[{"protocol":"vless"}]}"""

    @Test fun portraitScrollHidesAndRestoresHeader() {
        val group = Subscription(name = "Europe", configs = List(30) { raw })
        val scene = ImageComposeScene(360, 720) {
            ProfilesPane(listOf(group), { _, _ -> }, group.id to 0, { _, _ -> },
                collapseHeader = true, vpnRunning = false) {}
        }
        var time = 0L
        fun checkHeader(visible: Boolean) {
            repeat(40) {
                time += 20_000_000L
                scene.render(time).close()
            }
            val nodes = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }
            nodes.named("Ping all")
            for (label in listOf("Your profiles", "Europe")) {
                assertEquals(visible, nodes.any { node ->
                    node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
                }, label)
            }
        }
        try {
            checkHeader(true)
            for (delta in listOf(4f, -4f)) {
                scene.sendPointerEvent(PointerEventType.Scroll, Offset(150f, 450f), scrollDelta = Offset(0f, delta))
                checkHeader(delta < 0f)
            }
        } finally { scene.close() }
    }

    @Test fun profileFileRoundTrip() {
        val dir = Files.createTempDirectory("xrayt-profile").toFile()
        try {
            val file = dir.resolve("profile.json")
            writePrivateJson(file, raw)
            assertEquals(raw, readProfileFile(file))
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
            java.io.RandomAccessFile(file, "rw").use { it.setLength(Fetcher.MAX_BODY_BYTES + 1L) }
            assertFailsWith<IllegalArgumentException> { readProfileFile(file) }
        } finally { dir.deleteRecursively() }
    }

    private fun withPane(
        extra: List<Subscription> = emptyList(),
        test: (List<SemanticsNode>, () -> List<SemanticsNode>) -> Unit
    ) {
        val group = Subscription(name = "Europe", url = "https://example.com", configs = listOf(raw))
        val scene = ImageComposeScene(740, 490) { Desktop(Preferences(subs = listOf(group) + extra)) }
        var time = 0L
        fun nodes(): List<SemanticsNode> {
            repeat(30) {
                time += 20_000_000L
                scene.render(time).close()
            }
            return scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }
        }
        try { test(nodes(), ::nodes) } finally { scene.close() }
    }

    private fun SemanticsNode.click() {
        assertTrue(config[SemanticsActions.OnClick].action!!.invoke())
    }

    private fun List<SemanticsNode>.named(label: String) = firstOrNull { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
    } ?: error("Missing $label")

    private fun List<SemanticsNode>.actions(expandable: Boolean) = single {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Profile actions") == true &&
            (it.config.getOrNull(SemanticsProperties.StateDescription) != null) == expandable
    }

    @Test fun secondTabShowsProxiesAfterDirectOutbounds() {
        val profile = """{"remarks":"Tokyo","outbounds":[{"protocol":"freedom"},{"protocol":"vless"}]}"""
        val second = Subscription(name = "Asia", url = "https://example.com/asia",
            configs = listOf("""{"remarks":"Notice"}""", profile), updatedAt = 1L)
        withPane(listOf(second)) { pane, render ->
            pane.named("Asia").click()
            render().named("Tokyo")
        }
    }

    @Test fun savedNoticeIsNotABlankPage() {
        val second = Subscription(name = "Asia", url = "https://example.com/asia",
            configs = listOf("""{"remarks":"Notice"}"""), updatedAt = 1L)
        withPane(listOf(second)) { pane, render ->
            pane.named("Asia").click()
            render().named("No Xray proxy profiles found in the saved data.")
        }
    }

    @Test fun addSubscription() = withPane { pane, render ->
        pane.actions(true).click()
        val menu = render()
        menu.named("Import JSON file")
        menu.named("Import Xray URI")
        menu.named("Add subscription").click()
        val dialog = render()
        dialog.named("Save")
        dialog.named("Advanced settings").click()
        val advanced = render()
        advanced.named("x-hwid")
        advanced.named("User-Agent")
    }

    @Test fun pasteProfiles() = withPane { pane, render ->
        pane.actions(true).click()
        render().named("Import Xray URI").click()
        render().named("Paste Xray JSON or one URI per line")
        val link = "vless://11111111-1111-4111-8111-111111111111@example.com:443?security=tls"
        assertEquals(2, Fetcher.parse("$link#Paris\n$link#Berlin").size)
        assertEquals(2, Fetcher.parse("[$raw,$raw]").size)
    }

    @Test fun profileMenu() = withPane { pane, render ->
        pane.named("Update")
        pane.actions(false).click()
        val menu = render()
        menu.named("Details")
        menu.named("Share")
        menu.named("Remove").click()
        render().named("Cancel")
    }
}
