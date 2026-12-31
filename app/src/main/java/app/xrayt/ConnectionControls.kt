package app.xrayt

import androidx.compose.animation.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

internal enum class ConnectionState(val action: String, val status: String) {
    Disconnected("Connect", "Disconnected"),
    Connecting("Connecting…", "Connecting…"),
    Connected("Disconnect", "Connected"),
    Disconnecting("Disconnecting…", "Disconnecting…");

    val busy get() = this == Connecting || this == Disconnecting
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun ConnectionControls(
    state: ConnectionState,
    reducedMotion: Boolean,
    buttonModifier: Modifier,
    spacing: Dp,
    enabled: Boolean = !state.busy,
    statusText: String = state.status,
    onClick: () -> Unit
) {
    val colorEffectsSpec = if (reducedMotion) snap<Color>() else MaterialTheme.motionScheme.fastEffectsSpec()
    val floatSpatialSpec = if (reducedMotion) snap<Float>() else MaterialTheme.motionScheme.fastSpatialSpec()
    val dpSpatialSpec = if (reducedMotion) snap<Dp>() else MaterialTheme.motionScheme.fastSpatialSpec()
    val intOffsetSpatialSpec = if (reducedMotion) snap<IntOffset>() else MaterialTheme.motionScheme.fastSpatialSpec()
    val floatEffectsSpec = if (reducedMotion) snap<Float>() else MaterialTheme.motionScheme.fastEffectsSpec()

    val targetContainer = when (state) {
        ConnectionState.Connected -> MaterialTheme.colorScheme.primary
        ConnectionState.Connecting -> MaterialTheme.colorScheme.primaryContainer
        ConnectionState.Disconnecting -> MaterialTheme.colorScheme.surfaceContainerHighest
        ConnectionState.Disconnected -> MaterialTheme.colorScheme.secondaryContainer
    }
    val targetContent = when (state) {
        ConnectionState.Connected -> MaterialTheme.colorScheme.onPrimary
        ConnectionState.Connecting -> MaterialTheme.colorScheme.onPrimaryContainer
        ConnectionState.Disconnecting -> MaterialTheme.colorScheme.onSurfaceVariant
        ConnectionState.Disconnected -> MaterialTheme.colorScheme.onSecondaryContainer
    }

    val buttonContainer by animateColorAsState(
        targetValue = targetContainer,
        animationSpec = colorEffectsSpec,
        label = "connectionButtonContainer"
    )
    val buttonContent by animateColorAsState(
        targetValue = targetContent,
        animationSpec = colorEffectsSpec,
        label = "connectionButtonContent"
    )

    val targetScale = when (state) {
        ConnectionState.Connected -> 1.04f
        ConnectionState.Connecting, ConnectionState.Disconnecting -> 0.95f
        ConnectionState.Disconnected -> 1.0f
    }
    val buttonScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = floatSpatialSpec,
        label = "connectionButtonScale"
    )

    val targetElevation = when (state) {
        ConnectionState.Connected -> 6.dp
        ConnectionState.Connecting -> 1.dp
        ConnectionState.Disconnecting -> 0.dp
        ConnectionState.Disconnected -> 2.dp
    }
    val buttonElevation by animateDpAsState(
        targetValue = targetElevation,
        animationSpec = dpSpatialSpec,
        label = "connectionButtonElevation"
    )

    fun textTransition(): ContentTransform {
        if (reducedMotion) return EnterTransition.None togetherWith ExitTransition.None
        return (slideInVertically(intOffsetSpatialSpec) { it / 3 } + fadeIn(floatEffectsSpec))
            .togetherWith(slideOutVertically(intOffsetSpatialSpec) { -it / 3 } + fadeOut(floatEffectsSpec))
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing)
    ) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = buttonModifier.graphicsLayer {
                scaleX = buttonScale
                scaleY = buttonScale
            },
            shape = CircleShape,
            elevation = ButtonDefaults.buttonElevation(
                defaultElevation = buttonElevation,
                disabledElevation = if (state.busy) buttonElevation else 0.dp
            ),
            colors = ButtonDefaults.buttonColors(
                containerColor = buttonContainer,
                contentColor = buttonContent,
                disabledContainerColor = if (state.busy) buttonContainer else Color.Unspecified,
                disabledContentColor = if (state.busy) buttonContent else Color.Unspecified
            )
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnimatedContent(
                    targetState = state.busy,
                    contentAlignment = Alignment.Center,
                    transitionSpec = {
                        val change = if (reducedMotion) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(floatEffectsSpec) togetherWith fadeOut(floatEffectsSpec)
                        }
                        change using null
                    },
                    label = "buttonIconTransition"
                ) { busy ->
                    if (busy) LoadingIndicator(Modifier.size(40.dp), color = buttonContent)
                    else Icon(Icons.Filled.PowerSettingsNew, null, Modifier.size(40.dp))
                }
                AnimatedContent(
                    targetState = state.action,
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                    transitionSpec = { textTransition() using null },
                    label = "buttonLabelTransition"
                ) { label ->
                    Text(
                        label, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        AnimatedContent(
            targetState = statusText,
            contentAlignment = Alignment.Center,
            transitionSpec = { textTransition() using null },
            label = "statusTextTransition"
        ) { label ->
            Text(label, style = MaterialTheme.typography.titleLargeEmphasized)
        }
    }
}
