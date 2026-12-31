package app.xrayt

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

internal data class GeoFilesState(
    val auto: Boolean?,
    val updated: Long,
    val updating: Boolean,
    val error: String = "",
    val enabled: Boolean = true
)

// The middle block includes the status below the circle and equal padding
// above and below. Keep the status clear of the footer on short screens.
private class CenterConnectionButton(val diameter: Dp, val gap: Dp) : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        val (header, controls, footer) = sizes
        val footerTop = totalSize - footer
        val center = (header + footerTop) / 2
        val top = center - diameter.roundToPx() / 2 - gap.roundToPx()
        outPositions[0] = 0
        outPositions[1] = top.coerceAtMost(footerTop - controls).coerceAtLeast(header)
        outPositions[2] = footerTop
    }
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun ConnectionPane(
    title: String,
    subtitle: String,
    state: ConnectionState,
    reducedMotion: Boolean,
    error: String?,
    geo: GeoFilesState,
    openSettings: () -> Unit,
    openApps: (() -> Unit)?,
    onGeoUpdate: () -> Unit,
    onGeoAuto: (Boolean) -> Unit,
    enabled: Boolean = true,
    statusText: String = state.status,
    onToggle: () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val compact = maxHeight < 680.dp
        val height = maxHeight
        val gap = if (compact) 10.dp else 16.dp
        val sidePadding = 20.dp
        val diameter = (maxWidth - sidePadding * 2).coerceIn(0.dp, if (compact) 240.dp else 256.dp)
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).heightIn(min = height)
                .padding(horizontal = sidePadding, vertical = gap),
            verticalArrangement = CenterConnectionButton(diameter, gap)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, style = MaterialTheme.typography.headlineSmallEmphasized,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = openSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                }
                if (!error.isNullOrBlank()) ConnectionError(error)
            }

            Box(Modifier.fillMaxWidth().padding(vertical = gap)) {
                ConnectionControls(
                    state = state,
                    reducedMotion = reducedMotion,
                    buttonModifier = Modifier.size(diameter),
                    spacing = if (compact) 12.dp else 20.dp,
                    enabled = enabled && !state.busy,
                    statusText = statusText,
                    onClick = onToggle
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                if (openApps != null) {
                    TextButton(onClick = openApps, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Apps, contentDescription = null)
                        Text("App routing", Modifier.weight(1f).padding(horizontal = 12.dp),
                            style = MaterialTheme.typography.titleMedium)
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                    }
                }
                GeoFiles(geo, onGeoUpdate, onGeoAuto)
            }
        }
    }
}

@Composable
internal fun ConnectionError(error: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        SelectionContainer {
            Text(error, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun GeoFiles(geo: GeoFilesState, onUpdate: () -> Unit, onAuto: (Boolean) -> Unit) {
    val enabled = geo.enabled && geo.auto != null
    val updated = remember(geo.updated) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(geo.updated))
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Geo files", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            geo.auto == null -> if (geo.enabled) "Update the service" else "Service unavailable"
                            geo.updating -> "Updating…"
                            geo.updated > 0 -> "Updated $updated"
                            else -> "Not downloaded yet"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(enabled = enabled && !geo.updating, onClick = onUpdate) {
                    if (geo.updating) LoadingIndicator(Modifier.size(24.dp)) else Text("Update")
                }
            }
            if (geo.error.isNotBlank()) {
                Text(geo.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Auto-update daily", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = geo.auto == true, onCheckedChange = onAuto, enabled = enabled)
            }
        }
    }
}
