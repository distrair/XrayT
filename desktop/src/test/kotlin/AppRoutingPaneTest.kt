package app.xrayt

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import java.io.File
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class AppRoutingPaneTest {
    private var time = 0L

    private fun ImageComposeScene.nodes(): List<SemanticsNode> {
        repeat(15) {
            time += 20_000_000L
            render(time).close()
        }
        return semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = true) }
    }

    private fun SemanticsNode.hasLabel(label: String) =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true ||
            config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true

    private fun List<SemanticsNode>.named(label: String) =
        firstOrNull { it.hasLabel(label) } ?: error("Missing $label")

    private fun SemanticsNode.click() {
        assertTrue(config[SemanticsActions.OnClick].action!!.invoke())
    }

    @Test fun desktopRoutingKeepsManualPathsAndBackNavigation() {
        val path = "/opt/example/helper"
        val scene = ImageComposeScene(740, 490) { Desktop(Preferences(apps = setOf(path))) }
        try {
            scene.nodes().named("App routing").click()
            val pane = scene.nodes()
            pane.named("Add executable…")
            pane.named("Reconnect to apply changes. With no apps selected, profile rules apply.")
            pane.named("Proxy")
            pane.named("Bypass")
            assertEquals(androidx.compose.ui.state.ToggleableState.On,
                pane.named(path).config[SemanticsProperties.ToggleableState])
            scene.render(time).use { File("build/preview-routing.png").writeBytes(it.encodeToData()!!.bytes) }
            pane.named("Back to profiles").click()
            scene.nodes().named("Your profiles")
        } finally { scene.close() }
    }

    @Test fun sharedSearchAndSelection() {
        val apps = listOf(AppInfo("org.example.one", "Browser"), AppInfo("org.example.two", "Mail"))
        val selected = mutableStateOf(setOf(apps.first().id))
        val mode = mutableStateOf(AppMode.BYPASS_SELECTED)
        val scene = ImageComposeScene(360, 640) {
            MaterialTheme {
                Surface {
                    AppRoutingPane(apps, mode.value, selected.value,
                        onModeChange = { mode.value = it },
                        onSelectionChange = { selected.value = it },
                        onBack = null)
                }
            }
        }
        try {
            val pane = scene.nodes()
            assertFalse(pane.any { it.hasLabel("Add executable…") })
            pane.named("Proxy").click()
            assertEquals(AppMode.PROXY_SELECTED, mode.value)
            fun search(query: String): List<SemanticsNode> {
                val field = scene.nodes().single { it.config.contains(SemanticsActions.SetText) }
                assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(query)))
                return scene.nodes()
            }
            val filtered = search("EXAMPLE.TWO")
            assertFalse(filtered.any { it.hasLabel("Browser") })
            filtered.named("Mail").click()
            assertEquals(apps.map { it.id }.toSet(), selected.value)
            search("brow").named("Browser").click()
            assertEquals(setOf(apps.last().id), selected.value)
        } finally { scene.close() }
    }
}
