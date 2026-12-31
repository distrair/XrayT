@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.xrayt

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.io.File
import java.text.DateFormat
import java.util.Date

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
                    Column(Modifier.fillMaxWidth(.37f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Label(prefs.raw?.let(::profileTitle) ?: "Choose a profile", true)
                                Label(sub?.name.orEmpty())
                            }
                            IconButton({ page = Page.Settings }, Modifier.semantics { contentDescription = "Settings" }) {
                                val tint = MaterialTheme.colorScheme.onSurfaceVariant
                                Canvas(Modifier.size(24.dp)) {
                                    val unit = size.width / 24
                                    drawCircle(tint, 7.5f * unit, style = Stroke(2 * unit))
                                    drawCircle(tint, 3 * unit, style = Stroke(2 * unit))
                                    repeat(8) { i ->
                                        rotate(i * 45f) {
                                            drawLine(tint, Offset(center.x, unit), Offset(center.x, 4 * unit), 3 * unit)
                                        }
                                    }
                                }
                            }
                        }
                        val active = status.state in listOf("Connected","Connecting")
                        val available = status.state != "Service unavailable"
                        val connection = pending ?: ConnectionState.entries.find { it.name == status.state }
                            ?: ConnectionState.Disconnected
                        ConnectionControls(
                            state = connection,
                            statusText = if (available) connection.status else status.state,
                            reducedMotion = reducedMotion,
                            buttonModifier = Modifier.fillMaxWidth(.85f).sizeIn(maxWidth = 266.dp).aspectRatio(1f),
                            spacing = 14.dp,
                            powerIcon = { PowerIcon() },
                            enabled = !busy && available && (active || prefs.raw != null),
                            onClick = { control(if (active) "disconnect" else "connect") }
                        )
                        if (!available) Text("Install or start xrayt.service to connect.", style = MaterialTheme.typography.bodySmall)
                        if (active && status.name != prefs.raw?.let(::profileTitle)) Label("Active · " + status.name)
                        if (status.error.isNotBlank() && status.error != message) {
                            ConnectionError(status.error)
                        }
                        TextButton({ page = Page.Apps }, Modifier.fillMaxWidth()) {
                            Text("App routing", Modifier.weight(1f))
                            Text("›", fontSize = 24.sp)
                        }
                        GeoFiles(status, !busy && available, ::control)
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
                                vpnRunning = pending != null || status.state in listOf("Connected", "Connecting"),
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
private fun Label(value: String, title: Boolean = false) {
    Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = if (title) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun PowerIcon() {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(40.dp)) {
        val unit = size.width / 24
        drawArc(tint, -55f, 290f, false, Offset(3 * unit, 4 * unit),
            Size(18 * unit, 18 * unit), style = Stroke(2 * unit, cap = StrokeCap.Round))
        drawLine(tint, Offset(center.x, 2 * unit), Offset(center.x, center.y), 2 * unit, StrokeCap.Round)
    }
}

@Composable
internal fun ConnectionError(error: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        SelectionContainer {
            Text(error, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun GeoFiles(status: Status, enabled: Boolean, control: (String) -> Unit) {
    val supported = status.geoAuto != null
    val updated = remember(status.geoUpdated) {
        if (status.geoUpdated > 0) DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(status.geoUpdated)) else null
    }
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Geo files", style = MaterialTheme.typography.titleMedium)
                    Text(when {
                        !supported && enabled -> "Update the service"
                        !supported -> "Service unavailable"
                        status.geoUpdating -> "Updating…"
                        updated != null -> "Updated $updated"
                        else -> "No files downloaded"
                    }, style = MaterialTheme.typography.bodySmall)
                }
                TextButton({ control("geo-update") }, enabled = enabled && supported && !status.geoUpdating) {
                    if (status.geoUpdating) LoadingIndicator(Modifier.size(24.dp)) else Text("Update")
                }
            }
            if (status.geoError.isNotBlank()) {
                Text(status.geoError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Toggle("Auto-update daily", status.geoAuto == true, enabled && supported) {
                control(if (it) "geo-auto" else "geo-manual")
            }
        }
    }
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
