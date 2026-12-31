package app.xrayt

import androidx.compose.runtime.*
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.*
import kotlinx.coroutines.swing.Swing
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

@Composable
internal fun ProfileMenuBackHandler(enabled: Boolean, dismiss: () -> Unit) {
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = enabled,
        onBackCompleted = dismiss
    )
}

// A modal AWT dialog pumps events. Post it to a new Swing event so Compose
// finishes dispatching the click before the nested event loop starts.
internal suspend fun chooseFile(title: String, saveAs: String? = null): File? =
    withContext(Dispatchers.Swing) {
        val mode = if (saveAs == null) FileDialog.LOAD else FileDialog.SAVE
        val picker = FileDialog(null as Frame?, title, mode)
        try {
            if (saveAs != null) picker.file = saveAs
            picker.isVisible = true
            picker.files.firstOrNull()
        } finally {
            picker.dispose()
        }
    }

internal fun readProfileFile(file: File): String {
    val bytes = file.inputStream().use { it.readNBytes(Fetcher.MAX_BODY_BYTES + 1) }
    require(bytes.size <= Fetcher.MAX_BODY_BYTES) { "Profile file exceeds 8 MB" }
    return bytes.decodeToString()
}

@Composable
internal fun rememberProfileActions(notify: (String) -> Unit, onImport: (String) -> Unit): ProfileActions {
    val scope = rememberCoroutineScope()
    fun perform(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(e.message ?: "Profile action failed")
            }
        }
    }
    return ProfileActions(
        open = {
            perform {
                val file = chooseFile("Import JSON file") ?: return@perform
                onImport(withContext(Dispatchers.IO) { readProfileFile(file) })
            }
        },
        export = { name, json ->
            perform {
                val file = chooseFile("Export JSON", name) ?: return@perform
                withContext(Dispatchers.IO) { writePrivateJson(file, json) }
                notify("Exported profile JSON")
            }
        },
        copy = { _, text ->
            perform {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
                notify("Copied to clipboard")
            }
        }
    )
}
