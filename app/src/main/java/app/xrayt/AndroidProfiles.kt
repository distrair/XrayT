package app.xrayt

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SubsTab(
    subs: List<Subscription>,
    save: (List<Subscription>) -> Unit,
    selection: Pair<String?, Int>,
    select: (String?, Int) -> Unit,
    collapseHeader: Boolean
) {
    val ctx = LocalContext.current
    val active by XrayVpnService.activeProfile.collectAsState()
    val running = active != null
    ProfilesPane(subs, { updated, active ->
        if (selection != active) select(active.first, active.second)
        save(updated)
    }, selection, select, collapseHeader, running) { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show() }
}

@Composable
internal fun ProfileMenuBackHandler(enabled: Boolean, dismiss: () -> Unit) {
    BackHandler(enabled, dismiss)
}

@Composable
internal fun rememberProfileActions(notify: (String) -> Unit, onImport: (String) -> Unit): ProfileActions {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingJsonExport by remember { mutableStateOf<String?>(null) }
    val jsonExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val jsonToWrite = pendingJsonExport
        pendingJsonExport = null
        if (uri != null && jsonToWrite != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        ctx.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)
                            ?.use { it.write(jsonToWrite) }
                            ?: error("Could not write to the selected file")
                    }
                    Toast.makeText(ctx, "Exported profile JSON", Toast.LENGTH_SHORT).show()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Toast.makeText(ctx, e.message ?: "Could not export JSON file", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    val jsonPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val body = withContext(Dispatchers.IO) {
                        ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)
                            ?.use { it.readText() } ?: error("Could not read the selected file")
                    }
                    onImport(body)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    notify(e.message ?: "Could not import JSON file")
                }
            }
        }
    }
    return ProfileActions(
        open = { jsonPicker.launch(arrayOf("*/*")) },
        export = { name, json ->
            pendingJsonExport = json
            jsonExporter.launch(name)
        },
        copy = { label, text ->
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
            notify("Copied to clipboard")
        }
    )
}
