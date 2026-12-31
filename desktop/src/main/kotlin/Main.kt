@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.xrayt

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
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
import java.awt.datatransfer.StringSelection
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

private enum class Operation { Ping, Refresh, Other }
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
    var operation by remember { mutableStateOf<Operation?>(null) }
    val busy = operation != null
    var adding by remember { mutableStateOf(false) }
    var pings by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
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
    fun task(kind: Operation = Operation.Other, block: suspend () -> Unit) {
        if (operation != null) return
        operation = kind
        message = ""
        scope.launch {
            try { block() }
            catch (e: Exception) { message = e.message ?: "Operation failed" }
            catch (e: LinkageError) { message = "Cannot load libXray. Rebuild the Linux distribution." }
            finally { operation = null }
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
    fun update(item: Subscription) = task(if (item.id == sub?.id) Operation.Refresh else Operation.Other) {
        val configs = withContext(Dispatchers.IO) { Fetcher.fetch(item) }
        require(configs.isNotEmpty()) { "Subscription returned no profiles" }
        val next = item.copy(configs = configs, updatedAt = System.currentTimeMillis())
        if (prefs.subs.any { it.id == item.id })
            save(prefs.replace(prefs.subs.map { if (it.id == item.id) next else it }))
        else save(prefs.copy(subs = prefs.subs + next, id = next.id, index = 0))
    }

    MaterialExpressiveTheme(typography = remember { desktopTypography() }, colorScheme = if (prefs.dark) darkColorScheme(
        background = Color(0xff141218), surface = Color(0xff141218),
        primary = Color(0xffd0bcff), onPrimary = Color(0xff381e72)
    ) else lightColorScheme()) {
        Surface(Modifier.fillMaxSize()) {
            Column {
                if (operation == Operation.Other && pending == null) LinearProgressIndicator(Modifier.fillMaxWidth())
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
                    Column(Modifier.weight(1f).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (page != Page.Profiles) TextButton({ page = Page.Profiles }) { Text("← Back") }
                            Text(when(page) {
                                Page.Profiles -> "Your profiles"
                                Page.Settings -> "Settings"
                                Page.Apps -> "App routing"
                            }, style = MaterialTheme.typography.headlineSmall)
                        }
                        when (page) {
                            Page.Settings -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                            Page.Apps -> Apps(prefs, ::save)
                            Page.Profiles -> Profiles(prefs, operation, adding, pings, ::save, { adding = true }, {
                                if (sub != null) update(sub)
                            }, {
                                if (sub != null) task(Operation.Ping) {
                                    val results = withContext(Dispatchers.IO) { XrayPinger.ping(sub.configs) }
                                    pings = sub.configs.zip(results.map { it.delayMs?.let { ms -> "$ms ms" } ?: "Failed" }).toMap()
                                }
                            })
                        }
                    }
                }
            }
        }
        if (adding) Import({ adding = false }) { input, name ->
            adding = false
            if (input.startsWith("https://") || input.startsWith("http://"))
                update(Subscription(url = input, name = name.ifBlank { runCatching { java.net.URI.create(input).host }.getOrNull() ?: "Subscription" }))
            else task {
                val configs = withContext(Dispatchers.IO) { Fetcher.parse(input) }
                require(configs.isNotEmpty() && configs.all(::hasConnectionData)) { "No usable proxy profiles" }
                val next = addLocalProfiles(prefs.subs, configs)
                save(prefs.copy(subs = next, id = next.first(::isLocalProfilesSub).id,
                    index = next.first(::isLocalProfilesSub).configs.size - configs.size))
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
private fun Import(close: () -> Unit, submit: (String,String) -> Unit) {
    var input by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, title = { Text("Add profiles") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(),
                label = { Text("Subscription URL, share links or JSON") }, minLines = 4, maxLines = 8)
            OutlinedTextField(name, { name = it }, label = { Text("Subscription name (optional)") }, singleLine = true)
            TextButton({
                val picker = FileDialog(null as Frame?, "Open profiles")
                picker.isVisible = true
                picker.files.firstOrNull()?.let { file ->
                    input = runCatching { require(file.length() <= Fetcher.MAX_BODY_BYTES); file.readText() }.getOrDefault("")
                }
                picker.dispose()
            }) { Text("Open file…") }
        }
    }, confirmButton = { Button({ submit(input.trim(), name.trim()) }, enabled = input.isNotBlank()) { Text("Add") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}

@Composable
private fun Profiles(prefs: Preferences, operation: Operation?, adding: Boolean, pings: Map<String,String>,
                     save: (Preferences) -> Unit, add: () -> Unit, update: () -> Unit, ping: () -> Unit) {
    val busy = operation != null
    val sub = prefs.sub
    var menu by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf<String?>(null) }
    share?.let { raw ->
        val text = remember(raw) { runCatching { Fetcher.convertXrayJsonToShareLink(raw) }.getOrNull() ?: raw }
        val qr = remember(text) { runCatching { QrCode.encode(text) }.getOrNull() }
        AlertDialog(onDismissRequest = { share = null }, title = { Label(profileTitle(raw)) }, text = {
            if (qr == null) Text("This profile is too large for a QR code.")
            else Canvas(Modifier.fillMaxWidth().aspectRatio(1f).background(Color.White)) {
                val step = (size.width / (qr.size + 8)).toInt().toFloat()
                val pad = ((size.width - qr.size * step) / 2).toInt().toFloat()
                for (y in 0 until qr.size) for (x in 0 until qr.size) {
                    if (qr[x,y]) drawRect(Color.Black, Offset(pad+x*step, pad+y*step), Size(step,step))
                }
            }
        }, confirmButton = { TextButton({
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
            share = null
        }) { Text(if (text == raw) "Copy JSON" else "Copy link") } },
            dismissButton = { TextButton({ share = null }) { Text("Close") } })
    }
    var remove by remember { mutableStateOf(false) }
    if (remove && sub != null) AlertDialog(onDismissRequest = { remove = false },
        title = { Text("Remove " + sub.name + " and all its profiles?") },
        confirmButton = { TextButton({
            remove = false
            save(prefs.replace(prefs.subs - sub))
        }) { Text("Remove") } }, dismissButton = { TextButton({ remove = false }) { Text("Cancel") } })
    if (sub != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.weight(1f)) {
            TextButton({ menu = true }) { Label(sub.name + " ▾") }
            DropdownMenu(menu, { menu = false }) {
                prefs.subs.forEach { item ->
                    DropdownMenuItem({ Label(item.name) }, {
                        save(prefs.copy(id = item.id, index = 0))
                        menu = false
                    })
                }
                HorizontalDivider()
                DropdownMenuItem({ Text("Remove group…") }, { menu = false; remove = true }, enabled = !busy)
            }
        }
        OutlinedButton(ping, enabled = !busy) {
            if (operation == Operation.Ping) LoadingIndicator(Modifier.size(16.dp)) else Text("Ping all")
        }
        if (!isLocalProfilesSub(sub)) OutlinedButton(update, enabled = !busy) {
            if (operation == Operation.Refresh) LoadingIndicator(Modifier.size(16.dp)) else Text("Update")
        }
    }
    Box(Modifier.fillMaxSize()) {
        if (sub == null) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Add your first profile", style = MaterialTheme.typography.titleLarge)
            Text("Import a subscription, share link or JSON file.")
            Button(add, Modifier.padding(16.dp), enabled = !busy) { Text("Add profiles") }
        } else {
            val scroll = key(sub.id) { androidx.compose.foundation.lazy.rememberLazyListState() }
            LazyColumn(Modifier.fillMaxSize().padding(end = 10.dp), state = scroll,
                contentPadding = PaddingValues(bottom = 78.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(sub.configs) { i, raw ->
                    var options by remember(raw) { mutableStateOf(false) }
                    val selected = prefs.index == i
                    SegmentedListItem(
                        selected = selected,
                        onClick = { save(prefs.copy(id = sub.id, index = i)) },
                        shapes = ListItemDefaults.segmentedShapes(index = i, count = sub.configs.size),
                        leadingContent = { RadioButton(selected, null) },
                        supportingContent = { Label(profileProtocolLabel(raw).orEmpty()) },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Label(pings[raw].orEmpty())
                                Box {
                                    IconButton({ options = true }) { Text("⋮", fontSize = 22.sp) }
                                    DropdownMenu(options, { options = false }) {
                                        DropdownMenuItem({ Text("Share profile…") }, { options = false; share = raw })
                                        DropdownMenuItem({ Text("Copy JSON") }, {
                                            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(raw), null)
                                            options = false
                                        })
                                        DropdownMenuItem({ Text("Remove profile") }, {
                                            options = false
                                            save(prefs.replace(removeProfile(prefs.subs, sub.id, i)))
                                        }, enabled = !busy)
                                    }
                                }
                            }
                        }
                    ) {
                        Label(profileTitle(raw))
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            Box(Modifier.align(Alignment.BottomEnd).padding(10.dp)) {
                ToggleFloatingActionButton(
                    checked = adding,
                    onCheckedChange = { if (!busy && it) add() },
                    modifier = Modifier.semantics { contentDescription = "Add profiles" }
                ) {
                    val tint = LocalContentColor.current
                    val angle = if (checkedProgress > .5f) 45f else 0f
                    Canvas(Modifier.animateIcon(checkedProgress = { checkedProgress })) {
                        rotate(angle) {
                            val radius = size.minDimension * .34f
                            val stroke = size.minDimension / 12
                            drawLine(tint, center - Offset(radius, 0f), center + Offset(radius, 0f), stroke)
                            drawLine(tint, center - Offset(0f, radius), center + Offset(0f, radius), stroke)
                        }
                    }
                }
            }
        }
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
