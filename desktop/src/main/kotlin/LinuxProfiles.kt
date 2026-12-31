package app.xrayt

import androidx.compose.runtime.*
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.*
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

private fun chooseProfileFile(name: String? = null): File? {
    val picker = if (name == null) FileDialog(null as Frame?, "Import JSON file")
        else FileDialog(null as Frame?, "Export JSON", FileDialog.SAVE).apply { file = name }
    return try {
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
                val file = chooseProfileFile() ?: return@perform
                onImport(withContext(Dispatchers.IO) { readProfileFile(file) })
            }
        },
        export = { name, json ->
            perform {
                val file = chooseProfileFile(name) ?: return@perform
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
