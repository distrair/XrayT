package app.xrayt

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

@Suppress("DEPRECATION")
private fun Context.verifyApk(file: File, asset: UpdateAsset) {
    val installed = packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
    val apk = packageManager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNATURES)
    check(apk != null && apk.packageName == packageName && apk.versionName == asset.tag &&
        PackageInfoCompat.getLongVersionCode(apk) > PackageInfoCompat.getLongVersionCode(installed)) {
        "This APK is not a newer XrayT build."
    }
    check(!installed.signatures.isNullOrEmpty() && installed.signatures.contentEquals(apk.signatures)) {
        "The APK signature does not match this installation."
    }
}

@Composable
internal fun AndroidUpdateDialog(updates: Updates, visible: Boolean) {
    val context = LocalContext.current
    fun install(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val file = updates.ready
        if (file != null && context.packageManager.canRequestPackageInstalls()) {
            runCatching { install(file) }.onFailure { updates.status = "Could not open Android installer." }
        }
    }
    if (!visible) return
    val asset = updates.choices.singleOrNull() ?: return
    val file = updates.ready
    PackageUpdateDialog(
        updates, asset,
        instructions = "After verification, tap Install to open the Android installer.",
        readyToInstall = file != null
    ) {
        if (file == null) {
            updates.download(asset, context.cacheDir.resolve("updates"), context.applicationContext::verifyApk)
        } else try {
            if (context.packageManager.canRequestPackageInstalls()) install(file)
            else {
                updates.status = "Allow XrayT to install updates in Android settings."
                permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            }
        } catch (_: Exception) {
            updates.status = "Could not open Android installer."
        }
    }
}
