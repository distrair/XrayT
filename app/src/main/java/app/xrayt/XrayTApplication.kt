package app.xrayt

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.MainScope

class XrayTApplication : Application() {
    internal val store by lazy { Store(this) }
    internal val theme by lazy { mutableStateOf(store.darkTheme) }

    // Both activities share one check and any ongoing download in the UI process.
    internal val updates by lazy {
        val version = BuildConfig.VERSION_NAME.takeIf { it.startsWith("v") } ?: "Development"
        Updates(MainScope(), version) { listOf("XrayT-$it.apk") }.also {
            if (store.autoUpdates && version != "Development") it.check()
        }
    }
}

internal fun ComponentActivity.setXrayTContent(content: @Composable (XrayTApplication) -> Unit) {
    val app = application as XrayTApplication
    setContent {
        XrayTTheme(darkTheme = app.theme.value ?: isSystemInDarkTheme()) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                val state by lifecycle.currentStateFlow.collectAsState()
                AndroidUpdateDialog(app.updates, visible = state == Lifecycle.State.RESUMED)
                content(app)
            }
        }
    }
}
