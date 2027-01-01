package app.xrayt

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.nio.file.attribute.PosixFilePermissions

private val home = System.getProperty("user.home")
private val configDir = File(System.getenv("XDG_CONFIG_HOME") ?: "$home/.config", "xrayt")
private val stateFile = configDir.resolve("profiles.json")
private val autostart = configDir.parentFile.resolve("autostart/xrayt.desktop")
private val launcher = File("/usr/share/applications/xrayt.desktop")

internal fun linuxAssets(tag: String): List<String> {
    val version = tag.removePrefix("v")
    val arm = System.getProperty("os.arch") == "aarch64"
    val rpm = if (arm) "aarch64" else "x86_64"
    val deb = if (arm) "arm64" else "amd64"
    val archive = if (arm) "arm64" else "x64"
    return listOf("xrayt_${version}-1_$deb.deb", "xrayt-$version-1.$rpm.rpm",
        "xrayt-$version-1-$rpm.pkg.tar.zst", "xrayt-linux-$archive.tar.gz")
}

internal fun hasLauncher() = launcher.isFile
internal fun launchesAtLogin() = autostart.isFile

internal fun launchAtLogin(enable: Boolean) {
    if (enable) {
        Files.createDirectories(autostart.parentFile.toPath())
        Files.copy(launcher.toPath(), autostart.toPath(), REPLACE_EXISTING)
    } else Files.deleteIfExists(autostart.toPath())
}

internal fun writePrivateJson(file: File, json: String) {
    val dir = file.parentFile.toPath()
    val tmp = Files.createTempFile(dir, "profiles", ".tmp")
    try {
        Files.writeString(tmp, json)
        Files.move(tmp, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally { Files.deleteIfExists(tmp) }
}

data class Preferences(
    val subs: List<Subscription> = emptyList(),
    val id: String? = null,
    val index: Int = 0,
    val apps: Set<String> = emptySet(),
    val mode: AppMode = AppMode.BYPASS_SELECTED,
    val dark: Boolean = true,
    val autoUpdates: Boolean = true
) {
    val sub get() = subs.find { it.id == id } ?: subs.firstOrNull()
    val raw get() = sub?.configs?.getOrNull(index)

    fun profile(): JSONObject {
        val source = checkNotNull(raw)
        require(hasConnectionData(source)) { "Select a proxy profile" }
        val cfg = JSONObject(ConfigBuilder.build(source))
        return JSONObject().put("Name", profileTitle(source)).put("SubscriptionID", sub?.id)
            .put("Outbounds", cfg.optJSONArray("outbounds") ?: JSONArray().put(cfg.getJSONObject("outbound")))
            .put("Routing", cfg.optJSONObject("routing"))
            .put("Observatory", cfg.optJSONObject("observatory"))
            .put("BurstObservatory", cfg.optJSONObject("burstObservatory"))
            .put("Apps", JSONArray(apps)).put("Mode", mode.name)
    }

    fun save(file: File = stateFile) {
        val json = JSONObject().put("subs", JSONArray(subs.map { it.toJson() }))
            .put("id", id).put("index", index).put("apps", JSONArray(apps)).put("mode", mode.name).put("dark", dark)
            .put("autoUpdates", autoUpdates)
        val dir = file.parentFile.toPath()
        Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
        writePrivateJson(file, json.toString())
    }

    companion object {
        fun load(file: File = stateFile): Preferences {
            if (!file.exists()) return Preferences()
            val json = JSONObject(file.readText())
            val list = json.getJSONArray("subs")
            val apps = json.getJSONArray("apps")
            return Preferences(List(list.length()) { Subscription.fromJson(list.getJSONObject(it))!! },
                json.optString("id").ifBlank { null }, json.optInt("index"),
                List(apps.length()) { apps.getString(it) }.toSet(),
                AppMode.valueOf(json.getString("mode")), json.getBoolean("dark"), json.optBoolean("autoUpdates", true))
        }
    }
}

data class Status(val state: String = "Service unavailable", val name: String = "",
                  val startup: String = "", val error: String = "",
                  val geoAuto: Boolean? = null, val geoUpdating: Boolean = false,
                  val geoUpdated: Long = 0, val geoError: String = "",
                  val subscriptionId: String? = null, val lastUsed: String = "") {
    internal val activeProfile: ConnectionProfile?
        get() = if (state == "Connected" || state == "Connecting") ConnectionProfile(name, subscriptionId) else null
}

internal fun parseStatus(json: JSONObject) = Status(
    json.getString("State"), json.optString("Name"), json.optString("Startup"), json.optString("Error"),
    if (json.has("GeoAuto")) json.getBoolean("GeoAuto") else null,
    json.optBoolean("GeoUpdating"), json.optLong("GeoUpdated"), json.optString("GeoError"),
    json.optString("SubscriptionID").ifBlank { null }, json.optString("LastUsed")
)

fun command(action: String, profile: JSONObject? = null, path: String = "/run/xrayt.sock"): Status {
    val data = JSONObject().put("Action", action).put("Profile", profile).toString().toByteArray()
    require(data.size < 8 * 1024 * 1024) { "Profile exceeds service limit" }
    return SocketChannel.open(StandardProtocolFamily.UNIX).use { socket ->
        socket.connect(UnixDomainSocketAddress.of(path))
        Channels.newOutputStream(socket).write(data)
        socket.shutdownOutput()
        val json = JSONObject(Channels.newInputStream(socket).bufferedReader().readLine())
        parseStatus(json)
    }
}

// Read launcher metadata only. Never invoke Exec or match shared interpreters.
fun launchers(): Map<String, String> {
    val roots = listOf(System.getenv("XDG_DATA_HOME") ?: "$home/.local/share",
        "$home/.local/share/flatpak/exports/share", "/var/lib/flatpak/exports/share") +
        (System.getenv("XDG_DATA_DIRS") ?: "/usr/local/share:/usr/share").split(':')
    val dirs = System.getenv("PATH").orEmpty().split(':').filter { it.startsWith("/") }
    val wrappers = setOf("env", "flatpak", "snap", "sh", "bash", "java", "python", "python3", "electron", "wine", "steam")
    return buildMap {
        for (root in roots) for (file in File(root, "applications").listFiles().orEmpty()) {
            if (file.extension != "desktop" || !file.isFile || file.length() > 262144) continue
            runCatching {
                val lines = file.readLines().dropWhile { it != "[Desktop Entry]" }.drop(1).takeWhile { !it.startsWith("[") }
                fun value(key: String) = lines.firstOrNull { it.startsWith("$key=") }?.substringAfter('=').orEmpty()
                if (value("Type") != "Application" || value("Hidden") == "true" || value("NoDisplay") == "true") return@runCatching
                val exec = value("Exec")
                val binary = if (exec.startsWith('"')) exec.drop(1).substringBefore('"') else exec.substringBefore(' ')
                if (binary.isBlank()) return@runCatching
                val path = if (binary.startsWith('/')) File(binary) else dirs.map { File(it, binary) }.firstOrNull { it.canExecute() }
                val target = path?.canonicalFile ?: return@runCatching
                if (target.isFile && target.canExecute() && target.name !in wrappers && File(binary).name !in wrappers)
                    putIfAbsent(target.path, value("Name").ifBlank { target.name })
            }
        }
    }
}
