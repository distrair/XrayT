package app.xrayt

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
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
        Column(Modifier.widthIn(max = 840.dp).fillMaxSize().padding(horizontal = 20.dp)) {
            Row(Modifier.padding(top = 18.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = backLabel)
                }
                Text("Settings", style = MaterialTheme.typography.headlineSmall)
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Theme", style = MaterialTheme.typography.titleMedium)
                Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
                    Column(Modifier.selectableGroup().padding(vertical = 4.dp)) {
                        for ((value, label) in listOf(null to "System", false to "Light", true to "Dark")) {
                            if (value == null && !supportsSystemTheme) continue
                            Row(
                                Modifier.fillMaxWidth().selectable(
                                    selected = darkTheme == value,
                                    role = Role.RadioButton,
                                    onClick = { onThemeChange(value) }
                                ).heightIn(min = 52.dp).padding(horizontal = 20.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = darkTheme == value, onClick = null)
                                Text(label, Modifier.padding(start = 16.dp))
                            }
                        }
                    }
                }
                extraSettings?.invoke()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SettingsTransition(
    open: Boolean,
    reducedMotion: Boolean,
    content: @Composable (Boolean) -> Unit
) {
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedContent(
        targetState = open,
        label = "Settings navigation",
        transitionSpec = {
            if (reducedMotion) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val direction = if (targetState) AnimatedContentTransitionScope.SlideDirection.Start
                    else AnimatedContentTransitionScope.SlideDirection.End
                val enter = slideIntoContainer(direction, spatial) { it / 6 } + fadeIn(effects)
                val exit = slideOutOfContainer(direction, spatial) { it / 6 } + fadeOut(effects)
                enter togetherWith exit
            }
        }
    ) { content(it) }
}
