package app.xrayt

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setXrayTContent { app ->
            var automatic by remember { mutableStateOf(app.store.autoUpdates) }
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                SettingsPane(
                    darkTheme = app.theme.value,
                    onThemeChange = {
                        app.store.darkTheme = it
                        app.theme.value = it
                    },
                    onBack = ::finish,
                    backLabel = "Back"
                ) {
                    UpdateSettings(app.updates, automatic, BuildConfig.VERSION_NAME) {
                        automatic = it
                        app.store.autoUpdates = it
                    }
                }
            }
        }
    }
}
