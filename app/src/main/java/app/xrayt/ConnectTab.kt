package app.xrayt

import android.content.Context
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun isReducedMotionEnabled(context: Context): Boolean = runCatching {
    val resolver = context.contentResolver
    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f ||
        Settings.Global.getFloat(resolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) == 0f
}.getOrDefault(false)

@Composable
fun ConnectTab(
    store: Store,
    subs: List<Subscription>,
    selection: Pair<String?, Int>,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    scope: CoroutineScope,
    openApps: (() -> Unit)?,
    openSettings: () -> Unit
) {
    val active by XrayVpnService.activeProfile.collectAsState()
    val running = active != null
    val err by XrayVpnService.lastError.collectAsState()
    val ctx = LocalContext.current
    val reducedMotion = remember(ctx) { isReducedMotionEnabled(ctx) }

    var transientState by remember { mutableStateOf<ConnectionState?>(null) }
    LaunchedEffect(running, err) {
        transientState = null
    }
    LaunchedEffect(transientState) {
        if (transientState != null) {
            delay(5_000)
            transientState = null
        }
    }

    val connectionState = when {
        transientState != null -> transientState!!
        running -> ConnectionState.Connected
        else -> ConnectionState.Disconnected
    }

    var geoAuto by remember { mutableStateOf(store.geoAuto) }
    var geoTs by remember { mutableLongStateOf(store.geoUpdated) }
    DisposableEffect(store) {
        geoTs = store.geoUpdated
        onDispose(store.observeGeoUpdated { geoTs = it })
    }
    var geoBusy by remember { mutableStateOf(false) }
    val selected = subs.firstOrNull { it.id == selection.first }
    val header = connectionHeader(active, selected, selection.second, "No profile selected")
    val sub = subs.firstOrNull { it.id == header.subscriptionId }

    ConnectionPane(
        title = header.name,
        subtitle = sub?.name?.ifBlank { sub.url.ifBlank { "Imported profiles" } }
            ?: if (running) "" else if (openApps != null) "Choose a profile" else "Choose a profile from Subscriptions",
        state = connectionState,
        reducedMotion = reducedMotion,
        error = err,
        geo = GeoFilesState(geoAuto, geoTs, geoBusy),
        openSettings = openSettings,
        openApps = openApps,
        onGeoUpdate = {
            scope.launch {
                geoBusy = true
                try {
                    withContext(Dispatchers.IO) { GeoUpdater.update(ctx) }
                    geoTs = store.geoUpdated
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Toast.makeText(ctx, e.message ?: "Geo update failed", Toast.LENGTH_LONG).show()
                } finally {
                    geoBusy = false
                }
            }
        },
        onGeoAuto = {
            geoAuto = it
            store.geoAuto = it
            GeoUpdater.schedule(ctx, it)
        },
        onToggle = {
            if (connectionState == ConnectionState.Connected) {
                transientState = ConnectionState.Disconnecting
                onDisconnect()
            } else {
                transientState = ConnectionState.Connecting
                onConnect()
            }
        }
    )
}
