package app.xrayt

import androidx.compose.runtime.*
import androidx.compose.ui.awt.ComposeWindow
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.*
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.sync.Mutex
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import javax.swing.JFileChooser
import javax.swing.JOptionPane

@Composable
internal fun ProfileMenuBackHandler(enabled: Boolean, dismiss: () -> Unit) {
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = enabled,
        onBackCompleted = dismiss
    )
}

private val pickerLock = Mutex()

internal suspend fun chooseFile(title: String, saveAs: String? = null): File? {
    if (!pickerLock.tryLock()) return null
    try {
        val parent = withContext(Dispatchers.Swing) {
            val window = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow as? ComposeWindow
            if (window != null && window.isDisplayable && window.toolkit.javaClass.name == "sun.awt.X11.XToolkit") {
                "x11:${window.windowHandle.toString(16)}"
            } else ""
        }
        val path = portalPath(parent, title, saveAs) ?: return swingFile(title, saveAs)
        return path.takeIf { it.isNotEmpty() }?.let(::File)
    } finally {
        pickerLock.unlock()
    }
}

// A missing portal returns null. A cancelled request returns an empty path.
private suspend fun portalPath(parent: String, title: String, saveAs: String?): String? =
    withContext(Dispatchers.IO) {
        val jar = File(ProfileActions::class.java.protectionDomain.codeSource.location.toURI())
        val helper = jar.parentFile.resolve("xrayt-picker")
        if (!helper.canExecute()) return@withContext null
        val process = ProcessBuilder(helper.absolutePath, parent, title, saveAs.orEmpty())
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            when (runInterruptible { process.waitFor() }) {
                0 -> process.inputStream.use { it.readBytes().decodeToString() }
                2 -> null
                else -> error("The desktop file chooser failed.")
            }
        } finally {
            process.destroy()
        }
    }

// Dispatch a fresh Swing event after Compose finishes the button release.
// Never use the in-process GTK-backed AWT FileDialog.
private suspend fun swingFile(title: String, saveAs: String?): File? =
    withContext(Dispatchers.Swing) {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
        val picker = object : JFileChooser() {
            override fun approveSelection() {
                if (dialogType == SAVE_DIALOG && selectedFile?.isFile == true) {
                    val choice = JOptionPane.showConfirmDialog(
                        this, "Replace the existing file?", "Export JSON",
                        JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE
                    )
                    if (choice != JOptionPane.YES_OPTION) return
                }
                super.approveSelection()
            }
        }
        picker.dialogTitle = title
        val result = if (saveAs == null) {
            picker.showOpenDialog(owner)
        } else {
            picker.selectedFile = File(picker.currentDirectory, saveAs)
            picker.showSaveDialog(owner)
        }
        if (result == JFileChooser.APPROVE_OPTION) picker.selectedFile else null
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
