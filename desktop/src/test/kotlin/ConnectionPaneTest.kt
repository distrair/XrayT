package app.xrayt

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import java.io.File
import kotlin.test.*

@OptIn(ExperimentalComposeUiApi::class)
class ConnectionPaneTest {
    private fun ImageComposeScene.nodes() = semanticsOwners.flatMap {
        it.getAllSemanticsNodes(mergingEnabled = true)
    }

    private fun SemanticsNode.hasText(label: String) =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true

    private fun ImageComposeScene.openSettings() {
        val gear = nodes().single {
            it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Settings") == true
        }
        assertTrue(gear.config[SemanticsActions.OnClick].action!!.invoke())
    }

    @Test fun bottomSnackbarsDoNotMoveThePane() = runBlocking {
        val host = SnackbarHostState()
        val scene = ImageComposeScene(740, 490) { Desktop(Preferences(), host) }
        var time = 0L
        fun render() {
            repeat(20) {
                time += 20_000_000L
                scene.render(time).close()
            }
        }
        try {
            render()
            val before = scene.nodes().single { it.hasText("Connect") }.boundsInRoot
            val alerts = launch {
                host.showSnackbar("Imported profile", withDismissAction = true)
                host.showSnackbar("Up to date", withDismissAction = true)
            }
            kotlinx.coroutines.yield()
            render()
            val alert = scene.nodes().first { it.hasText("Imported profile") }
            assertTrue(alert.boundsInRoot.top > 390f)
            assertEquals(before, scene.nodes().single { it.hasText("Connect") }.boundsInRoot)
            scene.render(time).use { File("build/preview-snackbar.png").writeBytes(it.encodeToData()!!.bytes) }
            host.currentSnackbarData!!.dismiss()
            kotlinx.coroutines.yield()
            render()
            assertTrue(scene.nodes().any { it.hasText("Up to date") })
            host.currentSnackbarData!!.dismiss()
            alerts.join()
            assertNull(host.currentSnackbarData)
        } finally { scene.close() }
    }

    @Test fun minimumDesktopWindowStartsOnConnect() {
        val scene = ImageComposeScene(360, 490) { Desktop(Preferences()) }
        try {
            scene.render(0L).use { File("build/preview-compact-desktop.png").writeBytes(it.encodeToData()!!.bytes) }
            val tabs = scene.nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Tab }
            assertEquals(3, tabs.size)
            assertTrue(tabs.single { it.hasText("Connect") }.config[SemanticsProperties.Selected])
            assertTrue(tabs.all { !it.boundsInRoot.isEmpty })
            assertFalse(scene.nodes().any { it.hasText("Your profiles") })
        } finally { scene.close() }
    }

    @Test fun resizingSwitchesBetweenBottomNavigationAndSplitView() {
        val width = mutableStateOf(740.dp)
        val scene = ImageComposeScene(740, 640) {
            Box(Modifier.width(width.value)) { Desktop(Preferences()) }
        }
        var time = 0L
        fun render() {
            repeat(12) {
                time += 20_000_000L
                scene.render(time).close()
            }
        }
        fun visible(label: String) = scene.nodes().any { it.hasText(label) }
        fun tab(label: String) = scene.nodes().single {
            it.hasText(label) && it.config.getOrNull(SemanticsProperties.Role) == Role.Tab
        }
        fun navigate(label: String) {
            assertTrue(tab(label).config[SemanticsActions.OnClick].action!!.invoke())
            render()
            assertTrue(tab(label).config[SemanticsProperties.Selected])
        }
        try {
            render()
            assertTrue(visible("Your profiles") && visible("Geo files"))
            width.value = 360.dp
            render()
            assertTrue(tab("Subscriptions").config[SemanticsProperties.Selected])
            assertTrue(visible("Your profiles") && !visible("Geo files"))
            navigate("Apps")
            assertTrue(visible("Add executable…"))
            width.value = 720.dp
            render()
            assertTrue(visible("Geo files") && visible("Add executable…"))
            assertFalse(visible("Subscriptions"))
            width.value = 360.dp
            render()
            assertTrue(tab("Apps").config[SemanticsProperties.Selected])
            navigate("Connect")
            assertFalse(visible("App routing"))
            scene.openSettings()
            render()
            assertTrue(visible("Startup"))
            assertFalse(visible("Subscriptions"))
            val back = scene.nodes().single {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Back to Connect") == true
            }
            assertTrue(back.config[SemanticsActions.OnClick].action!!.invoke())
            render()
            assertTrue(tab("Connect").config[SemanticsProperties.Selected])
            navigate("Subscriptions")
            assertTrue(visible("Your profiles"))
        } finally { scene.close() }
    }

    @Test fun fullscreenDesktop() {
        val scene = ImageComposeScene(1920, 1080) { Desktop(Preferences()) }
        try {
            scene.render(0L).close()
            val button = scene.nodes().single { it.hasText("Connect") }.boundsInRoot
            assertEquals(256f, button.width)
            assertEquals(button.width, button.height)
            assertTrue(scene.nodes().any { it.hasText("App routing") })
            scene.openSettings()
            scene.render(16_000_000L).close()
            for (label in listOf("Light", "Dark", "Connect on system startup", "Open XrayT at login")) {
                assertTrue(scene.nodes().any { it.hasText(label) }, label)
            }
            assertFalse(scene.nodes().any { it.hasText("System") })
        } finally { scene.close() }
    }

    @Test fun setupEnablesRoutingByDefaultAndAllowsOptOut() {
        val scene = ImageComposeScene(740, 490) { MaterialTheme { NativeSetup {} } }
        try {
            fun routing() = scene.nodes().single { it.hasText("Enable app routing") }
            scene.render(0L).close()
            assertEquals(ToggleableState.On, routing().config[SemanticsProperties.ToggleableState])
            assertTrue(routing().config[SemanticsActions.OnClick].action!!.invoke())
            scene.render(16_000_000L).close()
            assertEquals(ToggleableState.Off, routing().config[SemanticsProperties.ToggleableState])
        } finally { scene.close() }
    }

    @Test fun settingsBackButton() {
        val scene = ImageComposeScene(740, 490) { Desktop(Preferences()) }
        try {
            scene.render(0L).close()
            scene.openSettings()
            scene.render(16_000_000L).use { File("build/preview-settings.png").writeBytes(it.encodeToData()!!.bytes) }
            val back = scene.nodes().single {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Back to profiles") == true
            }
            assertTrue(back.config[SemanticsActions.OnClick].action!!.invoke())
            scene.render(32_000_000L).close()
            assertTrue(scene.nodes().any { it.hasText("Your profiles") })
        } finally { scene.close() }
    }

    @Test fun sharedUpdateDialogOnPhone() {
        val asset = UpdateAsset("v4.0.7", "XrayT-v4.0.7.apk", 1048576, "")
        lateinit var updates: Updates
        var confirmed = false
        val scene = ImageComposeScene(360, 640) {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            updates = androidx.compose.runtime.remember {
                Updates(scope, "v4.0.6") { listOf(asset.name) }.apply { show = true }
            }
            MaterialTheme {
                PackageUpdateDialog(updates, asset, "Approve the installation.", readyToInstall = updates.ready != null) {
                    confirmed = true
                }
            }
        }
        try {
            fun button(label: String) = scene.nodes().single { it.hasText(label) }
            scene.render(0L).close()
            assertTrue(button("Update").config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(confirmed)
            updates.busy = true
            scene.render(16_000_000L).close()
            for (label in listOf("Update", "Later")) {
                assertTrue(button(label).config.contains(SemanticsProperties.Disabled))
            }
            updates.busy = false
            updates.ready = File(asset.name)
            scene.render(32_000_000L).close()
            assertTrue(scene.nodes().any { it.hasText("Install") })
            assertTrue(button("Later").config[SemanticsActions.OnClick].action!!.invoke())
            assertFalse(updates.show)
        } finally { scene.close() }
    }

    @Test fun phoneSettings() {
        val theme = mutableStateOf<Boolean?>(null)
        val automatic = mutableStateOf(true)
        lateinit var updates: Updates
        var closed = false
        val scene = ImageComposeScene(360, 720) {
            MaterialTheme {
                Surface {
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    updates = androidx.compose.runtime.remember { Updates(scope, "v4.0.1", ::linuxAssets) }
                    SettingsPane(theme.value, { theme.value = it }, { closed = true }, "Back") {
                        UpdateSettings(updates, automatic.value) { automatic.value = it }
                    }
                }
            }
        }
        try {
            assertTrue(xrayVersion.matches(Regex("""[0-9]+\.[0-9]+\.[0-9]+""")))
            scene.render(0L).close()
            for (frame in 1..60) {
                scene.render(frame * 16_000_000L).close()
                if (scene.nodes().any { it.hasText(xrayVersion) }) break
            }
            assertTrue(scene.nodes().any { it.hasText(xrayVersion) })
            assertTrue(scene.nodes().any { it.hasText("v4.0.1") })
            scene.render(1_000_000_000L).use { File("build/preview-phone-settings.png").writeBytes(it.encodeToData()!!.bytes) }
            assertFalse(scene.nodes().any { it.hasText("Startup") || it.hasText("Connect on system startup") || it.hasText("Open XrayT at login") })
            val startup = scene.nodes().single { it.hasText("Check GitHub at startup") }
            assertEquals(Role.Switch, startup.config[SemanticsProperties.Role])
            assertTrue(startup.config[SemanticsActions.OnClick].action!!.invoke())
            assertFalse(automatic.value)
            assertFalse(scene.nodes().any { it.hasText("View update") })
            updates.choices = listOf(UpdateAsset("v4.0.2", "test.apk", 1, ""))
            updates.status = "Update available"
            scene.render(1_100_000_000L).close()
            assertTrue(scene.nodes().any { it.hasText("Check for updates") && it.hasText(updates.status) })
            val view = scene.nodes().single { it.hasText("View update") }
            assertTrue(view.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(updates.show)
            for ((label, value) in listOf("Dark" to true, "Light" to false, "System" to null)) {
                val row = scene.nodes().single { it.hasText(label) }
                assertTrue(row.config[SemanticsActions.OnClick].action!!.invoke())
                assertEquals(value, theme.value)
                assertEquals(Role.RadioButton, row.config[SemanticsProperties.Role])
            }
            val back = scene.nodes().single {
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Back") == true
            }
            assertTrue(back.config[SemanticsActions.OnClick].action!!.invoke())
            assertTrue(closed)
        } finally { scene.close() }
    }

    @Test fun phonePane() {
        var opened = false
        val status = mutableStateOf("Disconnected")
        val scene = ImageComposeScene(360, 720) {
            MaterialTheme {
                Surface {
                    ConnectionPane(
                        title = "Amsterdam", subtitle = "Europe",
                        state = ConnectionState.Disconnected, reducedMotion = true, statusText = status.value,
                        error = null, geo = GeoFilesState(true, 0, false),
                        openSettings = { opened = true }, openApps = null,
                        onGeoUpdate = {}, onGeoAuto = {}, onToggle = {}
                    )
                }
            }
        }
        try {
            scene.render(0L).use { File("build/preview-phone.png").writeBytes(it.encodeToData()!!.bytes) }
            assertFalse(scene.nodes().any { it.hasText("App routing") })
            assertTrue(scene.nodes().any { it.hasText("Auto-update daily") })
            val circle = scene.nodes().single { it.hasText("Connect") }.boundsInRoot
            status.value = "Disconnected\nSecond line"
            scene.render(16_000_000L).close()
            scene.render(32_000_000L).close()
            val label = scene.nodes().single { it.hasText(status.value) }.boundsInRoot
            assertEquals(circle, scene.nodes().single { it.hasText("Connect") }.boundsInRoot)
            assertTrue(label.top > circle.bottom)
            assertTrue(label.bottom < scene.nodes().single { it.hasText("Geo files") }.boundsInRoot.top)
            scene.openSettings()
            assertTrue(opened)
        } finally { scene.close() }
    }
}
