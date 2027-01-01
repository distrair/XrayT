@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.xrayt

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import libXray.LibXray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import javax.net.ssl.SSLException

private const val REPO = "distrair/XrayT"
private val tagPattern = Regex("""v([0-9]+)\.([0-9]+)\.([0-9]+)""")

internal data class UpdateAsset(val tag: String, val name: String, val size: Long, val digest: String)

private fun version(tag: String) = requireNotNull(tagPattern.matchEntire(tag))
    .groupValues.drop(1).map { it.toInt() }

internal fun availableUpdates(json: JSONObject, installed: String, names: (String) -> List<String>): List<UpdateAsset> {
    require(!json.getBoolean("draft") && !json.getBoolean("prerelease"))
    val tag = json.getString("tag_name")
    val latest = version(tag)
    if (installed != "Development") {
        val current = version(installed)
        val change = latest.indices.firstOrNull { latest[it] != current[it] } ?: return emptyList()
        if (latest[change] < current[change]) return emptyList()
    }
    val assets = json.getJSONArray("assets")
    val allowed = names(tag)
    return (0 until assets.length()).mapNotNull { i ->
        val asset = assets.getJSONObject(i)
        val name = asset.getString("name")
        if (name !in allowed) return@mapNotNull null
        val size = asset.getLong("size")
        val digest = asset.getString("digest")
        require(size in 1..536870912L && digest.matches(Regex("sha256:[0-9a-f]{64}")))
        UpdateAsset(tag, name, size, digest.removePrefix("sha256:"))
    }.also { check(it.isNotEmpty()) { "No compatible download for $tag." } }
}

private suspend fun <T> request(url: String, onRetry: () -> Unit = {}, read: (InputStream) -> T): T =
    retryNetwork(onRetry) { httpGet(url) { it.inputStream.use(read) } }

private fun releaseUrl(asset: UpdateAsset) =
    "https://github.com/$REPO/releases/download/${asset.tag}/${asset.name}"

internal suspend fun <T> releaseDownload(asset: UpdateAsset, suffix: String, read: (InputStream) -> T): T =
    request(releaseUrl(asset) + suffix, read = read)

internal fun copyUpdate(input: InputStream, output: OutputStream?, asset: UpdateAsset, progress: (Int) -> Unit) {
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(65536)
    var total = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        total += n
        check(total <= asset.size) { "Unexpected download size." }
        hash.update(buffer, 0, n)
        output?.write(buffer, 0, n)
        progress((100 * total / asset.size).toInt())
    }
    check(total == asset.size && hash.digest().joinToString("") { "%02x".format(it) } == asset.digest) {
        "Download verification failed."
    }
}

internal fun updateError(error: Exception): String = when (error) {
    is UnknownHostException, is SocketException ->
        "Couldn’t reach GitHub. Check your internet connection and try again."
    is SocketTimeoutException -> "GitHub took too long to respond. Try again."
    is SSLException -> "Couldn’t establish a secure connection to GitHub. Check your device clock and network."
    is UpdateHttpError -> when {
        error.rateLimited -> "GitHub’s request limit was reached. Try again later."
        error.code == 403 -> "GitHub denied access to the update. Try again later."
        error.code == 404 -> "GitHub couldn’t find the requested release or file. Check for updates again later."
        error.code == 408 -> "GitHub timed out. Try again."
        error.code in 500..599 -> "GitHub is temporarily unavailable. Try again later."
        else -> "GitHub returned HTTP ${error.code}. Try again later."
    }
    is org.json.JSONException, is IllegalArgumentException -> "Couldn’t read the release information from GitHub. Try again later."
    is java.io.EOFException -> "Download interrupted. Try again to resume."
    is java.nio.file.FileSystemException -> "Couldn’t save the update. Check available storage and file permissions."
    is java.security.GeneralSecurityException -> "Couldn’t verify the update signature. Check for updates again later."
    is IllegalStateException -> error.message?.takeIf { it.isNotBlank() } ?: "Update failed. Try again."
    else -> "Update failed. Try again."
}

internal class Updates(
    private val scope: CoroutineScope,
    val installed: String,
    private val names: (String) -> List<String>
) {
    var status by mutableStateOf("")
    var fraction by mutableStateOf<Float?>(null)
    var busy by mutableStateOf(false)
    var choices by mutableStateOf(emptyList<UpdateAsset>())
    var show by mutableStateOf(false)
    var ready by mutableStateOf<File?>(null)

    private fun runTask(message: String, block: suspend () -> Unit) = scope.launch {
        if (busy) return@launch
        busy = true
        status = message
        try { block() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { status = updateError(e) }
        finally { fraction = null; busy = false }
    }

    fun check() = runTask("Checking GitHub…") {
        show = false
        choices = emptyList()
        ready = null
        choices = withContext(Dispatchers.IO) {
            request("https://api.github.com/repos/$REPO/releases/latest", onRetry = {
                status = "Retrying the update check…"
            }) { stream ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    require(out.size() + n <= 1024 * 1024)
                    out.write(buffer, 0, n)
                }
                availableUpdates(JSONObject(out.toString("UTF-8")), installed, names)
            }
        }
        show = choices.isNotEmpty()
        status = if (show) "XrayT ${choices.first().tag} is available." else "XrayT is up to date."
    }

    fun download(
        asset: UpdateAsset,
        root: File,
        validate: (File, UpdateAsset) -> Unit = { _, _ -> },
        onVerified: suspend (File) -> Unit = {}
    ) = runTask("Downloading…") {
        ready = null
        val file = withContext(Dispatchers.IO) {
            val directory = root.resolve(asset.tag)
            directory.mkdirs()
            val target = directory.resolve(asset.name)
            if (target.exists()) {
                status = "Verifying saved download…"
                try {
                    target.inputStream().use { copyUpdate(it, null, asset) {} }
                } catch (_: Exception) {
                    error("Remove the invalid file at ${target.absolutePath} and try again.")
                }
                validate(target, asset)
                return@withContext target
            }
            val tmp = File.createTempFile("update", if (asset.name.endsWith(".apk")) ".apk" else ".part", directory)
            try {
                transferUpdate(releaseUrl(asset), asset, directory, tmp) { progress ->
                    fraction = progress?.fraction
                    status = progress?.label ?: "Verifying download…"
                }
                validate(tmp, asset)
                java.nio.file.Files.move(tmp.toPath(), target.toPath())
                target
            } finally { tmp.delete() }
        }
        ready = file
        status = "Download verified."
        onVerified(file)
    }
}

internal val xrayVersion by lazy {
    runCatching {
        val request = JSONObject().put("apiVersion", LibXray.LibXrayAPIVersion)
            .put("method", "xrayVersion").put("payload", JSONObject())
        JSONObject(LibXray.invoke(request.toString())).getJSONObject("data").getString("version")
    }.getOrDefault("Unavailable")
}

@Composable
internal fun UpdateProgress(updates: Updates) {
    val progress = updates.fraction
    if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun UpdateSettings(
    updates: Updates,
    automatic: Boolean,
    appVersion: String = updates.installed,
    change: (Boolean) -> Unit
) {
    val coreVersion by produceState("…") {
        value = withContext(Dispatchers.IO) { xrayVersion }
    }
    SettingsGroup("Updates") {
        val count = if (updates.choices.isEmpty()) 2 else 3
        SettingsSwitch("Check GitHub at startup", automatic, 0, count, change = change)
        SegmentedListItem(
            onClick = { updates.check() },
            enabled = !updates.busy,
            colors = settingsItemColors(),
            shapes = ListItemDefaults.segmentedShapes(1, count),
            supportingContent = if (updates.status.isEmpty()) null else ({ Text(updates.status) }),
            leadingContent = { Icon(Icons.Filled.Refresh, contentDescription = null) }
        ) { Text("Check for updates") }
        if (updates.choices.isNotEmpty()) {
            SegmentedListItem(
                onClick = { updates.show = true },
                colors = settingsItemColors(),
                shapes = ListItemDefaults.segmentedShapes(2, count),
                leadingContent = { Icon(Icons.Filled.Info, contentDescription = null) }
            ) { Text("View update") }
        }
    }
    SettingsGroup("Versions") {
        SegmentedListItem(
            colors = settingsItemColors(),
            shapes = ListItemDefaults.segmentedShapes(0, 2),
            trailingContent = { Text(appVersion) }
        ) { Text("XrayT") }
        SegmentedListItem(
            colors = settingsItemColors(),
            shapes = ListItemDefaults.segmentedShapes(1, 2),
            trailingContent = { Text(coreVersion) }
        ) { Text("Xray") }
    }
}

@Composable
internal fun PackageUpdateDialog(
    updates: Updates,
    asset: UpdateAsset,
    instructions: String,
    installed: Boolean = false,
    readyToInstall: Boolean = false,
    confirm: () -> Unit
) {
    if (!updates.show) return
    val action = when {
        installed -> "Restart"
        readyToInstall -> "Install"
        else -> "Update"
    }
    AlertDialog(
        onDismissRequest = { if (!updates.busy) updates.show = false },
        title = { Text(if (installed) "Update installed" else "Update to ${asset.tag}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(updates.status)
                when {
                    updates.busy -> UpdateProgress(updates)
                    readyToInstall -> Text(asset.name)
                    !installed -> Text("Download ${asset.name} (${(asset.size + 1048575) / 1048576} MB). $instructions")
                }
            }
        },
        confirmButton = { Button(enabled = !updates.busy, onClick = confirm) { Text(action) } },
        dismissButton = { TextButton(enabled = !updates.busy, onClick = { updates.show = false }) { Text("Later") } }
    )
}

@Composable
internal fun UpdateDialog(
    updates: Updates, directory: File, action: String,
    open: (File) -> Unit
) {
    if (!updates.show || updates.choices.isEmpty()) return
    val file = updates.ready
    AlertDialog(
        onDismissRequest = { updates.show = false },
        title = { Text("Update to ${updates.choices.first().tag}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(updates.status)
                if (updates.busy) UpdateProgress(updates)
                else if (file == null) for (asset in updates.choices) {
                    TextButton(onClick = { updates.download(asset, directory) }) {
                        Text("Download ${asset.name} (${(asset.size + 1048575) / 1048576} MB)")
                    }
                } else Text(if (file.name.endsWith(".apk")) file.name else file.absolutePath)
            }
        },
        confirmButton = {
            if (file != null) Button(onClick = {
                try { open(file) }
                catch (_: Exception) { updates.status = "Could not open ${file.absolutePath}." }
            }) { Text(action) }
        },
        dismissButton = { TextButton(onClick = { updates.show = false }) { Text("Later") } }
    )
}
