package app.xrayt

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class ProfilePaneTest {
    private val raw = """{"remarks":"Paris","outbounds":[{"protocol":"vless"}]}"""

    @Test fun headerConsumesOnlyItsActualMovement() {
        val header = ProfileHeaderScroll().apply { height = 110 }
        fun drag(y: Float, consumed: Float, expectedOffset: Float) {
            assertEquals(Offset(0f, consumed), header.onPreScroll(Offset(12f, y), NestedScrollSource.UserInput))
            assertEquals(expectedOffset, header.offset)
        }
        drag(-24.5f, -24.5f, -24.5f)
        drag(7f, 7f, -17.5f)
        drag(-100f, -92.5f, -110f)
        drag(-30f, 0f, -110f)
        drag(150f, 110f, 0f)
    }

    @Test fun landscapeScrollHidesAndRestoresHeader() = checkScrolling(720, 360, true)
    @Test fun portraitScrollKeepsHeader() = checkScrolling(360, 720, false)
    @Test fun desktopScrollKeepsHeader() = checkScrolling(740, 490, false)

    private fun checkScrolling(width: Int, height: Int, collapse: Boolean) {
        val group = Subscription(name = "Europe", configs = List(30) { raw })
        val scene = ImageComposeScene(width, height) {
            ProfilesPane(listOf(group), { _, _ -> }, group.id to 0, { _, _ -> },
                collapseHeader = collapse, vpnRunning = false) {}
        }
        var time = 0L
        fun scroll(delta: Float) {
            scene.sendPointerEvent(PointerEventType.Scroll, Offset(150f, 260f), scrollDelta = Offset(0f, delta))
        }
        fun checkHeader(visible: Boolean): Float {
            repeat(40) {
                time += 20_000_000L
                scene.render(time).close()
            }
            val nodes = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }
            for (label in listOf("Your profiles", "Europe")) {
                assertEquals(visible, nodes.any { node ->
                    !node.boundsInRoot.isEmpty && node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
                }, label)
            }
            return nodes.named("Ping all").boundsInRoot.top
        }
        try {
            val expanded = checkHeader(true)
            scroll(0.5f)
            val partial = checkHeader(true)
            scroll(10f)
            val scrolled = checkHeader(!collapse)
            if (collapse) {
                assertTrue(scrolled < partial && partial < expanded, "Expected partial header movement")
            } else {
                assertEquals(expanded, partial)
                assertEquals(expanded, scrolled)
            }
            scroll(-12f)
            assertEquals(expanded, checkHeader(true))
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
        render().named("Paste one Xray-compatible URI per line")
        fun paste(text: String): List<SemanticsNode> {
            val field = render().single { it.config.contains(SemanticsActions.SetText) }
            assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text)))
            return render()
        }
        val link = "vless://11111111-1111-4111-8111-111111111111@example.com:443?security=tls"
        val invalid = paste(raw)
        invalid.named("Only URIs are accepted. For JSON, choose Import JSON file.")
        assertTrue(invalid.named("Import").config.contains(SemanticsProperties.Disabled))
        val links = "$link#Paris\n$link#Berlin"
        assertFalse(paste(links).named("Import").config.contains(SemanticsProperties.Disabled))
        assertEquals(2, Fetcher.parsePastedUris(links).size)
        for (text in listOf(raw, "[$raw,$raw]", "$link\n$raw", java.util.Base64.getEncoder().encodeToString(raw.toByteArray()))) {
            assertFailsWith<IllegalArgumentException> { Fetcher.parsePastedUris(text) }
        }
        assertEquals(2, Fetcher.parse("[$raw,$raw]").size)
    }

    @Test fun profileSelectionAndMenuAreIndependent() {
        val notice = """{"remarks":"Status","outbounds":[{"protocol":"vless","settings":{"address":"127.0.0.1"}},{"protocol":"freedom"}]}"""
        assertFalse(hasConnectionData(notice))
        assertNull(Fetcher.convertXrayJsonToShareLink(notice))
        val group = Subscription(name = "Europe", configs = listOf(raw, notice, raw.replace("Paris", "London")))
        val selection = mutableStateOf<Pair<String?, Int>>(group.id to 0)
        val scene = ImageComposeScene(360, 640) {
            ProfilesPane(listOf(group), { _, _ -> }, selection.value,
                { id, index -> selection.value = id to index }, collapseHeader = false, vpnRunning = false) {}
        }
        var time = 0L
        fun nodes(): List<SemanticsNode> {
            repeat(15) {
                time += 20_000_000L
                scene.render(time).close()
            }
            return scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }
        }
        try {
            val initial = nodes()
            initial.named("2 profiles")
            val status = initial.named("Status")
            assertFalse(status.config.contains(SemanticsActions.OnClick))
            assertFalse(status.config.contains(SemanticsProperties.Selected))
            val london = initial.named("London")
            assertTrue(initial.named("Paris").boundsInRoot.bottom <= status.boundsInRoot.top)
            assertTrue(status.boundsInRoot.bottom <= london.boundsInRoot.top)
            assertEquals(Role.Button, london.config[SemanticsProperties.Role])
            assertFalse(london.config[SemanticsProperties.Selected])
            london.click()
            val rows = nodes()
            assertTrue(rows.named("London").config[SemanticsProperties.Selected])
            val paris = rows.named("Paris")
            assertFalse(paris.config[SemanticsProperties.Selected])
            val menu = rows.single {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Profile actions") == true &&
                    paris.boundsInRoot.contains(it.boundsInRoot.center)
            }
            assertTrue(menu.boundsInRoot.width >= 48f && menu.boundsInRoot.height >= 48f)
            menu.click()
            nodes().named("Details")
            assertEquals(2, selection.value.second)
        } finally { scene.close() }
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
