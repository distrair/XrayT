package app.xrayt

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class AppInfo(val id: String, val label: String)

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun AppRoutingPane(
    apps: List<AppInfo>,
    mode: AppMode,
    selected: Set<String>,
    onModeChange: (AppMode) -> Unit,
    onSelectionChange: (Set<String>) -> Unit,
    onBack: (() -> Unit)?,
    subtitle: String = "Choose which apps use your Xray connection",
    routingNote: String = "Per-app routing settings apply next time you connect.",
    searchAction: (@Composable () -> Unit)? = null
) {
    var query by remember { mutableStateOf("") }
    val visibleApps = remember(apps, query) {
        apps.filter { it.label.contains(query, true) || it.id.contains(query, true) }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 840.dp).fillMaxSize().padding(horizontal = 20.dp)) {
            Row(Modifier.padding(top = 18.dp, bottom = 12.dp)) {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to profiles")
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("App routing", style = MaterialTheme.typography.headlineSmall)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val modeOptions = listOf(
                AppMode.PROXY_SELECTED to "Proxy",
                AppMode.BYPASS_SELECTED to "Bypass"
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                modeOptions.forEachIndexed { index, (option, label) ->
                    SegmentedButton(
                        selected = mode == option,
                        onClick = { onModeChange(option) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = modeOptions.size)
                    ) {
                        Text(label)
                    }
                }
            }
            Text(
                when (mode) {
                    AppMode.PROXY_SELECTED -> "Only selected apps use Xray."
                    AppMode.BYPASS_SELECTED -> "Selected apps bypass Xray. Other apps follow the profile’s rules."
                },
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                routingNote,
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search apps") },
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.extraLarge,
                    singleLine = true
                )
                searchAction?.invoke()
            }
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
            ) {
                itemsIndexed(visibleApps, key = { _, app -> app.id }) { index, app ->
                    val checked = app.id in selected
                    SegmentedListItem(
                        checked = checked,
                        onCheckedChange = {
                            onSelectionChange(if (it) selected + app.id else selected - app.id)
                        },
                        shapes = ListItemDefaults.segmentedShapes(index = index, count = visibleApps.size),
                        leadingContent = { Checkbox(checked, null) },
                        supportingContent = { Text(app.id, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        content = { Text(app.label) }
                    )
                }
            }
        }
    }
}
