package app.xrayt

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import libXray.LibXray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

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

private fun <T> request(url: String, read: (InputStream) -> T): T {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10000
        connection.readTimeout = 30000
        connection.setRequestProperty("User-Agent", "XrayT-Updater")
        check(connection.responseCode == 200) { "GitHub returned HTTP ${connection.responseCode}." }
        return connection.inputStream.use(read)
    } finally { connection.disconnect() }
}

internal fun <T> releaseDownload(asset: UpdateAsset, suffix: String = "", read: (InputStream) -> T): T =
    request("https://github.com/$REPO/releases/download/${asset.tag}/${asset.name}$suffix", read)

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

internal class Updates(
    private val scope: CoroutineScope,
    val installed: String,
    private val names: (String) -> List<String>
) {
    var status by mutableStateOf("")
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
        catch (e: Exception) { status = e.message ?: "Update failed. Try again." }
        finally { busy = false }
    }

    fun check() = runTask("Checking GitHub…") {
        show = false
        choices = emptyList()
        ready = null
        choices = withContext(Dispatchers.IO) {
            request("https://api.github.com/repos/$REPO/releases/latest") { stream ->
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
            val job = currentCoroutineContext().job
            try {
                releaseDownload(asset) { input ->
                    tmp.outputStream().use { output ->
                        copyUpdate(input, output, asset) {
                            job.ensureActive()
                            status = "Downloading… $it%"
                        }
                    }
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
internal fun UpdateSettings(
    updates: Updates,
    automatic: Boolean,
    appVersion: String = updates.installed,
    change: (Boolean) -> Unit
) {
    val coreVersion by produceState("…") {
        value = withContext(Dispatchers.IO) { xrayVersion }
    }
    Text("Updates", style = MaterialTheme.typography.titleMedium)
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("XrayT · $appVersion")
            Text("Xray · $coreVersion")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Check GitHub at startup", Modifier.weight(1f))
                Switch(automatic, change)
            }
            if (updates.status.isNotEmpty()) Text(updates.status)
            Row {
                TextButton(onClick = { updates.check() }, enabled = !updates.busy) {
                    Text("Check for updates")
                }
                if (updates.choices.isNotEmpty()) TextButton(onClick = { updates.show = true }) { Text("View") }
            }
        }
    }
}

@Composable
internal fun UpdateDialog(
    updates: Updates, directory: File, action: String,
    validate: (File, UpdateAsset) -> Unit = { _, _ -> },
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
                if (updates.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (file == null) for (asset in updates.choices) {
                    TextButton(onClick = { updates.download(asset, directory, validate) }) {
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
