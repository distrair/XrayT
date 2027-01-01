@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.xrayt

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.awt.Toolkit
import java.io.File
import javax.imageio.ImageIO

fun main(args: Array<String>) = application {
    Window(onCloseRequest = ::exitApplication, title = "XrayT",
        state = rememberWindowState(width = 1000.dp, height = 680.dp)) {
        LaunchedEffect(window) {
            window.minimumSize = java.awt.Dimension(360, 490)
            window.iconImage = ImageIO.read(checkNotNull(Thread.currentThread().contextClassLoader.getResource("ic_launcher.png")))
        }
        Desktop(requestSetup = "--setup" in args, restart = {
            ProcessBuilder("/opt/xrayt/bin/xrayt").start()
            exitApplication()
        })
    }
}

private enum class Page { Connect, Profiles, Apps, Settings }

@Composable
private fun CompactNavigation(page: Page, navigate: (Page) -> Unit) {
    NavigationBar {
        NavigationBarItem(
            selected = page == Page.Connect,
            onClick = { navigate(Page.Connect) },
            icon = { Icon(if (page == Page.Connect) Icons.Filled.PowerSettingsNew else Icons.Outlined.PowerSettingsNew, null) },
            label = { Text("Connect") }
        )
        NavigationBarItem(
            selected = page == Page.Profiles,
            onClick = { navigate(Page.Profiles) },
            icon = { Icon(if (page == Page.Profiles) Icons.Filled.Subscriptions else Icons.Outlined.Subscriptions, null) },
            label = { Text("Subscriptions") }
        )
        NavigationBarItem(
            selected = page == Page.Apps,
            onClick = { navigate(Page.Apps) },
            icon = { Icon(if (page == Page.Apps) Icons.Filled.Apps else Icons.Outlined.Apps, null) },
            label = { Text("Apps") }
        )
    }
}

@Composable
internal fun Desktop(
    initial: Preferences? = null,
    snackbars: SnackbarHostState = remember { SnackbarHostState() },
    requestSetup: Boolean = false,
    restart: () -> Unit = {}
) {
    val loaded = remember { runCatching { initial ?: Preferences.load() } }
    if (loaded.isFailure) {
        Text("Cannot read profiles.json. Restore the file before reopening XrayT.")
        return
    }
    var prefs by remember { mutableStateOf(loaded.getOrThrow()) }
    val scope = rememberCoroutineScope()
    val pkg = remember { if (initial == null) NativePackage.installed() else null }
    var serviceSetup by remember { mutableStateOf(pkg?.let { ServiceSetup.detect() }) }
    var setup by remember { mutableStateOf(pkg != null && (requestSetup || serviceSetup == ServiceSetup.Missing)) }
    val updates = remember {
        val version = pkg?.tag ?: BuildConfig::class.java.`package`.implementationVersion ?: "Development"
        Updates(scope, version) { tag -> pkg?.assets(tag) ?: linuxAssets(tag) }
    }
    LaunchedEffect(Unit) {
        if (initial == null && prefs.autoUpdates && updates.installed != "Development") updates.check()
    }
    var status by remember { mutableStateOf(if (initial == null) Status() else Status("Disconnected", geoAuto = true)) }
    val reducedMotion = remember {
        Toolkit.getDefaultToolkit().getDesktopProperty("gnome.Gtk/EnableAnimations") == 0
    }
    var pending by remember { mutableStateOf<ConnectionState?>(null) }
    var busy by remember { mutableStateOf(false) }
    val lock = remember { Mutex() }
    val sub = prefs.sub
    val active = status.activeProfile != null
    val header = connectionHeader(status.activeProfile, sub, prefs.index, "Choose a profile")

    fun notify(message: String) {
        if (message.isBlank()) return
        scope.launch {
            snackbars.showSnackbar(
                message = message,
                withDismissAction = true,
                duration = if (message.length > 60) SnackbarDuration.Long else SnackbarDuration.Short
            )
        }
    }

    fun save(next: Preferences) {
        runCatching { next.save() }.onSuccess { prefs = next }
            .onFailure { notify("Could not save your settings.") }
    }

    suspend fun send(action: String) = lock.withLock {
        val profile = if (action == "connect" || (action == "enable" && status.lastUsed.isEmpty())) prefs.profile() else null
        val result = withContext(Dispatchers.IO) { runCatching { command(action, profile) }.getOrDefault(Status()) }
        // Command failures share the service's error field with persistent tunnel errors.
        status = if (action != "status" && action != "connect" && result.error.isNotBlank() && result.error != status.error) {
            notify(result.error)
            result.copy(error = status.error)
        } else result
    }
    LaunchedEffect(Unit) {
        while (initial == null && isActive) {
            send("status")
            delay(1500)
        }
    }
    fun task(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { notify(e.message ?: "Operation failed") }
            catch (e: LinkageError) { notify("Cannot load libXray. Rebuild the Linux distribution.") }
            finally { busy = false }
        }
    }
    fun control(action: String) = task {
        pending = when (action) {
            "connect" -> ConnectionState.Connecting
            "disconnect" -> ConnectionState.Disconnecting
            else -> null
        }
        try { send(action) } finally { pending = null }
    }
    MaterialExpressiveTheme(typography = remember { desktopTypography() }, colorScheme = if (prefs.dark) darkColorScheme(
        background = Color(0xff141218), surface = Color(0xff141218),
        primary = Color(0xffd0bcff), onPrimary = Color(0xff381e72)
    ) else lightColorScheme()) {
        if (setup) NativeSetup(checkNotNull(serviceSetup)) {
            serviceSetup = ServiceSetup.detect()
            setup = false
        }
        else if (pkg?.key != null) NativeUpdateDialog(pkg, updates, restart)
        else UpdateDialog(updates, File(System.getProperty("user.home"), "Downloads/XrayT"), "Open download") {
            ProcessBuilder("xdg-open", it.absolutePath).start()
        }
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val compact = maxWidth < 720.dp
                var page by remember { mutableStateOf(if (compact) Page.Connect else Page.Profiles) }
                DesktopLayout(
                    compact = compact,
                    page = page,
                    navigate = { page = it },
                    connection = {
                        val available = status.state != "Service unavailable"
                        val connection = pending ?: ConnectionState.entries.find { it.name == status.state }
                            ?: ConnectionState.Disconnected
                        ConnectionPane(
                            title = header.name,
                            subtitle = prefs.subs.firstOrNull { it.id == header.subscriptionId }?.name.orEmpty(),
                            state = connection,
                            statusText = if (available) connection.status else status.state,
                            reducedMotion = reducedMotion,
                            enabled = !busy && available && (active || prefs.raw != null),
                            error = if (!available && pkg != null) "Set up the VPN service in Settings."
                                else if (!available) "Install or start xrayt.service to connect."
                                else status.error,
                            geo = GeoFilesState(status.geoAuto, status.geoUpdated, status.geoUpdating,
                                status.geoError, !busy && available),
                            openSettings = { page = Page.Settings },
                            openApps = if (compact) null else ({ page = Page.Apps }),
                            onGeoUpdate = { control("geo-update") },
                            onGeoAuto = { control(if (it) "geo-auto" else "geo-manual") },
                            onToggle = { control(if (active) "disconnect" else "connect") }
                        )
                    },
                    content = {
                        when (page) {
                            Page.Connect, Page.Profiles -> ProfilesPane(
                                subs = prefs.subs,
                                save = { updated, selected ->
                                    val id = selected.first ?: sub?.id?.takeIf { old -> updated.any { it.id == old } }
                                    save(prefs.copy(subs = updated, id = id, index = selected.second))
                                },
                                selection = sub?.id to prefs.index,
                                select = { id, index -> save(prefs.copy(id = id, index = index)) },
                                collapseHeader = false,
                                allowBulkPaste = true,
                                vpnRunning = pending != null || active,
                                notify = ::notify
                            )
                            Page.Apps -> Apps(prefs, ::save, ::notify, if (compact) null else ({ page = Page.Profiles }))
                            Page.Settings -> SettingsPane(
                                darkTheme = prefs.dark,
                                supportsSystemTheme = false,
                                onThemeChange = { if (it != null) save(prefs.copy(dark = it)) },
                                onBack = { page = if (compact) Page.Connect else Page.Profiles },
                                backLabel = if (compact) "Back to Connect" else "Back to profiles"
                            ) {
                                val auto = status.startup.isNotBlank()
                                val available = !busy && status.state != "Service unavailable"
                                var login by remember { mutableStateOf(launchesAtLogin()) }
                                SettingsGroup("Startup") {
                                    val showSetup = serviceSetup?.showAction(prefs.apps.isNotEmpty()) == true
                                    val count = if (showSetup) 3 else 2
                                    if (showSetup) {
                                        SegmentedListItem(
                                            onClick = { setup = true },
                                            colors = settingsItemColors(),
                                            shapes = ListItemDefaults.segmentedShapes(0, count)
                                        ) { Text("Set up VPN service") }
                                    }
                                    SettingsSwitch("Connect on system startup", auto, count - 2, count,
                                        enabled = available && (auto || status.lastUsed.isNotEmpty() || prefs.raw != null)) {
                                        control(if (it) "enable" else "disable")
                                    }
                                    SettingsSwitch("Open XrayT at login", login, count - 1, count, enabled = hasLauncher() || login) { enabled ->
                                        runCatching { launchAtLogin(enabled) }.onSuccess { login = enabled }
                                            .onFailure { notify("Could not change the login launcher.") }
                                    }
                                }
                                UpdateSettings(updates, prefs.autoUpdates) { save(prefs.copy(autoUpdates = it)) }
                            }
                        }
                    }
                ) {
                    if (busy && pending == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    SnackbarHost(
                        hostState = snackbars,
                        modifier = Modifier.align(Alignment.BottomCenter).widthIn(max = 520.dp).padding(12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopLayout(
    compact: Boolean,
    page: Page,
    navigate: (Page) -> Unit,
    connection: @Composable () -> Unit,
    content: @Composable () -> Unit,
    overlay: @Composable BoxScope.() -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Row(Modifier.fillMaxSize()) {
                if (!compact || page == Page.Connect) {
                    Box(Modifier.fillMaxWidth(if (compact) 1f else .37f)) { connection() }
                }
                if (!compact) VerticalDivider()
                if (!compact || page != Page.Connect) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) { content() }
                }
            }
            overlay()
        }
        if (compact && page != Page.Settings) CompactNavigation(page, navigate)
    }
}

@Composable
private fun Apps(
    prefs: Preferences,
    save: (Preferences) -> Unit,
    notify: (String) -> Unit,
    onBack: (() -> Unit)?
) {
    val scope = rememberCoroutineScope()
    val known by produceState(emptyMap<String, String>()) {
        value = withContext(Dispatchers.IO) { launchers() }
    }
    val apps = remember(known, prefs.apps) {
        (prefs.apps + known.keys).map { path -> AppInfo(path, known[path] ?: File(path).name) }
    }
    AppRoutingPane(
        apps = apps,
        mode = prefs.mode,
        selected = prefs.apps,
        onModeChange = { save(prefs.copy(mode = it)) },
        onSelectionChange = { save(prefs.copy(apps = it)) },
        onBack = onBack,
        subtitle = "Experimental · Route traffic by executable path.",
        routingNote = "Reconnect to apply changes. With no apps selected, profile rules apply.",
        searchAction = {
            TextButton(onClick = {
                scope.launch {
                    try {
                        val file = chooseFile("Select executable") ?: return@launch
                        if (file.isFile && file.canExecute()) {
                            save(prefs.copy(apps = prefs.apps + file.canonicalPath))
                        } else {
                            notify("Choose an executable file.")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        notify("Could not add the executable.")
                    }
                }
            }) { Text("Add executable…") }
        }
    )
}
