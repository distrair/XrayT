package app.xrayt

internal object BuildConfig {
    val nativePackage = NativePackage.installed()
    val appVersion = nativePackage?.tag ?: BuildConfig::class.java.`package`.implementationVersion ?: "Development"

    // Match Android's versionName fallback for unversioned subscription requests.
    val VERSION_NAME = if (appVersion == "Development") "1.0" else appVersion
}
