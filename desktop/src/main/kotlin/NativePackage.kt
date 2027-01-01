package app.xrayt

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

private const val ADMIN = "/opt/xrayt/libexec/xrayt-admin"
internal enum class ServiceSetup {
    Missing, OutdatedRouting, RoutingDisabled, Ready;

    fun showAction(hasSelectedApps: Boolean) =
        this == Missing || this == OutdatedRouting || (this == RoutingDisabled && hasSelectedApps)

    companion object {
        fun detect(units: File = File("/etc/systemd/system")): ServiceSetup {
            if (!units.resolve("xrayt.socket").isFile) return Missing
            val routing = units.resolve("xrayt.service.d/app-routing.conf")
            if (!routing.isFile) return RoutingDisabled
            val current = runCatching {
                routing.useLines { lines ->
                    lines.any { it.startsWith("AmbientCapabilities=") &&
                        it.contains("CAP_SYS_PTRACE") && it.contains("CAP_DAC_READ_SEARCH") }
                }
            }.getOrDefault(false)
            return if (current) Ready else OutdatedRouting
        }
    }
}

internal data class NativePackage(val format: String, val tag: String, val key: String?) {
    fun assets(version: String) = linuxAssets(version).filter {
        it.endsWith(when (format) {
            "deb" -> ".deb"
            "rpm" -> ".rpm"
            "archlinux" -> ".pkg.tar.zst"
            else -> error("Unknown package format")
        })
    }

    companion object {
        fun installed(): NativePackage? {
            val jar = File(NativePackage::class.java.protectionDomain.codeSource.location.toURI())
            if (jar.parent != "/opt/xrayt/lib") return null
            val info = File("/opt/xrayt/package-info")
            if (!info.isFile || !File(ADMIN).canExecute()) return null
            val fields = info.readText().trim().split(" ")
            return NativePackage(fields[0], fields[1], fields.getOrNull(2))
        }
    }
}

private fun authorize(vararg args: String, input: File? = null) {
    val builder = ProcessBuilder("/usr/bin/pkexec", "--disable-internal-agent", ADMIN, *args)
        .redirectErrorStream(true)
    if (input != null) builder.redirectInput(input)
    val process = builder.start()
    val output = process.inputStream.bufferedReader().useLines { lines ->
        lines.fold("") { text, line -> (text + line + "\n").takeLast(500) }
    }
    when (process.waitFor()) {
        0 -> return
        126 -> error("Authentication cancelled.")
        127 -> error("Authorization failed. Check that a Polkit agent is running.")
        else -> error(output.trim().ifEmpty { "XrayT could not complete the operation." })
    }
}

internal fun verifySignature(key: String, asset: UpdateAsset, signature: ByteArray) {
    val pub = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(key)))
    val verifier = Signature.getInstance("Ed25519")
    verifier.initVerify(pub)
    verifier.update("${asset.digest}  ${asset.name}\n".toByteArray())
    check(signature.size == 64 && verifier.verify(signature)) { "Invalid XrayT package signature." }
}

@Composable
internal fun NativeSetup(state: ServiceSetup = ServiceSetup.Missing, dismiss: () -> Unit) {
    var appRouting by remember { mutableStateOf(state != ServiceSetup.RoutingDisabled) }
    var running by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!running) dismiss() },
        title = { Text("Set up VPN service") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Allow this account to control the machine-wide VPN and start its service at boot. Administrator approval is required.")
                Row(
                    Modifier.fillMaxWidth().toggleable(appRouting, enabled = !running, role = Role.Checkbox) {
                        appRouting = it
                    }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(appRouting, onCheckedChange = null, enabled = !running)
                    Text("Enable app routing", Modifier.padding(start = 12.dp))
                }
                Text("App routing lets the VPN service and Xray inspect processes across accounts and read files normally restricted by permissions (CAP_SYS_PTRACE and CAP_DAC_READ_SEARCH).")
                if (state != ServiceSetup.Missing) Text("Setup restarts the VPN service and interrupts active connections.")
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(enabled = !running, onClick = {
                running = true
                failure = null
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { authorize(if (appRouting) "setup" else "setup-no-app-routing") }
                        dismiss()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { failure = e.message }
                    finally { running = false }
                }
            }) { Text("Set up") }
        },
        dismissButton = { TextButton(enabled = !running, onClick = { dismiss() }) { Text("Later") } }
    )
}

@Composable
internal fun NativeUpdateDialog(pkg: NativePackage, updates: Updates, restart: () -> Unit) {
    val asset = updates.choices.singleOrNull() ?: return
    var installed by remember(asset.tag) { mutableStateOf(false) }
    if (!updates.show) return

    fun upgrade() {
        val cache = File(System.getProperty("user.home"), ".cache/xrayt/updates")
        updates.download(asset, cache) { file ->
            updates.status = "Verifying release signature…"
            val signature = withContext(Dispatchers.IO) {
                val sig = releaseDownload(asset, ".sig") { it.readNBytes(65) }
                verifySignature(checkNotNull(pkg.key), asset, sig)
                Base64.getEncoder().encodeToString(sig)
            }
            updates.status = "Waiting for authorization and package installation…"
            withContext(Dispatchers.IO) { authorize("upgrade", asset.tag, signature, input = file) }
            installed = true
            updates.status = "Restart XrayT to use ${asset.tag}."
            file.delete()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!updates.busy) updates.show = false },
        title = { Text(if (installed) "Update installed" else "Update to ${asset.tag}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(updates.status)
                if (updates.busy) UpdateProgress(updates)
                else if (!installed) Text("Download ${asset.name} (${(asset.size + 1048575) / 1048576} MB) and approve the upgrade. Restarting the VPN service interrupts active connections.")
            }
        },
        confirmButton = {
            Button(enabled = !updates.busy, onClick = {
                if (installed) {
                    try { restart() } catch (_: Exception) { updates.status = "Close and reopen XrayT manually." }
                } else upgrade()
            }) { Text(if (installed) "Restart" else "Update") }
        },
        dismissButton = { TextButton(enabled = !updates.busy, onClick = { updates.show = false }) { Text("Later") } }
    )
}
