@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.xrayt

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.io.File

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "XrayT",
        state = rememberWindowState(width = 1000.dp, height = 680.dp)) {
        window.minimumSize = java.awt.Dimension(740, 490)
        Desktop()
    }
}

private enum class Page { Profiles, Settings, Apps }

@Composable
internal fun Desktop(initial: Preferences? = null) {
    val loaded = remember { runCatching { initial ?: Preferences.load() } }
    if (loaded.isFailure) {
        Text("Cannot read profiles.json. Restore the file before reopening XrayT.")
        return
    }
    var prefs by remember { mutableStateOf(loaded.getOrThrow()) }
    var status by remember { mutableStateOf(if (initial == null) Status() else Status("Disconnected", geoAuto = true)) }
    var page by remember { mutableStateOf(Page.Profiles) }
    var message by remember { mutableStateOf("") }
    val reducedMotion = remember {
        Toolkit.getDefaultToolkit().getDesktopProperty("gnome.Gtk/EnableAnimations") == 0
    }
    var pending by remember { mutableStateOf<ConnectionState?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lock = remember { Mutex() }
    val sub = prefs.sub
    val active = status.activeProfile != null
    val header = connectionHeader(status.activeProfile, sub, prefs.index, "Choose a profile")

    fun save(next: Preferences) {
        runCatching { next.save() }.onSuccess { prefs = next }
            .onFailure { message = "Could not save your settings." }
    }

    suspend fun send(action: String) = lock.withLock {
        val profile = if (action == "connect" || action == "enable") prefs.profile() else null
        status = withContext(Dispatchers.IO) { runCatching { command(action, profile) }.getOrDefault(Status()) }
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
        message = ""
        scope.launch {
            try { block() }
            catch (e: Exception) { message = e.message ?: "Operation failed" }
            catch (e: LinkageError) { message = "Cannot load libXray. Rebuild the Linux distribution." }
            finally { busy = false }
        }
    }
    fun control(action: String) = task {
        val previous = status.error
        pending = when (action) {
            "connect" -> ConnectionState.Connecting
            "disconnect" -> ConnectionState.Disconnecting
            else -> null
        }
        try { send(action) } finally { pending = null }
        if (action != "connect" && status.error != previous) message = status.error
    }
    MaterialExpressiveTheme(typography = remember { desktopTypography() }, colorScheme = if (prefs.dark) darkColorScheme(
        background = Color(0xff141218), surface = Color(0xff141218),
        primary = Color(0xffd0bcff), onPrimary = Color(0xff381e72)
    ) else lightColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                if (busy && pending == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotBlank()) Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    TextButton({ message = "" }) { Text("Dismiss") }
                }
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth(.37f)) {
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
                            error = if (!available) "Install or start xrayt.service to connect."
                                else status.error.takeUnless { it == message },
                            geo = GeoFilesState(status.geoAuto, status.geoUpdated, status.geoUpdating,
                                status.geoError, !busy && available),
                            openSettings = { page = Page.Settings },
                            openApps = { page = Page.Apps },
                            onGeoUpdate = { control("geo-update") },
                            onGeoAuto = { control(if (it) "geo-auto" else "geo-manual") },
                            onToggle = { control(if (active) "disconnect" else "connect") }
                        )
                    }
                    VerticalDivider()
                    if (page == Page.Profiles) {
                        Box(Modifier.weight(1f)) {
                            ProfilesPane(
                                subs = prefs.subs,
                                save = { updated, selected ->
                                    val id = selected.first ?: sub?.id?.takeIf { old -> updated.any { it.id == old } }
                                    save(prefs.copy(subs = updated, id = id, index = selected.second))
                                },
                                selection = sub?.id to prefs.index,
                                select = { id, index -> save(prefs.copy(id = id, index = index)) },
                                wide = false,
                                allowBulkPaste = true,
                                vpnRunning = pending != null || active,
                                notify = { message = it }
                            )
                        }
                    } else Column(Modifier.weight(1f).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ page = Page.Profiles }) { Text("← Back") }
                            Text(if (page == Page.Settings) "Settings" else "App routing",
                                style = MaterialTheme.typography.headlineSmall)
                        }
                        if (page == Page.Settings) {
                            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                val auto = status.startup.isNotBlank()
                                Toggle("Connect on system startup", auto, !busy && status.state != "Service unavailable" && (auto || prefs.raw != null)) {
                                    control(if (it) "enable" else "disable")
                                }
                                Text(if (auto) "Startup profile · " + status.startup else
                                    "Enabling saves the selected profile and routing in the system service for use before login.")
                                if (auto) OutlinedButton({ control("enable") }, enabled = prefs.raw != null && !busy) {
                                    Text("Replace with current selection")
                                }
                                HorizontalDivider()
                                var login by remember { mutableStateOf(launchesAtLogin()) }
                                Toggle("Open XrayT at login", login, hasLauncher() || login) { enabled ->
                                    runCatching { launchAtLogin(enabled) }.onSuccess { login = enabled }
                                        .onFailure { message = "Could not change the login launcher." }
                                }
                                Toggle("Dark theme", prefs.dark) { save(prefs.copy(dark = it)) }
                                Text("Closing XrayT leaves an active VPN connected.")
                                Text("DNS uses Cloudflare via Xray. Startup settings take effect on service restart.")
                            }
                        } else Apps(prefs, ::save)
                    }
                }
            }
        }
    }
}

@Composable
private fun Label(value: String) {
    Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Toggle(label: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, change, enabled = enabled)
    }
}

@Composable
private fun Apps(prefs: Preferences, save: (Preferences) -> Unit) {
    var query by remember { mutableStateOf("") }
    val known by produceState(emptyMap<String,String>()) { value = withContext(Dispatchers.IO) { launchers() } }
    Text("Experimental · Requires the optional app routing service configuration. Applies on reconnect. Leave empty to use profile rules.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppMode.entries.forEach { mode ->
            FilterChip(prefs.mode == mode, { save(prefs.copy(mode = mode)) },
                { Text(if (mode == AppMode.PROXY_SELECTED) "Proxy selected" else "Bypass selected") })
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true, label = { Text("Search apps") })
        TextButton({
            val picker = FileDialog(null as Frame?, "Select executable")
            picker.isVisible = true
            picker.files.firstOrNull()?.takeIf { it.isFile && it.canExecute() }?.let {
                save(prefs.copy(apps = prefs.apps + it.canonicalPath))
            }
            picker.dispose()
        }) { Text("Add executable…") }
    }
    val paths = (prefs.apps + known.keys).filter { it.contains(query,true) || known[it]?.contains(query,true) == true }
    LazyColumn {
        itemsIndexed(paths) { _, path ->
            Row(Modifier.fillMaxWidth().clickable {
                save(prefs.copy(apps = if (path in prefs.apps) prefs.apps - path else prefs.apps + path))
            }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(path in prefs.apps, null, Modifier.padding(end = 12.dp))
                Column {
                    Label(known[path] ?: File(path).name)
                    Label(path)
                }
            }
        }
    }
}
