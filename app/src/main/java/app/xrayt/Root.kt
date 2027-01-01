package app.xrayt

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector

private data class NavItem(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

@Composable
internal fun Root(
    updates: Updates,
    store: Store,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    darkTheme: Boolean?,
    onThemeChange: (Boolean?) -> Unit
) {
    var automatic by remember { mutableStateOf(store.autoUpdates) }
    AndroidUpdateDialog(updates)
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var subs by remember { mutableStateOf(store.loadSubs()) }
    val save: (List<Subscription>) -> Unit = { subs = it; store.saveSubs(it) }
    val navItems = remember {
        listOf(
            NavItem("Connect", Icons.Filled.PowerSettingsNew, Icons.Outlined.PowerSettingsNew),
            NavItem("Subscriptions", Icons.Filled.Subscriptions, Icons.Outlined.Subscriptions),
            NavItem("Apps", Icons.Filled.Apps, Icons.Outlined.Apps)
        )
    }
    var selection by remember(store) { mutableStateOf(store.activeSub to store.activeIdx) }
    val select: (String?, Int) -> Unit = { id, index ->
        selection = id to index
        store.activeSub = id
        store.activeIdx = index
    }
    val scope = rememberCoroutineScope()
    val connection: @Composable ((() -> Unit)?) -> Unit = { openApps ->
        ConnectTab(store, subs, selection, onConnect, onDisconnect, scope, openApps) { settingsOpen = true }
    }
    val profiles: @Composable (Boolean) -> Unit = { collapseHeader ->
        SubsTab(subs, save, selection, select, collapseHeader)
    }

    val context = LocalContext.current
    val reducedMotion = remember(context) { isReducedMotionEnabled(context) }
    val closeSettings = { settingsOpen = false }
    BackHandler(enabled = settingsOpen, onBack = closeSettings)
    SettingsTransition(settingsOpen, reducedMotion) { showingSettings ->
        if (showingSettings) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                SettingsPane(darkTheme, onThemeChange, closeSettings, backLabel = "Back") {
                    UpdateSettings(updates, automatic, BuildConfig.VERSION_NAME) {
                        automatic = it
                        store.autoUpdates = it
                    }
                }
            }
            return@SettingsTransition
        }

        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val portrait = maxHeight > maxWidth
            if (maxWidth >= 720.dp) {
                val showApps = tab == 2
                val showProfiles = { tab = 1 }
                BackHandler(enabled = showApps && !settingsOpen, onBack = showProfiles)
                Row(Modifier.safeDrawingPadding().widthIn(max = 1360.dp).fillMaxSize()) {
                    Box(Modifier.widthIn(min = 312.dp).fillMaxWidth(0.38f)) {
                        connection { tab = if (showApps) 1 else 2 }
                    }
                    VerticalDivider(Modifier.padding(vertical = 16.dp))
                    Box(Modifier.weight(1f)) {
                        if (showApps) AppsTab(store, showProfiles) else profiles(portrait)
                    }
                }
            } else {
                NavigationSuiteScaffold(
                    navigationSuiteItems = {
                        navItems.forEachIndexed { i, destination ->
                            item(
                                selected = tab == i,
                                onClick = { tab = i },
                                icon = {
                                    Icon(
                                        imageVector = if (tab == i) destination.selectedIcon else destination.unselectedIcon,
                                        contentDescription = destination.label
                                    )
                                },
                                label = { Text(destination.label) }
                            )
                        }
                    }
                ) {
                    Box(Modifier.fillMaxSize().statusBarsPadding()) {
                        when (tab) {
                            0 -> connection(null)
                            1 -> profiles(portrait)
                            else -> AppsTab(store)
                        }
                    }
                }
            }
        }
    }
}
