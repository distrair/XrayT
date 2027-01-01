@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package app.xrayt

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp

@Composable
internal fun SettingsPane(
    darkTheme: Boolean?,
    onThemeChange: (Boolean?) -> Unit,
    onBack: () -> Unit,
    backLabel: String,
    supportsSystemTheme: Boolean = true,
    extraSettings: (@Composable () -> Unit)? = null
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 840.dp).fillMaxSize().padding(horizontal = 16.dp)) {
            Row(Modifier.padding(top = 18.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = backLabel)
                }
                Text("Settings", style = MaterialTheme.typography.headlineSmall)
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                val themes = buildList {
                    if (supportsSystemTheme) add(null to "System")
                    add(false to "Light")
                    add(true to "Dark")
                }
                SettingsGroup("Theme", Modifier.selectableGroup()) {
                    themes.forEachIndexed { index, (value, label) ->
                        val selected = darkTheme == value
                        SegmentedListItem(
                            selected = selected,
                            onClick = { onThemeChange(value) },
                            modifier = Modifier.semantics { role = Role.RadioButton },
                            colors = settingsItemColors(),
                            shapes = ListItemDefaults.segmentedShapes(index, themes.size),
                            leadingContent = { RadioButton(selected, onClick = null) }
                        ) { Text(label) }
                    }
                }
                extraSettings?.invoke()
            }
        }
    }
}

@Composable
internal fun SettingsGroup(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            Modifier.padding(start = 16.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
        Column(modifier, verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            content()
        }
    }
}

@Composable
internal fun settingsItemColors() = ListItemDefaults.segmentedColors(
    containerColor = MaterialTheme.colorScheme.surfaceContainer,
    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer
)

@Composable
internal fun SettingsSwitch(
    label: String,
    checked: Boolean,
    index: Int,
    count: Int,
    enabled: Boolean = true,
    change: (Boolean) -> Unit
) {
    SegmentedListItem(
        checked = checked,
        onCheckedChange = change,
        modifier = Modifier.semantics { role = Role.Switch },
        enabled = enabled,
        colors = settingsItemColors(),
        shapes = ListItemDefaults.segmentedShapes(index, count),
        trailingContent = { Switch(checked, onCheckedChange = null, enabled = enabled) }
    ) { Text(label) }
}
