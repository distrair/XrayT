package app.xrayt

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun loadApps(ctx: Context): List<AppInfo> {
    val pm = ctx.packageManager
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        .distinctBy { it.id }.filter { it.id != ctx.packageName }.sortedBy { it.label.lowercase() }
}

@Composable
fun AppsTab(store: Store, onBack: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf(store.mode) }
    var selected by remember { mutableStateOf(store.apps) }
    val apps by produceState(emptyList<AppInfo>()) { value = withContext(Dispatchers.IO) { loadApps(ctx) } }

    AppRoutingPane(
        apps = apps,
        mode = mode,
        selected = selected,
        onModeChange = {
            mode = it
            store.mode = it
        },
        onSelectionChange = {
            selected = it
            store.apps = it
        },
        onBack = onBack
    )
}
